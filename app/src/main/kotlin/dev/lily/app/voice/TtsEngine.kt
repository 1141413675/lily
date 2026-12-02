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
        fallback: VoiceSettings? = null,
        onClip: suspend (index: Int, bytes: ByteArray) -> Unit,
    ): Int = coroutineScope {
        val sentences = TextPolicy.Speech.sentences(TextPolicy.Speech.clean(text)).toMutableList()
        if (sentences.isEmpty()) return@coroutineScope 0
        // 明显在笑/自嘲时，第一句前加一次富文本标签；其余情况完全不写。
        if (TextPolicy.Speech.laughter(text)) sentences[0] = "[laughter]" + sentences[0]
        TextPolicy.Speech.directionLeak(instruction)?.let {
            Log.w(TAG, "tts: instruction still has direction wording <$it>")
        }
        val startedAt = System.nanoTime()
        var firstClipAt = 0L
        var failure: Throwable? = null
        val clips = Channel<ByteArray>(Channel.UNLIMITED)
        val producer = launch(Dispatchers.IO) {
            // 主引擎失败一次后，整条回复都改用回落的那家，避免每句都先撞一次失败再重试。
            var active = config
            var alt = fallback
            try {
                for (raw in sentences) {
                    // 出口校验：送去合成的正文只保留能念的话，指令措辞一句都不许混进来。
                    val sentence = TextPolicy.Speech.withoutDirection(raw)
                    if (sentence != raw) {
                        Log.w(TAG, "tts: stripped direction wording <${TextPolicy.Speech.directionLeak(raw)}> before synthesis")
                    }
                    if (!TextPolicy.Speech.readable(sentence)) continue
                    // 豆包 3.0 单句失败时回落 2.0，2.0 再失败退硅基，避免整通电话静音；
                    // 都失败才向上抛。
                    val speech = api.speakDetailed(active, sentence, instruction, alt)
                    if (speech.fellBack) {
                        Log.w(TAG, "tts: 从 ${active.vendor.displayName} 回落到 ${speech.config.vendor.displayName}，本条回复继续用它")
                        active = speech.config
                        alt = null
                    }
                    checkDuration(sentence, speech.bytes, active)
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
            Log.i(TAG, "tts: sentences=${sentences.size} first=${first}ms played=${total}ms chars=${TextPolicy.Speech.clean(text).length}")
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
        return DeepSeekTtsStream.stream(config, clean, onPcm)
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
