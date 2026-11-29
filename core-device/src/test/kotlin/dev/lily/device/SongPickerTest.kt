package dev.lily.device

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SongPickerTest {

    private fun cand(
        title: String,
        artist: String = "",
        preview: String = "https://p/preview.m4a",
        duration: Long = 200_000L,
    ) = SongCandidate(title, artist, previewUrl = preview, durationMillis = duration)

    @Test
    fun `normalize 去掉括号里的版本标注`() {
        assertEquals("稻香", SongPicker.normalize("稻香 (Live)"))
        assertEquals("稻香", SongPicker.normalize("稻香（ remastered ）"))
        assertEquals("yellow", SongPicker.normalize("Yellow"))
    }

    @Test
    fun `同分时听接口的排序 选中正片而不是翻唱`() {
        // 搜索接口按相关性排好序：第 0 位是正片，后面是翻唱。
        // 标题都一样、用户又没说歌手时，不该自己打乱顺序。
        val candidates = listOf(
            cand("告白氣球", "周杰倫"),
            cand("告白氣球", "游學志 & 張思絲"),
        )
        val picked = SongPicker.pick("告白气球", candidates)
        assertEquals("周杰倫", picked?.artist)
    }

    @Test
    fun `英文歌名带空格时不被误拆成歌名加歌手`() {
        // 「Hotel California」是一整首歌名，不是「Hotel」+「California」。
        val candidates = listOf(
            cand("Hotel California", "Eagles"),
            cand("California", "Something Else"),
        )
        val picked = SongPicker.pick("Hotel California", candidates)
        assertEquals("Hotel California", picked?.title)
        assertEquals("Eagles", picked?.artist)
    }

    @Test
    fun `带歌手的英文歌名仍然能拆对`() {
        val candidates = listOf(
            cand("Hotel California", "Eagles"),
            cand("Hotel California", "Another Band"),
        )
        val picked = SongPicker.pick("Hotel California Eagles", candidates)
        assertEquals("Eagles", picked?.artist)
    }

    @Test
    fun `normalize 把繁体转成简体`() {
        // iTunes 台湾区返回繁体，用户说的是简体——不转就匹配不上。
        assertEquals("告白气球", SongPicker.normalize("告白氣球"))
        assertEquals("海阔天空", SongPicker.normalize("海闊天空"))
        assertEquals("周杰伦", SongPicker.normalize("周杰倫"))
    }

    @Test
    fun `繁体歌名也能被选出来`() {
        val candidates = listOf(
            cand("告白氣球", "周杰倫"),
            cand("告白氣球 (Live)", "周杰倫"),
        )
        val picked = SongPicker.pick("告白气球", candidates)
        assertEquals("告白氣球", picked?.title)
    }

    @Test
    fun `同分时优先正片而不是 Live 版`() {
        // 「Yellow」和「Yellow (Live In Buenos Aires)」归一化后同名，
        // 不这么排就可能放着 Live 版。
        val candidates = listOf(
            cand("Hotel California (Live On MTV, 1994)", "Eagles"),
            cand("Hotel California", "Eagles"),
        )
        val picked = SongPicker.pick("Hotel California", candidates)
        assertEquals("Hotel California", picked?.title)
    }

    @Test
    fun `normalize 去掉常见后缀词`() {
        assertEquals("稻香", SongPicker.normalize("稻香 Live"))
        assertEquals("稻香", SongPicker.normalize("稻香 - Remastered"))
    }

    @Test
    fun `normalize 统一空白与大小写`() {
        assertEquals("the beatles", SongPicker.normalize("  The   Beatles "))
    }

    @Test
    fun `歌名完全匹配得分最高`() {
        val exact = SongPicker.score("稻香", cand("稻香", "周杰伦"))
        val partial = SongPicker.score("稻香", cand("稻香的季节", "周杰伦"))
        assertTrue(exact > partial, "完全匹配应高于部分匹配：$exact vs $partial")
    }

    @Test
    fun `带版本标注的同名歌与原曲同分`() {
        val live = SongPicker.score("稻香", cand("稻香 (Live)", "周杰伦"))
        val plain = SongPicker.score("稻香", cand("稻香", "周杰伦"))
        assertTrue(live >= plain - 5, "Live 版不该被原曲拉开太多：$live vs $plain")
    }

    @Test
    fun `歌手匹配会加分`() {
        val withArtist = SongPicker.score("稻香 周杰伦", cand("稻香", "周杰伦"))
        val otherArtist = SongPicker.score("稻香 周杰伦", cand("稻香", "林俊杰"))
        assertTrue(withArtist > otherArtist, "歌手对上了应加分：$withArtist vs $otherArtist")
    }

    @Test
    fun `歌名里带歌手也算命中`() {
        // 「告白气球 周杰伦」这种老歌，标题里就带歌手
        val s = SongPicker.score("告白气球", cand("告白气球 - 周杰伦", "周杰伦"))
        assertTrue(s > 0, "标题里带歌手应算命中：$s")
    }

    @Test
    fun `能播的候选优先（同分时决胜，不是匹配分）`() {
        val playable = SongPicker.score("稻香", cand("稻香", "周杰伦", preview = "https://x/a.m4a"))
        val notPlayable = SongPicker.score("稻香", cand("稻香", "周杰伦", preview = ""))
        assertEquals(playable, notPlayable, "能不能播不该影响匹配分")
        // 同分时能播的先被选中
        val picked = SongPicker.pick(
            "稻香",
            listOf(cand("稻香", "周杰伦", preview = ""), cand("稻香", "周杰伦", preview = "https://x/a.m4a")),
        )
        assertEquals("https://x/a.m4a", picked?.previewUrl)
    }

    @Test
    fun `完全不相关的歌匹配分为零`() {
        assertEquals(0, SongPicker.score("稻香", cand("Yesterday", "Beatles")))
        assertEquals(0, SongPicker.score("稻香", cand("稻花香", "王奕心")))
    }

    @Test
    fun `pick 选出最像的一首`() {
        val picked = SongPicker.pick(
            "稻香",
            listOf(
                cand("稻花香", "王奕心"),
                cand("稻香", "周杰伦"),
                cand("稻香 (Live)", "某乐队"),
            ),
        )
        assertEquals("稻香", picked?.title)
        assertEquals("周杰伦", picked?.artist)
    }

    @Test
    fun `pick 在都不像时返回 null 而不是乱选`() {
        val picked = SongPicker.pick("稻香", listOf(cand("Yesterday", "Beatles")))
        assertNull(picked, "都不匹配时应说没搜到")
    }

    @Test
    fun `pick 在没有候选时返回 null`() {
        assertNull(SongPicker.pick("稻香", emptyList()))
    }

    @Test
    fun `describe 列出候选给用户看`() {
        val text = SongPicker.describe(listOf(cand("稻香", "周杰伦"), cand("稻花香", "王奕心")))
        assertTrue(text.contains("稻香"))
        assertTrue(text.contains("周杰伦"))
    }
}
