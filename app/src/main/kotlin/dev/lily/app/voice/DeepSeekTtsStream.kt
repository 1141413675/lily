package dev.lily.app.voice

import android.util.Log
import dev.lily.app.settings.VoiceSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * DeepSeek 的流式语音合成。
 *
 * 官方文档（2026-12 抓取）确有 WebSocket 版本：
 * `wss://api.deepseek.com/v1/tools/tts`，Query 带 `voice_id` 与 `format=pcm`；
 * 文本用 `{"event":"text","text":"..."}` 分块发，最后发 `{"event":"finish_text"}`；
 * 音频以二进制帧返回（16 位单声道 24 kHz），结束时发
 * `{"event":"finish","code":"success"|错误码,"message":"..."}`。
 *
 * 所以这里不按句切：整条回复一次送进去，收到多少 PCM 就播多少，边生成边出声。
 * 识别那边官方明确没有流式（见 [DeepSeekVoice.transcribe]），仍按轮次整段上传。
 */
internal object DeepSeekTtsStream {

    /** 连接后迟迟没有第一段音频，就当这次失败，交给豆包兜底。 */
    private const val FIRST_AUDIO_TIMEOUT_MS = 15_000L

    /** 整条回复的上限；正常一条回复远小于这个数。 */
    private const val TOTAL_TIMEOUT_MS = 180_000L

    /** 两段音频之间允许的最长空档。 */
    private const val CHUNK_TIMEOUT_MS = 20_000L

    /** 一次 text 事件的字符数；远低于单条 64 KiB 的上限。 */
    private const val TEXT_CHUNK_CHARS = 1_000

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        // 流式连接本来就可能长时间没有新帧，超时由下面两个 withTimeout 控制。
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(25, TimeUnit.SECONDS)
        .build()

    /**
     * 流式合成 [text]，每收到一段 PCM 就交给 [onPcm]。返回整段 WAV，供语音气泡落盘。
     *
     * 出错时抛异常；调用方只有在还没播过任何音频时才应该回退豆包，避免同一句念两遍。
     */
    suspend fun stream(
        config: VoiceSettings,
        text: String,
        onPcm: suspend (ByteArray) -> Unit,
    ): ByteArray = withContext(Dispatchers.IO) {
        if (text.isBlank()) return@withContext PcmStreamPlayer.wav(ByteArray(0))
        val socket = CompletableDeferred<WebSocket>()
        val finished = CompletableDeferred<Unit>()
        val audio = Channel<ByteArray>(Channel.UNLIMITED)
        val pcm = ByteArrayOutputStream()

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                // 已经超时/取消时没人接这个连接，直接关掉，别留一条空闲链路。
                if (!socket.complete(webSocket)) {
                    webSocket.close(1000, "cancelled")
                    return
                }
                // 按传输大小切块（不是按句切）：单条消息有 64 KiB 上限，分块发也不会等整段。
                text.chunked(TEXT_CHUNK_CHARS).forEach { chunk ->
                    webSocket.send(textEvent(chunk))
                }
                webSocket.send("{\"event\":\"finish_text\"}")
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                audio.trySend(bytes.toByteArray())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                when (finishCode(text)) {
                    "success" -> {
                        finished.complete(Unit)
                        audio.close()
                        webSocket.close(1000, null)
                    }
                    null -> Unit // 其它事件（如服务端心跳）忽略
                    else -> {
                        val reason = finishMessage(text)
                        val error = IllegalStateException("朗读失败：${finishCode(text)} $reason".trim())
                        finished.completeExceptionally(error)
                        audio.close(error)
                        webSocket.close(1000, null)
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val error = IllegalStateException(
                    "朗读失败：DeepSeek 流式连接中断（${t.message ?: t.javaClass.simpleName}）",
                    t,
                )
                socket.completeExceptionally(error)
                finished.completeExceptionally(error)
                audio.close(error)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!finished.isCompleted) {
                    val error = IllegalStateException("朗读失败：DeepSeek 提前断开（$code $reason）")
                    finished.completeExceptionally(error)
                    audio.close(error)
                }
            }
        }

        val ws = try {
            client.newWebSocket(request(config), listener)
        } catch (e: Exception) {
            throw IllegalStateException("朗读失败：连不上 DeepSeek 语音（${e.message}）", e)
        }
        try {
            withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
                // 16 位采样必须按 2 字节对齐；万一一帧从半个采样处切开，先留到下一帧。
                var carry = ByteArray(0)
                suspend fun emit(chunk: ByteArray) {
                    val buf = if (carry.isEmpty()) chunk else carry + chunk
                    val even = buf.size - buf.size % 2
                    if (even > 0) {
                        val out = if (even == buf.size) buf else buf.copyOf(even)
                        pcm.write(out)
                        onPcm(out)
                    }
                    carry = if (even == buf.size) ByteArray(0) else buf.copyOfRange(even, buf.size)
                }

                val first = withTimeoutOrNull(FIRST_AUDIO_TIMEOUT_MS) { audio.receiveCatching().getOrNull() }
                if (first == null) {
                    // 连接已经报过错就把它抛出来；否则才是真的等超时。
                    runCatching { finished.await() }
                    throw IllegalStateException(
                        "朗读失败：DeepSeek 在 ${FIRST_AUDIO_TIMEOUT_MS / 1000}s 内没有返回音频",
                    )
                }
                emit(first)
                while (true) {
                    // 单段音频之间也别无限等：20 秒没有新帧就按中断处理，交回豆包。
                    val next = withTimeoutOrNull(CHUNK_TIMEOUT_MS) { audio.receiveCatching().getOrNull() }
                    if (next == null) {
                        if (!finished.isCompleted) {
                            throw IllegalStateException(
                                "朗读失败：DeepSeek 语音中断超过 ${CHUNK_TIMEOUT_MS / 1000}s",
                            )
                        }
                        break
                    }
                    emit(next)
                }
                finished.await()
            } ?: throw IllegalStateException("朗读失败：DeepSeek 流式合成超时")
        } finally {
            ws.cancel()
            socket.cancel()
        }
        val bytes = pcm.toByteArray()
        if (bytes.isEmpty()) throw IllegalStateException("朗读失败：DeepSeek 返回了空音频")
        Log.i("Lily", "tts: deepseek stream pcm=${bytes.size}B voice=${config.voice.ifBlank { "stella" }}")
        PcmStreamPlayer.wav(bytes)
    }

    private fun request(config: VoiceSettings): Request {
        val base = config.baseUrl.trim().trimEnd('/')
        val wsBase = when {
            base.startsWith("https://", ignoreCase = true) -> "wss://" + base.substring(8)
            base.startsWith("http://", ignoreCase = true) -> "ws://" + base.substring(7)
            else -> base
        }
        val voice = config.voice.ifBlank { "stella" }
        return Request.Builder()
            .url("$wsBase/v1/tools/tts?voice_id=$voice&format=pcm")
            .header("Authorization", "Bearer ${config.apiKey.trim()}")
            .build()
    }

    private fun textEvent(text: String): String = "{\"event\":\"text\",\"text\":${text.quoted()}}"

    /** 只认结束事件；其它文本消息返回 null。 */
    private fun finishCode(json: String): String? {
        if (!json.contains("\"finish\"")) return null
        return json.field("code")?.takeIf { it.isNotBlank() } ?: "service_error"
    }

    private fun finishMessage(json: String): String = json.field("message").orEmpty()
}
