package dev.lily.agent

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 设备本地时间与时段：提示词里的「现在几点」一律由这里生成，
 * 模型不得自行推断或编造（见 [RULES]）。后台调度也共享同一套时段划分。
 */
enum class DayPart(val label: String, val range: String) {
    DAWN("清晨", "5:00–8:59"),
    MORNING("上午", "9:00–11:59"),
    NOON("中午", "12:00–13:59"),
    AFTERNOON("下午", "14:00–17:59"),
    EVENING("傍晚", "18:00–19:59"),
    NIGHT("晚上", "20:00–22:59"),
    LATE_NIGHT("深夜", "23:00–4:59"),
}

object LocalTimeContext {
    private val display = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm EEE", Locale.SIMPLIFIED_CHINESE)

    /**
     * 时间常识约束：写进系统提示词或通话提示，不依赖模型自觉。
     *
     * 只留两条：允许直接说（否则模型会回避「不知道」）、不许自己推算；作息一致放进第二条。
     * 具体换算 reminder_set 的规矩属于工具，放在 [Prompts.nowSection] 里，不占这里的位置。
     */
    const val RULES = """- 被问「现在几点 / 今天周几 / 什么时段」时，直接用上面的时间回答，不要自己推算，不要回避，也不要复述这一行。
- 别问候错时段；作息写着在上班或已经睡了，就按那个状态说话，不假定用户所在时区。"""

    fun dayPart(hour: Int): DayPart = when (hour) {
        in 5..8 -> DayPart.DAWN
        in 9..11 -> DayPart.MORNING
        in 12..13 -> DayPart.NOON
        in 14..17 -> DayPart.AFTERNOON
        in 18..19 -> DayPart.EVENING
        in 20..22 -> DayPart.NIGHT
        else -> DayPart.LATE_NIGHT
    }

    /**
     * 压成一行的事实，例如
     * `2026-12-01 14:32 周一 · 下午（14:00–17:59） · 上次对话 3 小时前`。
     *
     * 不再写成多行散文：同一条事实只出现一次，位置由调用方决定。
     */
    fun describe(
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        lastInteractionMillis: Long? = null,
    ): String {
        val zoned: ZonedDateTime = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val part = dayPart(zoned.hour)
        val head = "${zoned.format(display)} · ${part.label}（${part.range}）"
        val gap = lastInteractionMillis?.takeIf { it > 0 }?.let { last ->
            " · 上次对话 ${gapText(nowMillis - last)}"
        }.orEmpty()
        return head + gap
    }

    /**
     * 请求层的时空坐标，插在本轮 user 内容最前面：
     * `[此刻 2026-12-01 14:32 周一 · 下午]`。
     *
     * 只进请求、不进历史、不上屏——调用方只改发送用的消息副本。
     */
    fun marker(
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String {
        val zoned: ZonedDateTime = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val part = dayPart(zoned.hour)
        return "[此刻 ${zoned.format(display)} · ${part.label}]"
    }

    /** 粗粒度间隔：刚刚 / N 分钟前 / N 小时前 / N 天前。 */
    fun gapText(millis: Long): String {
        val minutes = (millis / 60_000L).coerceAtLeast(0)
        return when {
            minutes < 1 -> "刚刚"
            minutes < 60 -> "$minutes 分钟前"
            minutes < 24 * 60 -> "${minutes / 60} 小时前"
            else -> "${minutes / (24 * 60)} 天前"
        }
    }
}
