package dev.lily.app.chat

import dev.lily.app.session.ChatHistoryStore
import dev.lily.app.session.ChatItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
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
@OptIn(ExperimentalCoroutinesApi::class)
class GroupRoomTest {

    private val chat = GroupChat(
        id = "g1",
        memberIds = listOf("momo", "yuyu"),
        createdAt = 0L,
    )

    private val rooms = mutableListOf<GroupRoom>()

    @After
    fun stopRooms() {
        rooms.forEach { it.stop() }
        rooms.clear()
    }

    private fun track(room: GroupRoom): GroupRoom = room.also { rooms += it }

    private fun room(reply: String, scope: TestScope): GroupRoom = track(GroupRoom(
        group = { chat },
        nameOf = { it },
        ask = { _, _ -> reply },
        scope = scope,
    ))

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
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { id, prompt ->
                prompts[id] = prompt
                "…"
            },
            scope = this,
            zone = { id -> if (id == "momo") shanghai else newYork },
            clock = { fixed },
        ))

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

    @Test
    fun twoQuickMessagesFormOneBatchForEachMember() = runTest {
        val prompts = mutableListOf<String>()
        val asks = mutableListOf<String>()
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { member, prompt ->
                asks += member
                prompts += prompt
                "收到"
            },
            scope = this,
        ))

        assertTrue(room.send("第一段"))
        advanceTimeBy(800)
        assertTrue(room.send("第二段"))
        advanceUntilIdle()

        assertEquals(listOf("momo", "yuyu"), asks)
        assertEquals(2, prompts.size)
        assertTrue(
            prompts.all {
                "以下是同一用户连续发送的几段话" in it &&
                    "1. 第一段" in it &&
                    "2. 第二段" in it &&
                    "我刚刚连续说" in it
            },
            "两条连续消息应合并成统一提示：$prompts",
        )
        val turns = room.items.value.filterIsInstance<ChatItem.User>().map { it.turnId }.toSet()
        assertEquals(1, turns.size)
        assertFalse(turns.single().isNullOrBlank())
        assertFalse(room.busy.value)
    }

    @Test
    fun messageDuringRepliesWaitsForNextBatch() = runTest {
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val prompts = mutableListOf<String>()
        val asks = mutableListOf<String>()
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { member, prompt ->
                asks += member
                prompts += prompt
                if (prompts.size == 1) {
                    started.complete(Unit)
                    release.await()
                }
                "收到"
            },
            scope = this,
        ))

        assertTrue(room.send("第一条"))
        assertTrue(room.send("第二条"))
        advanceTimeBy(1_500)
        runCurrent()
        assertTrue(started.isCompleted, "首批应开始请求模型")

        // AI 正在回复时不再直接拒绝；第三条消息立即上屏，但只能进入下一批。
        assertTrue(room.send("第三条"))
        assertTrue(room.busy.value)
        assertEquals(3, room.items.value.count { it is ChatItem.User })

        release.complete(Unit)
        advanceUntilIdle()

        assertEquals(4, prompts.size, "两批各应让两个成员回答一次：$asks")
        assertEquals(2, asks.count { it == "momo" })
        assertEquals(2, asks.count { it == "yuyu" })
        assertTrue(prompts.take(2).none { "第三条" in it }, "下一批消息不能提前混入首批：$prompts")
        assertTrue(prompts.drop(2).all { "第三条" in it }, "第三条应作为下一批回应：$prompts")
        assertFalse(room.busy.value)
    }

    @Test
    fun stickerIsEnqueuedWithATurnId() = runTest {
        val asks = mutableListOf<String>()
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { member, _ ->
                asks += member
                "收到"
            },
            scope = this,
        ))

        assertTrue(room.sendSticker("/tmp/sticker.webp"))
        advanceUntilIdle()

        assertEquals(listOf("momo", "yuyu"), asks)
        val sticker = room.items.value.filterIsInstance<ChatItem.UserSticker>().single()
        assertFalse(sticker.turnId.isNullOrBlank())
        assertFalse(sticker.failed)
    }

    @Test
    fun failedBatchCanBeRetriedWithANewSharedTurnId() = runTest {
        var reply: String? = null
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> reply },
            scope = this,
        ))

        assertTrue(room.send("第一段"))
        assertTrue(room.send("第二段"))
        advanceUntilIdle()
        val failedRows = room.items.value.filterIsInstance<ChatItem.User>()
        assertEquals(2, failedRows.size)
        assertTrue(failedRows.all { it.failed })
        val oldKey = failedRows.first().turnId

        reply = "这次收到"
        assertTrue(room.retry(failedRows.first().id))
        advanceUntilIdle()

        val retried = room.items.value.filterIsInstance<ChatItem.User>()
        assertTrue(retried.none { it.failed })
        val newKey = retried.first().turnId
        assertFalse(newKey.isNullOrBlank())
        // 同一批首行不变时，batcher 的稳定 key 仍是 b:<首 rowId>。
        assertEquals(oldKey, newKey)
        assertTrue(retried.all { it.turnId == newKey })
    }

    /** 群聊记录一屋一文件：重启后原话还在，说话人也还认得出来。 */
    @Test
    fun `group history survives a restart`() = runBlocking {
        val dir = kotlin.io.path.createTempDirectory("group-room").toFile()
        val file = File(dir, "group-g1.json")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val first = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> "刚看完" },
            scope = scope,
            historyFile = file,
        ))
        assertTrue(first.send("在吗"))
        awaitSaved(file) { rows -> rows.size >= 3 }
        first.stop()

        val restored = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> null },
            scope = scope,
            historyFile = file,
        ))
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
        restored.stop()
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
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> null },
            scope = this,
            historyFile = file,
        ))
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
        val room = track(GroupRoom(
            group = { chat },
            nameOf = { it },
            ask = { _, _ -> null },
            scope = this,
            historyFile = file,
        ))
        room.clear()
        assertFalse(file.exists())
        assertTrue(room.items.value.isEmpty())
    }

    private fun awaitSaved(file: File, predicate: (List<ChatItem>) -> Boolean) {
        val deadline = System.currentTimeMillis() + 8_000
        while (System.currentTimeMillis() < deadline) {
            if (predicate(ChatHistoryStore(file).load())) return
            Thread.sleep(50)
        }
        throw AssertionError("群聊没有落盘：${ChatHistoryStore(file).load()}")
    }
}
