package dev.lily.app.voice

import android.util.Log
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.text.TextPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 聊天语音气泡与通话朗读共用的分句合成：按标点切句，逐句请求，边合成边交给播放方。
 * 第一句的请求最先发出，后面的句子在当前句播放时已经在后台合成，所以首包只等一句。
 *
 * 一条回复只用一个表演指令（[TextPolicy.Speech.performance]），避免逐句换语气。
 */
class TtsEngine(private val api: VoiceApi = VoiceApi()) {

    /**
     * 逐句合成 [text] 并把每句的 mp3 交给 [onClip]（从 0 开始编号）。[onClip] 返回后播放下一句，
     * 生产端始终把后续句子提前送进缓冲。返回实际合成的句数。
     *
     * 抛出的异常是接口/网络错误；调用方负责降级成文字。
     */
    suspend fun stream(
        config: VoiceSettings,
        text: String,
        instruction: String = TextPolicy.Speech.performance(text),
        onClip: suspend (index: Int, bytes: ByteArray) -> Unit,
    ): Int = coroutineScope {
        val sentences = TextPolicy.Speech.sentences(TextPolicy.Speech.clean(text)).toMutableList()
        if (sentences.isEmpty()) return@coroutineScope 0
        // 明显在笑/自嘲时，第一句前加一次富文本标签；其余情况完全不写。
        if (TextPolicy.Speech.laughter(text)) sentences[0] = "[laughter]" + sentences[0]
        TextPolicy.Speech.directionLeak(instruction)?.let {
            Log.w(TAG, "tts: instruction still has direction wording <$it>")
        }
        // 一条回复共用一个 session：豆包 3.0 会据此保留多句之间的语气上下文。
        val sessionId = java.util.UUID.randomUUID().toString()
        val startedAt = System.nanoTime()
        var firstClipAt = 0L
        var failure: Throwable? = null
        val clips = Channel<ByteArray>(Channel.UNLIMITED)
        val producer = launch(Dispatchers.IO) {
            try {
                for (raw in sentences) {
                    // 出口校验：送去合成的正文只保留能念的话，指令措辞一句都不许混进来。
                    val sentence = TextPolicy.Speech.withoutDirection(raw)
                    if (sentence != raw) {
                        Log.w(TAG, "tts: stripped direction wording <${TextPolicy.Speech.directionLeak(raw)}> before synthesis")
                    }
                    if (!TextPolicy.Speech.readable(sentence)) continue
                    // 失败就一路抛上去由调用方说明，不在这里悄悄换别家。
                    val speech = api.speakDetailed(config, sentence, instruction, sessionId)
                    checkDuration(sentence, speech.bytes, config)
                    clips.send(speech.bytes)
                }
            } catch (e: CancellationException) {
                clips.close(e)
                throw e
            } catch (e: Exception) {
                // 记下来交给消费端重抛：只 close 通道会把失败吞掉，通话会变成无声但不报错。
                failure = e
                clips.close(e)
            } finally {
                clips.close()
            }
        }
        var count = 0
        try {
            for (bytes in clips) {
                if (count == 0) firstClipAt = System.nanoTime()
                onClip(count++, bytes)
            }
        } finally {
            clips.cancel()
            producer.cancel()
            val total = (System.nanoTime() - startedAt) / 1_000_000
            val first = if (firstClipAt == 0L) total else (firstClipAt - startedAt) / 1_000_000
            Log.i(TAG, "tts: sentences=${sentences.size} first=${first}ms total=${total}ms chars=${TextPolicy.Speech.clean(text).length}")
        }
        producer.join()
        failure?.let { throw it }
        count
    }

    /**
     * DeepSeek 专用：整条回复送进 WebSocket，收到 PCM 就交给 [onPcm]，不按句切。
     * 返回整段 WAV，供语音气泡落盘；通话里只播不存。
     */
    suspend fun streamPcm(
        config: VoiceSettings,
        text: String,
        onPcm: suspend (ByteArray) -> Unit,
    ): ByteArray {
        val clean = TextPolicy.Speech.withoutDirection(TextPolicy.Speech.clean(text))
        if (!TextPolicy.Speech.readable(clean)) return PcmStreamPlayer.wav(ByteArray(0))
        return when (config.vendor) {
            dev.lily.app.settings.VoiceVendor.DEEPSEEK -> DeepSeekTtsStream.stream(config, clean, onPcm)
            dev.lily.app.settings.VoiceVendor.DOUBAO3 -> api.speakPcm(
                config,
                clean,
                instruction = TextPolicy.Speech.performance(text),
                onPcm = onPcm,
            )
            else -> throw IllegalStateException("${config.vendor.displayName} 不支持流式 PCM 朗读")
        }
    }

    /**
     * 出口异常检测：一段音频的时长明显长于这句正文的预估，通常意味着模型把指令或额外内容也念了。
     * 只记日志并打上 `tts anomaly` 标记，不打断播放，方便从日志里定位漏念的指令。
     */
    private fun checkDuration(sentence: String, bytes: ByteArray, config: VoiceSettings) {
        val chars = sentence.count { it.isLetterOrDigit() }
        val expected = TextPolicy.Speech.expectedSpeechMs(chars, config.speed)
        val actual = AudioStore.mp3DurationMs(bytes)
        if (actual > 0 && actual > expected * 2 + 1_500) {
            Log.w(TAG, "tts anomaly: clip=${actual}ms expected=${expected}ms chars=$chars text=<${sentence.take(30)}>")
        }
    }

    private companion object {
        const val TAG = "Lily"
    }
}
