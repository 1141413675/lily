package dev.lily.agent

import dev.lily.api.ChatRole
import dev.lily.api.ToolCall
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 点歌：她说歌名，她自己搜、自己挑、自己播。
 *
 * 覆盖三件事：
 * 1. 设备不能点歌时，工具描述里得说清点歌要用哪个动作和参数；
 * 2. play_song 的歌名要原样传到执行方（她搜什么就搜什么）；
 * 3. 没给歌名就报错，而不是随便放一首。
 */
class SongRequestTest {

    private fun harness(
        mediaControl: (suspend (String) -> String)? = { "好了" },
        playSong: (suspend (String) -> String)? = { "给你放了「Yellow」（Coldplay）" },
        searchSong: (suspend (String) -> String)? = { "搜到这些：Yellow" },
    ) = Harness(
        mediaControl = mediaControl,
        playSong = playSong,
        searchSong = searchSong,
    )

    @Test
    fun toolAppearsWhenTheDeviceCanPlay() = runTest {
        val h = harness()
        h.chat.reply("好")
        h.agent.handle("放首歌", h.events, h.stop)
        val names = h.chat.requests[0].tools.map { it.name }
        assertTrue(AgentTools.MEDIA_CONTROL in names)
    }

    @Test
    fun toolAbsentWhenTheDeviceCannotPlay() = runTest {
        val h = harness(mediaControl = null, playSong = null, searchSong = null)
        h.chat.reply("好")
        h.agent.handle("放首歌", h.events, h.stop)
        val names = h.chat.requests[0].tools.map { it.name }
        assertFalse(AgentTools.MEDIA_CONTROL in names)
    }

    @Test
    fun toolDescriptionExplainsHowToRequestASong() = runTest {
        val h = harness()
        h.chat.reply("好")
        h.agent.handle("放首歌", h.events, h.stop)
        val spec = h.chat.requests[0].tools.first { it.name == AgentTools.MEDIA_CONTROL }
        val text = buildString {
            append(spec.description)
            spec.parameters.forEach { (k, v) ->
                append(" ").append(k).append("=")
                append(v.toString())
            }
        }
        assertTrue(text.contains("play_song"), "工具说明要写出点歌动作：$text")
        assertTrue(text.contains("query"), "工具说明要写出歌名参数：$text")
    }

    @Test
    fun playSongReceivesTheQueryVerbatim() = runTest {
        val seen = mutableListOf<String>()
        val h = harness(playSong = { query ->
            seen += query
            "给你放了"
        })
        h.chat.tools(ToolCall("c1", AgentTools.MEDIA_CONTROL, """{"action":"play_song","query":"稻香 周杰伦"}"""))
        h.chat.reply("给你放上了")

        h.agent.handle("放首歌", h.events, h.stop)
        assertEquals(listOf("稻香 周杰伦"), seen)
    }

    @Test
    fun toolResultGoesBackToTheModel() = runTest {
        val h = harness(playSong = { "给你放了「稻香」（周杰倫），这是三十秒的试听片段：https://music.apple.com/tw/x" })
        h.chat.tools(ToolCall("c1", AgentTools.MEDIA_CONTROL, """{"action":"play_song","query":"稻香"}"""))
        h.chat.reply("给你放上了")

        h.agent.handle("放首稻香", h.events, h.stop)

        // 工具结果必须回灌给模型，她才知道「放成了、而且只是试听」。
        val toolText = h.chat.requests[1].messages
            .filter { it.role == ChatRole.TOOL }
            .joinToString(" ") { it.text }
        assertTrue(toolText.contains("试听"), "工具结果要让她知道是试听片段：$toolText")
        assertTrue(toolText.contains("music.apple.com"), "工具结果要带链接：$toolText")
    }

    @Test
    fun searchSongOnlySearches() = runTest {
        val played = mutableListOf<String>()
        val searched = mutableListOf<String>()
        val h = harness(
            playSong = { played += it; "放了" },
            searchSong = { searched += it; "搜到这些" },
        )
        h.chat.tools(ToolCall("c1", AgentTools.MEDIA_CONTROL, """{"action":"search_song","query":"Yellow"}"""))
        h.chat.reply("搜到了")

        h.agent.handle("有没有这首歌", h.events, h.stop)
        assertEquals(listOf("Yellow"), searched)
        assertTrue(played.isEmpty(), "只搜不播时不该真去播：$played")
    }

    @Test
    fun missingQueryIsRejectedWithoutSearchingAnything() = runTest {
        val searched = mutableListOf<String>()
        val h = harness(
            playSong = { searched += it; "放了" },
            searchSong = { searched += it; "搜到" },
        )
        h.chat.tools(ToolCall("c1", AgentTools.MEDIA_CONTROL, """{"action":"play_song"}"""))
        h.chat.reply("那我再问一次")

        h.agent.handle("放首歌", h.events, h.stop)

        // 没有歌名就不该真去搜——搜了会拿到一堆不相干的。
        assertTrue(searched.isEmpty(), "缺歌名时不该真的去搜：$searched")
        // 错误要回给模型，让她知道该问歌名而不是装懂。
        val toolText = h.chat.requests[1].messages
            .filter { it.role == ChatRole.TOOL }
            .joinToString(" ") { it.text }
        assertTrue(toolText.contains("query"), "工具结果里要说清缺什么：$toolText")
    }

    @Test
    fun songRulesAreInThePromptWhenSheCanRequestSongs() = runTest {
        val h = harness()
        h.chat.reply("好")
        h.agent.handle("在吗", h.events, h.stop)
        val prompt = h.chat.requests[0].messages.first().text
        assertTrue(prompt.contains("试听"), "提示词要让她知道播的是试听片段")
    }
}
