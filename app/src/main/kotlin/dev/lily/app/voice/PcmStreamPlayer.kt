package dev.lily.app.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.ByteArrayOutputStream

/**
 * 流式朗读的最小播放器：DeepSeek 的 WebSocket 一段段给 PCM，这里就一段段写进 AudioTrack。
 *
 * 不走 MediaPlayer 的「一首完整音频」模型，否则必须等整段合成完才能播，
 * 或者把流硬切成小文件、句间留出明显空隙。
 *
 * 格式固定为 DeepSeek 的默认输出：24 kHz、16 位、单声道；换采样率时两处一起改。
 */
internal class PcmStreamPlayer(
    private val sampleRate: Int = SAMPLE_RATE,
    /** 通话用通信路径（回声消除才有参考）；聊天气泡按媒体播放。 */
    private val usage: Int = AudioAttributes.USAGE_VOICE_COMMUNICATION,
) {

    private var track: AudioTrack? = null
    /** 写进播放器的 PCM 总量，用于判断这次流式到底有没有出声。 */
    var written = 0L
        private set

    fun start(): Boolean {
        stop()
        val min = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (min <= 0) return false
        val created = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(usage)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(min * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            return false
        }
        return try {
            created.play()
            track = created
            true
        } catch (e: Exception) {
            created.release()
            false
        }
    }

    /** 阻塞写入一段 PCM；播放器已停时返回 false。 */
    fun write(bytes: ByteArray): Boolean {
        val t = track ?: return false
        var offset = 0
        while (offset < bytes.size) {
            val n = t.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_BLOCKING)
            if (n <= 0) return false
            offset += n
        }
        written += bytes.size
        return true
    }

    fun stop() {
        val t = track ?: return
        track = null
        // 先 stop 再 release：直接 release 会把还没播完的缓冲一起丢掉。
        runCatching { if (t.playState == AudioTrack.PLAYSTATE_PLAYING) t.stop() }
        runCatching { t.release() }
    }

    companion object {
        const val SAMPLE_RATE = 24_000

        /** 把裸 PCM 包成 WAV，供语音气泡落盘与回放。 */
        fun wav(pcm: ByteArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
            val out = ByteArrayOutputStream(pcm.size + 44)
            fun le32(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
                out.write((value shr 16) and 0xFF)
                out.write((value shr 24) and 0xFF)
            }
            fun le16(value: Int) {
                out.write(value and 0xFF)
                out.write((value shr 8) and 0xFF)
            }
            out.write("RIFF".toByteArray(Charsets.US_ASCII))
            le32(36 + pcm.size)
            out.write("WAVE".toByteArray(Charsets.US_ASCII))
            out.write("fmt ".toByteArray(Charsets.US_ASCII))
            le32(16)          // fmt 块长度
            le16(1)           // PCM
            le16(1)           // 单声道
            le32(sampleRate)
            le32(sampleRate * 2) // 字节率 = 采样率 * 声道 * 位深/8
            le16(2)           // 块对齐
            le16(16)          // 位深
            out.write("data".toByteArray(Charsets.US_ASCII))
            le32(pcm.size)
            out.write(pcm)
            return out.toByteArray()
        }

        /** 读一小段 PCM 的响度，用于通话页的波形。 */
        fun level(bytes: ByteArray): Float {
            if (bytes.size < 2) return 0f
            var sum = 0.0
            var count = 0
            var i = 0
            while (i + 1 < bytes.size) {
                val sample = ((bytes[i + 1].toInt() shl 8) or (bytes[i].toInt() and 0xFF)).toShort().toInt()
                sum += sample.toDouble() * sample
                count++
                i += 2
            }
            if (count == 0) return 0f
            val rms = kotlin.math.sqrt(sum / count) / Short.MAX_VALUE
            return (rms * 3.0).coerceIn(0.0, 1.0).toFloat()
        }
    }
}
