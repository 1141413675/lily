package dev.lily.app.image

import dev.lily.app.life.LifeSettings
import dev.lily.llm.LlmClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 方舟图片生成：沿用聊天模型的地址与 Key，模型由设置里的 `image.model` 决定。
 * 任何错误（无 Key、超时、限流、返回格式不符）都返回 null，由 [ChatImages] 静默降级。
 */
class ImageGenerator(private val http: OkHttpClient = LlmClients.sharedHttp) {

    suspend fun generate(
        baseUrl: String,
        apiKey: String,
        model: String,
        prompt: String,
        reference: File?,
        /** "2K" 为方档；也可传具体像素，如 1536x1920（4:5）。 */
        size: String = "2K",
    ): ByteArray? = withContext(Dispatchers.IO) {
        if (baseUrl.isBlank() || apiKey.isBlank() || prompt.isBlank()) return@withContext null
        val client = http.newBuilder()
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        val url = baseUrl.trimEnd('/') + "/images/generations"
        try {
            // 优先直接要 base64；个别部署不支持 b64 时用 URL 再试一次。
            for (format in listOf("b64_json", "url")) {
                try {
                    return@withContext post(client, url, apiKey, model, prompt, reference, format, size)
                        ?.takeIf { it.isNotEmpty() }
                } catch (e: HttpResponseException) {
                    if (e.code != 400) break
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    private fun post(
        client: OkHttpClient,
        url: String,
        apiKey: String,
        model: String,
        prompt: String,
        reference: File?,
        format: String,
        size: String,
    ): ByteArray? {
        val body = JSONObject().apply {
            put("model", model)
            put("prompt", prompt.take(MAX_PROMPT))
            // 方档 2K 由聊天发图沿用；动态按画面需要传具体像素（4:5 / 4:3）。
            put("size", size)
            put("response_format", format)
            put("watermark", false)
            // 5.x 文档未提供组图参数，只在 4.x 及更早的 Seedream 上关闭组图，避免 5.x 因未知参数被拒。
            if (model.startsWith("doubao-seedream") && !model.contains("seedream-5")) {
                put("sequential_image_generation", "disabled")
            }
            reference?.takeIf { it.isFile }?.let { file ->
                val bytes = file.readBytes()
                val mime = if (bytes.size >= 8 && bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte()) {
                    "image/png"
                } else {
                    "image/jpeg"
                }
                put("image", "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes))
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
                val snippet = runCatching { response.body?.string()?.take(300) }.getOrNull()
                android.util.Log.w("Lily", "image generation HTTP ${response.code}: $snippet")
                throw HttpResponseException(response.code)
            }
            val root = JSONObject(response.body?.string().orEmpty())
            val first = root.optJSONArray("data")?.optJSONObject(0) ?: return null
            val encoded = first.optString("b64_json")
            if (encoded.isNotBlank()) {
                return runCatching { Base64.getDecoder().decode(encoded) }.getOrNull()
            }
            val link = first.optString("url")
            if (link.isBlank()) return null
            val download = Request.Builder().url(link).get().build()
            client.newCall(download).execute().use { image ->
                if (!image.isSuccessful) return null
                return image.body?.bytes()
            }
        }
    }

    private class HttpResponseException(val code: Int) : Exception("HTTP $code")

    companion object {
        private const val TIMEOUT_SECONDS = 120L
        private const val MAX_PROMPT = 1000
        private val JSON = "application/json; charset=utf-8".toMediaType()
    }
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
        val anchor = "画面必须对应对话里提到的动作、饮品、物件与地点，不要把随机生活场景套进来。"
        return PhotoPrompt.build(
            shot = if (selfie) PhotoShot.SELFIE else PhotoShot.OBJECT,
            name = name,
            moment = momentOf(at.hour),
            light = lightOf(at.hour),
            life = scene,
            context = hint,
            extra = anchor,
            frame = if (selfie) "竖构图，" else "",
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
        in 6..8 -> "柔和的晨光从侧面进来"
        in 9..15 -> "明亮的自然日光"
        in 16..18 -> "偏暖的低角度夕光"
        in 19..22 -> "室内暖灯与窗外夜色"
        else -> "只开着一盏小灯的室内"
    }
}

/** 她动态里照片的拍摄方式：自拍、别人替她拍、只拍生活景物。 */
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
        )
    }
}

