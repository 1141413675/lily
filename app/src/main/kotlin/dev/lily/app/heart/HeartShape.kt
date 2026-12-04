package dev.lily.app.heart

import kotlin.math.sin

/**
 * 把心率变成形状参数。
 *
 * 这里只做纯计算，方便单测；不读取时钟，也不碰存储。
 */
object HeartShape {
    /** 收缩占 0.35、舒张占 0.65：不对称才像人。 */
    const val CONTRACTION_DUTY = 0.35f

    /** 收缩时的最大收幅。 */
    private const val CONTRACTION_DEPTH = 0.13f

    /** 一个周期的相位 0..1。 */
    fun phase(nowMillis: Long, bpm: Float): Float {
        val safe = bpm.coerceAtLeast(1f)
        val period = 60_000.0 / safe
        val within = (nowMillis % period.toLong()).toDouble() / period
        return within.toFloat().let { if (it < 0f) it + 1f else it }
    }

    /**
     * 收缩快、舒张慢的缩放曲线。
     *
     * 相位 0 开始收缩，0.35 到最小，之后慢慢回到 1。
     */
    fun scale(phase: Float): Float {
        val p = ((phase % 1f) + 1f) % 1f
        return if (p < CONTRACTION_DUTY) {
            val t = p / CONTRACTION_DUTY
            1f - CONTRACTION_DEPTH * easeOutCubic(t)
        } else {
            val t = (p - CONTRACTION_DUTY) / (1f - CONTRACTION_DUTY)
            (1f - CONTRACTION_DEPTH) + CONTRACTION_DEPTH * easeInOutCubic(t)
        }
    }

    /**
     * 颜色只映射 E，不映射瞬时值。
     *
     * E=0 时是偏红的基色；E>0 往暖橙偏，E<0 往冷紫偏，幅度 ±12°。
     */
    fun hue(e: Double): Float {
        val clamped = e.coerceIn(-12.0, 15.0)
        val shift = if (clamped >= 0) {
            clamped / 15.0 * 12.0
        } else {
            clamped / 12.0 * 12.0
        }.toFloat()
        val h = (360f + shift) % 360f
        return if (h < 0f) h + 360f else h
    }

    /**
     * 边缘抖动只由相位、真实时间和 HRV 决定，不取纯随机噪声。
     *
     * 抖动幅度随 HRV 增大；三个不同频率的谐波叠出「碎」的感觉。
     */
    fun edgeFactor(theta: Float, tickSeconds: Float, hrv: Float): Float {
        val amp = 0.012f + 0.05f * hrv.coerceIn(0f, 1f)
        val wave = 0.55f * sin(3f * theta + tickSeconds * 1.7f) +
            0.3f * sin(5f * theta - tickSeconds * 2.3f) +
            0.15f * sin(7f * theta + tickSeconds * 0.9f)
        return 1f + amp * wave
    }

    /** 半径使用同一个比例，方便界面和测试对齐。 */
    fun radius(base: Float, scale: Float, theta: Float, tickSeconds: Float, hrv: Float): Float =
        base * scale * edgeFactor(theta, tickSeconds, hrv)

    private fun easeOutCubic(t: Float): Float {
        val x = 1f - t.coerceIn(0f, 1f)
        return 1f - x * x * x
    }

    private fun easeInOutCubic(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return if (x < 0.5f) 4f * x * x * x else 1f - (-2f * x + 2f).let { it * it * it } / 2f
    }

    /** 仅用于文档式断言：一个完整周期是多少秒。 */
    fun periodSeconds(bpm: Float): Float = 60f / bpm.coerceAtLeast(1f)
}
