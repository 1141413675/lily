package dev.lily.app.voice

import android.util.Log
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 豆包语音合成大模型 3.0。
 *
 * 与 2.0 完全不是一套接入方式：
 * - 地址在 `voice.cn-beijing.volces.com`（2.0 是 `openspeech.bytedance.com`）；
 * - 音色 id 放在 **URL 路径**里（2.0 放在 body 的 `speaker`）；
 * - 走 HTTP 单向流式，响应是 **JSONL**：逐行读，`audio` 事件里是 base64 音频片段，
 *   拼起来就是一段完整音频；收到 `final` 事件收尾；
 * - 音色 id 也换了：3.0 是 `multi_xxx_v3_uranus_bigtts`，**2.0 的音色在 3.0 上用不了**。
 *
 * 但好处是 3.0 支持**复刻音色**——2.0 只支持官方音色。
 *
 * 文档：
 * - 单向流式：https://docs.volcengine.com/docs/6561/2850788
 * - 音色注册：https://docs.volcengine.com/docs/6561/2850791
 * - 音色设计：https://docs.volcengine.com/docs/6561/2850794
 */
object DoubaoTts3 {

    /** 接入域名。 */
    const val BASE_URL = "https://voice.cn-beijing.volces.com"

    /** 默认模型。 */
    const val MODEL_ID = "doubao-seed-tts-3.0"

    /** 音色注册与查询的路径。 */
    private const val CLONE_PATH = "/api/v3/tts/voice_clone"
    private const val GET_VOICE_PATH = "/api/v3/tts/get_voice"
    private const val DESIGN_PATH = "/api/v3/tts/voice_design"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private const val MAX_AUDIO_BYTES = 10 * 1024 * 1024
    private const val MAX_IMAGE_BYTES = 10 * 1024 * 1024
    private const val MAX_DESIGN_TEXT = 300
    private const val MAX_DESIGN_PROMPT = 200
    private const val DEFAULT_DESIGN_TEXT = "你好，很高兴认识你。"

    /**
     * 合成一段语音。
     *
     * 返回拼好的完整音频字节（mp3）。逐句调用即可，跟 2.0 的用法一样。
     *
     * [instruction] 是表演/情绪指令（如「语气温柔。」）。3.0 用它自己的
     * `voice_settings.instructions` 数组承载，不拼进正文，也不额外计费。
     */
    suspend fun speak(
        config: VoiceSettings,
        text: String,
        instruction: String? = null,
        /** 每收到一段音频就回调一次；用于以后直接喂给流式播放器。 */
        onAudioChunk: ((ByteArray) -> Unit)? = null,
        /** 同一段对话共用；服务端据此保留多句之间的语气上下文。 */
        sessionId: String? = null,
    ): ByteArray = withContext(Dispatchers.IO) {
        val voiceId = resolvedVoice(config)
        val url = "${config.baseUrl.trimEnd('/')}/api/v3/text-to-speech/$voiceId/streaming"
        val body = requestBody(config, text, instruction, sessionId)
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .header("X-Api-Key", config.apiKey.trim())
            .header("X-Request-Id", UUID.randomUUID().toString())
            .build()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw error(errorMessage(response.body?.string().orEmpty()) ?: "豆包 3.0 合成失败（${response.code}）")
                }
                val source = response.body?.source() ?: throw error("豆包 3.0 响应为空")
                parseAudioStream(source, onAudioChunk)
            }
        } catch (e: IOException) {
            throw error("豆包 3.0 连不上：${e.message ?: "网络错误"}")
        }
    }

    /**
     * 按 PCM（24 kHz / 16 位 / 单声道）流式合成：每收到一块就交给 [onPcm]，
     * 同时攒成 WAV 返回，供聊天气泡或通话记录落盘。
     *
     * 通话与语音气泡用这一条，首块音频到就能出声，不必等整句合成完。
     */
    suspend fun speakPcm(
        config: VoiceSettings,
        text: String,
        instruction: String? = null,
        sessionId: String? = null,
        onPcm: suspend (ByteArray) -> Unit,
    ): ByteArray = withContext(Dispatchers.IO) {
        val voiceId = resolvedVoice(config)
        val url = "${config.baseUrl.trimEnd('/')}/api/v3/text-to-speech/$voiceId/streaming"
        val body = requestBody(config, text, instruction, sessionId, pcm = true)
        val request = Request.Builder()
            .url(url)
            .post(body.toRequestBody(JSON))
            .header("X-Api-Key", config.apiKey.trim())
            .header("X-Request-Id", UUID.randomUUID().toString())
            .build()
        var failure: Throwable? = null
        val pcm = java.io.ByteArrayOutputStream()
        coroutineScope {
            val chunks = Channel<ByteArray>(Channel.UNLIMITED)
            val call = client.newCall(request)
            val reader = launch(Dispatchers.IO) {
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            throw error(
                                errorMessage(response.body?.string().orEmpty())
                                    ?: "豆包 3.0 合成失败（${response.code}）",
                            )
                        }
                        val source = response.body?.source() ?: throw error("豆包 3.0 响应为空")
                        parseAudioStream(source) { chunk -> chunks.trySend(chunk) }
                    }
                } catch (t: Throwable) {
                    failure = t
                    chunks.close(t)
                } finally {
                    chunks.close()
                }
            }
            try {
                for (chunk in chunks) {
                    pcm.write(chunk)
                    onPcm(chunk)
                }
            } finally {
                // 播放端提前结束（打断/切页）时，别让 socket 一直读到服务端收尾。
                if (reader.isActive) call.cancel()
            }
            reader.join()
        }
        failure?.let { throw it }
        if (pcm.size() == 0) throw error("豆包 3.0 没有返回音频")
        PcmStreamPlayer.wav(pcm.toByteArray())
    }

    /**
     * 实际发请求的音色 id。
     *
     * 3.0 的音色 id 在 URL 路径里，空值或不属于这一代的 id 会直接 404，
     * 所以这类情况直接报错，让用户在人设页重选，不偷偷换成默认音色。
     */
    internal fun resolvedVoice(config: VoiceSettings): String {
        val voice = config.voice.trim()
        // 空值只代表还没选过，用这一代的初始音色；选错了就明确报错，不偷偷换声音。
        if (voice.isEmpty()) return VoiceVendor.DOUBAO3.defaultVoice
        if (VoiceRouting.doubaoTtsMatches(VoiceVendor.DOUBAO3, voice)) return voice
        // 3.0 复刻出来的音色（`LilyVoice…`）没有 `_v3_` 尾缀，但它就是这一代的。
        if (voice.startsWith(dev.lily.app.persona.Voices.DOUBAO3_CLONE_PREFIX)) return voice
        throw error("音色「$voice」不是豆包 3.0 音色，请在人设页重新选择。")
    }

    /**
     * 合成语种：按所选 3.0 音色的实际语种/方言下发。
     *
     * 官方接受 `zh`、`en`、`en-GB`、`yue` 和 `zh-CN-x-<方言>`；
     * 泛化的 `zh-CN` / `zh-Hans` 反而不认。复刻音色不知道录音语种，交给 `auto`。
     */
    internal fun languageCode(voiceId: String): String {
        if (voiceId.startsWith(dev.lily.app.persona.Voices.DOUBAO3_CLONE_PREFIX)) return "auto"
        val desc = dev.lily.app.persona.Doubao3Voices.of(voiceId)?.desc.orEmpty()
        return when {
            "粤语" in desc -> "yue"
            "长沙话" in desc -> "zh-CN-x-changsha"
            "河南话" in desc -> "zh-CN-x-henan"
            "四川话" in desc -> "zh-CN-x-sichuan"
            "英语（英式" in desc -> "en-GB"
            "英语" in desc -> "en"
            "中文" in desc -> "zh"
            else -> "auto"
        }
    }

    /** 组装请求体；表演指令走 `voice_settings.instructions`（字符串数组，只影响表达，不朗读）。 */
    internal fun requestBody(
        config: VoiceSettings,
        text: String,
        instruction: String?,
        sessionId: String? = null,
        pcm: Boolean = false,
    ): String = buildString {
        val voiceId = resolvedVoice(config)
        val language = languageCode(voiceId)
        val cloned = voiceId.startsWith(dev.lily.app.persona.Voices.DOUBAO3_CLONE_PREFIX)
        append("{\"text\":").append(jsonString(text))
        // 设置里可能残留上一代的模型名；3.0 只认 doubao-seed-tts-3.*。
        val model = config.model.trim().takeIf { it.startsWith("doubao-seed-tts-3") } ?: MODEL_ID
        append(",\"model_id\":").append(jsonString(model))
        append(",\"language_code\":").append(jsonString(language))
        if (!sessionId.isNullOrBlank()) append(",\"session_id\":").append(jsonString(sessionId))
        if (pcm) {
            append(",\"output_format\":{\"format\":\"pcm\",\"sample_rate\":24000}")
        } else {
            append(",\"output_format\":{\"format\":\"mp3\",\"sample_rate\":24000,\"bit_rate\":64000}")
        }
        append(",\"voice_settings\":{")
        append("\"speed\":").append(config.speed.coerceIn(0.5f, 2.0f))
        append(",\"volume\":1.0")
        // 聊天/通话优先首包速度；官方默认 true 偏合成质量，等待更久。
        append(",\"fidelity_boost\":false")
        // 复刻音色才认；打开后更贴近原说话人。
        if (cloned) append(",\"similarity_boost\":true")
        // 指令只写情绪/语气，不写语速与音量（那两项由 speed/volume 控制）。
        val line = instruction?.replace(Regex("""\s+"""), " ")?.trim()?.takeIf { it.isNotEmpty() }
        if (line != null) append(",\"instructions\":[").append(jsonString(line)).append(']')
        // 方言增强依赖 instructions[0]；没有指令或不是方言时不开。
        if (language.startsWith("zh-CN-x-") && line != null) append(",\"dialect_boost\":true")
        append("}")
        append("}")
    }

    /**
     * 解析 JSONL 响应：把 `audio` 事件的 base64 片段按顺序拼起来。
     *
     * 一个 HTTP 数据块可能包含半行或多行，所以按换行拆行、逐行解析。
     */
    internal fun parseAudioStream(body: String, onAudioChunk: ((ByteArray) -> Unit)? = null): ByteArray =
        parseAudioLines(body.lineSequence(), onAudioChunk)

    /** 边收边解析：响应体不整段读进内存，音频到一个片段就回调一个片段。 */
    private fun parseAudioStream(source: BufferedSource, onAudioChunk: ((ByteArray) -> Unit)?): ByteArray =
        parseAudioLines(generateSequence { source.readUtf8Line() }, onAudioChunk)

    private fun parseAudioLines(lines: Sequence<String>, onAudioChunk: ((ByteArray) -> Unit)?): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var sawAudio = false
        var error: String? = null
        var closed = false
        for (line in lines) {
            if (closed) break
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
            when (obj.optString("event")) {
                "audio" -> {
                    val chunk = obj.optString("audio")
                    if (chunk.isNotEmpty()) {
                        val bytes = runCatching { android.util.Base64.decode(chunk, android.util.Base64.DEFAULT) }
                            .getOrNull()
                        if (bytes != null) {
                            out.write(bytes)
                            sawAudio = true
                            onAudioChunk?.invoke(bytes)
                        }
                    }
                }
                "error" -> {
                    val e = obj.optJSONObject("error")
                    error = e?.let {
                        listOfNotNull(it.optString("code").takeIf { c -> c.isNotEmpty() }, it.optString("message"))
                            .joinToString("：")
                    } ?: "未知错误"
                }
                "final" -> {
                    if (obj.optString("reason") == "TTS_STREAM_FINAL_REASON_CLOSED") closed = true
                }
            }
        }
        if (error != null) throw error("豆包 3.0 合成失败：$error")
        if (!sawAudio) throw error("豆包 3.0 没有返回音频")
        return out.toByteArray()
    }

    // ---------------------------------------------------------------- 音色复刻

    /**
     * 注册复刻音色。
     *
     * @param audio 样本音频，10–60 秒、≤10MB
     * @param promptText 样本的转写文本（部分语种必传）
     * @param language 录音语种的编号，默认 0（中文）
     * @return 服务端返回的音色 id 与训练状态
     */
    suspend fun cloneVoice(
        config: VoiceSettings,
        audio: ByteArray,
        promptText: String,
        language: Int = 0,
        demoText: String = "",
    ): CloneResult = withContext(Dispatchers.IO) {
        if (audio.size > MAX_AUDIO_BYTES) throw error("样本超过 10MB，录短一点再试。")
        val customId = "LilyVoice" + UUID.randomUUID().toString().take(8)
        val body = JSONObject().apply {
            put("speaker_id", "custom_speaker_id")
            put("custom_speaker_id", customId)
            put("language", language)
            put("audio", JSONObject().apply {
                put("format", "wav")
                put("data", android.util.Base64.encodeToString(audio, android.util.Base64.NO_WRAP))
            })
            put("extra_params", JSONObject().apply {
                if (promptText.isNotBlank()) put("prompt_text", promptText)
                if (demoText.isNotBlank()) put("demo_text", demoText.trim().take(MAX_DESIGN_TEXT))
            })
        }
        val json = post(config, CLONE_PATH, body)
        val root = JSONObject(json)
        val status = root.optInt("status", 0)
        CloneResult(
            // 个别兼容实现会把固定值原样返回；这时用本地生成的真实 ID。
            speakerId = root.optString("speaker_id")
                .takeIf { it.isNotBlank() && it != "custom_speaker_id" } ?: customId,
            status = status,
            ready = status == 2 || status == 4,
            remaining = root.optInt("available_training_times", 0),
            demoAudioUrl = demoAudio(root),
            message = root.optString("message"),
        )
    }

    /** 查音色训练状态。自定义音色按官方要求用固定 speaker_id + custom_speaker_id 查询。 */
    suspend fun queryVoice(config: VoiceSettings, speakerId: String): CloneResult =
        withContext(Dispatchers.IO) {
            val custom = speakerId.startsWith(dev.lily.app.persona.Voices.DOUBAO3_CLONE_PREFIX)
            val body = if (custom) {
                JSONObject()
                    .put("speaker_id", "custom_speaker_id")
                    .put("custom_speaker_id", speakerId)
            } else {
                JSONObject().put("speaker_id", speakerId)
            }
            val json = runCatching { post(config, GET_VOICE_PATH, body) }.getOrElse { failure ->
                // 兼容服务端把自定义 ID 当作普通 speaker_id 的情况：再按原样查一次。
                if (!custom) throw failure
                post(config, GET_VOICE_PATH, JSONObject().put("speaker_id", speakerId))
            }
            val root = JSONObject(json)
            val status = root.optInt("status", 0)
            CloneResult(
                speakerId = root.optString("speaker_id").ifEmpty { speakerId },
                status = status,
                ready = status == 2 || status == 4,
                remaining = root.optInt("available_training_times", 0),
                demoAudioUrl = demoAudio(root),
                message = root.optString("message"),
            )
        }

    /**
     * 设计音色：用文字描述或角色图生成一个音色。
     *
     * @param speakerId 账号下已购买的 `S_` 开头的预付费音色 id
     * @param textPrompt 文字描述，如「女性，语速中等偏快，语调低沉有力」
     * @param imageBytes 角色图（可选）；给了就优先用它
     */
    suspend fun designVoice(
        config: VoiceSettings,
        speakerId: String,
        textPrompt: String,
        imageBytes: ByteArray? = null,
        demoText: String = "",
    ): CloneResult = withContext(Dispatchers.IO) {
        if (imageBytes != null && imageBytes.size > MAX_IMAGE_BYTES) {
            throw error("角色图超过 10MB，换一张小一点的。")
        }
        if (textPrompt.isBlank() && imageBytes == null) {
            throw error("请先描述想要的音色，或者给一张角色图。")
        }
        val body = JSONObject().apply {
            put("speaker_id", speakerId)
            // 官方要求 text 必填（最多 300 字）；没有试听文本时给一句默认的。
            put("text", demoText.trim().ifBlank { DEFAULT_DESIGN_TEXT }.take(MAX_DESIGN_TEXT))
            put("prompt", JSONObject().apply {
                if (textPrompt.isNotBlank()) put("text_prompt", textPrompt.trim().take(MAX_DESIGN_PROMPT))
                if (imageBytes != null) {
                    put("image_prompt", JSONObject().apply {
                        put("image_bytes", android.util.Base64.encodeToString(imageBytes, android.util.Base64.NO_WRAP))
                    })
                }
            })
        }
        val json = post(config, DESIGN_PATH, body)
        val root = JSONObject(json)
        val status = root.optInt("status", 0)
        CloneResult(
            speakerId = root.optString("speaker_id").ifEmpty { speakerId },
            status = status,
            ready = status == 2 || status == 4,
            remaining = root.optInt("available_training_times", 0),
            demoAudioUrl = demoAudio(root),
            message = root.optString("message"),
        )
    }

    private fun post(config: VoiceSettings, path: String, body: JSONObject): String {
        val request = Request.Builder()
            .url("${config.baseUrl.trimEnd('/')}$path")
            .post(body.toString().toRequestBody(JSON))
            .header("X-Api-Key", config.apiKey.trim())
            .header("X-Api-Request-Id", UUID.randomUUID().toString())
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw error(errorMessage(text) ?: "请求失败（${response.code}）")
                }
                text
            }
        } catch (e: IOException) {
            throw error("豆包连不上：${e.message ?: "网络错误"}")
        }
    }


    /** 官方把试听音频放在 `speaker_status[]` 里（3.0 的 model_type = 5）；设计接口则放在顶层。 */
    private fun demoAudio(root: JSONObject): String? {
        root.optJSONArray("speaker_status")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                if (item.optInt("model_type", 5) != 5) continue
                item.optString("demo_audio").takeIf { it.isNotBlank() }?.let { return it }
            }
        }
        return root.optString("demo_audio").takeIf { it.isNotBlank() }
    }

    /** 从错误响应里挖出可读原因。 */
    private fun errorMessage(text: String): String? = runCatching {
        val root = JSONObject(text)
        val e = root.optJSONObject("error")
        val code = e?.optString("code").orEmpty()
        val message = e?.optString("message").orEmpty()
        listOfNotNull(code.takeIf { it.isNotEmpty() }, message.takeIf { it.isNotEmpty() })
            .joinToString("：")
            .ifEmpty { null }
    }.getOrNull()

    /** JSON 字符串转义。 */
    internal fun jsonString(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
            }
        }
        append('"')
    }
}

/** 音色注册/查询/设计的返回。 */
data class CloneResult(
    /** 音色 id：3.0 的音色直接可以拿去合成。 */
    val speakerId: String = "",
    /** 训练状态：2 训练成功、4 已激活；这两个才可合成。 */
    val status: Int = 0,
    /** 能不能用了。 */
    val ready: Boolean = false,
    /** 剩余复刻次数。 */
    val remaining: Int = 0,
    /** 试听音频地址（官方返回 URL，有效期 1 小时）。 */
    val demoAudioUrl: String? = null,
    /** 服务端的说明。 */
    val message: String = "",
)
