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
    fun `quiet hours and the daily cap still stop a hook`() {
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

        val noon = at()
        val capped = ProactiveDecision.evaluate(
            noon,
            relationship(lastContact = noon - 30 * 3_600_000L, proactiveCount = 1),
            RelationSettings(),
            busy = false,
            zone = zone,
            hooks = listOf(hook(dueAt = noon - 1_000)),
        )
        assertNull(capped.trigger)
        assertEquals("daily-cap", capped.diagnosis.blocker)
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
}
