package dev.lily.app.relationship

import dev.lily.app.settings.RelationSettings
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 钩子到期时她要不要开口。
 *
 * 覆盖四件事：
 * 1. 到期的钩子比「用户没说话」更该先开口；
 * 2. 没到期的钩子不催；
 * 3. 免打扰、每日上限、最小间隔照样管得住它；
 * 4. 诊断里说得清今天有几条钩子到期。
 */
class HookDecisionTest {
    private val zone = ZoneOffset.UTC
    private val today = LocalDate.of(2026, 11, 30)

    private fun at(hour: Int = 12, minute: Int = 0): Long =
        LocalDateTime.of(today, java.time.LocalTime.of(hour, minute)).toInstant(ZoneOffset.UTC).toEpochMilli()

    private fun relationship(
        lastContact: Long = 0,
        proactiveCount: Int = 0,
        lastProactiveAt: Long = 0,
    ) = Relationship(
        since = "2026-11-01",
        interactions = 10,
        lastContactAt = lastContact,
        proactiveDate = if (proactiveCount > 0) today.toString() else "",
        proactiveCount = proactiveCount,
        lastProactiveAt = lastProactiveAt,
    )

    private fun hook(id: String = "h1", dueAt: Long = 0, topic: String = "搬家的事") = HookDue(
        id = id,
        topic = topic,
        quote = "下周搬家",
        dueAt = dueAt,
        createdAt = 1_700_000_000_000L,
    )

    @Test
    fun `a due hook is asked before falling back to silence`() {
        val now = at()
        val trigger = ProactiveDecision.decide(
            now,
            relationship(lastContact = now - 30 * 3_600_000L),
            RelationSettings(),
            busy = false,
            zone = zone,
            hooks = listOf(hook(dueAt = now - 1_000)),
        )

        assertTrue(trigger is ProactiveTrigger.Hook)
        assertEquals("h1", (trigger as ProactiveTrigger.Hook).hook.id)
    }

    @Test
    fun `a hook that is not due yet is not asked`() {
        val now = at()
        val trigger = ProactiveDecision.decide(
            now,
            relationship(lastContact = now - 30 * 3_600_000L),
            RelationSettings(),
            busy = false,
            zone = zone,
            hooks = listOf(hook(dueAt = now + 3_600_000L)),
        )

        assertTrue(trigger is ProactiveTrigger.Absence)
    }

    @Test
    fun `quiet hours still stop a hook`() {
        val now = at(hour = 23)
        val quiet = ProactiveDecision.evaluate(
            now,
            relationship(lastContact = now - 30 * 3_600_000L),
            RelationSettings(),
            busy = false,
            zone = zone,
            hooks = listOf(hook(dueAt = now - 1_000)),
        )
        assertNull(quiet.trigger)
        assertEquals("quiet-hours", quiet.diagnosis.blocker)
    }

    /**
     * 答应过的事不受「每天几条」「隔多久」约束：那是承诺，不是闲聊。
     * 但问候排在她前面，那一轮走平常的路，该挡还是挡。
     */
    @Test
    fun `a promise is not stopped by the daily cap or the minimum gap`() {
        val noon = at()
        val capped = ProactiveDecision.evaluate(
            noon,
            relationship(lastContact = noon - 30 * 3_600_000L, proactiveCount = 1, lastProactiveAt = noon - 600_000L),
            RelationSettings(),
            busy = false,
            zone = zone,
            hooks = listOf(hook(dueAt = noon - 1_000)),
            hooksOnly = true,
        )
        assertTrue(capped.trigger is ProactiveTrigger.Hook)

        // 问候待发时不豁免：问候本身受上限管，钩子下一趟再来。
        val greeting = ProactiveDecision.evaluate(
            noon,
            relationship(lastContact = noon - 30 * 3_600_000L, proactiveCount = 1, lastProactiveAt = noon - 600_000L)
                .copy(pendingGreetingAt = noon - 1_000),
            RelationSettings(maxPerDay = 1, minGapHours = 8),
            busy = false,
            zone = zone,
            hooks = listOf(hook(dueAt = noon - 1_000)),
        )
        assertNull(greeting.trigger)
        assertEquals("daily-cap", greeting.diagnosis.blocker)
    }

    @Test
    fun `the diagnosis counts the hooks that are due`() {
        val now = at()
        val outcome = ProactiveDecision.evaluate(
            now,
            relationship(),
            RelationSettings(),
            busy = false,
            zone = zone,
            hooks = listOf(hook("h1", dueAt = now - 1_000), hook("h2", dueAt = now - 2_000)),
        )

        assertEquals(2, outcome.diagnosis.hookCandidates)
        assertNotNull(outcome.diagnosis.trigger)
    }

    @Test
    fun `the fallback asks about the words the user actually said`() {
        val text = RelationshipPrompt.fallback(
            ProactiveTrigger.Hook(hook(topic = "搬家的事")),
            RelationSettings(),
        )

        assertTrue("下周搬家" in text)
        assertTrue("后来怎么样了" in text)
    }

    /**
     * 闹钟不能定在「现在」。
     *
     * 到期的钩子被免打扰、每日上限、最小间隔挡住时，闹钟要是还定在「现在」，
     * 它就会一直响、一直问不出去——一晚上几百次。
     */
    @Test
    fun `a blocked hook waits for the moment it can actually be asked`() {
        val now = at(hour = 23)
        val config = RelationSettings(quietStart = "22:30", quietEnd = "08:00")

        // 夜里：等免打扰结束。
        val afterQuiet = ProactiveDecision.nextAllowedAt(
            now,
            relationship(lastContact = now - 30 * 3_600_000L),
            config,
            zone,
        )
        assertNotNull(afterQuiet)
        assertTrue(afterQuiet!! > now, "要等到早上，不是现在")

        // 白天但今天已经开过口：等第二天。
        val noon = at()
        val afterCap = ProactiveDecision.nextAllowedAt(
            noon,
            relationship(lastContact = noon - 30 * 3_600_000L, proactiveCount = 1),
            RelationSettings(maxPerDay = 1, minGapHours = 8),
            zone,
        )
        assertNotNull(afterCap)
        assertTrue(afterCap!! > noon, "要等到明天，不是现在")

        // 刚开过口：等间隔走完。
        val afterGap = ProactiveDecision.nextAllowedAt(
            noon,
            relationship(lastContact = noon - 30 * 3_600_000L, lastProactiveAt = noon - 3_600_000L),
            RelationSettings(),
            zone,
        )
        assertNotNull(afterGap)
        assertTrue(afterGap!! > noon, "要等间隔走完，不是现在")
    }

    @Test
    fun `an open hook can be asked right away`() {
        val now = at()
        val at2 = ProactiveDecision.nextAllowedAt(
            now,
            relationship(lastContact = now - 30 * 3_600_000L),
            RelationSettings(),
            zone,
        )

        assertEquals(now, at2)
    }

    @Test
    fun `a promise only waits for quiet hours`() {
        val noon = at()
        val capped = relationship(lastContact = noon - 30 * 3_600_000L, proactiveCount = 1, lastProactiveAt = noon - 600_000L)

        // 上限和间隔都不挡它：现在就能问。
        assertEquals(noon, ProactiveDecision.nextAllowedAt(noon, capped, RelationSettings(), zone, promise = true))

        // 但夜里还是不问：等到早上。
        val night = at(hour = 23)
        val morning = LocalDateTime.of(today.plusDays(1), java.time.LocalTime.of(8, 0))
            .toInstant(ZoneOffset.UTC).toEpochMilli()
        assertEquals(
            morning,
            ProactiveDecision.nextAllowedAt(night, capped, RelationSettings(), zone, promise = true),
        )
    }

    @Test
    fun `a closed switch means no asking at all`() {
        val now = at()
        val at2 = ProactiveDecision.nextAllowedAt(
            now,
            relationship(),
            RelationSettings(proactive = false),
            zone,
        )

        assertNull(at2)
    }
}
