package dev.lily.app.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 一套规则守住所有通道：解析、展示、朗读、群聊（同样走 [ReplyParser]）。
 *
 * 这里刻意断言「同一段文本无论走哪条通道，标记都不会留下」，
 * 防止再出现「界面干净、语音却在念标记」的分叉。
 */
class TextPolicyTest {

    private val allMarkers = """
        [语音][[react:😂]][[effect:STARS]][[sticker:cat_wave]]
        今天好累，先睡啦。
    """.trimIndent()

    @Test fun `protocol markers never reach display or speech`() {
        val parts = ReplyParser.parse(allMarkers)
        assertTrue("呈现标记应被识别", parts.presentation == true)
        assertEquals("😂", parts.reaction)
        assertEquals(ChatEffect.STARS, parts.effect)
        assertEquals("cat_wave", parts.stickerId)
        assertEquals("今天好累，先睡啦。", parts.display)

        for (channel in listOf("display" to parts.display, "speech" to parts.speech)) {
            assertFalse("${channel.first} 里不该有协议标记", channel.second.contains("[["))
            assertFalse("${channel.first} 里不该有呈现标签", channel.second.contains("[语音]"))
        }
    }

    @Test fun `display and speech share one leak rule`() {
        val raw = """
            客户端会去掉标记，不要写进来。
            ### 说话方式
            嗯，我等你。
        """.trimIndent()
        // 两个通道必须都丢掉同一批泄漏行，不能一边删一边留着念。
        assertEquals("嗯，我等你。", TextPolicy.display(raw))
        assertEquals("嗯，我等你。", TextPolicy.Speech.clean(raw))
    }

    @Test fun `parser keeps presentation before song before other markers`() {
        // 呈现标记 → 清唱：清唱必须在出口守卫之前取到，否则守卫删掉 sing 标记后这行永远匹配不到。
        val sung = ReplyParser.parse("[语音][[sing:温柔]]今天的风很轻")
        assertEquals(true, sung.presentation)
        assertEquals("今天的风很轻", sung.song?.lyrics)
        assertEquals("温柔", sung.song?.emotion)
        // 清唱时朗读的是歌词，不是「唱首歌给你听」以外的正文。
        assertEquals("今天的风很轻", sung.speech)
        assertFalse(sung.display.contains("[[sing"))

        // 贴表情 → 彩蛋 → 表情包：同一组标记只解析一次，每个通道各取一个字段。
        val marks = ReplyParser.parse("今天的风很轻[[react:❤️]][[effect:hearts]][[sticker:cat_wave]]")
        assertEquals("❤️", marks.reaction)
        assertEquals(ChatEffect.HEARTS, marks.effect)
        assertEquals("cat_wave", marks.stickerId)
        assertEquals("今天的风很轻", marks.display)
        assertEquals("今天的风很轻", marks.speech)
    }

    @Test fun `unknown reaction is dropped but text survives`() {
        val parts = ReplyParser.parse("[[react:🦄]]好呀")
        assertNull(parts.reaction)
        assertEquals("好呀", parts.display)
    }

    @Test fun `guarded display and speech agree on prompt leakage`() {
        val leak = "## 人格设定\n- 你叫「Lily」，每次都必须写标记。"
        assertFalse(TextPolicy.readableDisplay(leak))
        assertFalse(TextPolicy.Speech.readable(leak))
        // 同一段只含标记的回复，两个通道都不该认为有内容。
        assertFalse(TextPolicy.readableDisplay("[[effect:stars]]"))
        assertFalse(TextPolicy.Speech.readable("[[effect:stars]]"))
    }

    @Test fun `short replies are spoken and structured ones are not`() {
        assertTrue(TextPolicy.shouldSpeak("我在呢。"))
        assertFalse(TextPolicy.shouldSpeak("第一：先这样；第二：再那样；第三：最后再说别的，反正很长很长。"))
        assertFalse(TextPolicy.shouldSpeak("- 一\n- 二\n- 三"))
        assertFalse(TextPolicy.shouldSpeak(""))
    }
}
