package dev.lily.app.session

import dev.lily.app.text.ChatEffect
import dev.lily.app.text.ChatEffects
import dev.lily.app.text.ReplyParser
import kotlin.test.Test
import kotlin.test.assertEquals

/** 她给用户消息贴的表情、彩蛋、表情包：标记只从正文里剥掉，白名单之外的不贴。 */
class ReactionMarkerTest {

    @Test
    fun `marker is stripped and kept`() {
        val parts = ReplyParser.parse("晚安 [[react:😂]]")
        assertEquals("晚安", parts.display)
        assertEquals("😂", parts.reaction)
    }

    @Test
    fun `unknown emoji is stripped but not applied`() {
        val parts = ReplyParser.parse("晚安 [[react:🦄]]")
        assertEquals("晚安", parts.display)
        assertEquals(null, parts.reaction)
    }

    @Test
    fun `sticker marker is parsed and removed`() {
        val parts = ReplyParser.parse("[[sticker:st-1]]")
        assertEquals("", parts.display)
        assertEquals("st-1", parts.stickerId)
        assertEquals(null, ReplyParser.parse("好").stickerId)
    }

    @Test
    fun `non text messages get a short quote`() {
        assertEquals("图片", ChatItem.UserImage(1, "x").quoteText())
        assertEquals("表情", ChatItem.UserSticker(1, "x").quoteText())
        assertEquals("语音 3″", ChatItem.UserVoice(1, "x", 3200, "").quoteText())
        assertEquals("动态", ChatItem.UserFeedShare(1, "p", "她", false, "看", emptyList(), 0L).quoteText())
    }

    @Test
    fun `only text can be copied`() {
        assertEquals("在吗", ChatItem.User(1, "在吗").copyableText())
        assertEquals(null, ChatItem.UserImage(1, "x").copyableText())
        assertEquals(null, ChatItem.AssistantVoice(1, "x", 0).copyableText())
    }

    @Test
    fun `effect marker is stripped and mapped`() {
        assertEquals(ChatEffect.STARS, ReplyParser.parse("晚安 [[effect:stars]]").effect)
        assertEquals(null, ReplyParser.parse("晚安 [[effect:rain]]").effect)
    }

    @Test
    fun `keyword only fires on the whole line`() {
        assertEquals(ChatEffect.STARS, ChatEffects.forMessage("小星星"))
        assertEquals(null, ChatEffects.forMessage("今晚星星很多"))
    }
}
