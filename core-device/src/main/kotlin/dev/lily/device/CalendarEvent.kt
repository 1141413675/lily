package dev.lily.device

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 一条日程。
 *
 * 只留角色真正用得上的字段——时间、标题、地点。
 * 参加者、描述、重复规则这些是给日历应用自己看的，不进角色的上下文。
 */
data class CalendarEvent(
    val id: String,
    val title: String,
    val location: String = "",
    val start: Instant,
    val end: Instant,
    val allDay: Boolean = false,

) {
    /** 给角色看的说法：「下午 3 点 开始会议」这样。 */
    fun describe(zone: ZoneId = ZoneId.systemDefault()): String {
        val startText = if (allDay) "全天" else timeText(start, zone)
        val endText = if (allDay) "" else "–${timeText(end, zone)}"
        return buildString {
            append(startText)
            if (endText.isNotEmpty()) append(endText)
            if (title.isNotBlank()) {
                if (isNotEmpty()) append(" ")
                append(title)
            }
            if (location.isNotBlank()) {
                if (isNotEmpty()) append(" · ")
                append(location)
            }
        }
    }

    private fun timeText(instant: Instant, zone: ZoneId): String {
        val local = instant.atZone(zone)
        val hour = local.hour
        val minute = local.minute
        return when {
            minute == 0 -> "${hour}点"
            else -> "${hour}点${minute}分"
        }
    }
}

/**
 * 一天的日程，以及从里面能看出的几件事。
 *
 * 角色关心的是「你接下来有事吗」「要迟到了吗」，不是日历本身——
 * 所以这里顺带算好冲突和临期。
 */
data class DaySchedule(
    val date: String,
    val events: List<CalendarEvent> = emptyList(),
    /**
     * 判断「正在进行」的基准时刻。
     *
     * 必须是参数而不是构造时算死——快照会放一会儿，
     * 「正在进行」是随时间变的，不该在读出来那一刻就定死。
     */
    val now: Instant = Instant.now(),
) {
    val ongoing: CalendarEvent? get() = events.firstOrNull { now in it.start..it.end }

    /** 接下来最近的那件（还没开始、离现在最近）。 */
    val next: CalendarEvent?
        get() = events.filter { it.start > now }.minByOrNull { it.start }

    /** 同一时间段撞了两件事。 */
    val conflicts: List<Pair<CalendarEvent, CalendarEvent>>
        get() {
            val out = mutableListOf<Pair<CalendarEvent, CalendarEvent>>()
            for (i in events.indices) {
                for (j in i + 1 until events.size) {
                    val a = events[i]
                    val b = events[j]
                    if (a.start < b.end && b.start < a.end) out += a to b
                }
            }
            return out
        }

    val isEmpty: Boolean get() = events.isEmpty()
}

/** 日历来源。不同系统实现不同，所以留成接口。 */
interface CalendarSource {
    /** 这台设备上能不能读日历（没授权、没有日历应用都算不能）。 */
    suspend fun available(): Boolean

    /** 读某天的日程。 */
    suspend fun read(date: LocalDate): DaySchedule
}
