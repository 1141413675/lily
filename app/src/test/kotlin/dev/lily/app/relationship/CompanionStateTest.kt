package dev.lily.app.relationship

import dev.lily.app.life.LifeClock
import dev.lily.app.life.LifeMoment
import dev.lily.app.life.LifeSettings
import dev.lily.app.persona.PersonaPrompt
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.settings.RelationSettings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.MonthDay
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 「她的状态表」这一轮新增的规则测试：按小时的生活、关系阶段给的开口额度、
 * 生日/纪念日、聊天里的心情与自然缓和。
 *
 * 时钟全部是推的，不真的等两小时、也不跨真零点。
 */
class CompanionStateTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 30)

    private fun at(hour: Int, minute: Int = 0, day: LocalDate = today): Long =
        LocalDateTime.of(day, LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private val daytime = RelationSettings(
        maxPerDay = 1,
        minGapHours = 8,
        quietStart = "23:00",
        quietEnd = "07:00",
    )

    @Test
    fun `life clock tells asleep working lunch and free`() {
        val life = LifeSettings(wakeAt = "07:00", sleepAt = "23:30", workHours = "09:00-18:00")

        assertEquals(LifeMoment.ASLEEP, LifeClock.at(at(23, 40), life, zone)!!.moment)
        assertEquals(LifeMoment.ASLEEP, LifeClock.at(at(6, 30), life, zone)!!.moment)
        assertEquals(LifeMoment.WORKING, LifeClock.at(at(10), life, zone)!!.moment)
        assertEquals(LifeMoment.LUNCH, LifeClock.at(at(12, 20), life, zone)!!.moment)
        assertEquals(LifeMoment.FREE, LifeClock.at(at(20), life, zone)!!.moment)
        assertTrue(LifeClock.at(at(10), life, zone)!!.line.contains("上班"))
    }

    @Test
    fun `life clock handles night shift and unset fields`() {
        val night = LifeSettings(wakeAt = "23:00", sleepAt = "07:00")
        assertEquals(LifeMoment.ASLEEP, LifeClock.at(at(9), night, zone)!!.moment)
        assertEquals(LifeMoment.FREE, LifeClock.at(at(23, 30), night, zone)!!.moment)

        // 没填作息就不假装知道她在干什么。
        assertNull(LifeClock.at(at(9), LifeSettings(), zone))
        assertEquals("", LifeClock.promptLine(at(9), LifeSettings(), zone))

        // 只填工作时段，也够知道「她在上班」。
        val workOnly = LifeSettings(workHours = "09:00-18:00")
        assertEquals(LifeMoment.WORKING, LifeClock.at(at(10), workOnly, zone)!!.moment)
    }

    @Test
    fun `life clock parses loose formats and rejects nonsense`() {
        assertEquals(LocalTime.of(7, 0), LifeClock.parseTime("7:00"))
        assertEquals(LocalTime.of(7, 0), LifeClock.parseTime("07:00"))
        assertNull(LifeClock.parseTime("25:00"))
        assertNotNull(LifeClock.parseRange("9:00~18:00"))
        assertNotNull(LifeClock.parseRange("9:00到18:00"))
        assertNull(LifeClock.parseRange("9:00"))
    }

    @Test
    fun `closer tiers get a bigger allowance but never a shorter quiet floor`() {
        assertEquals(0, RelationshipTiers.proactiveAllowance(0).extraPerDay)
        assertEquals(1, RelationshipTiers.proactiveAllowance(2).extraPerDay)
        assertEquals(2, RelationshipTiers.proactiveAllowance(3).extraPerDay)
        assertEquals(1.0, RelationshipTiers.proactiveAllowance(1).gapFactor)

        val now = at(12)
        val base = Relationship(since = "2025-01-01", interactions = 300, lastContactAt = now - 21 * 3_600_000L)
        // 初识：1 条已用满 + 8 小时间隔没到 → 被挡。
        val distant = base.copy(tier = 0, proactiveDate = "2026-11-30", proactiveCount = 1, lastProactiveAt = now - 5 * 3_600_000L)
        assertEquals("daily-cap", ProactiveDecision.evaluate(now, distant, daytime, false, zone = zone).diagnosis.blocker)

        // 亲近：额度 1+1，间隔 8h×0.75=6h；5 小时前说过 → 只因间隔被挡。
        val close = distant.copy(tier = 2, proactiveCount = 0)
        assertEquals("min-gap", ProactiveDecision.evaluate(now, close, daytime, false, zone = zone).diagnosis.blocker)

        // 亲密：间隔 8h×0.5=4h，5 小时前说过 → 放行，改成兑现沉默时长。
        val intimate = distant.copy(tier = 3, proactiveCount = 0)
        val out = ProactiveDecision.evaluate(now, intimate, daytime, false, zone = zone)
        assertNull(out.diagnosis.blocker)
        assertTrue(out.trigger is ProactiveTrigger.Absence)
    }

    @Test
    fun `birthday and anniversary open once a day`() {
        val occasions = Occasions.today(
            today = today,
            herBirthday = MonthDay.of(11, 30),
            myBirthday = MonthDay.of(3, 5),
            since = LocalDate.of(2025, 11, 30),
        )
        assertEquals(2, occasions.size)
        assertTrue(occasions.any { it.kind == ProactiveTrigger.Occasion.Kind.HER_BIRTHDAY })
        assertTrue(occasions.any { it.kind == ProactiveTrigger.Occasion.Kind.ANNIVERSARY && it.years == 1 })

        val config = RelationSettings(maxPerDay = 3, minGapHours = 1, quietStart = "23:00", quietEnd = "07:00")
        val fresh = Relationship(since = "2025-11-30", interactions = 10, lastContactAt = at(11))
        val first = ProactiveDecision.evaluate(at(12), fresh, config, false, zone = zone, occasions = occasions)
        assertTrue(first.trigger is ProactiveTrigger.Occasion)

        val greeted = fresh.copy(lastOccasionOn = "2026-11-30")
        val again = ProactiveDecision.evaluate(at(12), greeted, config, false, zone = zone, occasions = occasions)
        assertFalse(again.trigger is ProactiveTrigger.Occasion)

        // 同一天只兑现一次，也要能原样存回来。
        val back = RelationshipFormat.fromNote(RelationshipFormat.toNote(greeted))
        assertEquals("2026-11-30", back.lastOccasionOn)
    }

    @Test
    fun `chat turns move mood into upset cold and back`() {
        val now = at(20)
        assertEquals(MoodRules.UPSET, MoodRules.classify("我生你气了", MoodRules.CALM, now)?.first)
        assertEquals(MoodRules.COLD, MoodRules.classify("算了，不想说", MoodRules.UPSET, now)?.first)
        assertEquals(MoodRules.CALM, MoodRules.classify("对不起，别生气了", MoodRules.COLD, now)?.first)
        assertNull(MoodRules.classify("在吗", MoodRules.CALM, now))
        // 没在冲突里，一句「对不起」不该把心情抹平。
        assertNull(MoodRules.classify("对不起", MoodRules.CALM, now))
    }

    @Test
    fun `mood fades naturally and cold ends in a make-up`() {
        val start = at(8)
        assertEquals(
            MoodRules.UPSET,
            MoodRules.effective(MoodRules.UPSET, start, start + MoodRules.UPSET_DECAY_MS - 1),
        )
        assertEquals(
            MoodRules.CALM,
            MoodRules.effective(MoodRules.UPSET, start, start + MoodRules.UPSET_DECAY_MS),
        )
        assertEquals(
            MoodRules.CALM,
            MoodRules.effective(MoodRules.COLD, start, start + MoodRules.COLD_DECAY_MS),
        )
        assertTrue(MoodRules.instruction(MoodRules.COLD).isNotBlank())

        val config = RelationSettings(maxPerDay = 3, minGapHours = 1, quietStart = "23:00", quietEnd = "07:00")
        val cold = Relationship(since = "2026-01-01", lastContactAt = start - 21 * 3_600_000L, mood = MoodRules.COLD, moodAt = start - 3_600_000L)
        assertEquals("cold", ProactiveDecision.evaluate(start, cold, config, false, zone = zone).diagnosis.blocker)

        val ready = cold.copy(moodAt = start - MoodRules.MAKE_UP_AFTER_MS)
        val out = ProactiveDecision.evaluate(start, ready, config, false, zone = zone)
        assertTrue(out.trigger is ProactiveTrigger.MakeUp)
    }

    @Test
    fun `identity follows the persona and only admits AI when asked`() {
        val prompt = PersonaPrompt.rewrite(base = "Lily", p = PersonaSettings())
        assertTrue(prompt.contains("不要主动说「我在你手机里」"))
        assertTrue(prompt.contains("只有用户直接问"))
        assertFalse(prompt.contains("住在用户手机里的私人助手"))
    }

    @Test
    fun `persona prompt now carries all life settings`() {
        val prompt = PersonaPrompt.rewrite(
            base = "Lily",
            p = PersonaSettings(),
            life = LifeSettings(
                doing = "在广告公司写文案",
                routine = "七点起，十一点半睡",
                media = "在看《漫长的季节》",
                bio = "慢热，但会一直听",
            ),
        )
        assertTrue(prompt.contains("在广告公司写文案"))
        assertTrue(prompt.contains("七点起，十一点半睡"))
        assertTrue(prompt.contains("漫长的季节"))
        assertTrue(prompt.contains("慢热，但会一直听"))
    }
}
