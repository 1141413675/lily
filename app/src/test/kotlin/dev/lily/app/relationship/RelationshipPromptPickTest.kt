package dev.lily.app.relationship

import dev.lily.app.settings.RelationSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 提示词里「我们之间」那两行怎么挑：共同经历取两头，悬着的话题取最久的。
 */
class RelationshipPromptPickTest {

    @Test
    fun `few moments are all shown`() {
        assertEquals(listOf("第一晚聊到三点"), RelationshipPrompt.pickMoments(listOf("第一晚聊到三点")))
    }

    @Test
    fun `the earliest one survives together with the newest`() {
        // 这是这次改动的全部理由：连着聊几天，早期那段不能被挤出窗口。
        val moments = (1..10).map { "第 $it 件事" }
        val picked = RelationshipPrompt.pickMoments(moments)
        assertEquals(listOf("第 1 件事", "第 9 件事", "第 10 件事"), picked)
    }

    @Test
    fun `it never repeats a line`() {
        // 只剩两条时，"最早"和"最近"会重叠。
        val picked = RelationshipPrompt.pickMoments(listOf("只有这一条", "还有这一条"))
        assertEquals(listOf("只有这一条", "还有这一条"), picked)
    }

    @Test
    fun `a zero limit gives nothing instead of crashing`() {
        assertTrue(RelationshipPrompt.pickMoments(listOf("a", "b"), limit = 0).isEmpty())
        assertTrue(RelationshipPrompt.pickMoments(listOf("a", "b"), limit = 1).let { it.size == 1 })
    }

    @Test
    fun `the oldest topic comes first`() {
        // 压得最久的那件最该问：最近三条会让她永远只问这两天的事。
        val topics = (1..5).map { OpenTopic("第 $it 件", "2026-12-0$it") }
        val picked = RelationshipPrompt.pickTopics(topics)
        assertEquals(listOf("第 1 件", "第 2 件", "第 3 件"), picked.map { it.text })
    }

    @Test
    fun `topics keep their dates when picked`() {
        val topics = listOf(OpenTopic("改天讲童年的事", "2026-12-12"))
        assertEquals("2026-12-12", RelationshipPrompt.pickTopics(topics).single().notedOn)
    }

    @Test
    fun `an empty archive renders as none`() {
        // 没有就别硬凑成一行空白，模型会以为那里本来有东西。
        val section = RelationshipPrompt.section(Relationship(), RelationSettings())
        assertTrue(section.contains("共同经历（只能引用这里的内容，不要编造新的）：暂无。"))
        assertTrue(section.contains("未完成的话题：暂无。"))
    }

    @Test
    fun `a picked moment is marked as a handful, not the whole`() {
        // 不说这一句，她会以为档案里只有三段，问他"还有别的吗"时答不出来。
        val relationship = Relationship(sharedMoments = (1..6).map { "第 $it 件事" })
        val section = RelationshipPrompt.section(relationship, RelationSettings())
        assertTrue(section.contains("这是你现在想起来的几段，不是全部"))
        assertTrue(section.contains("第 1 件事"))
        assertTrue(section.contains("第 6 件事"))
        assertTrue(!section.contains("第 3 件事"))
    }
}