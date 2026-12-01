package dev.lily.app.chat

import dev.lily.app.session.ChatItem
import kotlin.test.Test
import kotlin.test.assertEquals

class UnreadTest {

    private val items = listOf(
        ChatItem.User(1, "在吗"),
        ChatItem.Assistant(2, "在的"),
        ChatItem.UserVoice(3, "file", 2000, "今天怎么样"),
        ChatItem.Assistant(4, "还不错，你呢"),
        ChatItem.User(5, "我也是"),
    )

    @Test
    fun countsOnlyHerMessagesAfterLastRead() {
        assertEquals(0, Unread.count(items, lastReadId = 5))
        assertEquals(1, Unread.count(items, lastReadId = 3))
        assertEquals(2, Unread.count(items, lastReadId = 0))
    }

    @Test
    fun ownMessagesNeverCountAsUnread() {
        val onlyMine = listOf(ChatItem.User(9, "自言自语"), ChatItem.UserVoice(10, "f", 1000, ""))
        assertEquals(0, Unread.count(onlyMine, lastReadId = 0))
    }

    /** 语音、图片、表情也是她开口，都要进未读；过程行不算。 */
    @Test
    fun voiceImagesAndStickersCountAsHerMessages() {
        val mixed = listOf(
            ChatItem.User(1, "在吗"),
            ChatItem.Assistant(2, "在"),
            ChatItem.AssistantVoice(3, "", 0),
            ChatItem.AssistantImage(4, "a.png"),
            ChatItem.AssistantSticker(5, "s.png"),
            ChatItem.Progress(6, "1. 点击 设置", ok = true),
            ChatItem.Question(7, "验证码是多少", takeover = false),
            ChatItem.Error(8, "没电了"),
        )
        assertEquals(4, Unread.count(mixed, lastReadId = 1))
        assertEquals(0, Unread.count(mixed, lastReadId = 5))
    }

    /** 只有语音回复时，已读游标也要往前走，否则红点永远消不掉。 */
    @Test
    fun markReadAdvancesPastVoiceReplies() {
        Unread.markRead("test-voice", listOf(ChatItem.User(1, "在吗"), ChatItem.AssistantVoice(2, "", 0)))
        assertEquals(2L, Unread.readAt.value["test-voice"])
        // 只有自己的新消息不动游标。
        Unread.markRead("test-voice", listOf(ChatItem.User(3, "后来呢")))
        assertEquals(2L, Unread.readAt.value["test-voice"])
    }

    /** 过程行不推进已读游标：打开页面时只有进度/错误，不能算「看过她的话」。 */
    @Test
    fun processRowsDoNotAdvanceTheCursor() {
        Unread.markRead(
            "test-progress",
            listOf(ChatItem.Progress(1, "1. 点击 设置", ok = true), ChatItem.Error(2, "没电了")),
        )
        assertEquals(null, Unread.readAt.value["test-progress"])
    }

    /** 群聊的 key 和角色 id 各自独立，不会互相覆盖。 */
    @Test
    fun groupKeysAreSeparateFromAgentIds() {
        val key = Unread.groupKey("g1")
        assertEquals("group:g1", key)
        Unread.markRead(key, listOf(ChatItem.Assistant(9, "群里的话")))
        Unread.markRead("g1", listOf(ChatItem.Assistant(4, "私聊的话")))
        assertEquals(9L, Unread.readAt.value[key])
        assertEquals(4L, Unread.readAt.value["g1"])
    }
}
