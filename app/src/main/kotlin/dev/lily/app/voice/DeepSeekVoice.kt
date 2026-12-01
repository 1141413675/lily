package dev.lily.app.voice

import android.util.Log
import dev.lily.app.settings.VoiceSettings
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
 * DeepSeek 语音的一次性请求版本。
 *
 * 通话与语音气泡走 [DeepSeekTtsStream] 的 WebSocket 流式合成；这里留给试听、
 * 以及不需要边合成边播的场景。官方接口（2026-12 抓取）：
 * - 合成：`POST https://api.deepseek.com/v1/tools/tts`，body `{text, voice_id, format}`，
 *   响应体就是 WAV 音频；`voice_id` 只有 `stella`（女）与 `tide`（男）。
 * - 识别：`POST https://api.deepseek.com/v1/tools/asr`，multipart 上传 WAV，
 *   返回 `{request_id, text, duration_ms}`；官方没有流式识别。
 */
internal object DeepSeekVoice {

    /** 一次性合成的上限：超过就当这次调用失败，别把整通电话卡住。 */
    private const val TTS_TIMEOUT_SECONDS = 15L
    private const val ASR_TIMEOUT_SECONDS = 30L

    private val json = "application/json".toMediaType()

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(TTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TTS_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    private val uploadClient = client.newBuilder()
        .readTimeout(ASR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(ASR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(ASR_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    /** 合成一句，返回 WAV 字节。 */
    fun speak(config: VoiceSettings, text: String): ByteArray {
        val body = buildString {
            append("{\"text\":").append(text.quoted())
            append(",\"voice_id\":").append(config.voice.ifBlank { "stella" }.quoted())
            // WAV 是容器，播放端不用再补头；PCM 裸流会丢掉采样率信息。
            append(",\"format\":\"wav\"}")
        }
        Log.d("Lily", "tts body: provider=deepseek voice=${config.voice.ifBlank { "stella" }} len=${text.length}")
        return try {
            client.newCall(post(config, "/v1/tools/tts", body.toRequestBody(json))).execute().use { response ->
                if (!response.isSuccessful) {
                    throw error(failure("朗读失败", response.code, response.body?.string().orEmpty()))
                }
                response.body?.bytes()?.takeIf { it.isNotEmpty() } ?: throw error("朗读结果为空")
            }
        } catch (e: IOException) {
            throw error("朗读失败：DeepSeek 没有在 ${TTS_TIMEOUT_SECONDS}s 内返回（${e.message ?: e.javaClass.simpleName}）")
        }
    }

    /** 识别一段 WAV（整段上传，非流式）。 */
    fun transcribe(config: VoiceSettings, audio: File): String {
        if (!audio.isFile) throw error("识别失败：录音文件不存在")
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("file", audio.name, audio.asRequestBody("audio/wav".toMediaType()))
            .build()
        return try {
            uploadClient.newCall(post(config, "/v1/tools/asr", body)).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw error(failure("识别失败", response.code, text))
                }
                text.field("text")?.takeIf { it.isNotBlank() } ?: throw error("识别失败：DeepSeek 没有返回文字")
            }
        } catch (e: IOException) {
            throw error("识别失败：DeepSeek 没有在 ${ASR_TIMEOUT_SECONDS}s 内返回（${e.message ?: e.javaClass.simpleName}）")
        }
    }

    private fun post(config: VoiceSettings, path: String, body: okhttp3.RequestBody): Request =
        Request.Builder()
            .url(config.baseUrl.trim().trimEnd('/') + path)
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .post(body)
            .build()

    private fun failure(label: String, code: Int, body: String): String {
        val detail = body.message()
        Log.w("Lily", "deepseek voice $label HTTP $code detail=$detail")
        return "$label（$code）：$detail"
    }
}
