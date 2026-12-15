package dev.lily.app.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 日记进提示词的规则：只给最近两天、写清日期、超长就停。 */
class JournalRulesTest {

    private fun entry(date: String, text: String) = JournalEntry(date, text)

    @Test
    fun `no diary means nothing in the prompt`() {
        assertEquals("", JournalRules.render(emptyList()))
    }

    @Test
    fun `each day shows the date without the year`() {
        val section = JournalRules.render(
            listOf(
                entry("2026-12-12", "把厚毛衣都收进真空袋了。"),
                entry("2026-12-11", "去了图书馆还书。"),
            ),
        )
        assertTrue(section.startsWith(JournalRules.HEADER))
        assertTrue("要看得出是哪天：$section", section.contains("12-12：把厚毛衣都收进真空袋了。"))
        assertTrue(section.contains("12-11：去了图书馆还书。"))
        // 顺序按读回来的顺序（今天在前），不重排
        assertTrue(section.indexOf("12-12") < section.indexOf("12-11"))
    }

    @Test
    fun `the prompt keeps to the budget and never cuts a day in half`() {
        val long = "那天走了很远的路，路边的银杏落了一地。".repeat(10)
        val days = (1..5).map { entry("2026-12-0$it", long) }
        val section = JournalRules.render(days)
        assertTrue("不能超上限", section.length <= JournalRules.MAX_CHARS)
        // 每条整句都在：不会出现只有半句的日记
        section.lineSequence()
            .filter { it.startsWith("- ") }
            .forEach { line ->
                val text = line.substringAfter("：")
                assertTrue("截断痕迹：$line", long.startsWith(text))
            }
    }

    @Test
    fun `the header says these are her own words`() {
        // 这句话得留着：不写清楚，她可能把自己写的事当成他说的。
        assertTrue(JournalRules.HEADER.contains("我自己"))
        assertTrue(JournalRules.HEADER.contains("你亲手写的"))
    }
}