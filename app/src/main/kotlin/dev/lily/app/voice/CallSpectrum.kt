package dev.lily.app.voice

/**
 * 通话声纹的本地频谱分析：把麦克风或播放端的 PCM16 转成 [BARS] 个 0..1 的频段能量。
 *
 * 不引入第三方 FFT，也不上传音频。每次取最近一段采样做 Hann 窗和基 2 FFT，
 * 频段按对数分布，低频到高频分别对应圆内从左到右的七根柱子；结果再做快速上升、
 * 慢速回落的平滑，避免相邻音频块让画面闪烁。
 *
 * 上行与下行各用一个实例；方法做了同步，允许音频线程和停止操作安全地共用。
 */
internal class CallSpectrum(
    private var sampleRateHz: Int,
    private val gain: Float = 3.2f,
) {
    private val fft = FloatArray(FFT_SIZE * 2)
    private val window = FloatArray(FFT_SIZE) { i ->
        // Hann 窗：减少截取整段音频时的频谱泄漏。
        (0.5 - 0.5 * kotlin.math.cos(2.0 * Math.PI * i / (FFT_SIZE - 1))).toFloat()
    }
    private val bands = FloatArray(BARS)
    private var pending = ShortArray(0)

    /** 喂入一段小端 PCM16；返回当前七频段。没有新样本时只让旧能量自然回落。 */
    @Synchronized
    fun analyze(bytes: ByteArray, length: Int = bytes.size): FloatArray {
        if (length < 2) return decay()
        val incoming = ShortArray(length / 2)
        var i = 0
        var out = 0
        while (out < incoming.size) {
            if (i + 1 >= length) break
            incoming[out++] = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort()
            i += 2
        }
        return analyzeSamples(incoming, out)
    }

    /** 系统 Visualizer 给的是 8 位无符号波形（128 为静音），走同一套频谱。 */
    @Synchronized
    fun analyzeUnsigned(waveform: ByteArray, waveformRateHz: Int = sampleRateHz): FloatArray {
        if (waveform.isEmpty()) return decay()
        val samples = ShortArray(waveform.size) { i ->
            (((waveform[i].toInt() and 0xFF) - 128) * 256).toShort()
        }
        // Visualizer 的采样率由音频会话决定，通常与 TTS 文件不同；
        // 临时按真实速率解释频段，算完立即恢复，实例仍只属于这一路播放。
        val actualRate = sampleRateHz
        sampleRateHz = waveformRateHz.coerceAtLeast(1)
        try {
            return analyzeSamples(samples, samples.size)
        } finally {
            sampleRateHz = actualRate
        }
    }

    /** 停止播放/静音时立即收住，不让上一段声音的柱子悬在画面上。 */
    @Synchronized
    fun reset() {
        pending = ShortArray(0)
        bands.fill(0f)
    }

    private fun analyzeSamples(samples: ShortArray, count: Int): FloatArray {
        if (count <= 0) return decay()
        val merged = ShortArray(pending.size + count)
        pending.copyInto(merged)
        samples.copyInto(merged, pending.size, 0, count)
        var start = maxOf(0, merged.size - FFT_SIZE)
        // 样本不够一帧时也能先显示变化：补零到 FFT_SIZE，保证说话开头就有反馈。
        java.util.Arrays.fill(fft, 0f)
        var n = 0
        while (start < merged.size && n < FFT_SIZE) {
            val sample = merged[start].toInt() / 32768f
            start++
            fft[n * 2] = sample * window[n]
            n++
        }
        pending = if (merged.size > FFT_SIZE) {
            merged.copyOfRange(merged.size - FFT_SIZE / 2, merged.size)
        } else {
            merged
        }
        fft(fft)
        val magnitudes = FloatArray(FFT_SIZE / 2)
        for (bin in 1 until FFT_SIZE / 2) {
            val real = fft[bin * 2]
            val imag = fft[bin * 2 + 1]
            magnitudes[bin] = kotlin.math.sqrt(real * real + imag * imag) / (FFT_SIZE / 2)
        }
        val hzPerBin = sampleRateHz.toFloat() / FFT_SIZE
        for (bar in 0 until BARS) {
            val low = bandEdges[bar].coerceAtLeast(hzPerBin)
            val high = bandEdges[bar + 1]
            val from = maxOf(1, (low / hzPerBin).toInt())
            val until = minOf(magnitudes.size - 1, kotlin.math.ceil((high / hzPerBin).toDouble()).toInt())
            var sum = 0f
            var peak = 0f
            var bins = 0
            for (bin in from..until) {
                val value = magnitudes[bin]
                sum += value * value
                if (value > peak) peak = value
                bins++
            }
            if (bins == 0) {
                // 高频段在低采样率下可能没有对应 bin，用相邻最高频能量的一半兜底，
                // 但不能因此凭空制造跳动；安静时仍为零。
                val fallback = magnitudes.getOrElse(magnitudes.size - 1) { 0f }
                sum = fallback * fallback * 0.25f
                peak = fallback * 0.5f
                bins = 1
            }
            val rms = kotlin.math.sqrt(sum / bins)
            // 语音的低频能量天然更强，高频适当提升，七根柱子才都看得见。
            val tilt = 1f + bar * 0.16f
            val target = (maxOf(rms * 1.8f, peak * 0.7f) * gain * tilt)
                .coerceIn(0f, 1f)
            val previous = bands[bar]
            bands[bar] = if (target > previous) {
                previous + (target - previous) * ATTACK
            } else {
                previous * RELEASE + target * (1f - RELEASE)
            }
        }
        return bands.copyOf()
    }

    private fun decay(): FloatArray {
        for (i in bands.indices) bands[i] *= SILENCE_RELEASE
        return bands.copyOf()
    }

    companion object {
        const val BARS = 7
        private const val FFT_SIZE = 512
        private const val ATTACK = 0.72f
        private const val RELEASE = 0.78f
        private const val SILENCE_RELEASE = 0.72f

        /** 约 80Hz–7.5kHz 的对数分段；16k 输入时最高段只取到奈奎斯特频率。 */
        private val bandEdges = floatArrayOf(
            80f, 180f, 320f, 520f, 800f, 1_250f, 2_200f, 7_500f,
        )

        /** 原地迭代基 2 Cooley–Tukey FFT；输入按 real/imag 交错存放。 */
        internal fun fft(data: FloatArray) {
            val n = data.size / 2
            var j = 0
            for (i in 1 until n) {
                var bit = n shr 1
                while (j and bit != 0) {
                    j = j xor bit
                    bit = bit shr 1
                }
                j = j or bit
                if (i < j) {
                    val real = data[i * 2]
                    val imag = data[i * 2 + 1]
                    data[i * 2] = data[j * 2]
                    data[i * 2 + 1] = data[j * 2 + 1]
                    data[j * 2] = real
                    data[j * 2 + 1] = imag
                }
            }
            var length = 2
            while (length <= n) {
                val angle = (-2.0 * Math.PI / length)
                val stepReal = kotlin.math.cos(angle).toFloat()
                val stepImag = kotlin.math.sin(angle).toFloat()
                var start = 0
                while (start < n) {
                    var wr = 1f
                    var wi = 0f
                    val half = length / 2
                    for (k in 0 until half) {
                        val even = (start + k) * 2
                        // data 按实部、虚部交错，所以相隔 half 个样本要乘 2。
                        val odd = even + half * 2
                        val tr = data[odd] * wr - data[odd + 1] * wi
                        val ti = data[odd] * wi + data[odd + 1] * wr
                        data[odd] = data[even] - tr
                        data[odd + 1] = data[even + 1] - ti
                        data[even] += tr
                        data[even + 1] += ti
                        val nextWr = wr * stepReal - wi * stepImag
                        wi = wr * stepImag + wi * stepReal
                        wr = nextWr
                    }
                    start += length
                }
                length *= 2
            }
        }
    }
}
