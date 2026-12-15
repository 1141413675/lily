package dev.lily.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 健康数据怎么变成她的话。
 *
 * 三件事要守住：
 * - 说事实，不下结论（「今天 8000 步」，不是「你运动量不足」）；
 * - 只在用户先提起时才提，不每轮都扯上；
 * - 长期记忆只收稳定复现的模式，一次性波动不入记忆。
 */
class HealthNarratorTest {

    private fun day(date: String, vararg metrics: HealthMetric) = HealthSnapshot(date, metrics.toList())

    @Test
    fun `指标说成能直接读的话`() {
        assertEquals("8000 步", HealthNarrator.describe(HealthMetric.Steps(8000)))
        assertEquals("活动 42 分钟", HealthNarrator.describe(HealthMetric.ActiveMinutes(42)))
        assertEquals("睡了 7 小时 20 分", HealthNarrator.describe(HealthMetric.Sleep(440)))
        assertEquals("静息心率 72 次/分", HealthNarrator.describe(HealthMetric.RestingHeartRate(72)))
        assertEquals("血压 118/76 mmHg", HealthNarrator.describe(HealthMetric.BloodPressure(118, 76)))
        assertEquals("血氧 98%", HealthNarrator.describe(HealthMetric.OxygenSaturation(98)))
    }

    @Test
    fun `心率曲线给出区间与均值`() {
        val text = HealthNarrator.describe(HealthMetric.HeartRates(listOf(62, 70, 88)))!!
        assertTrue(text.contains("62–88"))
        assertTrue(text.contains("平均 73"))
    }

    @Test
    fun `睡眠阶段说成一行中文`() {
        val text = HealthNarrator.describe(
            HealthMetric.SleepStages(mapOf("浅睡" to 240, "深睡" to 90, "REM" to 60)),
        )!!
        assertTrue(text.contains("浅睡 240 分钟"))
        assertTrue(text.contains("深睡 90 分钟"))
        assertTrue(text.contains("REM 60 分钟"))
        assertTrue(!text.contains("清醒 60 分钟"))
        assertFalse(text.startsWith("睡眠阶段：睡眠阶段"))
    }

    @Test
    fun `没有数据时上下文是空的`() {
        assertEquals("", HealthNarrator.context(null))
        assertEquals("", HealthNarrator.context(day("2026-11-29")))
    }

    @Test
    fun `上下文里逐条列出今天的数据`() {
        val snapshot = day(
            "2026-11-29",
            HealthMetric.Steps(8000),
            HealthMetric.Sleep(430),
        )
        val text = HealthNarrator.context(snapshot)
        assertTrue(text.contains("8000 步"))
        assertTrue(text.contains("睡了 7 小时 10 分"))
    }

    @Test
    fun `睡得比平时少会被说出来`() {
        val recent = listOf(
            day("2026-11-29", HealthMetric.Sleep(300)),
            day("2026-11-28", HealthMetric.Sleep(450)),
            day("2026-11-27", HealthMetric.Sleep(440)),
        )
        val note = HealthNarrator.trendNote(recent)
        assertTrue("应指出睡得比平时少，实际：$note", note!!.contains("睡得比平时少"))
    }

    @Test
    fun `连续三天睡不够六小时会被说出来`() {
        val recent = listOf(
            day("2026-11-29", HealthMetric.Sleep(330)),
            day("2026-11-28", HealthMetric.Sleep(340)),
            day("2026-11-27", HealthMetric.Sleep(350)),
        )
        val note = HealthNarrator.trendNote(recent)
        assertTrue("应指出没睡够六小时，实际：$note", note!!.contains("没睡够六小时"))
    }

    @Test
    fun `只有一天数据时不做趋势判断`() {
        val recent = listOf(day("2026-11-29", HealthMetric.Sleep(300)))
        assertEquals(null, HealthNarrator.trendNote(recent))
    }

    @Test
    fun `长期记忆只收稳定复现的`() {
        val recent = (0 until 6).map {
            day("2026-11-2$it", HealthMetric.Sleep(330), HealthMetric.ActiveMinutes(10))
        }
        val patterns = HealthNarrator.patterns(recent)
        assertTrue("应记下常常睡不够，实际：$patterns", patterns.any { it.contains("睡不够六小时") })
        assertTrue("应记下活动量不大，实际：$patterns", patterns.any { it.contains("活动量不大") })
    }

    @Test
    fun `数据太少不产生记忆`() {
        val recent = listOf(day("2026-11-29", HealthMetric.Sleep(300)))
        assertTrue(HealthNarrator.patterns(recent).isEmpty())
    }

    @Test
    fun `一天的异常不写进长期记忆`() {
        // 只有一天睡得少，其余都正常——不构成规律。
        val recent = listOf(
            day("2026-11-29", HealthMetric.Sleep(240)),
            day("2026-11-28", HealthMetric.Sleep(450)),
            day("2026-11-27", HealthMetric.Sleep(460)),
            day("2026-11-26", HealthMetric.Sleep(455)),
        )
        assertFalse(HealthNarrator.patterns(recent).any { it.contains("睡不够六小时") })
    }

    @Test
    fun `时长说法`() {
        assertEquals("0 分钟", HealthNarrator.formatDuration(0))
        assertEquals("45 分钟", HealthNarrator.formatDuration(45))
        assertEquals("7 小时", HealthNarrator.formatDuration(420))
        assertEquals("7 小时 20 分", HealthNarrator.formatDuration(440))
    }
}
