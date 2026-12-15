package dev.lily.app.relationship

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 「我们之间」的四条规矩：什么时候值得挖、挖出来怎么收、不重记、有上限。
 */
class BondRulesTest {

    @Test
    fun `small talk is not worth a model call`() {
        // 每轮都起一次模型太贵，日常寒暄要挡在这里。
        assertFalse(BondRules.worthMining("嗯"))
        assertFalse(BondRules.worthMining("哈哈哈哈"))
        assertFalse(BondRules.worthMining("好的，晚安"))
        assertFalse(BondRules.worthMining("今天吃了碗面，还行"))
    }

    @Test
    fun `a dangling promise is worth mining`() {
        assertTrue(BondRules.worthMining("改天跟你说我小时候那件事"))
        assertTrue(BondRules.worthMining("回头我得把那段讲给你听"))
    }

    @Test
    fun `something shared is worth mining`() {
        assertTrue(BondRules.worthMining("还记得第一次聊到三点那次吗"))
        assertTrue(BondRules.worthMining("上次我们一起看的那部剧我又翻出来了"))
    }

    @Test
    fun `english is mined too`() {
        // 他也会用英文聊（真机上打过 "where do I go to work"），只认中文会漏。
        assertTrue(BondRules.worthMining("Remember the first night we talked until 3am?"))
        assertTrue(BondRules.worthMining("I have to tell you something from when I was a kid, next time"))
        assertFalse(BondRules.worthMining("ok thanks"))
    }

    @Test
    fun `empty output means nothing to remember`() {
        val bond = BondRules.parse("""{"moment":"","topic":""}""")
        assertTrue(bond.isEmpty)
    }

    @Test
    fun `both fields can come back in one turn`() {
        val bond = BondRules.parse(
            """{"moment":"第一晚聊到三点，他那边在下雨","topic":"他要把小时候那件事讲给我听"}"""
        )
        assertEquals("第一晚聊到三点，他那边在下雨", bond.moment)
        assertEquals("他要把小时候那件事讲给我听", bond.topic)
        assertFalse(bond.isEmpty)
    }

    @Test
    fun `broken json does not crash the turn`() {
        // 模型偶尔会漏个引号；这一层不该因此把回复弄挂。
        assertTrue(BondRules.parse("""{"moment":"聊到三点""").isEmpty)
        assertTrue(BondRules.parse("不是 JSON").isEmpty)
        assertTrue(BondRules.parse("").isEmpty)
    }

    @Test
    fun `missing field is treated as empty`() {
        val bond = BondRules.parse("""{"topic":"他要讲小时候的事"}""")
        assertEquals("", bond.moment)
        assertEquals("他要讲小时候的事", bond.topic)
    }

    @Test
    fun `one line stays one line`() {
        // 档案的每一节都是 `- ` 一行一条，换行会把格式撑破。
        val bond = BondRules.parse("""{"moment":"第一晚聊到三点\n他那边在下雨","topic":""}""")
        assertFalse(bond.moment.contains('\n'))
    }

    @Test
    fun `a vertical bar is escaped because it separates fields`() {
        // profile.md 的话题行是 `内容 | 记下的日子`，内容里出现竖线就解析错位了。
        val bond = BondRules.parse("""{"moment":"聊到三点 | 他那边在下雨","topic":""}""")
        assertFalse(bond.moment.contains('|'))
    }

    @Test
    fun `too long is cut at the cap`() {
        val long = "第一晚聊到三点".repeat(10)
        val bond = BondRules.parse("""{"moment":"$long","topic":""}""")
        assertEquals(BondRules.MAX_CHARS, bond.moment.length)
    }

    @Test
    fun `two characters is not a memory`() {
        assertNull(BondRules.clean("三点"))
        assertNull(BondRules.clean("   "))
        assertEquals("聊到三点", BondRules.clean(" 聊到三点 "))
    }

    @Test
    fun `the same memory said differently is one memory`() {
        // 模型每次都换个说法，说的还是那天那件事。
        assertTrue(BondRules.same("第一晚聊到三点，他那边在下雨", "第一晚聊到三点 他那边在下雨"))
        assertTrue(BondRules.same("一起把沙发挪到窗边", "把沙发挪到窗边"))
        assertFalse(BondRules.same("一起把沙发挪到窗边", "一起听雨水管响"))
    }

    @Test
    fun `short strings only match exactly`() {
        // 两个字的短句互相包含一下就全算重了，这里只认完全相同。
        assertTrue(BondRules.same("下雨了", "下雨了"))
        assertFalse(BondRules.same("下雨", "下雨了"))
    }

    @Test
    fun `moments keep the newest and drop the oldest`() {
        val all = (1..50).map { "第 $it 件事" }
        val kept = BondRules.keep(all, BondRules.MAX_MOMENTS)
        assertEquals(BondRules.MAX_MOMENTS, kept.size)
        assertEquals("第 50 件事", kept.last())
        assertEquals("第 11 件事", kept.first())
    }

    @Test
    fun `topics keep their date`() {
        val topics = (1..30).map { OpenTopic("第 $it 件事", "2026-12-12") }
        val kept = BondRules.keepTopics(topics)
        assertEquals(BondRules.MAX_TOPICS, kept.size)
        assertEquals("第 30 件事", kept.last().text)
        assertEquals("2026-12-12", kept.last().notedOn)
    }
}