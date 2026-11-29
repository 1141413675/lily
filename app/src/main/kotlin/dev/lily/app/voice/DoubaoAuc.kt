package dev.lily.app.voice

import android.util.Log
import dev.lily.app.settings.VoiceSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 录音文件识别（auc）。
 *
 * 和流式识别（sauc）是**两套分别开通、分别授权**的资源：
 * 用户在语音控制台只开了「录音文件识别」时，流式那条会收到
 * `403 requested resource not granted`，这时就靠这条路顶上。
 *
 * 流程是异步的：提交一次拿任务号，再轮询取文本。
 */
object DoubaoAuc {

    private const val SUBMIT_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/submit"
    private const val QUERY_URL = "https://openspeech.bytedance.com/api/v3/auc/bigmodel/query"
    private const val RESOURCE_ID = "volc.seedasr.auc"
    private const val TAG = "Lily"

    /** 轮询间隔与总时限：录音文件识别通常几秒内就有结果。 */
    private const val POLL_INTERVAL_MS = 1_500L
    private const val TIMEOUT_MS = 45_000L

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /** 识别一段本地录音；失败时抛出可读的原因。 */
    suspend fun transcribe(config: VoiceSettings, audio: File): String = withContext(Dispatchers.IO) {
        if (!audio.isFile) throw error("语音识别失败：录音文件不存在。")
        val key = config.apiKey.trim()
        if (key.isBlank()) throw error("语音识别失败：还没有填写语音 API Key。")
        val bytes = audio.readBytes()
        if (bytes.isEmpty()) throw error("语音识别失败：录音里没有音频数据。")

        val requestId = submit(key, bytes)
        Log.i(TAG, "auc submitted: $requestId")
        awaitResult(key, requestId)
    }

    /** 提交识别任务，返回任务号（就是请求里的 X-Api-Request-Id）。 */
    private fun submit(key: String, audio: ByteArray): String {
        val requestId = UUID.randomUUID().toString()
        val body = buildString {
            // 提交时 user 是对象 {"uid": ...}；查询时才是字符串。写错服务端会回
            // `need STRUCT type, but got: STRING`。
            append("""{"user":{"uid":"lily"},"audio":{"data":"""")
            append(base64(audio))
            append("""","format":"wav","codec":"raw","rate":16000,"bits":16,"channel":1},""")
            append(""""request":{"model_name":"bigmodel","enable_itn":true,"enable_punc":true}}""")
        }
        val request = Request.Builder()
            .url(SUBMIT_URL)
            .header("X-Api-Key", key)
            .header("X-Api-Resource-Id", RESOURCE_ID)
            .header("X-Api-Request-Id", requestId)
            .header("X-Api-Sequence", "-1")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw error("语音识别失败（HTTP ${response.code}）：${text.take(200)}")
            }
            // 提交成功时状态码是 20000000，失败时在 X-Api-Status-Code 头里。
            val status = response.header("X-Api-Status-Code")
            if (status != null && status != "20000000") {
                val message = response.header("X-Api-Message").orEmpty()
                throw error("语音识别失败：$message")
            }
        }
        return requestId
    }

    /** 轮询任务直到出文本。 */
    private suspend fun awaitResult(key: String, requestId: String): String {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        var lastMessage = "服务端没有返回结果。"
        while (System.currentTimeMillis() < deadline) {
            delay(POLL_INTERVAL_MS)
            val body = Request.Builder()
                .url(QUERY_URL)
                .header("X-Api-Key", key)
                .header("X-Api-Resource-Id", RESOURCE_ID)
                .header("X-Api-Request-Id", requestId)
                .header("X-Api-Sequence", "1")
                .post("""{"user":"lily"}""".toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(body).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw error("语音识别失败（HTTP ${response.code}）：${text.take(200)}")
                }
                val parsed = parseResult(text)
                when {
                    parsed.text.isNotBlank() -> return parsed.text
                    parsed.done -> throw error("语音识别失败：没有识别出内容。")
                    else -> lastMessage = parsed.message
                }
            }
        }
        throw error("语音识别超时：$lastMessage")
    }

    private data class Parsed(val text: String, val done: Boolean, val message: String)

    private fun parseResult(raw: String): Parsed {
        val text = jsonString(raw, "text")
        if (text.isNotBlank()) return Parsed(text, true, "")
        val code = jsonString(raw, "code")
        val message = jsonString(raw, "message")
        // 45000001 表示任务还没完成，属于正常轮询中。
        val done = code.isNotBlank() && code != "45000001"
        return Parsed("", done, message.ifBlank { "任务还在处理中。" })
    }

    /** 取第一个字符串字段的值；够用即可，不引第三方 JSON 库。 */
    private fun jsonString(raw: String, field: String): String {
        val key = "\"$field\""
        val at = raw.indexOf(key)
        if (at < 0) return ""
        val colon = raw.indexOf(':', at + key.length)
        if (colon < 0) return ""
        var i = colon + 1
        while (i < raw.length && raw[i].isWhitespace()) i++
        if (i >= raw.length || raw[i] != '"') return ""
        val sb = StringBuilder()
        i++
        while (i < raw.length) {
            val c = raw[i]
            when {
                c == '\\' && i + 1 < raw.length -> {
                    sb.append(raw[i + 1]); i += 2
                }
                c == '"' -> return sb.toString()
                else -> { sb.append(c); i++ }
            }
        }
        return ""
    }

    private fun base64(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
}
