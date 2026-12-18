package dev.lily.app.heart

import kotlinx.serialization.Serializable

/**
 * 跨会话保留的那部分心率状态。
 *
 * 只有永久位移 [e]、写入锁和最近一次位移的轴需要落盘；
 * 随机游走、脉冲、采样窗口都是当下这一刻的事，重启就重新来。
 */
/**
 * 一次「真正落进身体里」的情绪记忆：不只记基线往哪边偏了多少，还记下
 * 是因为什么事、往哪个方向。这样同轴事件可以不断加深，也不随写入锁归零。
 */
@Serializable
data class EmotionMemory(
    /** 同类事件复用的短标签，与永久位移的轴一致（如「被看见」「被辜负」）。 */
    val axis: String,
    /** "warm" 或 "cold"，与位移方向一致。 */
    val direction: String,
    /** 到底发生了什么：对方那句话的截短要点。 */
    val note: String,
    val at: Long,
)

@Serializable
data class HeartPersistedState(
    /** 事件基线 E：初始 0，硬范围 [-12, +15]，不随时间回正。 */
    val e: Double = 0.0,
    /** 写入锁定到什么时候（毫秒时间戳）；期间任何事件都不能再写。 */
    val lockUntil: Long = 0L,
    /** 最近一次永久位移的轴；只有同轴事件才能修复它。 */
    val lastAxis: String = "",
    val updatedAt: Long = 0L,
    /** 留下来的情绪记忆，按时间追加，最多 [MAX_EMOTION_MEMORIES] 条。 */
    val memories: List<EmotionMemory> = emptyList(),
)

/** 情绪记忆最多保留多少条；超出后丢最早的那条。 */
const val MAX_EMOTION_MEMORIES = 30

/** 印象摘要里最多并列几个不同的轴，避免提示词被挤爆。 */
const val MAX_IMPRESSION_AXES = 5

/**
 * 从情绪记忆拼出「回音怎么看你」的一段话，供提示词注入。
 *
 * 按轴聚合冷暖方向与次数，只取最近几个轴；没有记忆时返回空串。
 */
fun HeartPersistedState.impressionText(): String {
    if (memories.isEmpty()) return ""
    data class Entry(val axis: String, val warm: Int, val cold: Int, val lastAt: Long)
    val entries = memories
        .groupBy { it.axis.trim().ifBlank { "unspecified" } }
        .map { (axis, items) ->
            Entry(
                axis = axis,
                warm = items.count { it.direction == "warm" },
                cold = items.count { it.direction == "cold" },
                lastAt = items.maxOf { it.at },
            )
        }
        .sortedByDescending { it.lastAt }
        .take(MAX_IMPRESSION_AXES)
    if (entries.isEmpty()) return ""
    val parts = entries.joinToString("；") { entry ->
        buildString {
            append("「").append(entry.axis).append("」")
            if (entry.warm > 0) append("暖").append(entry.warm)
            if (entry.cold > 0) append("冷").append(entry.cold)
        }
    }
    return "回音心里对你留下的印象痕迹：" + parts + "。"
}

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
