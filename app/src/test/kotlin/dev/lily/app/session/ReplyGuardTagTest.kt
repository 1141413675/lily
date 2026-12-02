package dev.lily.app.session

import dev.lily.app.text.TextPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 呈现标记不能漏进气泡，也不能进记忆。
 *
 * 模型被要求唱歌时会输出 `[[sing:情绪]]` + 歌词。
 * 语音路径（[dev.lily.app.voice.VoiceMessages]）认这个标记，
 * 文字路径认的是 `[语音]` / `[文字]`——两套各认各的，
 * 所以文字路径必须把 `[[sing:...]]` 也剥掉，否则那行会原样显示给用户，
 * 还会写进她的记忆里。
 */
class ReplyGuardTagTest {

    @Test
    fun presentationTagsAreStripped() {
        assertEquals("你好", TextPolicy.display("[语音]\n你好"))
        assertEquals("你好", TextPolicy.display("[文字]\n你好"))
        assertEquals("你好", TextPolicy.display("[laughter]\n你好"))
    }

    @Test
    fun theSingMarkerIsStrippedFromTextReplies() {
        // 文字路径没有唱���渲染，只应把标记和歌词当普通文本留下。
        val cleaned = TextPolicy.display("[[sing:温柔]]\n今天的风很轻")
        assertFalse(
            cleaned.contains("[[sing:"),
            "sing 标记漏进气泡了：$cleaned",
        )
        assertTrue(cleaned.contains("今天的风很轻"), "歌词不该被一起删掉：$cleaned")
    }

    @Test
    fun nothingIsKeptWhenOnlyTagsRemain() {
        assertFalse(TextPolicy.readableDisplay("[[sing:温柔]]"))
        assertFalse(TextPolicy.readableDisplay("[语音]"))
    }
}
