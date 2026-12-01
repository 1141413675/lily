package dev.lily.app.life

import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「她的一天」只从已填设定推导：没填起床睡觉就不猜她醒着，没填职业就不编开会。
 */
class LifeDayTest {

    private val shanghai = ZoneId.of("Asia/Shanghai")

    private val full = LifeSettings(
        city = "上海",
        doing = "在设计公司上班",
        pet = "一只叫年糕的橘猫",
        media = "在读《夜航西飞》",
        wakeAt = "07:00",
        sleepAt = "23:30",
        workHours = "09:00-18:00",
    )

    private fun at(hour: Int, minute: Int): Long =
        ZonedDateTime.of(2026, 12, 1, hour, minute, 0, 0, shanghai).toInstant().toEpochMilli()

    private fun moment(hour: Int, minute: Int, life: LifeSettings = full): String? =
        LifeDay.moment(at(hour, minute), life, shanghai)

    @Test
    fun `walks through the day with the configured life`() {
        assertEquals("已经睡了。", moment(6, 30))
        assertEquals("刚起床，在洗漱吃早饭。", moment(7, 20))
        assertEquals("在通勤路上。", moment(8, 20))
        assertEquals("在上班（在设计公司上班），只有空的时候才回消息。", moment(10, 0))
        assertEquals("在吃午饭。", moment(12, 30))
        assertEquals("在上班（在设计公司上班），只有空的时候才回消息。", moment(14, 0))
        assertEquals("刚下班，在回家路上。", moment(18, 20))
        assertEquals("在家照顾一只叫年糕的橘猫。", moment(19, 30))
        assertTrue(moment(20, 30)!!.contains("夜航西飞"))
        assertEquals("已经睡了。", moment(23, 45))
    }

    @Test
    fun `does not invent when only work hours are set`() {
        val workOnly = LifeSettings(workHours = "09:00-18:00")
        assertEquals("在上班，只有空的时候才回消息。", moment(10, 0, workOnly))
        assertEquals("在吃午饭。", moment(12, 30, workOnly))
        // 下班后不知道她醒着还是睡了，就不说。
        assertNull(moment(22, 0, workOnly))
        assertNull(moment(3, 0, workOnly))
    }

    @Test
    fun `nothing filled means no line`() {
        assertNull(LifeDay.moment(at(10, 0), LifeSettings(), shanghai))
        assertEquals("", LifeDay.promptLine(at(10, 0), LifeSettings(), shanghai))
    }

    @Test
    fun `prompt line also hints the next hour`() {
        val line = LifeDay.promptLine(at(11, 30), full, shanghai)
        assertTrue(line.contains("在上班"))
        assertTrue(line.contains("一小时后：在吃午饭"))
    }

    @Test
    fun `overnight work shifts still work`() {
        val night = full.copy(wakeAt = "22:00", sleepAt = "06:00", workHours = "22:00-06:00")
        assertEquals("在上班（在设计公司上班），只有空的时候才回消息。", moment(23, 0, night))
        assertEquals("在上班（在设计公司上班），只有空的时候才回消息。", moment(5, 0, night))
    }
}
