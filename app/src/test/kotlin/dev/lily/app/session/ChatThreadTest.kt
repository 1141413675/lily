package dev.lily.app.session

import dev.lily.app.MessageSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 共享消息线程：列表、id、落盘防抖与撤回/贴表情这些通用操作。
 *
 * 私聊和群聊都用它，所以这里守住的是两边共同依赖的行为：
 * 重启能读回原话、id 接着排、撤回留记号并从表情里清掉、重复操作不再改动。
 */
class ChatThreadTest {

    private fun tempFile(): File =
        File(kotlin.io.path.createTempDirectory("chat-thread").toFile(), "chat.json")

    @Test
    fun `rows survive a restart and ids keep counting`() = runBlocking {
        val file = tempFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val thread = ChatThread(scope, file, 500)
        thread.add(ChatItem.User(thread.nextId(), "在吗"))
        thread.add(ChatItem.Assistant(thread.nextId(), "在", source = MessageSource.REPLY))
        awaitSaved(file) { rows -> rows.size >= 2 }

        val restored = ChatThread(scope, file, 500)
        assertEquals(2, restored.items.value.size)
        assertEquals("在吗", (restored.items.value[0] as ChatItem.User).text)
        assertEquals("在", (restored.items.value[1] as ChatItem.Assistant).text)

        // 新消息接着旧 id 往后排，不会和恢复出来的行撞号。
        val last = restored.items.value.maxOf { it.id }
        assertTrue(restored.nextId() > last)
    }

    @Test
    fun `recall keeps a marker and returns the old text`() = runTest {
        val thread = ChatThread(this, null, 500)
        val id = thread.nextId()
        thread.add(ChatItem.User(id, "这句要撤回", reaction = "❤️"))

        val old = assertNotNull(thread.recall(id))
        assertEquals("这句要撤回", old.text)
        val row = thread.items.value.single() as ChatItem.User
        assertTrue(row.recalled)
        assertNull(row.reaction, "撤回后不该还挂着表情")
        assertNull(thread.recall(id), "已经撤回过的再撤一次不该改动")
    }

    @Test
    fun `edit marks the row as edited`() = runTest {
        val thread = ChatThread(this, null, 500)
        val id = thread.nextId()
        thread.add(ChatItem.User(id, "旧话"))
        assertEquals("旧话", thread.edit(id, "新话")?.text)
        val row = thread.items.value.single() as ChatItem.User
        assertEquals("新话", row.text)
        assertTrue(row.edited)
        assertNull(thread.edit(id, "新话"), "同样的正文不该再改一次")
    }

    @Test
    fun `react applies and cancels in the same place`() = runTest {
        val thread = ChatThread(this, null, 500)
        val id = thread.nextId()
        thread.add(ChatItem.Assistant(id, "在"))
        assertNotNull(thread.react(id, "😂"))
        assertEquals("😂", thread.items.value.single().reactionOrNull())
        assertNotNull(thread.react(id, null))
        assertNull(thread.items.value.single().reactionOrNull())
        assertNull(thread.react(id, null), "没有变化就不该再写盘")
    }

    @Test
    fun `new rows are stamped once and keep their time across a restart`() = runBlocking {
        val file = tempFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val before = System.currentTimeMillis()
        val thread = ChatThread(scope, file, 500)
        val id = thread.nextId()
        thread.add(ChatItem.User(id, "在吗"))
        val added = thread.items.value.single()
        assertTrue(added.at >= before, "新消息应该带上发出时刻")
        awaitSaved(file) { rows -> rows.isNotEmpty() }

        val restored = ChatThread(scope, file, 500)
        assertEquals(added.at, restored.items.value.single().at, "时间要能跟着历史一起读回来")
    }

    @Test
    fun `replacing a row keeps the original time`() = runBlocking {
        val file = tempFile()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val thread = ChatThread(scope, file, 500)
        val id = thread.nextId()
        val sentAt = 1_700_000_000_000L
        thread.add(ChatItem.Assistant(id, "", at = sentAt))
        // 流式输出结束会把空行换成整句；这条消息的时间不该因此变成“现在”。
        thread.replace(id, ChatItem.Assistant(id, "整句"))
        assertEquals(sentAt, thread.items.value.single().at)
    }

    private fun awaitSaved(file: File, predicate: (List<ChatItem>) -> Boolean) {
        val deadline = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < deadline) {
            if (predicate(ChatHistoryStore(file).load())) return
            Thread.sleep(50)
        }
        throw AssertionError("消息线程没有落盘：${ChatHistoryStore(file).load()}")
    }
}
