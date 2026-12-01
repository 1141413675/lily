package dev.lily.app.wellbeing

import dev.lily.app.usage.UsageStore
import java.io.File
import java.util.Calendar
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

    private class FakeClock(var t: Long = 1_700_000_000_000L)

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
    fun `export keeps chat text and skips skills`() {
        val root = tempDir()
        File(root, "chat").mkdirs()
        File(root, "chat/abc.json").writeText("""[{"kind":"user","text":"在吗"}]""")
        File(root, "skills").mkdirs()
        File(root, "skills/note.md").writeText("技能说明")
        val external = tempDir()
        File(external, "memory").mkdirs()
        File(external, "memory/notes.md").writeText("# 记忆")

        val snapshot = DataExporter.buildSnapshot(root, external, now = 123L)
        val rows = snapshot.getJSONArray("files")
        val paths = (0 until rows.length()).map { rows.getJSONObject(it).getString("path") }

        assertTrue(paths.contains("chat/abc.json"))
        assertTrue(paths.contains("memory/notes.md"))
        assertFalse(paths.any { it.startsWith("skills") })

        val chat = (0 until rows.length())
            .map { rows.getJSONObject(it) }
            .first { it.getString("path") == "chat/abc.json" }
        assertTrue(chat.optString("text").contains("在吗"))
    }

    @Test
    fun `wipe removes user data and keeps skills`() {
        val root = tempDir()
        File(root, "chat").mkdirs()
        File(root, "chat/a.json").writeText("{}")
        File(root, "skills").mkdirs()
        File(root, "skills/note.md").writeText("技能说明")
        val external = tempDir()
        File(external, "memory").mkdirs()
        File(external, "memory/m.md").writeText("记忆")

        val result = DataWiper.wipe(root, external)

        assertTrue(result.ok)
        assertFalse(File(root, "chat").exists())
        assertFalse(File(external, "memory").exists())
        assertTrue(File(root, "skills/note.md").isFile)
    }
}
