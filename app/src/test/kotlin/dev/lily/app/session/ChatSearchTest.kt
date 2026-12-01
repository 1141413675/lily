package dev.lily.app.session

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChatSearchTest {

    private val items = listOf(
        ChatItem.User(1, "今天下班好晚，累死了"),
        ChatItem.Assistant(2, "辛苦啦，先喝口热水"),
        ChatItem.User(3, "周末想去看电影"),
        ChatItem.User(4, "这条要撤回", recalled = true),
        ChatItem.Assistant(5, "电影想看哪一部？"),
        ChatItem.UserVoice(6, "file", 3000, "顺便买点水果回来"),
        ChatItem.UserImage(7, "photo.jpg"),
        ChatItem.UserSticker(8, "sticker.png"),
    )

    @Test
    fun blankQueryFindsNothing() {
        assertTrue(ChatSearch.search(items, "  ").isEmpty())
    }

    @Test
    fun findsBothSides() {
        val hits = ChatSearch.search(items, "电影")
        assertEquals(listOf(5L, 3L), hits.map { it.itemId })
        assertEquals(listOf(false, true), hits.map { it.mine })
    }

    @Test
    fun recalledMessageIsNotSearchable() {
        assertTrue(ChatSearch.search(items, "撤回").isEmpty())
    }

    @Test
    fun voiceTranscriptIsSearchable() {
        val hits = ChatSearch.search(items, "水果")
        assertEquals(listOf(6L), hits.map { it.itemId })
        assertTrue(hits.single().mine)
    }

    @Test
    fun imagesAndStickersHaveNoText() {
        assertTrue(ChatSearch.search(items, "photo").isEmpty())
        assertTrue(ChatSearch.search(items, "sticker").isEmpty())
    }

    @Test
    fun snippetKeepsContextAndMarksTruncation() {
        val text = "一二三四五六七八九十命中十一十二十三十四十五十六十七十八十九二十"
        val start = text.indexOf("命中")
        val snippet = ChatSearch.snippet(text, start, 2, radius = 3)
        assertTrue(snippet.startsWith("…"))
        assertTrue(snippet.contains("命中"))
        assertTrue(snippet.endsWith("…"))
    }
}
