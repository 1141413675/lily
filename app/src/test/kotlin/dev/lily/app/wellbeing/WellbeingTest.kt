package dev.lily.app.wellbeing

import dev.lily.app.storage.Persistence
import dev.lily.app.usage.UsageStore
import java.io.File
import java.util.Calendar
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 使用时长与合规四项的规则测试。
 *
 * 要守住的是：时间真的会累计并跨重启保留；两条提醒各只提一次、离开够久才重新计时；
 * 未成年人模式到上限就锁；导出拿得到聊天原文但跳过技能包；彻底删除只删用户数据。
 */
class WellbeingTest {

    private val previousDefault = TimeZone.getDefault()

    @BeforeTest
    fun pinTimezone() {
        // 日切判断走 Calendar.getInstance()，用的是运行环境默认时区：CI（UTC）与本机
        // （Asia/Shanghai）如果不固定，同一个假时钟会得到不同的一天，跨零点用例必红一例。
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @AfterTest
    fun restoreTimezone() {
        TimeZone.setDefault(previousDefault)
    }

    /** 假时钟从 UTC 午间起步：120/180 分钟的窗口在任何时区都不会跨零点。 */
    private class FakeClock(var t: Long = 1_768_478_400_000L)

    private fun tempDir(): File = kotlin.io.path.createTempDirectory("wellbeing").toFile()

    private fun minutes(ms: Long): Int = (ms / 60_000L).toInt()

    /** 按分钟推进：单次最多记 10 分钟，所以测试也一分钟一分钟地走。 */
    private fun advance(clock: FakeClock, tracker: WellbeingTracker, minutes: Int) {
        repeat(minutes) {
            clock.t += 60_000L
            tracker.tick()
        }
    }

    @Test
    fun `foreground time accumulates and survives a restart`() {
        val file = File(tempDir(), "wellbeing.json")
        val clock = FakeClock()
        val store = WellbeingStore(file) { clock.t }
        val tracker = WellbeingTracker(store, { clock.t })

        tracker.onForeground()
        advance(clock, tracker, 30)
        tracker.onBackground()

        assertEquals(30, minutes(store.state.value.day.totalMs))

        // 进程被杀后重新读盘，今天的时长还在。
        val reopened = WellbeingStore(file) { clock.t }
        assertEquals(30, minutes(reopened.state.value.day.totalMs))
    }

    @Test
    fun `failed persist is reported instead of swallowed`() {
        Persistence.clearForTest()
        // 目标路径先被目录占住，写文件必然失败。
        val file = File(tempDir(), "wellbeing.json").apply { mkdirs() }
        val store = WellbeingStore(file) { 1_768_478_400_000L }
        store.setSettings(WellbeingStore.Settings(minorMode = true))
        assertEquals("陪伴时长保存", Persistence.current?.label)
        Persistence.clearForTest()
    }

    @Test
    fun `continuous use reminds once and only a real break restarts it`() {
        val clock = FakeClock()
        val store = WellbeingStore(File(tempDir(), "wellbeing.json")) { clock.t }
        val fired = mutableListOf<WellbeingTracker.Reminder>()
        val tracker = WellbeingTracker(store, { clock.t }) { fired += it }
        store.setSettings(store.state.value.settings.copy(dependenceReminder = false))

        tracker.onForeground()
        advance(clock, tracker, 120)
        assertEquals(listOf(WellbeingTracker.Reminder.CONTINUOUS), fired)

        // 继续用也不会重复提醒。
        advance(clock, tracker, 10)
        assertEquals(1, fired.size)

        // 离开 20 分钟（超过 15 分钟宽限）才算断开，重新计一轮。
        tracker.onBackground()
        clock.t += 20 * 60_000L
        tracker.onForeground()
        advance(clock, tracker, 120)
        assertEquals(2, fired.size)
    }

    @Test
    fun `dependence reminder fires at most once a day`() {
        val clock = FakeClock()
        val store = WellbeingStore(File(tempDir(), "wellbeing.json")) { clock.t }
        val fired = mutableListOf<WellbeingTracker.Reminder>()
        val tracker = WellbeingTracker(store, { clock.t }) { fired += it }
        store.setSettings(store.state.value.settings.copy(continuousReminder = false))

        tracker.onForeground()
        advance(clock, tracker, 120)
        assertEquals(listOf(WellbeingTracker.Reminder.DEPENDENCE), fired)

        advance(clock, tracker, 60)
        assertEquals(1, fired.size)
    }

    @Test
    fun `midnight resets the day but keeps the session going`() {
        val cal = Calendar.getInstance().apply {
            set(2026, Calendar.NOVEMBER, 30, 23, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val clock = FakeClock(cal.timeInMillis)
        val store = WellbeingStore(File(tempDir(), "wellbeing.json")) { clock.t }
        val tracker = WellbeingTracker(store, { clock.t })

        tracker.onForeground()
        advance(clock, tracker, 60)

        val day = store.state.value.day
        assertEquals(UsageStore.dateOf(clock.t), day.date)
        // 23:30 到 00:00 是 30 分钟，剩下 30 分钟算进新的一天。
        assertEquals(30, minutes(day.totalMs))
    }

    @Test
    fun `minor mode locks at the daily limit and unlocks when turned off`() {
        val clock = FakeClock()
        val store = WellbeingStore(File(tempDir(), "wellbeing.json")) { clock.t }
        val fired = mutableListOf<WellbeingTracker.Reminder>()
        val tracker = WellbeingTracker(store, { clock.t }) { fired += it }
        store.setSettings(
            store.state.value.settings.copy(
                minorMode = true,
                minorDailyLimitMinutes = 40,
                dependenceReminder = false,
                continuousReminder = false,
            ),
        )

        tracker.onForeground()
        advance(clock, tracker, 40)
        assertEquals(listOf(WellbeingTracker.Reminder.MINOR_LIMIT), fired)
        assertTrue(tracker.snapshot().locked)
        assertEquals(0, tracker.snapshot().remainingMs)

        advance(clock, tracker, 5)
        assertEquals(1, fired.size)

        store.setSettings(store.state.value.settings.copy(minorMode = false))
        assertFalse(tracker.snapshot().locked)
    }

    @Test
    fun `export keeps chat text and skips skills and credentials`() {
        val root = tempDir()
        File(root, "chat").mkdirs()
        File(root, "chat/abc.json").writeText("""[{"kind":"user","text":"在吗"}]""")
        File(root, "skills").mkdirs()
        File(root, "skills/note.md").writeText("技能说明")
        val external = tempDir()
        File(external, "memory").mkdirs()
        File(external, "memory/notes.md").writeText("# 记忆")
        File(external, "skills").mkdirs()
        File(external, "skills/s.md").writeText("用户技能")
        File(external, "traces").mkdirs()
        File(external, "traces/run.txt").writeText("调试轨迹")
        File(external, "mcp.json").writeText(
            """{"servers":[{"name":"x","url":"https://x","headers":{"Authorization":"Bearer abcdefghijklmnop"}}]}""",
        )

        val snapshot = DataExporter.buildSnapshot(root, external, now = 123L)
        val rows = snapshot.getJSONArray("files")
        val paths = (0 until rows.length()).map { rows.getJSONObject(it).getString("path") }

        assertTrue(paths.contains("chat/abc.json"))
        assertTrue(paths.contains("memory/notes.md"))
        // 白名单之外的一律不导出：技能、调试轨迹、带鉴权头的 MCP 配置。
        assertFalse(paths.any { it.startsWith("skills") })
        assertFalse(paths.any { it.startsWith("traces") })
        assertFalse(paths.contains("mcp.json"))

        val chat = (0 until rows.length())
            .map { rows.getJSONObject(it) }
            .first { it.getString("path") == "chat/abc.json" }
        assertTrue(chat.optString("text").contains("在吗"))
    }

    @Test
    fun `export masks tokens that appear in chat text`() {
        val root = tempDir()
        File(root, "chat").mkdirs()
        File(root, "chat/keys.json").writeText(
            """
            {"note":"我的 key 是 sk-abcdef123456","header":{"Authorization":"Bearer zyxwvutsrqponmlk"}}
            """.trimIndent(),
        )

        val snapshot = DataExporter.buildSnapshot(root, null, now = 123L)
        val text = snapshot.getJSONArray("files").getJSONObject(0).getString("text")

        assertFalse(text.contains("abcdef123456"), "导出里不该出现完整 token：$text")
        assertFalse(text.contains("zyxwvutsrqponmlk"), "导出里不该出现完整鉴权值：$text")
        assertTrue(text.contains("sk-***"))
        assertTrue(text.contains("Bearer ***"))
    }

    @Test
    fun `wipe removes everything except the keep list and self checks`() {
        val root = tempDir()
        // 这次审查漏掉的几处：语音、目录索引、主动开口的结论、缓存里的导出与合成语音。
        File(root, "chat").mkdirs()
        File(root, "chat/a.json").writeText("{}")
        File(root, "audio").mkdirs()
        File(root, "audio/v.wav").writeBytes(byteArrayOf(1))
        File(root, "proactive").mkdirs()
        File(root, "proactive/last-decision.json").writeText("{}")
        File(root, "agent-directory.json").writeText("[]")
        File(root, "primary-state.json").writeText("{}")
        // 明确保留：技能。
        File(root, "bundled-skills").mkdirs()
        File(root, "bundled-skills/note.md").writeText("内置")

        val external = tempDir()
        File(external, "memory").mkdirs()
        File(external, "memory/m.md").writeText("记忆")
        File(external, "skills").mkdirs()
        File(external, "skills/s.md").writeText("技能")
        File(external, "mcp.json").writeText("{}")

        val cache = tempDir()
        File(cache, "exports").mkdirs()
        File(cache, "exports/old.json").writeText("{}")
        File(cache, "tts").mkdirs()
        File(cache, "tts/a.mp3").writeBytes(byteArrayOf(1))

        val result = DataWiper.wipe(root, external, cache)

        // 删除 + 自检：5 个内部条目、1 个外部条目、2 个缓存目录。
        assertEquals(8, result.removed)
        assertTrue(result.ok, "自检不该剩下该删的东西：${result.remaining}")
        assertTrue(result.remaining.isEmpty())

        listOf("chat", "audio", "proactive", "agent-directory.json", "primary-state.json")
            .forEach { assertFalse(File(root, it).exists(), "$it 应该被删掉") }
        assertFalse(File(external, "memory").exists())
        assertFalse(File(cache, "exports").exists())
        assertFalse(File(cache, "tts").exists())

        // 保留名单里的东西原样还在。
        assertTrue(File(root, "bundled-skills/note.md").isFile)
        assertTrue(File(external, "skills/s.md").isFile)
        assertTrue(File(external, "mcp.json").isFile)

        // 再删一次：同一份枚举应与磁盘一致，什么都不剩。
        val again = DataWiper.wipe(root, external, cache)
        assertEquals(0, again.removed)
        assertTrue(again.ok)
    }

    @Test
    fun `wipe also removes new folders nobody listed`() {
        val root = tempDir()
        // 结构上改成「除保留项外全删」后，新功能新目录不需要再补删除清单。
        File(root, "some-new-feature").mkdirs()
        File(root, "some-new-feature/payload.bin").writeBytes(byteArrayOf(1))

        val result = DataWiper.wipe(root, null, null)

        assertTrue(result.ok)
        assertFalse(File(root, "some-new-feature").exists())
    }
}

