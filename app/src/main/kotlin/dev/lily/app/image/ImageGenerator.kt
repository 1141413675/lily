package dev.lily.app.image

import dev.lily.app.life.LifeSettings
import dev.lily.llm.LlmClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 生图失败：带上实际使用的模型与可读原因，交给界面如实展示。
 *
 * 不做任何模型回退——用户选了哪个就发哪个，接口不认、没权限或超时都原样报出来。
 */
class ImageGenerationException(val model: String, val reason: String) : Exception(
    if (model.isBlank()) reason else "$model：$reason",
)

/**
 * 方舟图片生成：沿用聊天模型的地址与 Key，模型由设置里的 `image.model` 决定。
 * 失败时抛出 [ImageGenerationException]，由 [ChatImages] 把原因报给界面。
 *
 * 参考图可以给多张：官方支持 2–10 张，多图能同时锁住正脸、体型和日常穿搭，
 * 比只用一张头像 + 大段文字描述可靠得多。
 */
class ImageGenerator(private val http: OkHttpClient = LlmClients.sharedHttp) {

    /** 接口返回的 usage：按它记账，生图成本才统计得上。 */
    data class Usage(
        val generatedImages: Int,
        val inputImages: Int,
        val outputTokens: Int,
        val totalTokens: Int,
    )

    /** 生成结果：图片字节 + 这一单的用量。 */
    data class Output(val bytes: ByteArray, val usage: Usage)

    suspend fun generate(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        references: List<File> = emptyList(),
        /** 分辨率档位（1K / 1.5K / 2K）或具体像素，如 1536x1920（4:5）。 */
        size: String = "2K",
        /** 哈希后的终端用户标识；只有支持的 Seedream 5.x 才会带上。 */
        safetyIdentifier: String = "",
    ): Output? = withContext(Dispatchers.IO) {
        // 没配置就按事实报「未配置」，不混进「调用失败」里。
        if (model.isBlank()) throw ImageGenerationException("", "未配置生图模型")
        if (baseUrl.isBlank()) throw ImageGenerationException(model, "未配置生图服务地址")
        if (apiKey.isBlank()) throw ImageGenerationException(model, "未配置生图密钥")
        if (prompt.isBlank()) throw ImageGenerationException(model, "缺少画面描述")
        val client = http.newBuilder()
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        val url = baseUrl.trimEnd('/') + "/images/generations"
        val usable = ImageReferences.usable(references)
        try {
            var lastFailure = ImageGenerationException(model, "接口没有返回图片数据")
            // 优先直接要 base64；个别部署不支持 b64 时用 URL 再试一次。
            for (format in listOf("b64_json", "url")) {
                try {
                    val output = post(
                        client, url, apiKey, model, prompt, usable, format, size, safetyIdentifier,
                    )
                    if (output != null && output.bytes.isNotEmpty()) return@withContext output
                    lastFailure = ImageGenerationException(model, "接口没有返回图片数据")
                } catch (e: HttpResponseException) {
                    lastFailure = ImageGenerationException(model, e.describe())
                    // 只有 400 可能是这种返回格式不被接受，换下一种再试；其余直接报。
                    if (e.code != 400) throw lastFailure
                }
            }
            throw lastFailure
        } catch (e: ImageGenerationException) {
            throw e
        } catch (e: Exception) {
            throw ImageGenerationException(model, e.message?.take(200) ?: e.javaClass.simpleName)
        }
    }

    private fun post(
        client: OkHttpClient,
        url: String,
        apiKey: String,
        model: String,
        prompt: String,
        references: List<File>,
        format: String,
        size: String,
        safetyIdentifier: String,
    ): Output? {
        val body = JSONObject().apply {
            put("model", model)
            put("prompt", prompt.take(PhotoPrompt.MAX_LENGTH))
            put("size", size)
            put("response_format", format)
            put("watermark", false)
            // 5.x 文档未提供组图参数，只在 4.x 及更早的 Seedream 上关闭组图，避免 5.x 因未知参数被拒。
            if (model.startsWith("doubao-seedream") && !model.contains("seedream-5")) {
                put("sequential_image_generation", "disabled")
            }
            // 单张传字符串、多张传数组，两种都是官方字段 `image`。
            val encoded = references.map { file ->
                val bytes = file.readBytes()
                "data:${mimeOf(bytes)};base64," + Base64.getEncoder().encodeToString(bytes)
            }
            when (encoded.size) {
                0 -> Unit
                1 -> put("image", encoded[0])
                else -> put("image", JSONArray().apply { encoded.forEach { put(it) } })
            }
            // 只有列了该字段的模型才带，别的厂商 / 旧模型会因未知参数被拒。
            if (safetyIdentifier.isNotBlank() && model.contains("seedream-5")) {
                put("safety_identifier", safetyIdentifier.take(64))
            }
        }
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                // 只记状态码与响应体片段，便于分辨 Key / 模型名 / 参数问题；不含 Key。
                val snippet = runCatching { response.body?.string()?.take(300) }.getOrNull().orEmpty()
                android.util.Log.w("Lily", "image generation HTTP ${response.code}: $snippet")
                throw HttpResponseException(response.code, snippet)
            }
            val root = JSONObject(response.body?.string().orEmpty())
            val first = root.optJSONArray("data")?.optJSONObject(0) ?: return null
            val bytes = first.optString("b64_json").takeIf { it.isNotBlank() }?.let {
                runCatching { Base64.getDecoder().decode(it) }.getOrNull()
            } ?: download(client, first.optString("url")) ?: return null
            return Output(bytes, usageOf(root, references.size))
        }
    }

    private fun download(client: OkHttpClient, link: String): ByteArray? {
        if (link.isBlank()) return null
        val request = Request.Builder().url(link).get().build()
        return client.newCall(request).execute().use { image ->
            if (!image.isSuccessful) return null
            image.body?.bytes()
        }
    }

    /**
     * 解析 `usage`。接口没给（别的厂商的 OpenAI 兼容实现）时按实际发出一张图来记，
     * 宁可记一个保守数，也不要让生图花费从账上消失。
     */
    private fun usageOf(root: JSONObject, inputImages: Int): Usage {
        val usage = root.optJSONObject("usage")
        return Usage(
            generatedImages = usage?.optInt("generated_images")?.takeIf { it > 0 } ?: 1,
            inputImages = usage?.optInt("input_images") ?: inputImages,
            outputTokens = usage?.optInt("output_tokens") ?: 0,
            totalTokens = usage?.optInt("total_tokens") ?: 0,
        )
    }

    private fun mimeOf(bytes: ByteArray): String {
        val png = bytes.size >= 2 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()
        return if (png) "image/png" else "image/jpeg"
    }

    private class HttpResponseException(val code: Int, val snippet: String) : Exception("HTTP $code") {
        fun describe(): String = buildString {
            append("HTTP ").append(code)
            if (snippet.isNotBlank()) append("：").append(snippet)
        }
    }

    companion object {
        private const val TIMEOUT_SECONDS = 120L
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * 参考图的取舍：外貌参考图优先，没有才用头像；两者都失效就跳过。
 * 官方限制单张 ≤30MB；取不到或路径失效的直接跳过，剩一张也能工作。
 */
internal object ImageReferences {
    /** 一次最多带几张。官方支持到 10，这里够锁脸与体型就行，别把请求撑大。 */
    const val MAX = 4

    private const val MAX_BYTES = 30L * 1024 * 1024

    fun collect(portrait: File?, extras: Collection<File>): List<File> =
        usable(listOfNotNull(portrait) + extras)

    /** 去重、按顺序保留有效的图，最多 [MAX] 张。 */
    fun usable(files: Collection<File>): List<File> {
        val seen = HashSet<String>()
        return files.mapNotNull { file ->
            if (!file.isFile || file.length() <= 0 || file.length() > MAX_BYTES) return@mapNotNull null
            val key = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            if (!seen.add(key)) null else file
        }.take(MAX)
    }
}

/**
 * `safety_identifier`：本机随机生成一次的安装 ID，只把 SHA-256 摘要的前 32 位发出去。
 *
 * 不读设备标识、不含账号信息；方舟拿它按终端用户做政策检测，同一台设备上始终是同一个值。
 */
class ImageIdentityStore(private val file: File) {

    private var cached: String? = null

    @Synchronized
    fun value(): String {
        cached?.let { return it }
        val seed = readSeed() ?: newSeed().also { fresh ->
            runCatching {
                file.parentFile?.mkdirs()
                file.writeText(fresh)
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(seed.toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(32)
        cached = digest
        return digest
    }

    private fun readSeed(): String? = runCatching {
        file.takeIf { it.isFile }?.readText()?.trim()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun newSeed(): String = java.util.UUID.randomUUID().toString()
}

/**
 * 聊天发图的提示词：只负责把对话、人设、生活设定收成参数，
 * 具体镜头几何与公共约束全部交给 [PhotoPrompt]，与动态配图共用同一套模板。
 */
object ImagePrompt {
    fun build(
        selfie: Boolean,
        context: String,
        name: String,
        life: LifeSettings,
        at: java.time.LocalDateTime = java.time.LocalDateTime.now(),
        referenceCount: Int = 0,
    ): String {
        val hint = context.lineSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString(" ")
            .take(160)
        val details = listOf(life.city, life.doing, life.routine, life.pet, life.media)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .joinToString("，")
        val scene = if (details.isBlank()) "角色的日常生活里" else details
        val anchor = "画面要对应对话里的动作、饮品、物件与地点。"
        return PhotoPrompt.build(
            shot = if (selfie) PhotoShot.SELFIE else PhotoShot.OBJECT,
            name = name,
            moment = momentOf(at.hour),
            light = lightOf(at.hour),
            life = scene,
            context = hint,
            extra = anchor,
            frame = if (selfie) "竖构图，" else "",
            referenceCount = referenceCount,
        )
    }

    internal fun momentOf(hour: Int): String = when (hour) {
        in 5..7 -> "清晨"
        in 8..10 -> "上午"
        in 11..13 -> "中午"
        in 14..16 -> "下午"
        in 17..18 -> "傍晚"
        in 19..22 -> "晚上"
        else -> "深夜"
    }

    internal fun lightOf(hour: Int): String = when (hour) {
        in 6..8 -> "晨光斜照"
        in 9..15 -> "明亮日光"
        in 16..18 -> "偏暖夕光"
        in 19..22 -> "室内暖灯，窗外夜色"
        else -> "只开一盏小灯"
    }
}

/** 回音动态里照片的拍摄方式：自拍、别人替回音拍、只拍生活景物。 */
enum class FeedPhotoKind {
    SELFIE,
    CANDID,
    SCENE;

    companion object {
        fun of(raw: String): FeedPhotoKind? = when (raw.trim().lowercase()) {
            "selfie", "自拍" -> SELFIE
            "candid", "抓拍", "被人拍" -> CANDID
            "scene", "scenery", "景物", "风景", "生活", "物件" -> SCENE
            else -> null
        }
    }
}

/**
 * 动态配图提示词：只把动态的画面规格翻成 [PhotoShot] 与画幅，
 * 镜头几何、锁脸、禁镜面、真实摄影风格都交给 [PhotoPrompt] 这一份模板。
 */
object FeedImagePrompt {
    fun build(
        kind: FeedPhotoKind,
        description: String,
        name: String,
        life: LifeSettings,
        at: java.time.LocalDateTime = java.time.LocalDateTime.now(),
        referenceCount: Int = 0,
    ): String {
        val detail = description.lineSequence().map { it.trim() }.filter { it.isNotBlank() }
            .joinToString(" ").take(80)
        val scene = listOf(life.city, life.doing, life.routine, life.media)
            .map { it.trim() }.filter { it.isNotBlank() }.joinToString("，")
        // 宠物只在景物照里作为画面内容出现，不塞进人像的生活摘要里。
        val pet = life.pet.trim()
        val lifeText = if (kind == FeedPhotoKind.SCENE && pet.isNotBlank()) {
            listOf(scene, pet).filter { it.isNotBlank() }.joinToString("，")
        } else {
            scene
        }
        val shot = when (kind) {
            FeedPhotoKind.SELFIE -> PhotoShot.SELFIE
            FeedPhotoKind.CANDID -> PhotoShot.CANDID
            FeedPhotoKind.SCENE -> PhotoShot.SCENE
        }
        return PhotoPrompt.build(
            shot = shot,
            name = name,
            moment = ImagePrompt.momentOf(at.hour),
            light = ImagePrompt.lightOf(at.hour),
            life = lifeText,
            context = detail,
            frame = if (kind == FeedPhotoKind.SCENE) "横构图 4:3，" else "竖构图 4:5，",
            referenceCount = referenceCount,
        )
    }
}
