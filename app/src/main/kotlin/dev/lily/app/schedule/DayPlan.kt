package dev.lily.app.schedule

import dev.lily.app.life.LifeClock
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 回音一天里的六个时段。不按小时排满：每个时段只说一件事，够角色聊天时知道「现在是哪一段、在做什么」。
 *
 * 深夜并入 [NIGHT]；具体是醒着还是睡着由作息那一层的起床/睡觉时间判定，不靠时段硬编码。
 */
@Serializable
enum class SchedulePart(val label: String) {
    DAWN("清晨"),
    MORNING("上午"),
    NOON("中午"),
    AFTERNOON("下午"),
    EVENING("傍晚"),
    NIGHT("夜晚");

    companion object {
        /** 设备本地钟点落到哪个时段：5–8 清晨，20–4 夜晚。 */
        fun at(hour: Int): SchedulePart = when (hour) {
            in 5..8 -> DAWN
            in 9..11 -> MORNING
            in 12..13 -> NOON
            in 14..17 -> AFTERNOON
            in 18..19 -> EVENING
            else -> NIGHT
        }

        /** 模型可能写中文时段名，也可能写枚举名；都收，认不出就跳过这一条。 */
        fun of(raw: String): SchedulePart? {
            val text = raw.trim()
            if (text.isEmpty()) return null
            return entries.firstOrNull { it.label == text }
                ?: entries.firstOrNull { it.name.equals(text, ignoreCase = true) }
        }

        /** 下一个时段从几点开始：5/9/12/14/18/20；深夜跨零点，下一次是清晨五点。 */
        private val BOUNDARY_HOURS = listOf(5, 9, 12, 14, 18, 20)

        /**
         * [now] 之后的下一个时段边界。
         *
         * 只回答「什么时候可能翻篇」，不代表到点就要开口；是否开口仍由情境与回音自己决定。
         */
        fun nextBoundaryAt(now: Long, zone: ZoneId): Long {
            val at = Instant.ofEpochMilli(now).atZone(zone)
            val nextHour = BOUNDARY_HOURS.firstOrNull { it > at.hour }
            val target = if (nextHour != null) {
                at.toLocalDate().atTime(nextHour, 0)
            } else {
                at.toLocalDate().plusDays(1).atTime(BOUNDARY_HOURS.first(), 0)
            }
            return target.atZone(zone).toInstant().toEpochMilli()
        }
    }
}

/** 一个时段回音在做什么。 */
@Serializable
data class DayBlock(
    val part: SchedulePart,
    val doing: String,
)

/**
 * 回音给自己排的一天：起床、睡觉时间 + 六个时段各一句。
 *
 * 只按天存一份，惰性生成；生成失败时 [status] 是 [STATUS_FAILED]，[blocks] 为空——
 * 读取方据此说「不知道」，而不是拿一份默认日程顶上。
 */
@Serializable
data class DayPlan(
    /** 本地日期 `yyyy-MM-dd`。 */
    val date: String,
    /** `HH:mm`；空表示模型没给出可解析的时间。 */
    val wakeAt: String = "",
    /** `HH:mm`；早于起床时间按跨夜算。 */
    val sleepAt: String = "",
    val blocks: List<DayBlock> = emptyList(),
    val generatedAt: Long = 0L,
    /** [STATUS_READY] 或 [STATUS_FAILED]。 */
    val status: String = STATUS_READY,
    /** 生成失败时的原因；成功时为空。 */
    val error: String? = null,
    /** 时段内活动更新的尝试次数；每天最多两次，避免反复调用模型。 */
    val activityRevisionAttempts: Int = 0,
    /** 上次尝试更新活动的时间。 */
    val activityRevisedAt: Long = 0L,
) {
    val isReady: Boolean get() = status == STATUS_READY

    /** 有内容才算可用；失败记录和空日程都当「不知道」。 */
    val isUsable: Boolean get() = isReady && blocks.isNotEmpty()

    fun block(part: SchedulePart): DayBlock? = blocks.firstOrNull { it.part == part }

    /**
     * 此刻是否处于睡眠时段。
     *
     * 返回 null 表示起床或睡觉时间缺失/无法解析，老老实实说不知道，不猜回音醒着。
     * 起床晚于睡觉（夜班）时睡眠区间跨夜。
     */
    fun isAsleep(time: LocalTime): Boolean? {
        val wake = LifeClock.parseTime(wakeAt) ?: return null
        val sleep = LifeClock.parseTime(sleepAt) ?: return null
        if (wake == sleep) return null
        return if (wake < sleep) {
            time < wake || time >= sleep
        } else {
            time >= sleep && time < wake
        }
    }

    companion object {
        const val STATUS_READY = "ready"
        const val STATUS_FAILED = "failed"
    }
}

/** 给定一刻的查询结果。 */
data class ScheduleNow(
    val part: SchedulePart,
    /** 这个时段在做什么；睡着或没安排时为 null。 */
    val doing: String?,
    /** 是否醒着；作息未知时为 null。 */
    val awake: Boolean?,
)

/** 睡眠时段收到用户消息的「被叫醒」信号；回不回由上层决定，不在这里实现。 */
data class WakeSignal(
    val atMillis: Long,
    /** 回音原本的睡觉时间 `HH:mm`；未知时为空串。 */
    val sleepAt: String,
    val line: String,
)

/**
 * 读取日程文案的纯逻辑：查询此刻、生成注入小节、判定被叫醒。
 *
 * 不读写文件、不调模型，方便单测；所有「不知道」都返回空串或 null。
 */
object DayPlanText {

    private const val HEADER = "## 你今天的作息与安排（你自己定的，只作语气参考，不要逐条复述）"

    /** 给定时间返回当前时段、在做什么、是否醒着；日程不可用就返回 null。 */
    fun now(plan: DayPlan?, atMillis: Long, zone: ZoneId): ScheduleNow? {
        if (plan == null || !plan.isUsable) return null
        val at = Instant.ofEpochMilli(atMillis).atZone(zone)
        val part = SchedulePart.at(at.hour)
        val asleep = plan.isAsleep(at.toLocalTime())
        val doing = plan.block(part)?.doing?.trim()?.takeIf { it.isNotEmpty() && asleep != true }
        return ScheduleNow(part = part, doing = doing, awake = asleep?.not())
    }

    /**
     * 注入回音的上下文：一行作息 + 此刻在做什么，或「这个点本来已经睡了」。
     * 不可用时返回空串，不占提示词位置，也不编造。
     */
    fun promptLine(plan: DayPlan?, atMillis: Long, zone: ZoneId): String {
        val moment = now(plan, atMillis, zone) ?: return ""
        val lines = buildList {
            routineLine(plan)?.let { add(it) }
            when (moment.awake) {
                true -> add(
                    moment.doing?.let { "此刻（${moment.part.label}）：$it。" }
                        ?: "此刻是${moment.part.label}。",
                )

                false -> wakeSignal(plan, atMillis, zone)?.line?.let { add(it) }
                null -> moment.doing?.let { add("此刻（${moment.part.label}）：$it。") }
            }
        }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return ""
        return buildString {
            append(HEADER)
            lines.forEach { append("\n- ").append(it) }
        }
    }

    /** 睡眠时段才有信号；醒着或作息未知时返回 null。 */
    fun wakeSignal(plan: DayPlan?, atMillis: Long, zone: ZoneId): WakeSignal? {
        if (plan == null || !plan.isUsable) return null
        val at = Instant.ofEpochMilli(atMillis).atZone(zone)
        if (plan.isAsleep(at.toLocalTime()) != true) return null
        val sleep = plan.sleepAt.trim()
        val suffix = if (sleep.isEmpty()) "" else "（$sleep 睡的）"
        return WakeSignal(
            atMillis = atMillis,
            sleepAt = sleep,
            line = "这个点你本来已经睡了$suffix，是被用户的消息叫醒的。",
        )
    }

    private fun routineLine(plan: DayPlan?): String? {
        if (plan == null) return null
        val wake = LifeClock.parseTime(plan.wakeAt)
        val sleep = LifeClock.parseTime(plan.sleepAt)
        return when {
            wake != null && sleep != null -> "今天 %02d:%02d 起床、%02d:%02d 睡觉。".format(
                wake.hour, wake.minute, sleep.hour, sleep.minute,
            )

            wake != null -> "今天 %02d:%02d 起床。".format(wake.hour, wake.minute)
            sleep != null -> "今天 %02d:%02d 睡觉。".format(sleep.hour, sleep.minute)
            else -> null
        }
    }
}
