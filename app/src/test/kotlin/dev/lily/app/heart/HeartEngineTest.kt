package dev.lily.app.heart

import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeartEngineTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 4)
    private val calm = HeartEngine.AnomalyChances(0.0, 0.0, 0.0, 0.0)

    private fun at(hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(day, java.time.LocalTime.of(hour, minute))
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    private fun engine(
        state: HeartPersistedState = HeartPersistedState(),
        anomalies: HeartEngine.AnomalyChances = calm,
        seed: Int = 0,
    ) = HeartEngine(state, zone, Random(seed), anomalies)

    @Test
    fun baselineFollowsTheDailyRhythm() {
        val afternoon = engine().renderState(at(14))
        assertEquals(62f, afternoon.bpm, 0.2f)

        // 20 点：6*sin(2π(20-14)/24) = +6
        val evening = engine().renderState(at(20))
        assertEquals(68f, evening.bpm, 0.2f)

        // 8 点：-6
        val morning = engine().renderState(at(8))
        assertEquals(56f, morning.bpm, 0.2f)
    }

    @Test
    fun impulseRaisesTheValueAndThenDecays() {
        val t = at(14)
        val engine = engine()
        engine.renderState(t)

        engine.onImpulse(HeartImpulse(HeartImpulseKind.ORDINARY, 6.0, 25.0), t)
        val raised = engine.renderState(t + 4_000).bpm
        assertTrue(raised > 62.5f, "脉冲后应该抬高，实际 $raised")

        // 十分钟后脉冲已经衰到可忽略。
        assertTrue(engine.pulseTotal(t + 600_000) < 0.05)
    }

    @Test
    fun pulseSumIsCappedAtTwentyFive() {
        val t = at(14)
        val engine = engine()
        engine.renderState(t)
        repeat(3) {
            engine.onImpulse(HeartImpulse(HeartImpulseKind.STRONG, 20.0, 60.0), t)
        }
        assertEquals(25.0, engine.pulseTotal(t), 0.001)
    }

    @Test
    fun writeIsLockedForSevenDays() {
        val t = at(14)
        val engine = engine()
        val first = engine.applyShift(2, "trust", t)
        assertTrue(first is HeartShiftResult.Applied)
        assertEquals(2.0, engine.state().e, 0.001)
        assertEquals(t + HeartEngine.LOCK_MILLIS, engine.state().lockUntil)

        val second = engine.applyShift(1, "trust", t + 60_000)
        assertEquals(HeartRejectReason.LOCKED, (second as HeartShiftResult.Rejected).reason)
        assertEquals(2.0, engine.state().e, 0.001)
    }

    @Test
    fun onlyTheSameAxisCanRepairAnOldShift() {
        val t = at(14)
        val engine = engine(HeartPersistedState(e = -5.0, lastAxis = "trust"))

        val other = engine.applyShift(2, "weather", t)
        assertEquals(HeartRejectReason.DIFFERENT_AXIS, (other as HeartShiftResult.Rejected).reason)

        val same = engine.applyShift(2, "trust", t)
        assertTrue(same is HeartShiftResult.Applied)
        assertEquals(-3.0, engine.state().e, 0.001)
    }

    @Test
    fun eStaysInsideItsHardRange() {
        val t = at(14)
        val engine = engine(HeartPersistedState(e = 14.0, lastAxis = "trust"))
        val applied = engine.applyShift(3, "trust", t)
        assertTrue(applied is HeartShiftResult.Applied)
        assertEquals(15.0, engine.state().e, 0.001)

        engine.restore(HeartPersistedState(e = 15.0, lastAxis = "trust"))
        val again = engine.applyShift(1, "trust", t)
        assertEquals(HeartRejectReason.NO_CHANGE, (again as HeartShiftResult.Rejected).reason)
    }

    @Test
    fun lowerBoundProtectsTheBody() {
        val t = at(8) // 昼夜节律 -6
        val engine = engine(HeartPersistedState(e = -11.0))
        val rejected = engine.applyShift(-2, "wound", t)
        assertEquals(HeartRejectReason.LOWER_BOUND, (rejected as HeartShiftResult.Rejected).reason)
        assertEquals(-11.0, engine.state().e, 0.001)
    }

    @Test
    fun forcedDoubleCountLiftsTheReading() {
        val t = at(14)
        val engine = engine(anomalies = HeartEngine.AnomalyChances(1.0, 1.0, 0.0, 0.0))
        val normal = engine().renderState(t).bpm
        val lifted = engine.renderState(t).bpm
        assertTrue(lifted > normal + 15f, "双倍计数应该明显抬高，实际 $lifted")
    }

    @Test
    fun forcedMotionArtifactShakesTheReading() {
        val t = at(14)
        val engine = engine(anomalies = HeartEngine.AnomalyChances(0.0, 0.0, 0.0, 1.0))
        val shaken = engine.renderState(t).bpm
        assertTrue(kotlin.math.abs(shaken - 62f) > 5f, "运动伪影应该有可见抖动，实际 $shaken")
    }

    @Test
    fun offWristEmptiesTheShapeWithoutResettingBaseline() {
        val t = at(14)
        val engine = engine(anomalies = HeartEngine.AnomalyChances(0.0, 0.0, 1.0, 0.0))
        val state = engine.renderState(t)
        assertTrue(state.offWrist)
        assertEquals(62f, state.bpm, 1.0f)
    }

    @Test
    fun samplesOnlyEveryFourSeconds() {
        val t = at(14)
        val engine = engine()
        val first = engine.renderState(t).bpm
        val sameTick = engine.renderState(t + 1_000).bpm
        assertEquals(first, sameTick, 0.001f)
    }

    @Test
    fun emotionMemoryIsRecordedAndAggregatesIntoImpression() {
        val t = at(14)
        val engine = engine()
        assertTrue(engine.state().impressionText().isEmpty())

        val first = engine.applyShift(2, "被看见", t, EmotionMemory("被看见", "warm", "你说的话很懂我", t))
        assertTrue(first is HeartShiftResult.Applied)
        assertEquals(1, engine.state().memories.size)

        // 锁到期后再来一次同轴：不是覆盖，而是加深。
        val second = engine.applyShift(
            1, "被看见", t + HeartEngine.LOCK_MILLIS + 1,
            EmotionMemory("被看见", "warm", "又让我觉得被看见", t),
        )
        assertTrue(second is HeartShiftResult.Applied)
        assertEquals(2, engine.state().memories.size)

        val impression = engine.state().impressionText()
        assertTrue(impression.contains("被看见"), "印象里应出现轴标签，实际：$impression")
        assertTrue(impression.contains("暖2"), "同轴两次应聚合为暖2，实际：$impression")
    }
}
