package dev.lily.app.update

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateCheckerTest {

    private lateinit var server: MockWebServer
    private lateinit var client: UpdateClient

    @BeforeTest
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = UpdateClient(
            client = OkHttpClient(),
            apiUrl = server.url("/repos/test/repo/releases/latest").toString(),
            releasesUrl = server.url("/repos/test/repo/releases").toString(),
        )
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `版本码优先读 Release 说明`() {
        val release = release(
            tag = "v0.2.0",
            body = "更新内容\n\nversionCode: 2\n",
            assets = listOf(asset("lily-0.2.0.apk")),
        )
        val check = parseRelease(release, currentCode = 1, currentName = "0.1.0")
        val available = assertIs<UpdateCheck.Available>(check)
        assertEquals(2, available.info.versionCode)
        assertEquals("0.2.0", available.info.versionName)
    }

    @Test
    fun `没有版本码时退回版本名比较`() {
        val release = release(tag = "v0.2.0", body = "修复一些问题", assets = listOf(asset("app-release.apk")))
        val check = parseRelease(release, currentCode = 1, currentName = "0.1.0")
        assertIs<UpdateCheck.Available>(check)

        val same = release(tag = "v0.1.0", body = "", assets = listOf(asset("app-release.apk")))
        assertIs<UpdateCheck.UpToDate>(parseRelease(same, currentCode = 1, currentName = "0.1.0"))
    }

    @Test
    fun `版本码相同但版本名更高时仍然提示更新`() {
        // CI 目前沿用写死的 versionCode=1，只按版本码比较会永远认为已是最新。
        val release = release(tag = "v0.3.0", body = "versionCode=1", assets = listOf(asset("app.apk")))
        assertIs<UpdateCheck.Available>(parseRelease(release, currentCode = 1, currentName = "0.1.0"))
    }

    @Test
    fun `版本码更低时视为已最新`() {
        val release = release(tag = "v0.3.0", body = "versionCode=1", assets = listOf(asset("app.apk")))
        assertIs<UpdateCheck.UpToDate>(parseRelease(release, currentCode = 2, currentName = "0.1.0"))
    }

    @Test
    fun `优先选择非 debug 的 APK`() {
        val release = release(
            tag = "v0.2.0",
            body = "versionCode: 2",
            assets = listOf(asset("app-debug.apk"), asset("app-release.apk")),
        )
        val available = assertIs<UpdateCheck.Available>(parseRelease(release, 1, "0.1.0"))
        assertEquals("app-release.apk", available.info.apkName)
    }

    @Test
    fun `没有 APK 时明确失败`() {
        val release = release(tag = "v0.2.0", body = "versionCode: 2", assets = emptyList())
        val failed = assertIs<UpdateCheck.Failed>(parseRelease(release, 1, "0.1.0"))
        assertEquals(UpdateErrorKind.RELEASE_INVALID, failed.kind)
        assertTrue(failed.reason.contains("没有可下载的 APK"))
    }

    @Test
    fun `版本名比较支持不同段数`() {
        assertTrue((UpdateVersion.compareVersions("1.2", "1.2.0") ?: 9) == 0)
        assertTrue((UpdateVersion.compareVersions("1.10.0", "1.9.9") ?: 0) > 0)
        assertTrue((UpdateVersion.compareVersions("0.1", "0.1.1") ?: 0) < 0)
        assertNull(UpdateVersion.compareVersions("latest", "0.1.0"))
    }

    @Test
    fun `标签前缀与资产版本码`() {
        assertEquals("1.0.0", UpdateVersion.stripPrefix("V1.0.0"))
        assertEquals(7, UpdateVersion.versionCodeFromAsset("lily-1.0.0-7.apk"))
        assertNull(UpdateVersion.versionCodeFromAsset("lily-1.0.0.apk"))
    }

    @Test
    fun `空标签给出可展示原因`() {
        val failed = assertIs<UpdateCheck.Failed>(parseRelease(GithubRelease(), 1, "0.1.0"))
        assertTrue(failed.reason.isNotBlank())
    }

    @Test
    fun `latest 返回 404 且 releases 列表为空时视为没有发布版本`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found","status":"404"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))

        assertIs<UpdateCheck.NoRelease>(client.latest(currentCode = 1, currentName = "0.1.0"))
    }

    @Test
    fun `latest 与 releases 都返回 404 时归类为仓库不存在`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))

        val failed = assertIs<UpdateCheck.Failed>(client.latest(1, "0.1.0"))
        assertEquals(UpdateErrorKind.REPO_NOT_FOUND, failed.kind)
    }

    @Test
    fun `正常有更新时返回可下载的版本信息`() {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "tag_name": "v0.2.0",
                  "name": "Lily 0.2.0",
                  "body": "versionCode: 2\n\n修复一些问题",
                  "html_url": "https://github.com/1141413675/lily/releases/tag/v0.2.0",
                  "draft": false,
                  "prerelease": false,
                  "assets": [
                    {
                      "name": "lily-0.2.0.apk",
                      "browser_download_url": "https://github.com/1141413675/lily/releases/download/v0.2.0/lily-0.2.0.apk",
                      "size": 12345
                    }
                  ]
                }
                """.trimIndent(),
            ),
        )

        val available = assertIs<UpdateCheck.Available>(client.latest(1, "0.1.0"))
        assertEquals("0.2.0", available.info.versionName)
        assertEquals(2, available.info.versionCode)
        assertEquals("lily-0.2.0.apk", available.info.apkName)
        assertEquals(12345L, available.info.apkSize)
    }

    @Test
    fun `限流时保留限流分类`() {
        server.enqueue(
            MockResponse().setResponseCode(403).setBody("""{"message":"API rate limit exceeded"}"""),
        )

        val failed = assertIs<UpdateCheck.Failed>(client.latest(1, "0.1.0"))
        assertEquals(UpdateErrorKind.RATE_LIMITED, failed.kind)
    }

    @Test
    fun `响应无法解析时归类为解析失败`() {
        server.enqueue(MockResponse().setResponseCode(200).setBody("not json"))

        val failed = assertIs<UpdateCheck.Failed>(client.latest(1, "0.1.0"))
        assertEquals(UpdateErrorKind.PARSE, failed.kind)
    }

    @Test
    fun `请求带上 User-Agent 与 Accept 且不带凭据`() {
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"message":"Not Found"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))

        client.latest(1, "0.1.0")

        val request = server.takeRequest()
        assertEquals("/repos/test/repo/releases/latest", request.path)
        assertEquals("lily-android", request.getHeader("User-Agent"))
        assertEquals("application/vnd.github+json", request.getHeader("Accept"))
        assertNull(request.getHeader("Authorization"))
    }

    private fun release(tag: String, body: String, assets: List<GithubAsset>) = GithubRelease(
        tagName = tag,
        name = tag,
        body = body,
        htmlUrl = "https://example.test/release",
        assets = assets,
    )

    private fun asset(name: String) = GithubAsset(
        name = name,
        downloadUrl = "https://example.test/$name",
        size = 1024,
    )
}
