package dev.lily.app.voice

import android.util.Log
import dev.lily.api.ApiErrors
import dev.lily.app.settings.AsrSettings
import dev.lily.app.settings.VoiceProtocol
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.text.TextPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * The two OpenAI-compatible audio endpoints the call screen needs:
 * `POST {baseUrl}/audio/transcriptions` (multipart, returns JSON with `text`) and
 * `POST {baseUrl}/audio/speech` (JSON, returns MP3 bytes). Nothing here touches the agent.
 */
class VoiceApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /** Speech to text（硅基 / OpenAI 兼容）；throws with a readable message on failure. */
    suspend fun transcribe(config: VoiceSettings, audio: File): String = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("model", config.model)
            .addFormDataPart("file", audio.name, audio.asRequestBody(audioType(audio)))
            .build()
        try {
            client.newCall(request(config, "audio/transcriptions", body)).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw error(ApiErrors.explain(response.code, text, "硅基语音识别").message("识别失败"))
                }
                text.field("text")?.takeIf { it.isNotBlank() } ?: throw error("识别结果为空")
            }
        } catch (e: IOException) {
            // 网络类失败也要给能看懂的一句话，而不是 OkHttp 的原始异常名。
            throw error("识别失败：网络不可达或超时（${e.message ?: e.javaClass.simpleName}）。请检查网络与识别地址。")
        }
    }

    /**
     * 按设置里的语音识别引擎转写一段录音：硅基直接上传；豆包把 WAV 里的 PCM 逐包推给流式接口。
     * 豆包失败（连接/鉴权/超时/空结果）自动回落到已配置的硅基；两边都失败会拼出可读原因。
     */
    suspend fun transcribe(asr: AsrSettings, audio: File): String = withContext(Dispatchers.IO) {
        if (asr.vendor == VoiceVendor.DEEPSEEK) {
            val failure = try {
                val text = DeepSeekVoice.transcribe(asr.active, audio)
                if (text.isNotBlank()) return@withContext text
                "语音识别失败：DeepSeek 没有识别出内容。"
            } catch (e: Exception) {
                Log.w("Lily", "deepseek asr failed: ${e.message}")
                e.message ?: "语音识别失败"
            }
            // DeepSeek 不通就回豆包；豆包再不通才退硅基。
            for (config in asr.voiceFallbacks()) {
                try {
                    val text = if (config.vendor == VoiceVendor.DOUBAO) {
                        DoubaoAsr.transcribeFile(config, audio)
                    } else {
                        transcribe(config, audio)
                    }
                    if (text.isNotBlank()) return@withContext text
                } catch (e: Exception) {
                    Log.w("Lily", "asr fallback ${config.vendor} failed: ${e.message}")
                }
            }
            throw error("$failure 兜底也没有识别出内容，请到设置里检查语音识别。")
        }
        if (asr.vendor != VoiceVendor.DOUBAO) {
            // 其它家都是 OpenAI 兼容的 `/audio/transcriptions`。
            return@withContext transcribe(asr.active, audio)
        }
        val doubao = asr.active
        val failure = try {
            val text = DoubaoAsr.transcribeFile(doubao, audio)
            if (text.isNotBlank()) return@withContext text
            "语音识别失败：豆包没有识别出内容。"
        } catch (e: Exception) {
            Log.w("Lily", "doubao asr failed: ${e.message}")
            e.message ?: "语音识别失败"
        }
        val fallback = asr.siliconFallback
            ?: throw error("$failure 硅基兜底也没有配置，请到设置里填写语音识别。")
        try {
            transcribe(fallback, audio)
        } catch (e: Exception) {
            throw error("$failure 硅基兜底也失败：${e.message}")
        }
    }

    /**
     * 声音复刻：把一段 8–30 秒的样本（wav/mp3/pcm/opus）上传到 SiliconFlow，返回可当 `voice`
     * 使用的 `speech:` uri。样本只用于生成音色，本方法不保存任何副本。
     */
    suspend fun cloneVoice(config: VoiceSettings, name: String, text: String, audio: File): String =
        withContext(Dispatchers.IO) {
            if (!audio.isFile) throw error("样本文件不存在")
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", config.model)
                .addFormDataPart("customName", name)
                .addFormDataPart("text", text)
                .addFormDataPart("audio", audio.name, audio.asRequestBody(audioType(audio)))
                .build()
            client.newCall(request(config, "uploads/audio/voice", body)).execute().use { response ->
                val json = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw error(failure("生成音色失败", response.code, json))
                json.field("uri")?.takeIf { it.isNotBlank() } ?: throw error("生成音色失败：没有返回音色标识")
            }
        }

    /** 删除云端克隆音色；调用方负责同时删掉本地记录。 */
    suspend fun deleteVoice(config: VoiceSettings, uri: String): Unit = withContext(Dispatchers.IO) {
        val json = "{\"uri\":${uri.quoted()}}"
        client.newCall(request(config, "audio/voices/deletions", json.toRequestBody(JSON))).execute().use { response ->
            if (!response.isSuccessful) {
                throw error("删除云端音色失败（${response.code}）：${response.body?.string().orEmpty().message()}")
            }
        }
    }

    /**
     * Text to speech；返回可直接播放的音频字节。
     * [instruction] 只用于自然语言情绪控制（CosyVoice2 的 input、豆包 2.0 的 context_texts、
     * 豆包 3.0 的 voice_settings.instructions）；正文里也绝不拼指令。
     */
    suspend fun speak(
        config: VoiceSettings,
        text: String,
        instruction: String? = null,
        fallback: VoiceSettings? = null,
    ): ByteArray = speakDetailed(config, text, instruction, fallback).bytes

    /** [speak] 的完整结果：除了音频，还告诉调用方这次有没有回落到别家、用的是哪家。 */
    data class Speech(val bytes: ByteArray, val config: VoiceSettings, val fellBack: Boolean)

    /**
     * 合成一段并带上实际使用的配置。一家失败就换下一家：
     * 豆包 3.0 失败先回落 2.0，2.0 再失败退硅基，保证通话不会整段没声音。
     * 回退只用同一段文本，不改语气指令。
     */
    suspend fun speakDetailed(
        config: VoiceSettings,
        text: String,
        instruction: String? = null,
        fallback: VoiceSettings? = null,
    ): Speech = withContext(Dispatchers.IO) {
        // 出口最后一道校验：正文里不允许残留表演说明（「语速稍慢」等），有就剔除并留痕。
        val spoken = TextPolicy.Speech.withoutDirection(text)
        if (spoken != text) {
            Log.w("Lily", "tts: stripped direction wording <${TextPolicy.Speech.directionLeak(text)}> from body")
        }
        val alt = fallback?.takeIf { it.configured && it.vendor != config.vendor }
        try {
            val bytes = speakOnce(config, spoken, instruction)
            return@withContext Speech(bytes, config, fellBack = false)
        } catch (e: Exception) {
            if (alt == null) throw e
            // 回落要能在日志里一眼看出来：哪一代失败、退到了哪一代、原因是什么。
            Log.w(
                "Lily",
                "tts 回落：${config.vendor.displayName} 失败（${e.message}）→ 改用 ${alt.vendor.displayName}",
            )
            val bytes = speakOnce(alt, spoken, instruction)
            return@withContext Speech(bytes, alt, fellBack = true)
        }
    }

    private suspend fun speakOnce(config: VoiceSettings, spoken: String, instruction: String?): ByteArray =
        when (config.vendor) {
            // 豆包与 DeepSeek 的协议不是 OpenAI 兼容那套，先单独分流。
            VoiceVendor.DOUBAO -> doubaoSpeak(config, spoken, instruction)
            VoiceVendor.DEEPSEEK -> DeepSeekVoice.speak(config, spoken)
            else -> when (config.vendor.protocol) {
                VoiceProtocol.OPENAI_COMPATIBLE -> openAiSpeak(config, spoken, instruction)
                VoiceProtocol.MINIMAX -> MiniMaxTts.speak(config, spoken)
                VoiceProtocol.ELEVENLABS -> ElevenLabsTts.speak(config, spoken)
                VoiceProtocol.DOUBAO_TTS3 -> DoubaoTts3.speak(config, spoken, instruction)
                // 走到这里说明配置串了，按 OpenAI 兼容处理并留痕。
                VoiceProtocol.DOUBAO, VoiceProtocol.DEEPSEEK -> {
                    Log.w("Lily", "tts: voice vendor reached openai path, vendor=${config.vendor}")
                    openAiSpeak(config, spoken, instruction)
                }
            }
        }

    /** OpenAI 兼容的 `/audio/speech`；硅基、OpenAI、Groq 都走这一条。 */
    private fun openAiSpeak(config: VoiceSettings, spoken: String, instruction: String?): ByteArray {
        val input = expressiveSpeechInput(config, spoken, instruction)
        val json = buildString {
            append("{\"model\":").append(config.model.quoted())
            append(",\"input\":").append(input.quoted())
            if (config.voice.isNotBlank()) append(",\"voice\":").append(config.voice.quoted())
            // 硅基的 speed / gain 只对 CosyVoice2 有明确语义；其它供应商不认识这些字段，可能直接 400。
            if (config.model.startsWith("FunAudioLLM/CosyVoice2")) {
                append(",\"speed\":").append(number(config.speed.coerceIn(0.25f, 4f)))
                // 固定增益：逐句合成时让每句响度一致，避免句子之间忽大忽小。
                append(",\"gain\":").append(number(TTS_GAIN))
            }
            append(",\"response_format\":\"mp3\"}")
        }
        // 脱敏留痕：只记分界符前后的结构与长度，便于核对指令没有被拼进正文段。
        val split = "<|endofprompt|>"
        val before = if (split in input) input.substringBefore(split) else "<无指令>"
        val after = if (split in input) input.substringAfter(split) else input
        Log.d(
            "Lily",
            "tts body: model=${config.model} voice=${if (config.voice.isNotBlank()) "set" else "none"} " +
                "speed=${number(config.speed)} gain=${number(TTS_GAIN)} " +
                "before=<${before.take(40)}> after=<${after.take(20)}…> len=${input.length}",
        )
        return client.newCall(request(config, "audio/speech", json.toRequestBody(JSON))).execute().use { response ->
            if (!response.isSuccessful) throw error(failure("朗读失败", response.code, response.body?.string().orEmpty()))
            response.body?.bytes()?.takeIf { it.isNotEmpty() } ?: throw error("朗读结果为空")
        }
    }

    /**
     * 豆包语音合成 2.0：WebSocket 双向流。连接复用、一句一个 session，
     * 音频从 AudioOnlyServer 帧的裸二进制负载里取（见 [DoubaoTts]）。
     */
    private fun doubaoSpeak(config: VoiceSettings, text: String, instruction: String?): ByteArray {
        Log.d(
            "Lily",
            "tts body: provider=doubao voice=${config.voice.ifBlank { "none" }} resource=${config.resourceId} len=${text.length}",
        )
        return DoubaoTts.speak(config, text, instruction)
    }

    private fun request(config: VoiceSettings, path: String, body: okhttp3.RequestBody): Request =
        post(config.baseUrl.trim().trimEnd('/') + "/" + path, body, config)

    private fun post(url: String, body: okhttp3.RequestBody, config: VoiceSettings): Request =
        Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .post(body)
            .build()

    /** 统一失败文案：日志只记状态码与服务端 message，不打印 Key；401 时点明 Key 与服务商不匹配。 */
    private fun failure(label: String, code: Int, body: String): String {
        val detail = body.message()
        Log.w("Lily", "voice $label HTTP $code detail=$detail")
        val hint = if (code == 401 || code == 403) {
            "。这个地址只认对应服务商的 Key（硅基、方舟、豆包 的 Key 互不通用）"
        } else {
            ""
        }
        return "$label（$code）：$detail$hint"
    }

    private companion object {
        val JSON = "application/json".toMediaType()

        /** 统一的响度增益（dB）；逐句合成时固定，句与句之间不会忽大忽小。 */
        const val TTS_GAIN = 0f

        /** 两位小数的 JSON 数字，避免 Locale 把小数点写成逗号。 */
        fun number(value: Float): String = String.format(java.util.Locale.ROOT, "%.2f", value)

        /** 供应商只接受 mp3 / wav / pcm / opus；其它扩展名按二进制上传，失败时由返回信息提示。 */
        fun audioType(file: File) = when (file.extension.lowercase()) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "pcm" -> "audio/pcm"
            "opus" -> "audio/opus"
            else -> "application/octet-stream"
        }.toMediaType()
    }
}

/** SiliconFlow CosyVoice2 的官方自然语言控制格式；其他兼容服务仍接收纯文本。 */
internal fun expressiveSpeechInput(config: VoiceSettings, text: String, instruction: String? = null): String {
    if (!config.model.startsWith("FunAudioLLM/CosyVoice2")) return text
    // 指令只写在分隔符前；指令里若混进分隔符会打乱边界，先清掉。
    val prompt = instruction?.replace("<|endofprompt|>", " ")?.trim()?.takeIf { it.isNotEmpty() }
        ?: "语气自然，跟着内容走。"
    return "$prompt<|endofprompt|>$text"
}

/** Escapes [this] as the inside of a JSON string. */
internal fun String.quoted(): String = buildString(length + 2) {
    append('"')
    for (c in this@quoted) {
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

/** Value of the first integer field [name] in [json]; null when absent. */
private fun String.intField(name: String): Int? =
    Regex("\"${Regex.escape(name)}\"\\s*:\\s*(-?\\d+)").find(this)?.groupValues?.get(1)?.toIntOrNull()

/** Value of the first string field [name] in [json], unescaped; null when absent. */
internal fun String.field(name: String): String? {
    val match = Regex("\"${Regex.escape(name)}\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").find(this) ?: return null
    return match.groupValues[1].unescaped()
}

private fun String.unescaped(): String = buildString(length) {
    var i = 0
    while (i < this@unescaped.length) {
        val c = this@unescaped[i]
        if (c != '\\' || i + 1 >= this@unescaped.length) {
            append(c)
            i++
            continue
        }
        when (val e = this@unescaped[i + 1]) {
            'n' -> append('\n')
            'r' -> append('\r')
            't' -> append('\t')
            'b' -> append('\b')
            'f' -> append('\u000C')
            'u' -> {
                val code = this@unescaped.substring(i + 2, minOf(i + 6, this@unescaped.length)).toIntOrNull(16)
                if (code != null) {
                    append(code.toChar())
                    i += 4
                } else {
                    append(e)
                }
            }
            else -> append(e)
        }
        i += 2
    }
}

/** A short human-readable error from a provider response body. */
internal fun String.message(): String =
    field("message") ?: field("error") ?: trim().take(200).ifBlank { "没有返回内容" }
