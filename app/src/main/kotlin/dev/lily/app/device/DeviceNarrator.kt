package dev.lily.app.device

import dev.lily.device.CalendarEvent
import dev.lily.device.DaySchedule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 把日程与播放状态说成角色能直接用的话。
 *
 * 角色不想要「2026-11-29T15:00:00Z」这种原始数据，也不想要表格——
 * 角色想要「你三点有个会」和「你在听周杰伦」。
 */
object DeviceNarrator {

    /** 注入给 agent 的日程小节。 */
    fun scheduleSection(schedule: DaySchedule): String {
        if (schedule.isEmpty) return ""
        val zone = ZoneId.systemDefault()
        return buildString {
            append("## 用户的日程")
            schedule.ongoing?.let {
                append("\n- 正在进行：").append(it.describe(zone))
            }
            schedule.next?.let {
                append("\n- 接下来：").append(it.describe(zone))
            }
            schedule.events.filter { it != schedule.ongoing && it != schedule.next }
                .take(4)
                .forEach { append("\n- ").append(it.describe(zone)) }
            val conflicts = schedule.conflicts
            if (conflicts.isNotEmpty()) {
                val (a, b) = conflicts.first()
                append("\n- 有冲突：")
                    .append(a.title.ifBlank { "一个安排" })
                    .append(" 和 ")
                    .append(b.title.ifBlank { "另一个安排" })
                    .append(" 时间撞了")
            }
        }
    }

    /** 查日程工具的返回值：一句话或一段话。 */
    fun scheduleAnswer(scope: String, schedule: DaySchedule): String {
        val zone = ZoneId.systemDefault()
        if (schedule.isEmpty) {
            return when (scope) {
                "tomorrow" -> "明天没有安排。"
                "week" -> "接下来七天没有安排。"
                else -> "今天没有安排。"
            }
        }
        val lines = schedule.events.map { it.describe(zone) }
        val head = when (scope) {
            "tomorrow" -> "明天有 ${lines.size} 件事："
            "week" -> "接下来几天有这些安排："
            else -> "今天有 ${lines.size} 件事："
        }
        val conflict = schedule.conflicts.firstOrNull()?.let { (a, b) ->
            "\n其中「${a.title.ifBlank { "一个安排" }}」和「${b.title.ifBlank { "另一个安排" }}」时间撞了。"
        }.orEmpty()
        return head + lines.joinToString("；") + conflict
    }

    /** 注入给 agent 的「现在在放什么」小节。 */
    fun nowPlayingSection(title: String, artist: String, playing: Boolean): String {
        if (title.isBlank()) return ""
        val who = artist.ifBlank { "不知道是谁" }
        val state = if (playing) "正在放" else "暂停着"
        return "## 用户在听的歌\n- $state「$title」（$who）"
    }
}
