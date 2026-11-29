package dev.lily.device

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 日程怎么变成她的话。
 *
 * 关键：她要的是「你三点有个会」，不是一串时间戳；
 * 而且撞了时间要看得出来。
 */
class CalendarEventTest {

    private val zone: ZoneId = ZoneId.systemDefault()

    private fun at(hour: Int, minute: Int = 0): Instant =
        LocalDate.now().atTime(hour, minute).atZone(zone).toInstant()

    private fun event(
        title: String,
        start: Instant,
        end: Instant,
        location: String = "",
    ) = CalendarEvent(
        id = title,
        title = title,
        location = location,
        start = start,
        end = end,
    )

    @Test
    fun `说成三点有个会`() {
        val e = event("开会", at(15), at(16), "公司")
        assertEquals("15点–16点 开会 · 公司", e.describe(zone))
    }

    @Test
    fun `整点不带分`() {
        val e = event("开会", at(15), at(16))
        assertTrue(e.describe(zone).startsWith("15点–16点"))
    }

    @Test
    fun `找出撞时间的两件事`() {
        val a = event("甲", at(10), at(11))
        val b = event("乙", at(10, 30), at(11, 30))
        val c = event("丙", at(14), at(15))
        val schedule = DaySchedule("2026-11-29", listOf(a, b, c))
        assertEquals(1, schedule.conflicts.size)
        assertEquals("甲", schedule.conflicts.first().first.title)
    }

    @Test
    fun `不撞时间就不算冲突`() {
        val a = event("甲", at(10), at(11))
        val b = event("乙", at(11), at(12))
        val schedule = DaySchedule("2026-11-29", listOf(a, b))
        assertTrue(schedule.conflicts.isEmpty())
    }

    @Test
    fun `正在进行的那个能认出来`() {
        val now = Instant.now()
        val ongoing = event("进行中", now.minusSeconds(600), now.plusSeconds(600))
        val later = event("待会", now.plusSeconds(3600), now.plusSeconds(7200))
        val schedule = DaySchedule("2026-11-29", listOf(ongoing, later))
        assertEquals("进行中", schedule.ongoing?.title)
        assertEquals("待会", schedule.next?.title)
    }

    @Test
    fun `空的日程就是空`() {
        assertTrue(DaySchedule("2026-11-29").isEmpty)
        assertFalse(DaySchedule("2026-11-29", listOf(event("x", at(10), at(11)))).isEmpty)
    }
}
