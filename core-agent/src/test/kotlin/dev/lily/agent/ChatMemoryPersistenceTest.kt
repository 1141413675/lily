package dev.lily.agent

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRole
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** 会话上下文落盘：进程被杀后新实例能接上历史与副作用记录。 */
class ChatMemoryPersistenceTest {

    private class FakeStore(var value: String? = null) : ChatMemoryStore {
        override fun load(): String? = value
        override fun save(snapshot: String) {
            value = snapshot
        }
    }

    @Test
    fun historyAndEffectsSurviveANewInstance() {
        val store = FakeStore()
        val first = ChatMemory(store = store)
        first.remember("今天累不累", "还行", turnKey = "u:1")
        first.effectsFor("今天累不累", reuse = false, turnKey = "u:1")
            .record("send_image", "已经发出去了。")

        // 模拟进程被杀后重新创建会话上下文。
        val second = ChatMemory(store = store)
        val (history, _) = second.snapshot()
        assertEquals(listOf("今天累不累", "还行"), history.map { it.text })
        assertEquals(
            "已经发出去了。",
            second.effectsFor("今天累不累", reuse = true, turnKey = "u:1").previous("send_image"),
        )
    }

    @Test
    fun retryingTheSameTurnKeyDoesNotDuplicateHistory() {
        val memory = ChatMemory()
        memory.remember("在吗", null, turnKey = "u:1")
        memory.remember("在吗", "在的", turnKey = "u:1")
        assertEquals(listOf(ChatRole.USER, ChatRole.ASSISTANT), memory.snapshot().first.map { it.role })
        assertEquals("在的", memory.snapshot().first.last().text)
    }

    @Test
    fun forgetTurnByKeyRemovesThePromptNotOnlyTheRawText() {
        val memory = ChatMemory()
        val prompt = "（补充：我刚发过图片，画面内容：一只猫）\n你看像不像"
        memory.remember(prompt, "像", turnKey = "u:7")
        // 重新生成用的是用户原始 text，没有图片备注；按回合键仍找得到真正写进历史的那句。
        memory.forgetTurn("你看像不像", turnKey = "u:7")
        assertFalse(memory.snapshot().first.any { it.text == prompt })
    }

    @Test
    fun recallingOneSegmentRevisesOnlyThatBatch() {
        val memory = ChatMemory()
        val batch = "1. 第一段\n2. 第二段"
        memory.remember(batch, "好", turnKey = "b:1")
        memory.remember("另一句", "嗯", turnKey = "b:2")

        memory.reviseTurn("b:1", "第一段")
        assertEquals(listOf("第一段", "好", "另一句", "嗯"), memory.snapshot().first.map { it.text })

        memory.reviseTurn("b:1", "")
        assertEquals(listOf("另一句", "嗯"), memory.snapshot().first.map { it.text })
    }

    @Test
    fun assistantOpeningSurvivesANewInstance() {
        val store = FakeStore()
        val first = ChatMemory(store = store)
        first.noteAssistant("我先说一句")

        val second = ChatMemory(store = store)
        assertEquals(listOf(ChatRole.ASSISTANT), second.snapshot().first.map { it.role })
        assertEquals("我先说一句", second.snapshot().first.single().text)
    }

    @Test
    fun seedsFromThreadOnlyWhenEmpty() {
        val store = FakeStore()
        val memory = ChatMemory(store = store)
        memory.seed(listOf(ChatMessage.user("旧话"), ChatMessage.assistant("旧回复")))
        assertEquals(listOf("旧话", "旧回复"), memory.snapshot().first.map { it.text })

        // 已经有内容时不再灌入，避免和快照重复。
        memory.seed(listOf(ChatMessage.user("又来一句")))
        assertEquals(listOf("旧话", "旧回复"), memory.snapshot().first.map { it.text })
    }
}
