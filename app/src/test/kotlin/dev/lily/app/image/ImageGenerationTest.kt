package dev.lily.app.image

import dev.lily.app.life.LifeSettings
import dev.lily.app.media.SceneryStore
import dev.lily.app.portrait.AppearanceRefsStore
import dev.lily.app.session.ChatItem
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.ImageSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import kotlin.concurrent.thread
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 生成链路与落盘配额的离线验证：不访问真实方舟，也不写应用目录。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ImageGenerationTest {

    @Test
    fun generatorReadsBase64Response() = runBlocking {
        val payload = "fake-image".toByteArray()
        val json = """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(payload)}"}],""" +
            """"usage":{"generated_images":1,"input_images":0,"output_tokens":4200,"total_tokens":4200}}"""
        val (server, port) = stubOnce(json)
        try {
            val got = ImageGenerator().generate(
                baseUrl = "http://127.0.0.1:$port",
                apiKey = "test-key",
                model = ImageSettings.DEFAULT_MODEL,
                prompt = "窗边的下午",
            )
            assertEquals("fake-image", got?.bytes?.decodeToString())
            // usage 要能读到，生图成本才统计得上。
            assertEquals(1, got?.usage?.generatedImages)
            assertEquals(4200, got?.usage?.outputTokens)
        } finally {
            server.close()
        }
    }

    @Test
    fun seedream5RequestUsesConfiguredModelAndSkipsLegacyGrouping() = runBlocking {
        val payload = "fake-image".toByteArray()
        val json = """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(payload)}"}]}"""
        val captured = mutableListOf<String>()
        val (server, port) = stubOnce(json, captured)
        try {
            val got = ImageGenerator().generate(
                baseUrl = "http://127.0.0.1:$port",
                apiKey = "test-key",
                model = ImageSettings.DEFAULT_MODEL,
                prompt = "窗边的下午",
                size = "2K",
            )
            assertNotNull(got)
            val body = captured.single()
            assertTrue(body.contains("\"model\":\"${ImageSettings.DEFAULT_MODEL}\""))
            assertTrue(body.contains("\"size\":\"2K\""))
            assertTrue(body.contains("\"response_format\":\"b64_json\""))
            // 5.x 文档没有组图参数，带上会被当未知参数拒掉。
            assertFalse(body.contains("sequential_image_generation"))
        } finally {
            server.close()
        }
    }

    @Test
    fun multipleReferencesGoOutAsArrayWithSafetyIdentifier() = runBlocking {
        val payload = "fake-image".toByteArray()
        val json = """{"data":[{"b64_json":"${Base64.getEncoder().encodeToString(payload)}"}]}"""
        val captured = mutableListOf<String>()
        val (server, port) = stubOnce(json, captured)
        val dir = createTempDirectory("refs").toFile()
        val first = File(dir, "face.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val second = File(dir, "life.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        try {
            ImageGenerator().generate(
                baseUrl = "http://127.0.0.1:$port",
                apiKey = "test-key",
                model = ImageSettings.DEFAULT_MODEL,
                prompt = "窗边的下午",
                references = listOf(first, second),
                size = "1K",
                safetyIdentifier = "a".repeat(32),
            )
            // JSONObject 会把 `/` 转义成 `\/`，先还原再断言 MIME。
            val body = captured.single().replace("\\/", "/")
            // 多张参考图必须传数组，单张才是字符串。
            assertTrue(body.contains("\"image\":["), "请求体不是数组：${body.take(400)}")
            assertTrue(body.contains("data:image/jpeg;base64,"), "参考图 MIME 不对：${body.take(400)}")
            assertEquals(2, Regex("data:image/jpeg;base64,").findAll(body).count())
            assertTrue(body.contains("\"size\":\"1K\""))
            assertTrue(body.contains("\"safety_identifier\":\"${"a".repeat(32)}\""))
        } finally {
            server.close()
        }
    }

    @Test
    fun safetyIdentifierIsStableHashedAndLocallyPersisted() {
        val dir = createTempDirectory("identity").toFile()
        val file = File(dir, "safety-id.txt")
        val first = ImageIdentityStore(file).value()
        val second = ImageIdentityStore(file).value()
        // 同一台设备始终同一个值，长度不超过接口上限，且不是原始的安装 ID。
        assertEquals(first, second)
        assertTrue(first.length in 1..64)
        assertFalse(first == file.readText().trim())
    }

    @Test
    fun promptStaysUnderTheOfficialLengthLimit() {
        val longLife = LifeSettings(
            city = "杭州",
            doing = "在城南的一家开了很多年的旧书店里翻一本旧画册，窗外在下小雨",
            routine = "每天傍晚都会去河边走一圈，回来路上买一杯热豆浆",
            pet = "一只叫年糕的三花猫",
            media = "最近在重看一部很慢的文艺片",
        )
        val longContext = "看到一只猫蹲在窗台上打哈欠，我就笑了一下，想让你也看看这个瞬间。".repeat(3)
        listOf(
            ImagePrompt.build(true, longContext, "Lily", longLife),
            ImagePrompt.build(false, longContext, "Lily", longLife),
            FeedImagePrompt.build(FeedPhotoKind.SELFIE, longContext, "Lily", longLife),
            FeedImagePrompt.build(FeedPhotoKind.CANDID, longContext, "Lily", longLife),
            FeedImagePrompt.build(FeedPhotoKind.SCENE, longContext, "Lily", longLife),
        ).forEach { prompt ->
            assertTrue(prompt.length <= 300, "提示词超过 300 字：${prompt.length}")
        }
    }

    @Test
    fun multiReferencePromptExplainsWhichImageIsWhich() {
        val single = ImagePrompt.build(true, "给你看看今天的我", "Lily", LifeSettings(), referenceCount = 1)
        val multi = ImagePrompt.build(true, "给你看看今天的我", "Lily", LifeSettings(), referenceCount = 3)
        assertFalse(single.contains("几张参考图是同一个人"))
        assertTrue(multi.contains("几张参考图是同一个人"))
    }


    @Test
    fun storeCleansOldFilesAndHasNoDailyQuota() {
        val dir = createTempDirectory("chat-images").toFile()
        var now = 1_000L
        val store = ChatImageStore(dir) { now }
        // 不限次数：store 上不再有 canGenerate / markGenerated 这样的配额口。

        val saved = store.save("x".toByteArray())
        assertNotNull(saved)
        assertTrue(saved.isFile)

        // 超过 30 天的生成图会在清理时被删掉。
        now += 31L * 24 * 60 * 60 * 1000
        saved.setLastModified(1L)
        store.cleanup()
        assertFalse(saved.exists())
    }

    @Test
    fun promptKeepsReferenceHintForSelfie() {
        val prompt = ImagePrompt.build(
            selfie = true,
            context = "看看你今天的样子",
            name = "Lily",
            life = LifeSettings(city = "杭州", pet = "一只叫年糕的猫"),
        )
        assertTrue(prompt.contains("参考图"))
        assertTrue(prompt.contains("Lily"))
        assertTrue(prompt.contains("前置摄像头"))
        assertTrue(prompt.contains("前臂"))
        assertTrue(prompt.contains("不要第三人称视角"))
        assertFalse(prompt.contains("轻度手持感"))
        assertFalse(ImagePrompt.build(false, "在干嘛", "Lily", LifeSettings()).contains("参考图"))
    }

    @Test
    fun bothEntryPointsShareTheSamePromptRules() {
        val life = LifeSettings(city = "杭州", doing = "在咖啡馆看书")
        val feedSelfie = FeedImagePrompt.build(FeedPhotoKind.SELFIE, "在咖啡馆喝拿铁", "Lily", life)
        val chatSelfie = ImagePrompt.build(true, "给你看看我刚点的拿铁", "Lily", life)
        // 公共规则只写在 PhotoPrompt 一处，两个入口必须拿到同样的段落。
        listOf(
            "五官、脸型",
            "发型、衣服、姿态、场景都随这一张变",
            "不要对镜自拍",
            "手机不入画",
            "前臂",
            "非插画",
        ).forEach { rule ->
            assertTrue(feedSelfie.contains(rule), "feed 自拍缺少公共规则：$rule")
            assertTrue(chatSelfie.contains(rule), "chat 自拍缺少公共规则：$rule")
        }
        // 只锁脸：不能写成每张都同款衣服。
        assertFalse(feedSelfie.contains("同款"))
        assertFalse(chatSelfie.contains("同款"))
        // 物件照是另一小段差异：不锁脸、允许拍手机、本人不出镜。
        val objectShot = ImagePrompt.build(false, "桌上的手机", "Lily", life)
        assertFalse(objectShot.contains("参考图"))
        assertTrue(objectShot.contains("本人不出镜"))
    }

    @Test
    fun feedPromptLocksFaceAndForbidsMirrorSelfie() {
        val life = LifeSettings(city = "杭州", doing = "在餐厅吃汉堡")
        val selfie = FeedImagePrompt.build(FeedPhotoKind.SELFIE, "在餐厅吃汉堡", "Lily", life)
        assertTrue(selfie.contains("参考图"))
        assertTrue(selfie.contains("前置摄像头"))
        assertTrue(selfie.contains("不要对镜自拍"))
        assertTrue(selfie.contains("4:5"))
        // 自拍要写清相机物理位置，而不是只写「手臂距离」；也不能再要求双手都入画。
        assertTrue(selfie.contains("离脸半米"))
        assertTrue(selfie.contains("前臂"))
        assertTrue(selfie.contains("不要第三人称视角"))
        assertFalse(selfie.contains("头和手都完整"))

        val candid = FeedImagePrompt.build(FeedPhotoKind.CANDID, "朋友帮我拍", "Lily", life)
        assertTrue(candid.contains("第三人称"))
        assertTrue(candid.contains("别人用手机替"))

        val scene = FeedImagePrompt.build(FeedPhotoKind.SCENE, "桌上的汉堡和薯条", "Lily", life)
        assertTrue(scene.contains("平视"))
        assertTrue(scene.contains("没有人物正脸"))
        assertTrue(scene.contains("4:3"))
    }

    @Test
    fun appearanceRefsWinAndPortraitIsOnlyTheFallback() = runBlocking {
        val root = createTempDirectory("chat-images").toFile()
        val portrait = File(root, "portrait.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val source = File(root, "provided.jpg").apply { writeBytes(byteArrayOf(4, 5, 6)) }
        val appearanceDir = File(root, "appearance")
        val appearance = AppearanceRefsStore(appearanceDir)
        assertEquals(true, appearance.add(source))
        val refs = mutableListOf<List<File>>()

        fun chatImages() = ChatImages(
            scope = this,
            settings = { dev.lily.app.settings.roleSettings(base = AppSettings(image = ImageSettings(enabled = true))) },
            items = { emptyList() },
            portraitFile = { portrait },
            appearanceRefs = { appearance.files() },
            store = ChatImageStore(File(root, "images")),
            scenery = SceneryStore(File(root, "scenery")),
            post = {},
            generate = { _, references ->
                refs += references
                "generated".toByteArray()
            },
            promptFor = { _, _, _ -> "prompt" },
        )

        // 有外貌参考图：以参考图为准，头像不进参考列表。
        chatImages().share("想看看你现在的样子", "")
        assertEquals(1, refs.single().size)
        assertEquals(source.readBytes().toList(), refs.single().single().readBytes().toList())
        assertEquals(false, refs.single().any { it.absolutePath == portrait.absolutePath })

        // 没有参考图：退回头像当锚点。
        refs.clear()
        appearance.refs.value.forEach { appearance.remove(it.path) }
        chatImages().share("想看看你现在的样子", "")
        assertEquals(listOf(portrait.absolutePath), refs.single().map { it.absolutePath })
    }

    @Test
    fun standardRefPromptsShareIdentityAndStayUnderLimit() {
        val appearance = "短发，眼睛细长，笑起来有梨涡，个子不高"
        val shots = AppearanceRefPrompts.shots
        assertEquals(4, shots.size)
        val prompts = shots.map { AppearanceRefPrompts.prompt(it, "Lily", appearance) }
        val sharedPrefix = prompts.first().substringBefore(shots.first().framing)
        prompts.forEach { prompt ->
            assertTrue(prompt.length <= 300, "参考图提示词超过 300 字：${prompt.length}")
            assertTrue(prompt.contains("Lily"))
            assertTrue(prompt.contains(appearance))
            // 四张共用同一段身份与风格，只换景别，才可能是同一个人。
            assertTrue(prompt.startsWith(sharedPrefix))
            assertTrue(prompt.contains("无文字水印"))
        }
        assertEquals(4, prompts.toSet().size)
    }

    @Test
    fun generatedImagesAreListedNewestFirst() {
        val store = ChatImageStore(File(createTempDirectory("album").toFile(), "images"))
        val old = assertNotNull(store.save(byteArrayOf(1)))
        val fresh = assertNotNull(store.save(byteArrayOf(2)))
        old.setLastModified(1_000_000L)
        fresh.setLastModified(2_000_000L)
        assertEquals(listOf(fresh.absolutePath, old.absolutePath), store.listGenerated())
    }

    @Test
    fun appearanceRefsStoreKeepsAtMostFourAndPersists() {
        val root = createTempDirectory("refs-store").toFile()
        val source = File(root, "in.jpg").apply { writeBytes(byteArrayOf(9, 9)) }
        val dir = File(root, "appearance")
        val store = AppearanceRefsStore(dir)
        repeat(AppearanceRefsStore.MAX) { assertTrue(store.add(source)) }
        assertFalse(store.add(source))
        assertEquals(AppearanceRefsStore.MAX, store.files().size)
        // 重开还是这几张：索引落盘了。
        assertEquals(AppearanceRefsStore.MAX, AppearanceRefsStore(dir).files().size)
        val first = store.refs.value.first()
        assertTrue(store.remove(first.path))
        assertFalse(File(first.path).exists())
        assertEquals(AppearanceRefsStore.MAX - 1, AppearanceRefsStore(dir).files().size)
    }

    @Test
    fun chatImagesReusesOldPhotoForRecallAndGeneratesForWatchRequest() = runBlocking {
        val root = createTempDirectory("chat-images").toFile()
        val old = File(root, "old.jpg").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val posted = mutableListOf<String>()
        val prompts = mutableListOf<String>()
        var generates = 0
        val chatImages = ChatImages(
            scope = this,
            settings = { dev.lily.app.settings.roleSettings(base = AppSettings(image = ImageSettings(enabled = true))) },
            items = { listOf(ChatItem.AssistantImage(1, old.absolutePath)) },
            portraitFile = { null },
            store = ChatImageStore(File(root, "images")),
            scenery = SceneryStore(File(root, "scenery")),
            post = { posted += it },
            generate = { prompt, _ ->
                generates++
                prompts += prompt
                "generated".toByteArray()
            },
            promptFor = { _, context, _ -> "prompt:$context" },
        )

        // 回忆过去：直接引用聊天里的原图，不调用生成。
        chatImages.share("你昨天拍的那张照片呢", "")
        assertEquals(listOf(old.absolutePath), posted)
        assertEquals(0, generates)

        // 想看此刻：按对话细节生成并落应用私有目录。
        posted.clear()
        chatImages.share("想看看你现在在喝什么", "我在喝咖啡")
        assertEquals(1, generates)
        assertTrue(prompts.single().contains("想看看你现在在喝什么"))
        assertEquals(1, posted.size)
        assertTrue(File(posted.single()).isFile)

        // 不限次数：再要一张就再生成一张，不会撞上限。
        posted.clear()
        chatImages.share("再发一张照片", "")
        assertEquals(2, generates)
        assertEquals(1, posted.size)

        assertEquals(ChatImages.ShareResult.IGNORED, chatImages.share("我今天拍的照片很好看", ""))
        assertEquals(ChatImages.ShareResult.IGNORED, chatImages.share("别给我发张照片", ""))
        assertEquals(2, generates)
    }

    @Test
    fun explicitImageFailureCanRetryWithoutRepostingTheUserMessage() = runBlocking {
        val root = createTempDirectory("chat-images").toFile()
        val posted = mutableListOf<String>()
        val firstAttempt = CompletableDeferred<Unit>()
        var attempts = 0
        val chatImages = ChatImages(
            scope = this,
            settings = { dev.lily.app.settings.roleSettings(base = AppSettings(image = ImageSettings(enabled = true))) },
            items = { emptyList() },
            portraitFile = { null },
            store = ChatImageStore(File(root, "images")),
            scenery = SceneryStore(File(root, "scenery")),
            post = { posted += it },
            generate = { _, _ ->
                if (++attempts == 1) {
                    firstAttempt.await()
                    null
                } else {
                    byteArrayOf(1, 2, 3)
                }
            },
            promptFor = { _, _, _ -> "prompt" },
        )

        withTimeout(5_000) {
            chatImages.afterReply("给我看看你在干嘛", "")
            chatImages.feedback.first { it == ImageRequestFeedback.Generating }
            firstAttempt.complete(Unit)
            chatImages.feedback.first { it is ImageRequestFeedback.Failed }
            assertTrue(posted.isEmpty())

            chatImages.retry()
            chatImages.feedback.first { it == null }
            assertEquals(2, attempts)
            assertEquals(1, posted.size)
        }
    }

    @Test
    fun prefetchStartsGeneratingBeforeReplyAndPostsOnlyOnce() = runBlocking {
        val root = createTempDirectory("chat-images").toFile()
        val posted = mutableListOf<String>()
        var generates = 0
        val chatImages = ChatImages(
            scope = this,
            settings = { dev.lily.app.settings.roleSettings(base = AppSettings(image = ImageSettings(enabled = true))) },
            items = { emptyList() },
            portraitFile = { null },
            store = ChatImageStore(File(root, "images")),
            scenery = SceneryStore(File(root, "scenery")),
            post = { posted += it },
            generate = { _, _ ->
                generates++
                "generated".toByteArray()
            },
            promptFor = { _, _, _ -> "prompt" },
        )

        val text = "想看看你现在在喝什么"
        chatImages.prefetch(text)
        // 生成在回复之前就跑完了，但图片还不能抢在文字前面。
        awaitTrue { generates == 1 }
        assertTrue(posted.isEmpty())

        chatImages.afterReply(text, "我在喝咖啡")
        awaitTrue { posted.size == 1 }
        assertEquals(1, generates)
        assertEquals(null, chatImages.feedback.value)
    }

    @Test
    fun prefetchFailureFallsBackWithoutGeneratingTwice() = runBlocking {
        val root = createTempDirectory("chat-images").toFile()
        val posted = mutableListOf<String>()
        var generates = 0
        val chatImages = ChatImages(
            scope = this,
            settings = { dev.lily.app.settings.roleSettings(base = AppSettings(image = ImageSettings(enabled = true))) },
            items = { emptyList() },
            portraitFile = { null },
            store = ChatImageStore(File(root, "images")),
            scenery = SceneryStore(File(root, "scenery")),
            post = { posted += it },
            generate = { _, _ ->
                generates++
                null
            },
            promptFor = { _, _, _ -> "prompt" },
        )

        val text = "给我看看你现在在干嘛"
        chatImages.prefetch(text)
        awaitTrue { generates == 1 }
        chatImages.afterReply(text, "刚坐下")

        // 预热失败后只走图库兜底，不再打第二次生成接口。
        withTimeout(5_000) { chatImages.feedback.first { it is ImageRequestFeedback.Failed } }
        assertEquals(1, generates)
        assertTrue(posted.isEmpty())
    }

    /** 等异步链路把状态推到预期，超时即失败；避免固定 sleep 拖慢测试。 */
    private suspend fun awaitTrue(condition: () -> Boolean) {
        withTimeout(5_000) { while (!condition()) delay(10) }
    }

    /** 只回一次 JSON 的最小 HTTP 桩，避免额外测试依赖。 */
    private fun stubOnce(json: String, captured: MutableList<String>? = null): Pair<ServerSocket, Int> {
        val server = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            runCatching {
                server.accept().use { socket ->
                    // ISO-8859-1 一字节一字符，按 Content-Length 读请求体不会因中文多字节卡住。
                    val input = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    var contentLength = 0
                    var line = input.readLine()
                    while (line != null && line.isNotEmpty()) {
                        if (line.startsWith("Content-Length:", ignoreCase = true)) {
                            contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                        }
                        line = input.readLine()
                    }
                    if (contentLength > 0) {
                        val chars = CharArray(contentLength)
                        var read = 0
                        while (read < contentLength) {
                            val n = input.read(chars, read, contentLength - read)
                            if (n < 0) break
                            read += n
                        }
                        captured?.add(String(chars, 0, read).toByteArray(Charsets.ISO_8859_1).toString(Charsets.UTF_8))
                    }
                    val body = json.toByteArray()
                    val header = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    socket.getOutputStream().apply {
                        write(header.toByteArray())
                        write(body)
                        flush()
                    }
                }
            }
        }
        return server to server.localPort
    }
}
