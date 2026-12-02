package dev.lily.app.text

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 统一解析器：一条回复只解析一次，各通道取各自字段。
 *
 * 最关键的是清唱可达：守卫会把 `[[sing:…]]` 从展示文本里删掉，
 * 解析顺序必须让歌词在守卫之前取出，否则清唱分支永远匹配不到。
 */
class ReplyParserTest {

    @Test
    fun `song survives the display guard`() {
        val parts = ReplyParser.parse("[[sing:温柔]]\n今晚的月亮很安静，\n把疲惫轻轻放下去。")
        assertEquals("今晚的月亮很安静，\n把疲惫轻轻放下去。", parts.display)
        assertFalse(parts.display.contains("[[sing:"), "标记不该漏进气泡：${parts.display}")
        val song = assertNotNull(parts.song, "清唱字段被守卫吞掉了")
        assertEquals("温柔", song.emotion)
        assertEquals("今晚的月亮很安静，\n把疲惫轻轻放下去。", song.lyrics)
        assertTrue(parts.speech.isNotEmpty(), "清唱要有一段可朗读的歌词")
    }

    @Test
    fun `presentation marker is not shown`() {
        assertEquals(true, ReplyParser.parse("[语音]\n在呢").presentation)
        assertEquals(false, ReplyParser.parse("[文字]\n在呢").presentation)
        assertNull(ReplyParser.parse("在呢").presentation)
        assertEquals("在呢", ReplyParser.parse("[语音]\n在呢").display)
    }

    @Test
    fun `guard still drops prompt leaks from display`() {
        val raw = """
            ## 人格设定
            - 你叫「Lily」
            我在呢。
        """.trimIndent()
        val parts = ReplyParser.parse(raw)
        assertEquals("我在呢。", parts.display)
        assertFalse(parts.speech.contains("人格设定"))
    }

    @Test
    fun `all markers are removed from display in one pass`() {
        val parts = ReplyParser.parse("[语音]\n晚安 [[react:😂]] [[effect:stars]] [[sticker:st-1]]")
        assertEquals("晚安", parts.display)
        assertEquals(true, parts.presentation)
        assertEquals("😂", parts.reaction)
        assertEquals(ChatEffect.STARS, parts.effect)
        assertEquals("st-1", parts.stickerId)
    }
}
