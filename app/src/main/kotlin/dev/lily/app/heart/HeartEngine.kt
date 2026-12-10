package dev.lily.app.heart

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import java.time.Instant
import java.time.ZoneId
import kotlin.random.Random

/**
 * 三层叠加的心率状态机。
 *
 * B(t) = B0 + D(t) + W(t) + E
 * R(t) = B(t) + Σ A_i e^{-λ_i (t - t_i)}
 *
 * 内部全程浮点；[renderState] 只交出渲染参数。类本身不知道界面，
 * 也不知道「报数」这件事——它没有可以被直接展示的整数入口。
 */
class HeartEngine(
    initialState: HeartPersistedState = HeartPersistedState(),
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val random: Random = Random.Default,
    private val anomalies: AnomalyChances = AnomalyChances(),
) {
    /** 异常注入概率；测试里可以抬高到 1.0 强制触发。 */
    data class AnomalyChances(
        val doubleCount: Double = 0.005,
        val excitedDoubleCount: Double = 0.02,
        val offWrist: Double = 0.003,
        val motion: Double = 0.01,
    )

    private class Pulse(
        val amplitude: Double,
        val halfLifeMillis: Double,
        val at: Long,
    ) {
        fun valueAt(now: Long): Double {
            if (now <= at) return amplitude
            val elapsed = (now - at).toDouble()
            return amplitude * exp(-ln(2.0) * elapsed / halfLifeMillis)
        }
    }

    private val lock = Any()
    private var saved: HeartPersistedState = initialState

    /** 随机游走 W，限幅 ±4；只活在这台设备的内存里。 */
    private var w = 0.0
    private var filtered = 0.0
    private var initialized = false
    private var hasSampled = false
    private var lastSampleAt = 0L
    private var nextSampleAt = 0L

    /** 最近 8 秒的原始采样（4 秒一个，最多两条）。 */
    private val meanWindow = ArrayDeque<Double>()
    /** 最近 8 个采样，用来估 HRV。 */
    private val rawWindow = ArrayDeque<Double>()

    private val pulses = mutableListOf<Pulse>()

    private var doubleCountSamples = 0
    private var doubleCountOffset = 0.0
    private var motionSamples = 0
    private var motionOffset = 0.0
    private var offWristSamples = 0

    /** 注入一次对话脉冲；立即生效，之后只衰减。 */
    fun onImpulse(impulse: HeartImpulse, now: Long) {
        synchronized(lock) {
            advance(now)
            if (impulse.amplitude <= 0.0 || impulse.halfLifeSeconds <= 0.0) return
            pulses += Pulse(
                amplitude = impulse.amplitude,
                halfLifeMillis = impulse.halfLifeSeconds * 1000.0,
                at = now,
            )
        }
    }

    /** 当前渲染参数；每次调用会把引擎推进到 [now]。 */
    fun renderState(now: Long): HeartRenderState = synchronized(lock) {
        advance(now)
        val bpm = filtered.coerceAtLeast(MIN_RENDER_BPM)
        val phase = HeartShape.phase(now, bpm.toFloat())
        val period = HeartShape.periodSeconds(bpm.toFloat())
        HeartRenderState(
            bpm = bpm.toFloat(),
            e = saved.e.toFloat(),
            scale = HeartShape.scale(phase),
            hrv = hrv(now),
            phase = phase,
            periodSeconds = period,
            offWrist = offWristSamples > 0,
            excited = bpm >= EXCITED_BPM,
            tickSeconds = ((now % 600_000L) / 1000.0).toFloat(),
        )
    }

    /** 持久化状态的一份快照。 */
    fun state(): HeartPersistedState = synchronized(lock) { saved.copy() }

    /** 保存失败时回滚用。 */
    fun restore(state: HeartPersistedState) {
        synchronized(lock) { saved = state }
    }

    /** 7 天锁定期内返回 false。 */
    fun canWrite(now: Long): Boolean = synchronized(lock) { now >= saved.lockUntil }

    /**
     * 写入一次永久位移。
     *
     * 这里只做机械校验：锁定、限幅、保护线、同轴修复；
     * 「这件事算不算数」由 [HeartJudge] 在调用前决定。
     */
    fun applyShift(shift: Int, axis: String, now: Long, memory: EmotionMemory? = null): HeartShiftResult = synchronized(lock) {
        advance(now)
        val previous = saved.copy()
        if (now < saved.lockUntil) return HeartShiftResult.Rejected(HeartRejectReason.LOCKED)
        if (shift == 0) return HeartShiftResult.Rejected(HeartRejectReason.NO_CHANGE)

        val direction = if (shift > 0) 1 else -1
        val currentDirection = when {
            saved.e > 0.0 -> 1
            saved.e < 0.0 -> -1
            else -> 0
        }
        // 修复只认同类事件：想抵消旧位移时，轴必须和上次一致。
        if (currentDirection != 0 && currentDirection != direction) {
            val sameAxis = saved.lastAxis.isNotBlank() &&
                saved.lastAxis.equals(axis.trim(), ignoreCase = true)
            if (!sameAxis) return HeartShiftResult.Rejected(HeartRejectReason.DIFFERENT_AXIS)
        }

        val target = (saved.e + shift).coerceIn(E_MIN, E_MAX)
        if (target == saved.e) return HeartShiftResult.Rejected(HeartRejectReason.NO_CHANGE)

        // 保护线：写入后不能把 B(t) 压到 45 以下。脉冲不算在 B 里。
        val after = baseline(now) + (target - saved.e)
        if (after < MIN_BPM) return HeartShiftResult.Rejected(HeartRejectReason.LOWER_BOUND)

        // 情绪记忆与基线一起落盘：这件事算数，就把它为什么算数也留下来。
        val memories = if (memory == null) {
            saved.memories
        } else {
            (saved.memories + memory).takeLast(MAX_EMOTION_MEMORIES)
        }

        saved = saved.copy(
            e = target,
            lockUntil = now + LOCK_MILLIS,
            lastAxis = axis.trim().ifBlank { UNNAMED_AXIS },
            updatedAt = now,
            memories = memories,
        )
        HeartShiftResult.Applied(previous, saved.copy())
    }

    /** 测试与排障用：当前所有脉冲的合计（已封顶）。 */
    internal fun pulseTotal(now: Long): Double = synchronized(lock) {
        prunePulses(now)
        pulses.sumOf { it.valueAt(now) }.coerceAtMost(MAX_PULSE)
    }

    // —— 内部推进 ——

    private fun advance(now: Long) {
        if (!initialized) {
            initialized = true
            lastSampleAt = now
            nextSampleAt = now
            w = 0.0
            filtered = baseline(now)
        }
        // 很久没打开：随机游走回到 0，采样窗口清空，但不碰 E。
        if (now - lastSampleAt > RESET_GAP_MILLIS) {
            w = 0.0
            filtered = baseline(now)
            meanWindow.clear()
            rawWindow.clear()
            pulses.clear()
            doubleCountSamples = 0
            motionSamples = 0
            offWristSamples = 0
            hasSampled = false
            lastSampleAt = now
            nextSampleAt = now
            return
        }
        var guard = 0
        while (now >= nextSampleAt && guard++ < MAX_CATCH_UP) {
            sampleAt(nextSampleAt)
            nextSampleAt += SAMPLE_MILLIS
        }
    }

    private fun sampleAt(at: Long) {
        val dtMillis = (at - lastSampleAt).coerceAtLeast(1L)
        lastSampleAt = at
        val dtSeconds = dtMillis / 1000.0

        // OU：向 0 回拉 + 高斯扰动，限幅 ±4。
        w += -THETA * w * dtSeconds + SIGMA * sqrt(dtSeconds) * random.nextGaussian()
        w = w.coerceIn(-OU_LIMIT, OU_LIMIT)

        val excited = filtered >= EXCITED_BPM
        // 双倍计数：激动时概率更高；持续 2 个采样。
        if (doubleCountSamples > 0) {
            doubleCountSamples--
        } else {
            val chance = if (excited) anomalies.excitedDoubleCount else anomalies.doubleCount
            if (random.nextDouble() < chance) {
                doubleCountOffset = 35.0 + random.nextDouble() * 10.0
                doubleCountSamples = 2
            }
        }
        // 运动伪影：±12，持续 1~2 个采样。
        if (motionSamples > 0) {
            motionSamples--
        } else if (random.nextDouble() < anomalies.motion) {
            motionOffset = if (random.nextBoolean()) 12.0 else -12.0
            motionSamples = 2
        }
        // 脱腕：随机进入「空」状态；基线不清零。
        if (offWristSamples > 0) {
            offWristSamples--
        } else if (random.nextDouble() < anomalies.offWrist) {
            offWristSamples = 2
        }

        val raw = baseline(at) +
            pulseTotal(at) +
            (if (doubleCountSamples > 0) doubleCountOffset else 0.0) +
            (if (motionSamples > 0) motionOffset else 0.0)

        meanWindow.addLast(raw)
        while (meanWindow.size > MEAN_WINDOW) meanWindow.removeFirst()
        rawWindow.addLast(raw)
        while (rawWindow.size > HRV_WINDOW) rawWindow.removeFirst()

        // 最近 8 秒均值，再做时间常数 3 秒的一阶低通；第一条采样直接落位。
        val mean = meanWindow.average()
        if (!hasSampled) {
            filtered = mean
            hasSampled = true
        } else {
            val alpha = dtSeconds / (SMOOTH_TAU_SECONDS + dtSeconds)
            filtered += (mean - filtered) * alpha
        }
    }

    private fun prunePulses(now: Long) {
        pulses.removeAll { it.valueAt(now) < 0.05 }
    }

    private fun hrv(now: Long): Float {
        prunePulses(now)
        val pulseShare = (pulses.sumOf { it.valueAt(now) } / MAX_PULSE).coerceIn(0.0, 1.0)
        val spread = if (rawWindow.size < 2) {
            0.0
        } else {
            val mean = rawWindow.average()
            val variance = rawWindow.sumOf { (it - mean) * (it - mean) } / rawWindow.size
            (sqrt(variance) / 3.0).coerceIn(0.0, 1.0)
        }
        return maxOf(spread, pulseShare * 0.85).toFloat()
    }

    private fun baseline(now: Long): Double = B0 + rhythm(now) + w + saved.e

    private fun rhythm(now: Long): Double {
        val zoned = Instant.ofEpochMilli(now).atZone(zone)
        val hour = zoned.hour + zoned.minute / 60.0 + zoned.second / 3600.0
        return AMPLITUDE * sin(2.0 * PI * (hour - RHYTHM_PEAK_HOUR) / 24.0)
    }

    private fun Random.nextGaussian(): Double {
        // Box–Muller，避免依赖平台实现。
        var u1 = nextDouble()
        if (u1 < 1e-12) u1 = 1e-12
        val u2 = nextDouble()
        return sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * PI * u2)
    }

    companion object {
        /** 角色身份基线。 */
        const val B0 = 62.0
        const val AMPLITUDE = 6.0
        const val RHYTHM_PEAK_HOUR = 14.0

        const val THETA = 0.05
        const val SIGMA = 0.6
        const val OU_LIMIT = 4.0

        const val E_MIN = -12.0
        const val E_MAX = 15.0
        const val MIN_BPM = 45.0
        const val MAX_PULSE = 25.0
        const val LOCK_MILLIS = 7L * 24 * 60 * 60 * 1000

        const val SAMPLE_MILLIS = 4_000L
        const val MEAN_WINDOW = 2
        const val HRV_WINDOW = 8
        const val SMOOTH_TAU_SECONDS = 3.0

        const val EXCITED_BPM = 88.0
        const val MIN_RENDER_BPM = 35.0

        private const val RESET_GAP_MILLIS = 120_000L
        private const val MAX_CATCH_UP = 16
        private const val UNNAMED_AXIS = "unspecified"
    }
}
