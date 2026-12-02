package dev.lily.app.chat

import dev.lily.app.session.ChatHistoryStore
import dev.lily.app.session.ChatItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * 群里「她不想说话」的判定。
 *
 * 模型经常先写 `[语音]` / `[文字]` 标记再给正文；标记必须剥掉之后再拿正文去比「…」，
 * 否则「[语音] …」匹配不上，群里就会多出一个只有标记的空气泡。
 */
class GroupRoomTest {

    private val chat = GroupChat(
        id = "g1",
        memberIds = listOf("momo", "yuyu"),
        createdAt = 0L,
    )

    private fun room(reply: String, scope: CoroutineScope): GroupRoom = GroupRoom(
        group = { chat },
        nameOf = { it },
        ask = { _, _ -> reply },
        scope = scope,
    )

    @Test
    fun voiceMarkedSilenceStaysSilent() = runTest {
        val room = room("[语音]\n…", this)
        assertTrue(room.send("在吗"))
        advanceUntilIdle()
        assertTrue(
            room.items.value.none { it is ChatItem.Assistant },
            "带 [语音] 的「…」应当被当成没说话：${room.items.value}",
        )
        assertFalse(room.busy.value)
    }

    @Test
    fun voiceMarkIsStrippedFromTheBubble() = runTest {
        val room = room("[语音]\n刚吃完饭", this)
        assertTrue(room.send("在吗"))
        advanceUntilIdle()
        val replies = room.items.value.filterIsInstance<ChatItem.Assistant>()
        assertEquals(2, replies.size)
        replies.forEach { assertEquals("刚吃完饭", it.text) }
    }

    /**
     * 群里每个人有自己的城市：接话时的「此刻」必须按**正在说话的那个人**算。
     *
     * 任何一处退回全局时区，两个人的提示词里就会是同一个时间。
     */
    @Test
    fun eachSpeakerGetsThePromptInTheirOwnTimezone() = runTest {
        val fixed = Instant.parse("2026-12-01T06:00:00Z").toEpochMilli()
        val shanghai = ZoneId.of("Asia/Shanghai")
        val newYork = ZoneId.of("America/New_York")
        val prompts = mutableMapOf<String, String>()
        val room = GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { id, prompt ->
                prompts[id] = prompt
                "…"
            },
            scope = this,
            zone = { id -> if (id == "momo") shanghai else newYork },
            clock = { fixed },
        )

        assertTrue(room.send("在吗"))
        advanceUntilIdle()

        assertTrue(
            prompts.getValue("momo").contains(dev.lily.agent.LocalTimeContext.describe(fixed, shanghai)),
            "上海那位应该用上海时间：${prompts["momo"]}",
        )
        assertTrue(
            prompts.getValue("yuyu").contains(dev.lily.agent.LocalTimeContext.describe(fixed, newYork)),
            "纽约那位应该用纽约时间：${prompts["yuyu"]}",
        )
        assertNotEquals(prompts.getValue("momo"), prompts.getValue("yuyu"))
    }

    /** 群聊和私聊共用同一套出口守卫：系统提示漏进回复时不能显示到群里。 */
    @Test
    fun promptLeaksAreGuardedOutOfGroupBubbles() = runTest {
        val room = room("## 人格设定\n- 你叫「Lily」\n刚吃完饭", this)
        assertTrue(room.send("在吗"))
        advanceUntilIdle()
        val replies = room.items.value.filterIsInstance<ChatItem.Assistant>().map { it.text }
        assertEquals(2, replies.size)
        replies.forEach { assertEquals("刚吃完饭", it) }
        assertTrue(replies.none { "人格设定" in it || "你叫「" in it })
    }

    /** 群聊记录一屋一文件：重启后原话还在，说话人也还认得出来。 */
    @Test
    fun `group history survives a restart`() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("group-room").toFile()
        val file = File(dir, "group-g1.json")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val first = GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> "刚看完" },
            scope = scope,
            historyFile = file,
        )
        assertTrue(first.send("在吗"))
        awaitSaved(file) { rows -> rows.size >= 3 }
        first.stop()

        val restored = GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> null },
            scope = scope,
            historyFile = file,
        )
        assertEquals(
            listOf("在吗", "刚看完", "刚看完"),
            restored.items.value.map { item ->
                when (item) {
                    is ChatItem.User -> item.text
                    is ChatItem.Assistant -> item.text
                    else -> "?"
                }
            },
        )
        assertEquals(
            listOf("momo", "yuyu"),
            restored.items.value.filterIsInstance<ChatItem.Assistant>().map { it.from },
        )

        // 新消息接着旧 id 往后排，不会和恢复出来的行撞号。
        val lastId = restored.items.value.maxOf { it.id }
        assertTrue(restored.send("后来呢"))
        awaitSaved(file) { rows -> (rows.lastOrNull()?.id ?: 0L) > lastId }
    }

    /** 进度、错误、提问这些过程行跟私聊一样不读回来。 */
    @Test
    fun `process rows are not restored`() = runTest {
        val dir = kotlin.io.path.createTempDirectory("group-room").toFile()
        val file = File(dir, "group-g1.json").apply {
            writeText(
                """[
                    {"kind":"user","id":1,"text":"在吗"},
                    {"kind":"progress","id":2,"text":"1. 点击 设置"},
                    {"kind":"question","id":3,"text":"验证码是多少"},
                    {"kind":"error","id":4,"text":"没电了"},
                    {"kind":"assistant","id":5,"text":"在","from":"momo"}
                ]""".trimIndent(),
            )
        }
        val room = GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> null },
            scope = this,
            historyFile = file,
        )
        assertEquals(
            listOf(ChatItem.User(1, "在吗"), ChatItem.Assistant(5, "在", from = "momo")),
            room.items.value,
        )
    }

    /** 解散群聊时，这间群的记录也一起删掉。 */
    @Test
    fun `clearing a room deletes its history file`() = runTest {
        val dir = kotlin.io.path.createTempDirectory("group-room").toFile()
        val file = File(dir, "group-g1.json").apply {
            writeText("""[{"kind":"user","id":1,"text":"在吗"}]""")
        }
        val room = GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> null },
            scope = this,
            historyFile = file,
        )
        room.clear()
        assertFalse(file.exists())
        assertTrue(room.items.value.isEmpty())
    }

    private fun awaitSaved(file: File, predicate: (List<ChatItem>) -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            if (predicate(ChatHistoryStore(file).load())) return
            Thread.sleep(50)
        }
        throw AssertionError("群聊没有落盘：${ChatHistoryStore(file).load()}")
    }
}
