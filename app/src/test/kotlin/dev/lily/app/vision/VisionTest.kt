package dev.lily.app.vision

import dev.lily.api.ModelConfig
import dev.lily.api.ModelRole
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VisionTest {
    private lateinit var server: MockWebServer

    @BeforeTest
    fun setUp() {
        server = MockWebServer().apply { start() }
    }

    @AfterTest
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `pacer stops at frame, duration and description limits`() {
        var now = 0L
        val pacer = VisionPacer(
            VisionBudget(intervalMs = 1_000, maxDurationMs = 5_000, maxFrames = 8, describeEveryFrames = 2, maxDescriptions = 3),
            clock = { now },
        )
        pacer.start()
        assertTrue(pacer.canCapture())
        now = 1_000
        pacer.onFrameCaptured()
        now = 2_000
        pacer.onFrameCaptured()
        // 第 2 帧才该描述。
        assertTrue(pacer.shouldDescribe())
        pacer.onDescribed()
        now = 3_000
        pacer.onFrameCaptured()
        assertFalse(pacer.shouldDescribe())
        now = 4_000
        pacer.onFrameCaptured()
        assertTrue(pacer.shouldDescribe())
        now = 5_000
        assertFalse(pacer.canCapture())
    }

    @Test
    fun `watcher captures every interval and describes every other frame`() = runTest {
        val source = FakeSource()
        val lines = mutableListOf<String>()
        val watcher = VisionWatcher(
            VisionBudget(intervalMs = 1_000, maxDurationMs = 10_000, maxFrames = 8, describeEveryFrames = 2, maxDescriptions = 3),
            clock = { testScheduler.currentTime },
        )
        val result = watcher.run(
            source = source,
            active = { true },
            describe = { _, previous -> "第${lines.size + 1}次：${previous ?: "第一次"}" },
            onLine = { lines += it },
        )
        assertEquals(3, result.descriptions)
        assertEquals(6, result.frames)
        assertFalse(result.failed)
        assertEquals(3, lines.size)
        assertTrue(source.released.not())
    }

    @Test
    fun `watcher gives up after repeated failures`() = runTest {
        val source = FakeSource(take = { null })
        val watcher = VisionWatcher(
            VisionBudget(intervalMs = 1_000, maxDurationMs = 10_000, maxFrames = 8, describeEveryFrames = 2, maxDescriptions = 3),
            clock = { testScheduler.currentTime },
        )
        val result = watcher.run(
            source = source,
            active = { true },
            describe = { _, _ -> null },
            onLine = { error("不该有描述") },
        )
        assertTrue(result.failed)
        assertEquals(0, result.descriptions)
        // 两次都没取到帧就停，不再空转。
        assertEquals(2, source.attempts)
    }

    @Test
    fun `describer uploads a jpeg and returns her line`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"index":0,"message":{"role":"assistant","content":"我看到一张说明书。"},"finish_reason":"stop"}]}""",
            ),
        )
        val describer = VisionDescriber(config = ::config, timeoutMs = 5_000)
        val line = describer.describe(byteArrayOf(1, 2, 3), "帮我看下说明书")
        assertEquals("我看到一张说明书。", line)

        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val content = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonArray
        assertEquals("text", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("image_url", content[1].jsonObject["type"]!!.jsonPrimitive.content)
        val url = content[1].jsonObject["image_url"]!!.jsonObject["url"]!!.jsonPrimitive.content
        assertTrue(url.startsWith("data:image/jpeg;base64,"))
    }

    @Test
    fun `describer returns null instead of throwing when the model fails`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":"boom"}"""))
        val describer = VisionDescriber(
            config = ::config,
            clientFor = { dev.lily.llm.OpenAiCompatibleClient(it, maxRetries = 0) },
            timeoutMs = 5_000,
        )
        assertNull(describer.describe(byteArrayOf(1), "这是什么"))
    }

    @Test
    fun `describer degrades to a text only answer`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"choices":[{"index":0,"message":{"role":"assistant","content":"嗯，我在听。"},"finish_reason":"stop"}]}""",
            ),
        )
        val describer = VisionDescriber(config = ::config, timeoutMs = 5_000)
        assertEquals("嗯，我在听。", describer.answerTextOnly("随便说一句"))
        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val content = body["messages"]!!.jsonArray[1].jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("随便说一句", content)
    }

    private fun config() = ModelConfig(
        role = ModelRole.CHAT,
        baseUrl = server.url("/v1/").toString(),
        model = "vision-model",
        apiKey = "test-key",
        timeoutSeconds = 5,
    )

    private class FakeSource(private val take: suspend () -> ByteArray? = { byteArrayOf(1) }) : StillFrameSource {
        var released = false
        var attempts = 0
        override suspend fun captureJpeg(): ByteArray? {
            attempts++
            return take()
        }
        override fun release() {
            released = true
        }
    }
}
