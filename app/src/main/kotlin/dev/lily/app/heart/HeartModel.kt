package dev.lily.app.heart

import kotlinx.serialization.Serializable

/**
 * 跨会话保留的那部分心率状态。
 *
 * 只有永久位移 [e]、写入锁和最近一次位移的轴需要落盘；
 * 随机游走、脉冲、采样窗口都是当下这一刻的事，重启就重新来。
 */
@Serializable
data class HeartPersistedState(
    /** 事件基线 E：初始 0，硬范围 [-12, +15]，不随时间回正。 */
    val e: Double = 0.0,
    /** 写入锁定到什么时候（毫秒时间戳）；期间任何事件都不能再写。 */
    val lockUntil: Long = 0L,
    /** 最近一次永久位移的轴；只有同轴事件才能修复它。 */
    val lastAxis: String = "",
    val updatedAt: Long = 0L,
)

/** 渲染层拿到的一切；没有整数 BPM 字段，也不允许界面把它拼成数字。 */
data class HeartRenderState(
    /** 平滑后的内部值，只用于驱动形状，不显示。 */
    val bpm: Float,
    val e: Float,
    /** 收缩—舒张的缩放系数，1 为原尺寸。 */
    val scale: Float,
    /** 0..1；越紧张抖得越碎。 */
    val hrv: Float,
    /** 0..1 的心跳相位。 */
    val phase: Float,
    val periodSeconds: Float,
    /** 脱腕：图形进入「空」状态，但基线不清零。 */
    val offWrist: Boolean,
    /** 激动状态（只影响异常注入概率）。 */
    val excited: Boolean,
    /** 用于让边缘抖动随真实时间缓慢变化，避免完全重复的纹理。 */
    val tickSeconds: Float,
)

enum class HeartImpulseKind {
    ORDINARY,
    SELF_REFERENCE,
    PRAISE,
    APOLOGY,
    STRONG,
}

/** 一次对话注入的瞬时脉冲。 */
data class HeartImpulse(
    val kind: HeartImpulseKind,
    val amplitude: Double,
    val halfLifeSeconds: Double,
)

/** AI 自己判定「这件事算不算数」之后给回的结论。 */
data class HeartVerdict(
    val counts: Boolean,
    val shift: Int,
    val axis: String,
)

/** 判定所需的最小上下文；不包含任何 BPM。 */
data class HeartJudgeRequest(
    val userText: String,
    val replyText: String,
    val characterName: String,
    val e: Double,
    val lastAxis: String,
)

sealed interface HeartShiftResult {
    data class Applied(
        val previous: HeartPersistedState,
        val current: HeartPersistedState,
    ) : HeartShiftResult

    data class Rejected(val reason: HeartRejectReason) : HeartShiftResult
}

enum class HeartRejectReason {
    /** 7 天锁定期内。 */
    LOCKED,

    /** 再往下会低于 45 BPM 的保护线。 */
    LOWER_BOUND,

    /** 想用不同轴的事件抵消旧位移。 */
    DIFFERENT_AXIS,

    /** 限幅之后没有实际变化。 */
    NO_CHANGE,
}
