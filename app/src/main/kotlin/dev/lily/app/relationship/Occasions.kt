package dev.lily.app.relationship

import java.time.LocalDate
import java.time.MonthDay

/**
 * 一年一次的节点：角色生日、你生日、相识纪念日。
 *
 * 只做日期判断，不存「今年发过没有」——那份账在 [Relationship.lastOccasionOn]，
 * 这样即使闹钟重复触发，同一天也只会开口一次。
 */
object Occasions {

    fun today(
        today: LocalDate,
        herBirthday: MonthDay?,
        myBirthday: MonthDay?,
        since: LocalDate?,
    ): List<ProactiveTrigger.Occasion> = buildList {
        val monthDay = MonthDay.from(today)
        if (herBirthday != null && herBirthday == monthDay) {
            add(ProactiveTrigger.Occasion(ProactiveTrigger.Occasion.Kind.HER_BIRTHDAY))
        }
        if (myBirthday != null && myBirthday == monthDay) {
            add(ProactiveTrigger.Occasion(ProactiveTrigger.Occasion.Kind.MY_BIRTHDAY))
        }
        if (since != null && MonthDay.from(since) == monthDay && today.year > since.year) {
            add(
                ProactiveTrigger.Occasion(
                    kind = ProactiveTrigger.Occasion.Kind.ANNIVERSARY,
                    years = today.year - since.year,
                ),
            )
        }
    }

    /** `yyyy-MM-dd` → 月日；解析不了就当作没填。 */
    fun monthDayOf(date: String): MonthDay? {
        val parsed = runCatching { LocalDate.parse(date.trim()) }.getOrNull() ?: return null
        return MonthDay.from(parsed)
    }

    fun localDateOf(date: String): LocalDate? =
        runCatching { LocalDate.parse(date.trim()) }.getOrNull()
}
