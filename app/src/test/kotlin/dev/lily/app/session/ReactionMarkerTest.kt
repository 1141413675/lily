package dev.lily.app.session

import kotlin.test.Test
import kotlin.test.assertEquals

/** 她给用户消息贴的表情：标记只从正文里剥掉，白名单之外的不贴。 */
class ReactionMarkerTest {

    @Test
    fun `marker is stripped and kept`() {
        assertEquals("晚安" to "😂", ReplyPresentation.parseReaction("晚安 [[react:😂]]"))
    }

    @Test
    fun `unknown emoji is stripped but not applied`() {
        assertEquals("晚安" to null, ReplyPresentation.parseReaction("晚安 [[react:🦄]]"))
    }

    @Test
    fun `plain brackets stay`() {
        val raw = "[[sticker:st-1]]"
        assertEquals(raw to null, ReplyPresentation.parseReaction(raw))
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
        assertEquals("晚安" to ChatEffect.STARS, ReplyPresentation.parseEffect("晚安 [[effect:stars]]"))
        assertEquals(null, ReplyPresentation.parseEffect("晚安 [[effect:rain]]").second)
    }

    @Test
    fun `sticker marker is stripped and returns the id`() {
        assertEquals("" to "st-1", ReplyPresentation.parseSticker("[[sticker:st-1]]"))
        assertEquals("好" to null, ReplyPresentation.parseSticker("好"))
    }

    @Test
    fun `keyword only fires on the whole line`() {
        assertEquals(ChatEffect.STARS, ChatEffects.forMessage("小星星"))
        assertEquals(null, ChatEffects.forMessage("今晚星星很多"))
    }
}
