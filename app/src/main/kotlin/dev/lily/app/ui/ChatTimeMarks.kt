package dev.lily.app.ui

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 某一行气泡上方要标的字：换天标日期，隔久了标时间，两样都可能缺。 */
internal data class ChatTimeMark(val day: String? = null, val time: String? = null) {
    val isEmpty: Boolean get() = day == null && time == null
}

private val clockFormat: DateTimeFormatter = DateTimeFormatter.ofPattern("H:mm")

/**
 * 聊天页每一行要不要带日期分隔 / 时间戳。
 *
 * 规则跟主流 IM 一致：换天插一条日期；同一天里只在跟前一条隔了 [gapMs] 以上时补一次时间，
 * 连着说的几句不逐条标。早期的消息没有存时间（at=0），那就什么都不标——
 * 不按加载时刻编一个出来。
 */
internal fun chatTimeMarks(
    rows: List<TimelineRow>,
    now: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
    gapMs: Long = 5 * 60 * 1000L,
): Map<Int, ChatTimeMark> {
    if (rows.isEmpty()) return emptyMap()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val marks = HashMap<Int, ChatTimeMark>()
    var prev = 0L

    rows.forEachIndexed { index, row ->
        // 过程展示夹在消息中间，既不标时间，也不该把上一条的时间打断。
        if (row is TimelineRow.Process) return@forEachIndexed
        val at = when (row) {
            is TimelineRow.Message -> row.item.at
            // 钱的卡片自带时间显示，不参与这里的分组。
            is TimelineRow.Process -> 0L
        }
        if (at <= 0L) {
            prev = 0L
            return@forEachIndexed
        }
        val moment = Instant.ofEpochMilli(at).atZone(zone)
        val date = moment.toLocalDate()
        val prevDate = if (prev > 0L) Instant.ofEpochMilli(prev).atZone(zone).toLocalDate() else null
        val newDay = prevDate != date
        val longGap = prev > 0L && at - prev >= gapMs
        val mark = ChatTimeMark(
            day = if (newDay) dayLabel(date, today) else null,
            time = if (newDay || longGap) moment.format(clockFormat) else null,
        )
        // 连着说话的几句不带标记，表里也不留空条目。
        if (!mark.isEmpty) marks[index] = mark
        prev = at
    }
    return marks
}

/** 今年的日期省掉年份；跨年才写全，免得“12月11日”看不出是哪一年。 */
private fun dayLabel(date: LocalDate, today: LocalDate): String = when {
    date == today -> "今天"
    date == today.minusDays(1) -> "昨天"
    date.year == today.year -> "${date.monthValue}月${date.dayOfMonth}日"
    else -> "${date.year}年${date.monthValue}月${date.dayOfMonth}日"
}