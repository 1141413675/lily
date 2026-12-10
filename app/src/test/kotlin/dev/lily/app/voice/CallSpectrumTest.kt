package dev.lily.app.voice

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CallSpectrumTest {

    @Test
    fun `fft of constant signal only has dc bin`() {
        val data = FloatArray(16 * 2)
        for (i in 0 until 16) data[i * 2] = 1f
        CallSpectrum.fft(data)
        assertEquals(16f, data[0], 0.001f)
        for (bin in 1 until 16) {
            assertEquals(0f, data[bin * 2], 0.01f, "bin $bin real")
            assertEquals(0f, data[bin * 2 + 1], 0.01f, "bin $bin imag")
        }
    }

    @Test
    fun `silence produces flat zero bars`() {
        val spectrum = CallSpectrum(16_000)
        val bars = spectrum.analyze(ByteArray(1_024))
        assertEquals(CallSpectrum.BARS, bars.size)
        assertTrue(bars.all { it == 0f })
    }

    @Test
    fun `low and high tones land in different bands`() {
        val low = CallSpectrum(16_000)
        val high = CallSpectrum(16_000)
        var lowBars = FloatArray(0)
        var highBars = FloatArray(0)
        repeat(4) {
            lowBars = low.analyze(tone(250.0))
            highBars = high.analyze(tone(3_000.0))
        }
        assertTrue(lowBars[1] > lowBars[6], "低频应落在第 2 段：${lowBars.joinToString()}")
        assertTrue(highBars[6] > highBars[1], "高频应落在最后一段：${highBars.joinToString()}")
        assertTrue(lowBars[1] > 0.05f)
        assertTrue(highBars[6] > 0.05f)
    }

    private fun tone(frequency: Double, sampleRate: Int = 16_000, samples: Int = 1_024): ByteArray {
        val bytes = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val value = (sin(2.0 * PI * frequency * i / sampleRate) * 12_000).toInt()
            bytes[i * 2] = (value and 0xFF).toByte()
            bytes[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return bytes
    }
}
