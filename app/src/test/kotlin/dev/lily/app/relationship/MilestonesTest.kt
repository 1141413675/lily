package dev.lily.app.relationship

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MilestonesTest {

    private val since = LocalDate.of(2026, 1, 1)

    @Test
    fun theFirstDayCountsAsDayOne() {
        assertEquals(1, Milestones.daysKnown(since, since))
    }

    @Test
    fun seventhDayLandsOnTheSeventhCalendarDay() {
        val reached = Milestones.reached(since, LocalDate.of(2026, 1, 7))
        assertEquals(listOf("第 7 天"), reached.map { it.label })
        assertEquals(LocalDate.of(2026, 1, 7), reached.single().date)
    }

    @Test
    fun nextMilestoneAndCountdown() {
        val today = LocalDate.of(2026, 1, 7)
        val next = Milestones.next(since, today)
        assertEquals("第 30 天", next?.label ?: "")
        assertEquals(23, Milestones.daysUntil(next!!, today))
    }

    @Test
    fun anniversaryUsesTheSameCalendarDay() {
        val year = Milestones.reached(since, LocalDate.of(2027, 1, 1)).single { it.key == "year-1" }
        assertEquals("一周年", year.label)
        assertEquals(LocalDate.of(2027, 1, 1), year.date)
        assertEquals(366, year.days)
    }

    @Test
    fun reachedIsOrderedByDate() {
        val reached = Milestones.reached(since, LocalDate.of(2027, 12, 31))
        assertEquals(reached.map { it.date }.sorted(), reached.map { it.date })
        assertTrue(reached.any { it.key == "day-520" })
        assertTrue(reached.any { it.key == "year-1" })
    }

    @Test
    fun noMoreMilestonesAfterFiveYears() {
        assertNull(Milestones.next(since, LocalDate.of(2032, 1, 2)))
    }

    @Test
    fun invalidSinceMeansNoMilestones() {
        assertTrue(Milestones.reachedFrom("", LocalDate.now()).isEmpty())
        assertTrue(Milestones.reachedFrom("不是日期", LocalDate.now()).isEmpty())
        assertNull(Milestones.nextFrom(null, LocalDate.now()))
    }
}
