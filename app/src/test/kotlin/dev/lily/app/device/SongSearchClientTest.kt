package dev.lily.app.device

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SongSearchClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: SongSearchClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        // MockWebServer 的地址要替换掉真实域名
        client = SongSearchClient(
            http = OkHttpClient(),
            hostOverride = server.hostName + ":" + server.port,
        )
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    private fun bodyOf(vararg pairs: Pair<String, String>): String =
        pairs.joinToString(",") { "\"${it.first}\":\"${it.second}\"" }
            .let { "{$it}" }

    @Test
    fun `解析出歌名歌手和试听地址`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"resultCount":1,"results":[{"kind":"song","wrapperType":"track",
                   "trackName":"Yellow","artistName":"Coldplay",
                   "collectionName":"Parachutes","trackTimeMillis":269000,
                   "previewUrl":"https://x/p.m4a","artworkUrl100":"https://x/a.jpg"}]}""",
            ),
        )
        val out = client.search("Yellow")
        assertEquals(1, out.size)
        val song = out.first()
        assertEquals("Yellow", song.title)
        assertEquals("Coldplay", song.artist)
        assertEquals("https://x/p.m4a", song.previewUrl)
        assertEquals(269000L, song.durationMillis)
    }

    @Test
    fun `过滤掉不是歌曲的条目`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"results":[
                   {"kind":"album","wrapperType":"collection","collectionName":"某专辑"},
                   {"kind":"song","wrapperType":"track","trackName":"真歌","artistName":"某人"}]}""",
            ),
        )
        val out = client.search("某")
        assertEquals(1, out.size)
        assertEquals("真歌", out.first().title)
    }

    @Test
    fun `搜索词带在请求里`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        client.search("稻香 周杰伦")
        val path = server.takeRequest().path.orEmpty()
        assertTrue(path.contains("term="), "请求里应带 term：$path")
        assertTrue(path.contains("%E7%A8%BB%E9%A6%99"), "请求里应带编码后的歌名：$path")
    }

    @Test
    fun `空查询不请求直接返回空`() = runBlocking {
        val out = client.search("   ")
        assertTrue(out.isEmpty())
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `解析出音乐服务的链接`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"kind":"song","wrapperType":"track",
                   "trackName":"Yellow","artistName":"Coldplay",
                   "trackViewUrl":"https://music.apple.com/tw/album/yellow/1?i=2"}]}""",
            ),
        )
        val out = client.search("Yellow")
        assertEquals("https://music.apple.com/tw/album/yellow/1?i=2", out.first().linkUrl)
    }

    @Test
    fun `主区搜不到时换一个区再试`() = runBlocking {
        // 第一次（主区）返回空，第二次（备用区）才有结果。
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"kind":"song","wrapperType":"track",
                   "trackName":"Yellow","artistName":"Coldplay"}]}""",
            ),
        )
        val out = client.search("Yellow")
        assertEquals(1, out.size)
        assertEquals("Yellow", out.first().title)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `服务端报错时返回空而不是抛异常`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))
        val out = client.search("Yellow")
        assertTrue(out.isEmpty())
    }

    @Test
    fun `响应不是合法 JSON 时返回空`() = runBlocking {
        server.enqueue(MockResponse().setBody("not json at all"))
        val out = client.search("Yellow")
        assertTrue(out.isEmpty())
    }
}
