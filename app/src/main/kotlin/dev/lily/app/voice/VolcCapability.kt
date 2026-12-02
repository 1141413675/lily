package dev.lily.app.voice

import android.content.Context
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * 火山引擎能力体检：填一把 Key 之后，逐项问服务端「这个能力我开通了吗」。
 *
 * 火山的产品开通是**按资源**授权的：同一把 Key 可能能合成、能识别、能全双工，
 * 唯独没开通 3.0 合成；也可能反过来。与其让用户一次次撞报错，
 * 不如一次把每项能力试一遍，用服务端自己的话说明白。
 */
class VolcCapability(private val context: Context) {

    /** 一项能力的体检结果。 */
    data class Result(
        val key: String,
        val title: String,
        val ok: Boolean,
        val detail: String,
    )

    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * 逐项体检。
     *
     * @param key 语音侧的 API Key
     * @param arkKey 方舟侧的密钥；传空就不测方舟
     */
    suspend fun probe(key: String, arkKey: String = "", arkModel: String = ""): List<Result> = withContext(Dispatchers.IO) {
        if (key.isBlank()) {
            return@withContext listOf(Result("key", "API Key", false, "还没填 API Key。"))
        }
        val samples = userRecordings()
        val out = mutableListOf<Result>()
        out += probeTts2(key)
        out += probeTts3(key)
        out += probeAsr(key, samples)
        out += probeAuc(key, samples)
        out += probeDuplex(key)
        if (arkKey.isNotBlank()) {
            out += probeArk(arkKey, arkModel.ifBlank { "doubao-seed-2-1-lite-260915" })
        }
        out
    }

    /** 2.0：WebSocket 双向流式，真合成一句。 */
    private suspend fun probeTts2(key: String): Result {
        val cfg = VoiceSettings(
            baseUrl = "wss://openspeech.bytedance.com/api/v3/tts/bidirection",
            model = "seed-tts-2.0",
            apiKey = key,
            voice = VoiceVendor.DOUBAO.fallbackVoice,
            resourceId = "seed-tts-2.0",
            vendor = VoiceVendor.DOUBAO,
        )
        return try {
            val bytes = DoubaoTts.speak(cfg, "测试", null)
            Result("tts2", "朗读 2.0", bytes.isNotEmpty(), "可用（收到 ${bytes.size} 字节音频）")
        } catch (e: Exception) {
            Result("tts2", "朗读 2.0", false, explain(e))
        }
    }

    /** 3.0：HTTP 流式，真合成一句。 */
    private suspend fun probeTts3(key: String): Result {
        val cfg = VoiceSettings(
            baseUrl = "https://voice.cn-beijing.volces.com",
            model = "doubao-seed-tts-3.0",
            apiKey = key,
            voice = VoiceVendor.DOUBAO3.fallbackVoice,
            vendor = VoiceVendor.DOUBAO3,
        )
        return try {
            val bytes = DoubaoTts3.speak(cfg, "测试")
            Result("tts3", "朗读 3.0", bytes.isNotEmpty(), "可用（收到 ${bytes.size} 字节音频）")
        } catch (e: Exception) {
            Result("tts3", "朗读 3.0", false, explain(e))
        }
    }

    /** 识别（流式）：拿现成的录音跑一次真识别。 */
    private suspend fun probeAsr(key: String, samples: List<File>): Result {
        if (samples.isEmpty()) {
            return Result("asr", "语音识别", false, "还没有录音样本可测（先说一次话或打一次电话）。")
        }
        val cfg = VoiceSettings(
            baseUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
            model = "volc.bigasr.sauc.duration",
            apiKey = key,
            resourceId = "volc.bigasr.sauc.duration",
            vendor = VoiceVendor.DOUBAO,
        )
        var lastError: Throwable? = null
        for (sample in samples) {
            try {
                val text = DoubaoAsr.transcribeFile(cfg, sample)
                if (text.isNotBlank()) {
                    return Result("asr", "语音识别", true, "可用（识别出「$text」）")
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        return lastError?.let { Result("asr", "语音识别", false, explain(it)) }
            ?: Result("asr", "语音识别", false, "连上了，但没识别出内容（样本可能是静音）。")
    }

    /** 录音文件识别：提交一段录音并轮询。 */
    private suspend fun probeAuc(key: String, samples: List<File>): Result {
        if (samples.isEmpty()) {
            return Result("auc", "录音文件识别", false, "还没有录音样本可测。")
        }
        val cfg = VoiceSettings(
            baseUrl = "https://openspeech.bytedance.com",
            model = "volc.seedasr.auc",
            apiKey = key,
            vendor = VoiceVendor.DOUBAO,
        )
        var lastError: Throwable? = null
        for (sample in samples) {
            try {
                val text = DoubaoAuc.transcribe(cfg, sample)
                if (text.isNotBlank()) {
                    return Result("auc", "录音文件识别", true, "可用（识别出「$text」）")
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        return lastError?.let { Result("auc", "录音文件识别", false, explain(it)) }
            ?: Result("auc", "录音文件识别", false, "没有识别出内容。")
    }

    /** 全双工通话：只握手，不发音频。 */
    private suspend fun probeDuplex(key: String): Result {
        val request = Request.Builder()
            .url("wss://openspeech.bytedance.com/api/v3/duplex/realtime/dialogue")
            .header("X-Api-Key", key)
            .header("X-Api-Request-Id", UUID.randomUUID().toString())
            .build()
        val opened = CompletableDeferred<Boolean>()
        val socket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                opened.complete(true)
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                opened.complete(false)
            }
        })
        return try {
            val ok = withTimeoutOrNull(15_000) { opened.await() } ?: false
            socket.cancel()
            Result("duplex", "全双工通话", ok, if (ok) "可用" else "连接没能建立。")
        } catch (e: Exception) {
            socket.cancel()
            Result("duplex", "全双工通话", false, explain(e))
        }
    }

    /** 方舟模型：用当前设置里的对话模型发一个最小请求。 */
    private suspend fun probeArk(key: String, model: String): Result {
        val body = """{"model":"$model","messages":[{"role":"user","content":"hi"}],"max_tokens":4}"""
            .toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url("https://ark.cn-beijing.volces.com/api/v3/chat/completions")
            .header("Authorization", "Bearer ${key.trim()}")
            .post(body)
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (response.isSuccessful) {
                    Result("ark", "方舟模型", true, "可用")
                } else {
                    Result("ark", "方舟模型", false, arkFailure(response.code, text))
                }
            }
        } catch (e: Exception) {
            Result("ark", "方舟模型", false, explain(e))
        }
    }

    /** 401/403/404/429 各有各的原因，别都糊成「HTTP 4xx」。 */
    private fun arkFailure(code: Int, body: String): String {
        val lower = body.lowercase()
        return when {
            code == 401 -> "HTTP 401：Key 无效或已失效，重新复制一把再填。"
            code == 403 -> "HTTP 403：这把 Key 没有这个模型或接入点的权限。到方舟控制台核对模型/接入点是否属于创建 Key 时的项目，以及 IP 白名单是否放行。"
            code == 404 -> "HTTP 404：常见原因是 Key 建在别的项目里，找不到这个模型或接入点。核对项目归属与接入点 ID。"
            code == 429 -> "HTTP 429：请求太频繁，稍等一会儿再试。"
            lower.contains("not open") || lower.contains("not activated") || lower.contains("未开通") ->
                "这个模型还没开通：到方舟控制台开通后再试。"
            lower.contains("arrear") || lower.contains("overdue") ||
                lower.contains("insufficient") || lower.contains("欠费") ->
                "账号欠费：到火山引擎费用中心处理后再试。"
            else -> "HTTP $code：${body.take(180)}"
        }
    }

    /** 把服务端的原话整理成一句人话。 */
    private fun explain(e: Throwable): String {
        val raw = generateSequence(e) { it.cause }.mapNotNull { it.message }.joinToString(" ")
        return when {
            raw.contains("not granted", ignoreCase = true) ->
                "这把 Key 没有开通这项服务（到语音控制台开通后再试）。"
            raw.contains("doesn't exist", ignoreCase = true) ->
                "服务端不认这把 Key：它可能不是这个产品体系的密钥。"
            raw.contains("mismatched with speaker", ignoreCase = true) ->
                "音色与资源不匹配：这代 Key 要配这一代的音色。"
            raw.contains("Unsupported language_code", ignoreCase = true) ->
                "请求参数不对：language_code 这个服务不认。"
            raw.isBlank() -> e.javaClass.simpleName
            else -> raw.take(200)
        }
    }

    /**
     * 通话录下的用户语音，按录下的时间从新到旧。
     *
     * 一次通话可能切成好几段，其中混着静音段，所以体检时挨个试，
     * 有一段能认出字就算这项能力可用。
     */
    private fun userRecordings(): List<File> {
        val calls = context.filesDir.resolve("calls")
        if (!calls.isDirectory) return emptyList()
        return calls.listFiles()?.filter { it.isDirectory }.orEmpty()
            .flatMap { dir -> dir.listFiles()?.filter { it.isFile && it.name.startsWith("u-") && it.name.endsWith(".wav") }.orEmpty() }
            .sortedByDescending { it.lastModified() }
    }
}
