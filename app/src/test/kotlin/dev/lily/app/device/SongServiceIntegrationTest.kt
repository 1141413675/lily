package dev.lily.app.device

import dev.lily.device.SongCandidate
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 点歌的整条链路：搜 → 挑 → 播。
 *
 * 搜索走本地 MockWebServer；「播」这里只验「挑中的那首被交出去了」——
 * 真的出声要真设备，在模拟器上验过（会话 PLAYING、AudioTrack 有输出）。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SongServiceIntegrationTest {

    private lateinit var server: MockWebServer
    private lateinit var service: SongService

    /** 实际被要求播的那首——用来验「挑的正片确实被播了」。 */
    private val played = mutableListOf<SongCandidate>()

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val search = SongSearchClient(
            http = OkHttpClient(),
            hostOverride = server.hostName + ":" + server.port,
            fallbackCountry = "",
        )
        service = SongService(
            search = search,
            play = { song ->
                played += song
                true
            },
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun enqueue(body: String) {
        server.enqueue(MockResponse().setBody(body))
    }

    @Test
    fun `搜到正片就播它并说清是试听`() = runBlocking {
        enqueue(
            """{"results":[
               {"kind":"song","wrapperType":"track","trackName":"稻香","artistName":"周杰倫",
                "previewUrl":"https://example.com/p.m4a","trackViewUrl":"https://music.apple.com/tw/x",
                "trackTimeMillis":223000},
               {"kind":"song","wrapperType":"track","trackName":"稻香 (Live)","artistName":"周杰倫",
                "previewUrl":"https://example.com/live.m4a","trackTimeMillis":240000}]}""",
        )
        val result = service.playSong("稻香 周杰伦")
        assertTrue(result is SongResult.Playing, "应该播成了：$result")
        assertEquals("稻香", played.single().title, "要播的是正片，不是 Live 版")
        val say = result.say()
        assertTrue(say.contains("稻香"))
        assertTrue(say.contains("试听"), "要说清是试听片段：$say")
        assertTrue(say.contains("music.apple.com"), "要给出链接：$say")
    }

    @Test
    fun `搜不到就说搜不到不硬凑`() = runBlocking {
        enqueue("""{"results":[{"kind":"song","wrapperType":"track","trackName":"Yesterday","artistName":"Beatles"}]}""")
        val result = service.playSong("稻香")
        assertTrue(result is SongResult.Failed, "不像就该说没搜到：$result")
        assertTrue(result.say().contains("不太像"), "要说清为什么没播：" + result.say())
        assertTrue(played.isEmpty(), "不像就不该播：$played")
    }

    @Test
    fun `接口空结果就是没搜到`() = runBlocking {
        enqueue("""{"results":[]}""")
        val result = service.playSong("不存在的歌")
        assertTrue(result is SongResult.Failed)
        assertEquals("没搜到「不存在的歌」", result.say())
    }

    @Test
    fun `搜歌但不播`() = runBlocking {
        enqueue(
            """{"results":[{"kind":"song","wrapperType":"track","trackName":"稻香","artistName":"周杰倫",
               "previewUrl":"https://example.com/p.m4a"}]}""",
        )
        val found = service.find("稻香")
        assertEquals(1, found.size)
        assertEquals("稻香", found.first().title)
        assertTrue(played.isEmpty(), "只搜不播就不该播：$played")
    }

    @Test
    fun `播失败时如实说播不出来`() = runBlocking {
        enqueue(
            """{"results":[{"kind":"song","wrapperType":"track","trackName":"稻香","artistName":"周杰倫",
               "previewUrl":"https://example.com/p.m4a"}]}""",
        )
        val failing = SongService(
            search = SongSearchClient(
                http = OkHttpClient(),
                hostOverride = server.hostName + ":" + server.port,
                fallbackCountry = "",
            ),
            play = { false },
        )
        val result = failing.playSong("稻香")
        assertTrue(result is SongResult.Failed)
        assertTrue(result.say().contains("播不出来"))
    }
}
