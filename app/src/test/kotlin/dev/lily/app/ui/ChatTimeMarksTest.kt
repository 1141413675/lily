package dev.lily.app.ui

import dev.lily.app.session.ChatItem
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 会话页的日期分隔与时间戳。
 *
 * 规则只有三条：换天标日期、同一天隔久了补一次时间、没有时间（旧数据）就什么都不标。
 */
class ChatTimeMarksTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    /** 2026-12-12 10:00 的毫秒时间戳。 */
    private fun stamp(day: Int, hour: Int, minute: Int): Long =
        LocalDate.of(2026, 12, day).atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun rows(vararg ats: Long): List<TimelineRow> =
        ats.mapIndexed { index, it -> TimelineRow.Message(ChatItem.User(index.toLong(), "m$index", at = it)) }

    private fun marks(vararg ats: Long, now: Long = stamp(12, 10, 0)): Map<Int, ChatTimeMark> =
        chatTimeMarks(rows(*ats), now = now, zone = zone)

    @Test
    fun `first message of a day carries the date and the clock`() {
        val m = marks(stamp(12, 9, 3))
        assertEquals("今天", m[0]?.day)
        assertEquals("9:03", m[0]?.time)
    }

    @Test
    fun `yesterday and older days are named without the year this year`() {
        assertEquals("昨天", marks(stamp(11, 20, 0))[0]?.day)
        assertEquals("12月1日", marks(stamp(1, 20, 0))[0]?.day)
    }

    @Test
    fun `rapid back and forth gets no clock at all`() {
        val m = marks(stamp(12, 9, 3), stamp(12, 9, 4), stamp(12, 9, 6))
        assertEquals("9:03", m[0]?.time)
        assertNull(m[1]?.time)
        assertNull(m[2]?.time)
    }

    @Test
    fun `a long silence inside one day shows the clock again`() {
        val m = marks(stamp(12, 9, 3), stamp(12, 9, 40))
        assertNull(m[1]?.day)
        assertEquals("9:40", m[1]?.time)
    }

    @Test
    fun `crossing midnight starts a new day`() {
        val m = marks(stamp(11, 23, 50), stamp(12, 0, 10))
        assertEquals("昨天", m[0]?.day)
        assertEquals("今天", m[1]?.day)
    }

    @Test
    fun `messages without a time are left unmarked instead of guessed`() {
        val m = marks(0L, 0L, stamp(12, 9, 3))
        assertNull(m[0])
        assertNull(m[1])
        // 旧消息之后的第一条仍然按“新的一天”处理，不会拿未知时间去比间隔。
        assertEquals("今天", m[2]?.day)
        assertEquals("9:03", m[2]?.time)
    }

    @Test
    fun `process rows neither get a mark nor break the gap`() {
        val timeline = listOf(
            TimelineRow.Message(ChatItem.User(1, "a", at = stamp(12, 9, 3))),
            TimelineRow.Process(listOf(ChatItem.Progress(2, "看病灶", ok = true))),
            TimelineRow.Message(ChatItem.Assistant(3, "b", at = stamp(12, 9, 5))),
        )
        val m = chatTimeMarks(timeline, now = stamp(12, 10, 0), zone = zone)
        assertEquals("9:03", m[0]?.time)
        assertNull(m[1])
        assertNull(m[2])
    }
}