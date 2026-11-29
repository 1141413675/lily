package dev.lily.app.device

import dev.lily.device.SongCandidate
import dev.lily.device.SongPicker
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 点歌服务的**挑选与说明**逻辑。
 *
 * 真的搜和真的播要联网和音频设备，测不了；这里把「挑哪首」和
 * 「怎么跟用户说」这两段——真正会出错的地方——单独拎出来钉住。
 */
class SongServiceLogicTest {

    private fun cand(title: String, artist: String = "", preview: String = "https://x/p.m4a") =
        SongCandidate(title, artist, previewUrl = preview)

    @Test
    fun `点名要某首歌时挑中它`() {
        val candidates = listOf(
            cand("稻花香", "王奕心"),
            cand("稻香", "周杰伦"),
            cand("稻香 (Live)", "某乐队"),
        )
        val picked = SongPicker.pick("稻香", candidates)
        assertEquals("稻香", picked?.title)
        assertEquals("周杰伦", picked?.artist)
    }

    @Test
    fun `带歌手时更精确`() {
        val candidates = listOf(
            cand("稻香", "林俊杰"),
            cand("稻香", "周杰伦"),
        )
        val picked = SongPicker.pick("稻香 周杰伦", candidates)
        assertEquals("周杰伦", picked?.artist)
    }

    @Test
    fun `搜不到就不硬凑`() {
        val picked = SongPicker.pick("稻香", listOf(cand("Yesterday", "Beatles")))
        assertTrue(picked == null, "不像就该说没搜到")
    }

    @Test
    fun `播起来了的说法要说明是试听片段`() {
        val r = SongResult.Playing(cand("Yellow", "Coldplay"))
        val say = r.say()
        assertTrue(say.contains("Yellow"))
        assertTrue(say.contains("Coldplay"))
        assertTrue(say.contains("试听"), "必须让她知道是试听片段：$say")
    }

    @Test
    fun `播起来了的说法里带链接`() {
        val r = SongResult.Playing(
            cand("Yellow", "Coldplay").copy(linkUrl = "https://music.apple.com/tw/album/yellow/1"),
        )
        val say = r.say()
        assertTrue(say.contains("Yellow"))
        assertTrue(say.contains("试听"), "必须让她知道是试听片段：$say")
        assertTrue(
            say.contains("https://music.apple.com/tw/album/yellow/1"),
            "分享音乐要给链接，用户点开能听完整版：$say",
        )
    }

    @Test
    fun `没播成时说出原因并列出候选`() {
        val r = SongResult.Failed(
            reason = "搜到几首都不太像「稻香」",
            candidates = listOf(cand("稻花香", "王奕心"), cand("稻花香 (Live)", "某人")),
        )
        val say = r.say()
        assertTrue(say.contains("不太像"), "要说清为什么没播：$say")
        assertTrue(say.contains("稻花香"), "要列出备选：$say")
    }

    @Test
    fun `没有候选时只说原因不啰嗦`() {
        val say = SongResult.Failed("没搜到「xyz」").say()
        assertEquals("没搜到「xyz」", say)
    }

    @Test
    fun `没有试听地址的候选不算能播`() {
        val picked = SongPicker.pick(
            "稻香",
            listOf(cand("稻香", "周杰伦", preview = "")),
        )
        // 能挑出来，但播放时会失败——这由 SongService 兜住
        assertEquals("稻香", picked?.title)
        assertTrue(picked?.previewUrl.isNullOrEmpty())
    }
}
