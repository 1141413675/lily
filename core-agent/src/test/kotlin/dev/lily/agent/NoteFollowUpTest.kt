package dev.lily.agent

import dev.lily.api.ToolCall
import kotlinx.coroutines.test.runTest
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * `note_followup`：她记下一件以后要回来问用户的事。
 *
 * 覆盖三件事：
 * 1. 没有登记簿就不出现这个工具（她不该假装能记住事）；
 * 2. 参数对不上就报错，不写半条；
 * 3. 这一轮用户说的话会一起带过去，用来核对那句原话。
 */
class NoteFollowUpTest {
    /** 2026-11-30 10:00 in the test JVM's own timezone, so「过去」和「将来」都算得准。 */
    private val nowMillis = LocalDateTime.of(2026, 11, 30, 10, 0)
        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun harness(
        note: (suspend (FollowUpNote) -> String)? = null,
    ) = Harness(clock = { nowMillis }, noteFollowUp = note)

    @Test
    fun toolIsAbsentWithoutARegistry() = runTest {
        val h = harness()
        h.chat.reply("好")

        h.agent.handle("在吗", h.events, h.stop)

        val names = h.chat.requests[0].tools.map { it.name }
        assertFalse(AgentTools.NOTE_FOLLOWUP in names)
        assertEquals(builtInToolNames(), names)
    }

    @Test
    fun toolIsOfferedWithARegistry() = runTest {
        val h = harness(note = { "记下了。" })
        h.chat.reply("好")

        h.agent.handle("在吗", h.events, h.stop)

        val names = h.chat.requests[0].tools.map { it.name }
        assertTrue(AgentTools.NOTE_FOLLOWUP in names)
        assertEquals(builtInToolNames(followUp = true), names)
    }

    @Test
    fun theNoteReachesTheRegistryWithTheUsersWords() = runTest {
        val seen = mutableListOf<FollowUpNote>()
        val h = harness(note = { seen += it; "记下了。" })
        h.chat.tools(
            ToolCall(
                "c1",
                AgentTools.NOTE_FOLLOWUP,
                """{"topic":"搬家的事","quote":"下周搬家","at":"2026-12-01T09:00","for":"小安"}""",
            ),
        ).reply("好，我记着。")

        h.agent.handle("你记着下周搬家那事，回头问我", h.events, h.stop)

        val note = seen.single()
        assertEquals("搬家的事", note.topic)
        assertEquals("下周搬家", note.quote)
        assertEquals("你记着下周搬家那事，回头问我", note.currentUser)
        assertEquals("小安", note.forRole)
        assertTrue((note.dueAt ?: 0L) > 0L)
    }

    @Test
    fun withoutATimeItIsDueWheneverSheHasAChance() = runTest {
        val seen = mutableListOf<FollowUpNote>()
        val h = harness(note = { seen += it; "记下了。" })
        h.chat.tools(ToolCall("c1", AgentTools.NOTE_FOLLOWUP, """{"topic":"搬家的事"}"""))
            .reply("好，我记着。")

        h.agent.handle("你记着回头问我搬家的事", h.events, h.stop)

        assertEquals(null, seen.single().dueAt)
        assertEquals("", seen.single().quote)
        assertEquals(null, seen.single().forRole)
    }

    @Test
    fun aMissingTopicIsAnErrorAndNothingIsRecorded() = runTest {
        val seen = mutableListOf<FollowUpNote>()
        val h = harness(note = { seen += it; "记下了。" })
        h.chat.tools(ToolCall("c1", AgentTools.NOTE_FOLLOWUP, """{"quote":"下周搬家"}"""))
            .reply("要问什么？")

        h.agent.handle("记一下", h.events, h.stop)

        assertTrue(seen.isEmpty())
        val result = h.chat.requests[1].messages.last().text
        assertTrue("\"error\"" in result)
        assertTrue("topic" in result)
    }

    @Test
    fun aTimeInThePastIsAnErrorAndNothingIsRecorded() = runTest {
        val seen = mutableListOf<FollowUpNote>()
        val h = harness(note = { seen += it; "记下了。" })
        h.chat.tools(
            ToolCall("c1", AgentTools.NOTE_FOLLOWUP, """{"topic":"搬家的事","at":"2020-01-01T09:00"}"""),
        ).reply("那个时间已经过去了。")

        h.agent.handle("记一下", h.events, h.stop)

        assertTrue(seen.isEmpty())
        val result = h.chat.requests[1].messages.last().text
        assertTrue("\"error\"" in result)
        assertTrue("已经过去" in result)
    }

    @Test
    fun aMalformedTimeIsAnError() = runTest {
        val seen = mutableListOf<FollowUpNote>()
        val h = harness(note = { seen += it; "记下了。" })
        h.chat.tools(
            ToolCall("c1", AgentTools.NOTE_FOLLOWUP, """{"topic":"搬家的事","at":"明早"}"""),
        ).reply("想让我明天几点问你？")

        h.agent.handle("记一下", h.events, h.stop)

        assertTrue(seen.isEmpty())
        val result = h.chat.requests[1].messages.last().text
        assertTrue("\"error\"" in result)
        assertTrue("ISO-8601" in result)
    }

    @Test
    fun onlyOneNotePerTurn() = runTest {
        var calls = 0
        val h = harness(note = { calls++; "记下了。" })
        h.chat.tools(
            ToolCall("c1", AgentTools.NOTE_FOLLOWUP, """{"topic":"第一件事"}"""),
            ToolCall("c2", AgentTools.NOTE_FOLLOWUP, """{"topic":"第二件事"}"""),
        ).reply("两件都记下了。")

        h.agent.handle("记两件事", h.events, h.stop)

        assertEquals(2, calls)
    }

    @Test
    fun sheCannotKeepNotingForeverInOneTurn() = runTest {
        var calls = 0
        val h = harness(note = { calls++; "记下了。" })
        val callsInTurn = (1..5).map { index ->
            ToolCall("c$index", AgentTools.NOTE_FOLLOWUP, """{"topic":"第${index}件事"}""")
        }
        h.chat.tools(*callsInTurn.toTypedArray()).reply("都记下了。")

        h.agent.handle("记五件事", h.events, h.stop)

        assertEquals(ChatTools.MAX_FOLLOWUPS_PER_TURN, calls)
        val result = h.chat.requests[1].messages.last().text
        assertTrue("已经记过" in result)
    }
}
