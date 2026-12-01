package dev.lily.app.relationship

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** 一个值得回头看的日子：第 N 天或相识周年。 */
data class Milestone(
    val key: String,
    val label: String,
    val days: Int,
    val date: LocalDate,
)

/**
 * 关系里的里程碑：只给出少数几个真正会被记住的日子，不按周报堆数量。
 *
 * 天数锚点 7 / 30 / 100 / 520 / 1000；周年按日历上的同一天算（[LocalDate.plusYears]），
 * 不用 365 天推——闰年才不会让「一周年」提前一天。
 */
object Milestones {

    private val dayAnchors = listOf(7, 30, 100, 520, 1000)

    private const val YEAR_LABELS = "一二三四五"

    private const val MAX_YEARS = 5

    fun parseSince(text: String?): LocalDate? = Dates.parse(text)

    fun daysKnown(since: LocalDate, today: LocalDate): Int =
        (ChronoUnit.DAYS.between(since, today).toInt() + 1).coerceAtLeast(1)

    /** 已经到过的日子，按时间正序。 */
    fun reached(since: LocalDate, today: LocalDate): List<Milestone> =
        all(since).filter { !it.date.isAfter(today) }

    /** 下一个还没到的日子；五个年头都过了就返回 null。 */
    fun next(since: LocalDate, today: LocalDate): Milestone? =
        all(since).firstOrNull { it.date.isAfter(today) }

    fun reachedFrom(since: String?, today: LocalDate): List<Milestone> =
        parseSince(since)?.let { reached(it, today) }.orEmpty()

    fun nextFrom(since: String?, today: LocalDate): Milestone? =
        parseSince(since)?.let { next(it, today) }

    fun all(since: LocalDate): List<Milestone> {
        val days = dayAnchors.map { count ->
            Milestone(
                key = "day-$count",
                label = "第 $count 天",
                days = count,
                date = since.plusDays((count - 1).toLong()),
            )
        }
        val years = (1..MAX_YEARS).map { year ->
            val date = since.plusYears(year.toLong())
            Milestone(
                key = "year-$year",
                label = "${YEAR_LABELS[year - 1]}周年",
                days = daysKnown(since, date),
                date = date,
            )
        }
        return (days + years).sortedBy { it.date }
    }

    /** 距这一天还有几天；当天算 0。 */
    fun daysUntil(milestone: Milestone, today: LocalDate): Int =
        ChronoUnit.DAYS.between(today, milestone.date).toInt().coerceAtLeast(0)
}
