package dev.lily.app.relationship

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.schedule.SchedulePart
import dev.lily.app.settings.RelationSettings
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 情境机会：有没有由头、要不要让路、什么时候算沉默。
 *
 * 不碰 Android，也不真的等闹钟；时间全部是推的。
 */
class ProactiveOpportunityTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 12, 4)

    private fun at(hour: Int, minute: Int = 0): Long =
        LocalDateTime.of(today, LocalTime.of(hour, minute)).toInstant(ZoneOffset.UTC).toEpochMilli()

    private val daytime = RelationSettings(
        maxPerDay = 1,
        minGapHours = 8,
        quietStart = "23:00",
        quietEnd = "07:00",
        absenceHours = 20,
    )

    private fun relationship(
        lastContact: Long = 0,
        proactiveCount: Int = 0,
        lastProactiveAt: Long = 0,
        tier: Int = 0,
    ) = Relationship(
        since = "2026-11-01",
        tier = tier,
        lastContactAt = lastContact,
        proactiveDate = if (proactiveCount > 0) today.toString() else "",
        proactiveCount = proactiveCount,
        lastProactiveAt = lastProactiveAt,
    )

    private fun situation(
        part: SchedulePart,
        doing: String,
        awake: Boolean? = true,
    ) = ProactiveSituation(date = today.toString(), part = part, doing = doing, awake = awake)

    @Test
    fun `no reason means no opening`() {
        val now = at(12)
        val same = situation(SchedulePart.NOON, "在吃午饭")
        val out = ProactiveDecision.opportunity(
            now = now,
            relationship = relationship(lastContact = now - 2 * 3_600_000L),
            config = daytime,
            busy = false,
            zone = zone,
            situation = same,
            previous = same,
        )

        assertNull(out.trigger)
        assertEquals("no-trigger", out.diagnosis.blocker)
    }

    @Test
    fun `a schedule shift opens an opportunity`() {
        val now = at(12)
        val previous = situation(SchedulePart.MORNING, "在改方案")
        val current = situation(SchedulePart.NOON, "在吃午饭")
        val out = ProactiveDecision.opportunity(
            now = now,
            relationship = relationship(lastContact = now - 5 * 3_600_000L),
            config = daytime,
            busy = false,
            zone = zone,
            situation = current,
            previous = previous,
        )

        val trigger = out.trigger
        assertTrue(trigger is ProactiveTrigger.ScheduleShift, "时段翻篇应该成为一个由头")
        assertEquals(SchedulePart.NOON, (trigger as ProactiveTrigger.ScheduleShift).part)
        assertEquals("在吃午饭", trigger.doing)
        assertEquals("在改方案", trigger.previousDoing)
    }

    @Test
    fun `an activity change in the same part opens an opportunity`() {
        val now = at(10, 30)
        val previous = situation(SchedulePart.MORNING, "在写方案")
        val current = situation(SchedulePart.MORNING, "去开会了")
        val out = ProactiveDecision.opportunity(
            now = now,
            relationship = relationship(lastContact = now - 5 * 3_600_000L),
            config = daytime,
            busy = false,
            zone = zone,
            situation = current,
            previous = previous,
        )

        assertTrue(out.trigger is ProactiveTrigger.ActivityChanged)
        assertEquals("在写方案", (out.trigger as ProactiveTrigger.ActivityChanged).from)
        assertEquals("去开会了", out.trigger.to)
    }

    @Test
    fun `a reworded activity is not a new change`() {
        val now = at(10, 30)
        val previous = situation(SchedulePart.MORNING, "在写方案")
        val current = situation(SchedulePart.MORNING, "继续写方案")
        val out = ProactiveDecision.opportunity(
            now = now,
            relationship = relationship(lastContact = now - 5 * 3_600_000L),
            config = daytime,
            busy = false,
            zone = zone,
            situation = current,
            previous = previous,
        )

        assertNull(out.trigger, "「在写方案」改成「继续写方案」还是同一件事")
        assertEquals("no-trigger", out.diagnosis.blocker)
    }

    @Test
    fun `typing signal reaches the decision but does not block`() {
        val now = at(12)
        val previous = situation(SchedulePart.MORNING, "在改方案")
        val current = situation(SchedulePart.NOON, "在吃午饭")
        val out = ProactiveDecision.opportunity(
            now = now,
            relationship = relationship(lastContact = now - 5 * 3_600_000L),
            config = daytime,
            busy = false,
            zone = zone,
            situation = current,
            previous = previous,
            userTyping = true,
        )

        assertTrue(out.diagnosis.userTyping, "正在输入应作为判断材料传进来")
        assertTrue(out.trigger is ProactiveTrigger.ScheduleShift, "正在输入只是参考，不是硬拦截")
    }

    @Test
    fun `wait counts toward the silent streak and speaking resets it`() {
        val todayText = today.toString()
        var state = ProactiveState(silentDate = todayText)
        state = state.afterSilence(todayText)
        state = state.afterWait(todayText, at(13))

        assertEquals(2, state.silentStreak, "WAIT 和 SILENT 一起累计连续沉默")
        assertEquals(2, state.silentCount)
        assertEquals(at(13), state.retryAt)

        val spoke = state.afterSpoke()
        assertEquals(0, spoke.silentStreak, "真正开口才归零")
        assertEquals(0, spoke.retryAt)
    }

    @Test
    fun `speaking remembers the exact sentence so the next opening can avoid repeating it`() {
        var state = ProactiveState()
        state = state.afterSpoke("草坪上今天有风，躺下会很舒服。")
        state = state.afterSpoke("草坪上今天有风，躺下会很舒服。")

        assertEquals(
            listOf("草坪上今天有风，躺下会很舒服。"),
            state.recentSaid,
            "连说两句一样的话只留一条，不然提示词里一屏都是同一句",
        )

        state = state.afterSpoke("刚才走到你旁边站了一会儿。")
        assertEquals(2, state.recentSaid.size)

        repeat(10) { state = state.afterSpoke("第 $it 句") }
        assertEquals(
            ProactiveState.MAX_RECENT_SAID,
            state.recentSaid.size,
            "只留最近几条，避免状态文件无限长",
        )
        assertEquals("第 9 句", state.recentSaid.last())
    }

    @Test
    fun `conversation signals are advisory not a hard block`() {
        val now = at(12)
        val previous = situation(SchedulePart.MORNING, "在改方案")
        val current = situation(SchedulePart.NOON, "在吃午饭")

        val busy = ProactiveDecision.opportunity(
            now, relationship(lastContact = now - 5 * 3_600_000L), daytime, busy = true, zone = zone,
            situation = current, previous = previous,
        )
        assertTrue(busy.trigger is ProactiveTrigger.ScheduleShift, "忙不忙只是信息，不是硬拦截")
        assertTrue(busy.diagnosis.busy)

        val justTalked = ProactiveDecision.opportunity(
            now, relationship(lastContact = now - 60_000L), daytime, busy = false, zone = zone,
            situation = current, previous = previous,
        )
        assertTrue(justTalked.trigger is ProactiveTrigger.ScheduleShift)
        assertTrue(justTalked.diagnosis.activeConversation)
    }

    @Test
    fun `sleeping never opens proactively`() {
        val now = at(12)
        val previous = situation(SchedulePart.MORNING, "在改方案")
        val asleep = situation(SchedulePart.NOON, "在午睡", awake = false)
        val out = ProactiveDecision.opportunity(
            now,
            relationship(lastContact = now - 5 * 3_600_000L),
            daytime,
            busy = false,
            zone = zone,
            situation = asleep,
            previous = previous,
        )

        assertNull(out.trigger)
        assertEquals("sleeping", out.diagnosis.blocker)
    }

    @Test
    fun `daily cap and minimum gap still apply`() {
        val now = at(12)
        val previous = situation(SchedulePart.MORNING, "在改方案")
        val current = situation(SchedulePart.NOON, "在吃午饭")

        val capped = ProactiveDecision.opportunity(
            now,
            relationship(lastContact = now - 5 * 3_600_000L, proactiveCount = 1, lastProactiveAt = now - 3 * 3_600_000L),
            daytime,
            busy = false,
            zone = zone,
            situation = current,
            previous = previous,
        )
        assertNull(capped.trigger)
        assertEquals("daily-cap", capped.diagnosis.blocker)

        val tooSoon = ProactiveDecision.opportunity(
            now,
            relationship(lastContact = now - 5 * 3_600_000L, lastProactiveAt = now - 3 * 3_600_000L),
            daytime,
            busy = false,
            zone = zone,
            situation = current,
            previous = previous,
        )
        assertNull(tooSoon.trigger)
        assertEquals("min-gap", tooSoon.diagnosis.blocker)
    }

    @Test
    fun `she can stay silent several times in a row`() {
        val now = at(12)
        val morning = situation(SchedulePart.MORNING, "在改方案")
        val noon = situation(SchedulePart.NOON, "在吃午饭")
        val afternoon = situation(SchedulePart.AFTERNOON, "在见客户")

        val first = ProactiveDecision.opportunity(
            now, relationship(lastContact = now - 5 * 3_600_000L), daytime, false, zone,
            situation = noon, previous = morning,
        )
        val firstKey = assertNotNull(first.diagnosis.opportunityKey)
        assertTrue(first.trigger is ProactiveTrigger.ScheduleShift)

        // 第一次机会选择沉默后，下一次时段再翻篇仍然是新的机会。
        val second = ProactiveDecision.opportunity(
            now + 2 * 3_600_000L,
            relationship(lastContact = now - 5 * 3_600_000L),
            daytime,
            false,
            zone,
            situation = afternoon,
            previous = noon,
            lastOpportunityKey = firstKey,
        )
        assertTrue(second.trigger is ProactiveTrigger.ScheduleShift)
        assertTrue(second.diagnosis.opportunityKey != firstKey)

        // 同一个机会不会因为闹钟反复醒来就反复算。
        val again = ProactiveDecision.opportunity(
            now, relationship(lastContact = now - 5 * 3_600_000L), daytime, false, zone,
            situation = noon, previous = morning, lastOpportunityKey = firstKey,
        )
        assertNull(again.trigger)
        assertEquals("already-considered", again.diagnosis.blocker)
    }

    @Test
    fun `silence and openings are both written to the experience log`() {
        val now = at(12)
        val dir = File(createTempDirectory("proactive-events").toFile(), "events")
        val log = ExperienceLog(dir = dir, zone = zone, clock = { now })
        val trigger = ProactiveTrigger.ScheduleShift(
            part = SchedulePart.NOON,
            doing = "在吃午饭",
            previousPart = SchedulePart.MORNING,
            previousDoing = "在改方案",
        )

        ProactiveEvents.silent(log, trigger, "k1", "正在忙，晚点再说", now)
        ProactiveEvents.silent(log, trigger, "k2", "没有合适的由头", now + 1)
        ProactiveEvents.wait(log, trigger, "k3", "他还在聊，先等一等", now + 2)
        ProactiveEvents.opening(log, trigger, "k4", "刚开完会，窗外下雨了。", now + 3)
        ProactiveEvents.failed(log, trigger, "k5", "生成超时", now + 4)

        val events = log.eventsOn(today)
        assertEquals(5, events.size)
        assertTrue(events.all { it.channel == EventChannel.PROACTIVE })

        assertEquals(EventAction.PROACTIVE_SILENT, events[0].action)
        assertEquals(EventOutcome.SUCCESS, events[0].outcome)
        assertEquals("正在忙，晚点再说", events[0].reason)
        assertEquals("k1", events[0].target)

        assertEquals(EventAction.PROACTIVE_SILENT, events[1].action)
        assertEquals("没有合适的由头", events[1].reason)

        // 让路是她自己的选择，有单独的动作可查。
        assertEquals(EventAction.PROACTIVE_WAIT, events[2].action)
        assertEquals(EventOutcome.SUCCESS, events[2].outcome)
        assertEquals("他还在聊，先等一等", events[2].reason)

        assertEquals(EventAction.PROACTIVE_OPEN, events[3].action)
        assertEquals(EventOutcome.SUCCESS, events[3].outcome)
        assertEquals("刚开完会，窗外下雨了。", events[3].summary)

        assertEquals(EventAction.PROACTIVE_OPEN, events[4].action)
        assertEquals(EventOutcome.FAILED, events[4].outcome)
        assertEquals("生成超时", events[4].reason)
    }

    @Test
    fun `the local state survives a restart`() {
        val file = File(createTempDirectory("proactive-state").toFile(), "state.json")
        val situation = situation(SchedulePart.NOON, "在吃午饭")
        ProactiveStateStore(file).update {
            it.copy(
                situation = situation,
                lastOpportunityKey = "situation:noon",
                silentDate = today.toString(),
                silentCount = 2,
            )
        }

        val restored = ProactiveStateStore(file).read()
        assertEquals(situation, restored.situation)
        assertEquals("situation:noon", restored.lastOpportunityKey)
        assertEquals(2, restored.silentCount)
    }

    @Test
    fun `default frequency is two a day and tiers add more`() {
        val now = at(12)
        val previous = situation(SchedulePart.MORNING, "在改方案")
        val current = situation(SchedulePart.NOON, "在吃午饭")
        // 默认 2 条/天、最小间隔 3 小时。
        val config = RelationSettings(quietStart = "23:00", quietEnd = "07:00")

        fun opportunity(tier: Int, count: Int, lastProactiveAt: Long = 0) =
            ProactiveDecision.opportunity(
                now,
                relationship(lastContact = now - 5 * 3_600_000L, proactiveCount = count, lastProactiveAt = lastProactiveAt, tier = tier),
                config,
                busy = false,
                zone = zone,
                situation = current,
                previous = previous,
            )

        assertEquals("daily-cap", opportunity(tier = 0, count = 2).diagnosis.blocker)
        assertTrue(opportunity(tier = 2, count = 2).trigger != null, "亲近层级每天 3 条")
        assertEquals("daily-cap", opportunity(tier = 2, count = 3).diagnosis.blocker)
        assertTrue(opportunity(tier = 3, count = 3).trigger != null, "亲密层级每天 4 条")
        assertEquals("daily-cap", opportunity(tier = 3, count = 4).diagnosis.blocker)

        assertEquals("min-gap", opportunity(tier = 0, count = 0, lastProactiveAt = now - 2 * 3_600_000L).diagnosis.blocker)
        assertTrue(opportunity(tier = 0, count = 0, lastProactiveAt = now - 3 * 3_600_000L).trigger != null)
    }

    @Test
    fun `wait schedules a thirty minute recheck and a user message postpones it`() {
        val now = at(12)
        val next = ProactiveWakePlanner.nextReviewAt(
            now = now,
            plan = null,
            relationship = relationship(lastContact = now - 5 * 3_600_000L),
            config = RelationSettings(),
            zone = zone,
            waitRetryAt = now + ProactiveWakePlanner.WAIT_RECHECK_MS,
        )
        assertEquals(now + 30 * 60_000L, next)

        val file = File(createTempDirectory("proactive-wait").toFile(), "state.json")
        val store = ProactiveStateStore(file)
        store.update { it.copy(retryAt = now + ProactiveWakePlanner.WAIT_RECHECK_MS) }

        assertTrue(store.noteUserMessage(now + 10 * 60_000L), "用户在等待期间发消息，应重新计时")
        assertEquals(now + 40 * 60_000L, store.read().retryAt)

        val fresh = ProactiveStateStore(File(createTempDirectory("proactive-idle").toFile(), "state.json"))
        assertFalse(fresh.noteUserMessage(now), "没有在等待时不需要重排")
    }

    @Test
    fun `five silences add a gentle reminder to the prompt`() {
        val trigger = ProactiveTrigger.ScheduleShift(
            part = SchedulePart.NOON,
            doing = "在吃午饭",
            previousPart = SchedulePart.MORNING,
            previousDoing = "在改方案",
        )
        val four = RelationshipPrompt.opening(
            relationship = relationship(),
            config = RelationSettings(),
            trigger = trigger,
            allowSilence = true,
            silentStreak = 4,
        )
        val five = RelationshipPrompt.opening(
            relationship = relationship(),
            config = RelationSettings(),
            trigger = trigger,
            allowSilence = true,
            silentStreak = 5,
        )

        assertFalse(four.contains("很久没有主动开口"))
        assertTrue(five.contains("连续 5 次"))
        assertTrue(five.contains("很久没有主动开口"))
        assertTrue(five.contains("不想说也没关系"), "提醒不能变成必须开口的命令")
    }

    @Test
    fun `empty greetings and the silent marker are handled`() {
        assertNotNull(ProactiveGuard.check("你在干嘛呢"))
        assertNotNull(ProactiveGuard.check("在吗"))
        assertNull(ProactiveGuard.check("刚开完会，窗外下雨了。"))

        val silent = ProactiveReply.parse("SILENT: 正在忙")
        assertTrue(silent is ProactiveAnswer.Silent)
        assertEquals("正在忙", (silent as ProactiveAnswer.Silent).reason)

        val chineseSilent = ProactiveReply.parse("沉默：不想打扰")
        assertTrue(chineseSilent is ProactiveAnswer.Silent)

        val wait = ProactiveReply.parse("WAIT: 他还在聊，先等一等")
        assertTrue(wait is ProactiveAnswer.Wait)
        assertEquals("他还在聊，先等一等", (wait as ProactiveAnswer.Wait).reason)

        val speak = ProactiveReply.parse("刚开完会，窗外下雨了。")
        assertTrue(speak is ProactiveAnswer.Speak)
    }
}
