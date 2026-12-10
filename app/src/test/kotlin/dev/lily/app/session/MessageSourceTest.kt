package dev.lily.app.session

import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.api.StopSignal
import dev.lily.app.MessageSource
import dev.lily.app.RunIds
import dev.lily.hands.MutableStopSignal
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 每句话从哪儿来。
 *
 * 回话、主动开口、追一件没聊完的事——三种来路在聊天行和梦话日志里都分得开，
 * 后面「兑现」的时候才知道该重读哪一句。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MessageSourceTest {
    private class SilentAgent : Agent {
        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            listener.onEvent(AgentEvent.Reply("t", "回话"))
        }

        override suspend fun runPhoneTask(goal: String, skillName: String?, listener: AgentListener, stop: StopSignal): AgentEvent.PhoneTaskFinished =
            throw UnsupportedOperationException()

        override suspend fun forgetTurn(userMessage: String) = Unit
    }

    @Test fun `a reply is marked as a reply and reaches the log`() = runTest(UnconfinedTestDispatcher()) {
        val logged = mutableListOf<Triple<String, String, MessageSource?>>()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { SilentAgent() },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.onUtterance = { role, text, source -> logged += Triple(role, text, source); "id-$text" }

        session.submit("今天忙吗")
        advanceTimeBy(2_000)
        advanceUntilIdle()

        val reply = session.items.value.filterIsInstance<ChatItem.Assistant>().single()
        assertEquals(MessageSource.REPLY, reply.source)
        assertEquals(Triple("assistant", "回话", MessageSource.REPLY), logged.first { it.second == "回话" })
    }

    @Test fun `a proactive opening is not a reply`() = runTest(UnconfinedTestDispatcher()) {
        val logged = mutableListOf<Triple<String, String, MessageSource?>>()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.onUtterance = { role, text, source -> logged += Triple(role, text, source); null }

        session.postAssistant("刚醒，在阳台上")

        val row = session.items.value.filterIsInstance<ChatItem.Assistant>().single()
        assertEquals(MessageSource.PROACTIVE, row.source)
        assertEquals(Triple("assistant", "刚醒，在阳台上", MessageSource.PROACTIVE), logged.last())
    }

    @Test fun `a follow up says so`() = runTest(UnconfinedTestDispatcher()) {
        val session = AgentSession(
            scope = backgroundScope,
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.postAssistant("上次那件事怎么样了", MessageSource.FOLLOW_UP)

        val row = session.items.value.filterIsInstance<ChatItem.Assistant>().single()
        assertEquals(MessageSource.FOLLOW_UP, row.source)
    }

    @Test fun `the users own line has no source`() = runTest(UnconfinedTestDispatcher()) {
        val logged = mutableListOf<Triple<String, String, MessageSource?>>()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.onUtterance = { role, text, source -> logged += Triple(role, text, source); null }

        session.postAssistant("她自己的话")
        logged.clear()
        session.submit("你睡了吗")

        assertEquals(Triple("user", "你睡了吗", null), logged.last())
    }
}
