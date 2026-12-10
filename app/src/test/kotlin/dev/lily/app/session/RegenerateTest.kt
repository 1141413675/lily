package dev.lily.app.session

import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.app.MessageSource
import dev.lily.app.RunIds
import dev.lily.hands.MutableStopSignal
import dev.lily.api.AgentListener
import dev.lily.api.StopSignal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 「重新生成」。
 *
 * 要保证三件事：她那条回复被去掉、同一句话再问一次、模型上下文里上一轮也去了
 * （否则它会看见两版答案，然后顺着旧答案往下写）。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RegenerateTest {

    /** 记下每次收到的用户话，并让回复可控。 */
    private class ScriptedAgent : Agent {
        val turns = mutableListOf<String>()
        val forgotten = mutableListOf<String>()
        var reply = "第一版"

        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            turns += userMessage
            listener.onEvent(AgentEvent.Reply("t", reply))
        }

        override suspend fun runPhoneTask(goal: String, skillName: String?, listener: AgentListener, stop: StopSignal): AgentEvent.PhoneTaskFinished =
            throw UnsupportedOperationException()

        override suspend fun retryTurn(
            turnKey: String,
            userMessage: String,
            listener: AgentListener,
            stop: StopSignal,
        ) = handle(userMessage, listener, stop)

        override suspend fun forgetTurn(userMessage: String) {
            forgotten += userMessage
        }
    }

    @Test fun `regenerating replaces her reply and asks again`() = runTest(UnconfinedTestDispatcher()) {
        val agent = ScriptedAgent()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { agent },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.submit("今天累不累")
        advanceTimeBy(2_000)
        advanceUntilIdle()
        assertEquals(1, session.items.value.count { it is ChatItem.Assistant })

        agent.reply = "第二版"
        assertTrue(session.regenerate())

        // 她那条旧回复没了，只剩新的那条。
        val replies = session.items.value.filterIsInstance<ChatItem.Assistant>()
        assertEquals(1, replies.size)
        assertEquals("第二版", replies.first().text)
        // 同一句话问了两遍。
        assertEquals(listOf("今天累不累", "今天累不累"), agent.turns)
        // 上一轮也从上下文里去了。
        assertEquals(listOf("今天累不累"), agent.forgotten)
    }

    @Test fun `regenerating keeps the users message`() = runTest(UnconfinedTestDispatcher()) {
        val agent = ScriptedAgent()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { agent },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.submit("你在吗")
        advanceTimeBy(2_000)
        advanceUntilIdle()
        session.regenerate()
        advanceUntilIdle()

        assertEquals(1, session.items.value.count { it is ChatItem.User })
    }

    @Test fun `regenerating without any message does nothing`() = runTest(UnconfinedTestDispatcher()) {
        val agent = ScriptedAgent()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { agent },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        assertFalse(session.regenerate())
        assertTrue(agent.turns.isEmpty())
    }

    /** 先回一句、再挂在回合里：模拟「回复已经出现，但任务还没结束」。 */
    private class ReplyThenHangAgent : Agent {
        val gate = CompletableDeferred<Unit>()
        val forgotten = mutableListOf<String>()

        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            listener.onEvent(AgentEvent.Reply("t", "第一版"))
            gate.await()
        }

        override suspend fun runPhoneTask(goal: String, skillName: String?, listener: AgentListener, stop: StopSignal): AgentEvent.PhoneTaskFinished =
            throw UnsupportedOperationException()

        override suspend fun forgetTurn(userMessage: String) {
            forgotten += userMessage
        }
    }

    @Test fun `regenerating while busy keeps her reply`() = runTest(UnconfinedTestDispatcher()) {
        val agent = ReplyThenHangAgent()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { agent },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.submit("一句")
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(session.busy.value)

        // 回合没结束就不能重摇：否则旧回复被删、新回合又起不来，这段对话就永久没了。
        assertFalse(session.regenerate())
        assertEquals(listOf("第一版"), session.items.value.filterIsInstance<ChatItem.Assistant>().map { it.text })
        assertTrue(agent.forgotten.isEmpty())

        agent.gate.complete(Unit)
    }

    @Test fun `regenerating does not eat her proactive opening`() = runTest(UnconfinedTestDispatcher()) {
        val agent = ScriptedAgent()
        val session = AgentSession(
            scope = backgroundScope,
            agent = { agent },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.submit("一句")
        advanceTimeBy(2_000)
        advanceUntilIdle()
        session.postAssistant("我自己想接着说", MessageSource.PROACTIVE)

        assertTrue(session.regenerate())
        // 删的是这一轮的回复，不是她后来主动开口的那句。
        assertTrue(session.items.value.any { it is ChatItem.Assistant && it.text == "我自己想接着说" })
    }

    @Test fun `regenerating without a reply to the last message does nothing`() = runTest(UnconfinedTestDispatcher()) {
        val session = AgentSession(
            scope = backgroundScope,
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener { },
        )
        session.submit("一句")
        // 模型没配置：用户那条直接标成没发出去（气泡下给重试），没有可删的回复。
        assertFalse(session.regenerate())
        assertEquals(1, session.items.value.count { it is ChatItem.User })
        assertTrue(session.items.value.filterIsInstance<ChatItem.User>().single().failed)
        assertEquals(0, session.items.value.count { it is ChatItem.Error })
    }
}
