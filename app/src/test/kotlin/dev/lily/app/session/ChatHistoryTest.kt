package dev.lily.app.session

import dev.lily.api.AgentListener
import dev.lily.app.MessageSource
import dev.lily.app.RunIds
import dev.lily.app.storage.Persistence
import dev.lily.hands.MutableStopSignal
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 聊天记录落盘与回读。
 *
 * 真正要守住的是：重启后能读回原话，而不是「写进去了」；坏文件不能被下一次写盘无痕覆盖；
 * 恢复出来的 id 要接着用，否则新消息会改到旧行上。
 */
class ChatHistoryTest {

    private fun tempDir(): File = kotlin.io.path.createTempDirectory("chat-history").toFile()

    @Test
    fun `persistable rows survive a round trip`() {
        val dir = tempDir()
        val image = File(dir, "a.png").apply { writeBytes(byteArrayOf(1, 2)) }
        val voice = File(dir, "v.wav").apply { writeBytes(byteArrayOf(3, 4)) }
        val items = listOf(
            ChatItem.User(1, "在吗", ChatItem.Quote(true, "嗯"), reaction = "❤"),
            ChatItem.Assistant(2, "在", source = MessageSource.PROACTIVE),
            ChatItem.UserImage(3, image.absolutePath, reaction = "😂"),
            ChatItem.AssistantImage(4, image.absolutePath, reaction = "👍"),
            ChatItem.UserSticker(5, image.absolutePath, reaction = "🥺"),
            ChatItem.AssistantSticker(10, image.absolutePath, from = "momo", reaction = "👍"),
            ChatItem.UserVoice(6, voice.absolutePath, 1200, "我录的那句", reaction = "😮"),
            ChatItem.AssistantVoice(7, voice.absolutePath, 900, "歌词", "温柔", reaction = "😢"),
            ChatItem.UserFeedShare(8, "p1", "小鱼", false, "看这个", listOf(image.absolutePath), 123L, reaction = "❤️"),
            ChatItem.User(9, "撤回的那条", reaction = null, recalled = true),
        )
        val store = ChatHistoryStore(File(dir, "chat.json"))
        assertTrue(store.save(items))
        assertEquals(items, store.load())
    }

    @Test
    fun `save returns false when the target cannot be written`() {
        val dir = tempDir()
        // 目标路径先被一个目录占住，文件替换必然失败。
        val file = File(dir, "chat.json").apply { mkdirs() }
        assertFalse(ChatHistoryStore(file).save(listOf(ChatItem.User(1, "存不下"))))
    }

    @Test
    fun `progress and errors are not persisted`() {
        val dir = tempDir()
        val file = File(dir, "chat.json")
        ChatHistoryStore(file).save(
            listOf(
                ChatItem.User(1, "帮我点一下"),
                ChatItem.Progress(2, "1. 点击 设置", true),
                ChatItem.Error(3, "没电了"),
                ChatItem.Question(4, "验证码是多少", false),
                ChatItem.Assistant(5, "好了"),
            ),
        )
        assertEquals(
            listOf("User", "Assistant"),
            ChatHistoryStore(file).load().map { it::class.simpleName },
        )
    }

    @Test
    fun `rows pointing at deleted files are dropped`() {
        val dir = tempDir()
        val image = File(dir, "gone.png").apply { writeBytes(byteArrayOf(1)) }
        val file = File(dir, "chat.json")
        ChatHistoryStore(file).save(
            listOf(
                ChatItem.UserImage(1, image.absolutePath),
                ChatItem.User(2, "图没了也别丢这句"),
            ),
        )
        image.delete()

        val restored = ChatHistoryStore(file).load()
        assertEquals(listOf(ChatItem.User(2, "图没了也别丢这句")), restored)
    }

    @Test
    fun `corrupt history is set aside instead of overwritten`() {
        val dir = tempDir()
        val file = File(dir, "chat.json").apply { writeText("{ 这不是合法 JSON") }
        val store = ChatHistoryStore(file)

        assertTrue(store.load().isEmpty())
        assertFalse(file.exists(), "坏文件应该被挪走")
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("chat.json.corrupt-") })

        // 挪走之后新历史照常写，不会把坏文件直接盖掉。
        store.save(listOf(ChatItem.User(1, "重新开始")))
        assertEquals(listOf(ChatItem.User(1, "重新开始")), ChatHistoryStore(file).load())
    }

    @Test
    fun `session restores history and keeps ids increasing`() = runBlocking {
        val dir = tempDir()
        val file = File(dir, "chat.json")
        ChatHistoryStore(file).save(
            listOf(ChatItem.User(41, "昨天的话"), ChatItem.Assistant(42, "昨天的回复")),
        )

        val session = AgentSession(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
            historyFile = file,
        )

        assertEquals(
            listOf(ChatItem.User(41, "昨天的话"), ChatItem.Assistant(42, "昨天的回复")),
            session.items.value,
        )
        // 新消息接着旧 id 往后排，不会和恢复出来的行撞号。
        session.postAssistant("今天的话")
        assertEquals(43L, session.items.value.last().id)
    }

    @Test
    fun `session writes new rows to disk`() = runBlocking {
        val dir = tempDir()
        val file = File(dir, "chat.json")
        val session = AgentSession(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
            historyFile = file,
        )
        session.postAssistant("记下来")

        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            val saved = ChatHistoryStore(file).load()
            if (saved.any { it is ChatItem.Assistant && it.text == "记下来" }) return@runBlocking
            delay(50)
        }
        throw AssertionError("消息没有落盘")
    }

    @Test
    fun `chat thread reports a failed save and retries the same snapshot`() = runBlocking {
        Persistence.clearForTest()
        val dir = tempDir()
        val file = File(dir, "chat.json")
        assertTrue(file.mkdirs(), "先占住目标路径，让这一轮写盘失败")

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val thread = ChatThread(scope, file, 500)
        thread.add(ChatItem.User(thread.nextId(), "这句得存住"))

        val failedAt = System.currentTimeMillis() + 3_000
        while (Persistence.current == null && System.currentTimeMillis() < failedAt) delay(20)
        assertEquals("聊天记录保存", Persistence.current?.label, "写失败必须让上层知道")

        assertTrue(file.delete())
        delay(300) // 等失败那一轮先退出防抖任务
        Persistence.retryAll()

        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            if (ChatHistoryStore(file).load().any { it is ChatItem.User && it.text == "这句得存住" }) {
                assertNull(Persistence.current, "重试成功后提示应自动消失")
                return@runBlocking
            }
            delay(50)
        }
        throw AssertionError("重试后仍然没有落盘")
    }

    @Test
    fun `session without a history file never touches disk`() = runBlocking {
        val session = AgentSession(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.postAssistant("只在这台进程里")
        delay(400)
        assertTrue(session.items.value.single() is ChatItem.Assistant)
    }
}
