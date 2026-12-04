package dev.lily.app.session

import dev.lily.api.Action
import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.api.ApprovalAnswer
import dev.lily.api.ApprovalRequest
import dev.lily.api.ApprovalScope
import dev.lily.api.StopSignal
import dev.lily.agent.PaymentSafety
import dev.lily.app.RunIds
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.hands.AccessibilityDevice
import dev.lily.hands.MutableStopSignal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AgentSessionTest {
    private val traced = mutableListOf<AgentEvent>()
    private val trace = AgentListener { traced += it }

    private fun TestScope.session(agent: Agent?) = AgentSession(
        scope = backgroundScope,
        agent = { agent },
        runIds = RunIds(),
        stopSignal = MutableStopSignal(),
        trace = trace,
    )

    /** Answers like LilyAgent: asks once through the session, then finishes. */
    private class AskingAgent(private val users: () -> AgentSession) : Agent {
        val gate = CompletableDeferred<Unit>()

        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            val answer = users().ask("t1", "去哪里？", false)
            listener.onEvent(AgentEvent.Reply("t1", "好的，去$answer"))
        }

        override suspend fun runPhoneTask(goal: String, skillName: String?, listener: AgentListener, stop: StopSignal): AgentEvent.PhoneTaskFinished {
            listener.onEvent(AgentEvent.PhoneTaskStarted("ignored", goal, skillName))
            gate.await()
            throw IllegalStateException("boom")
        }

        /** 假 Agent 不记历史，记一下被忘掉的话就好。 */
        val forgotten = mutableListOf<String>()

        override suspend fun forgetTurn(userMessage: String) {
            forgotten += userMessage
        }
    }

    /** 只记表情备注的假 Agent。 */
    private class NoteAgent : Agent {
        val notes = mutableListOf<String>()

        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) = Unit

        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)

        override suspend fun forgetTurn(userMessage: String) = Unit

        override suspend fun noteReaction(note: String) {
            notes += note
        }
    }

    /** 固定回一句的假 Agent，用来验回复里的贴表情标记。 */
    private class ReplyAgent(private val text: String) : Agent {
        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            listener.onEvent(AgentEvent.Reply("t", text))
        }

        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)

        override suspend fun forgetTurn(userMessage: String) = Unit
    }

    /** 先逐字吐两句，再给完整 Reply 或失败。 */
    private class StreamingAgent(private val fail: Boolean) : Agent {
        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            listener.onDelta("t", "你")
            listener.onDelta("t", "你好")
            if (fail) listener.onEvent(AgentEvent.Failed("t", "连接断了")) else listener.onEvent(AgentEvent.Reply("t", "你好呀"))
        }

        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)

        override suspend fun forgetTurn(userMessage: String) = Unit
    }

    @Test fun `streaming deltas update one row and the final reply replaces it`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(StreamingAgent(fail = false))
        assertIs<AgentSession.Submit.Started>(s.submit("hi"))
        advanceUntilIdle()
        val assistants = s.items.value.filterIsInstance<ChatItem.Assistant>()
        assertEquals(1, assistants.size)
        assertEquals("你好呀", assistants.single().text)
    }

    @Test fun `a failed stream keeps the partial text instead of dropping it`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(StreamingAgent(fail = true))
        assertIs<AgentSession.Submit.Started>(s.submit("hi"))
        advanceUntilIdle()
        val assistants = s.items.value.filterIsInstance<ChatItem.Assistant>()
        assertEquals(1, assistants.size)
        assertEquals("你好", assistants.single().text)
        assertTrue(s.items.value.any { it is ChatItem.Error })
        assertFalse(s.busy.value)
    }

    @Test fun `debug run without models still ends with terminal events`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(null)
        assertFalse(s.runPhoneTask("打开设置", null, "r1"))
        assertEquals(listOf("Failed", "PhoneTaskFinished"), traced.map { it::class.simpleName })
        assertTrue(traced.all { it.taskId == "r1" })
    }

    @Test fun `next chat input answers the agent's question`() = runTest(UnconfinedTestDispatcher()) {
        lateinit var s: AgentSession
        s = session(AskingAgent { s })
        assertIs<AgentSession.Submit.Started>(s.submit("打车"))
        assertNotNull(s.question.value)
        assertIs<AgentSession.Submit.Answered>(s.submit("家"))
        advanceUntilIdle()
        assertEquals("好的，去家", (traced.last() as AgentEvent.Reply).text)
        assertFalse(s.busy.value)
    }

    @Test fun `a crashed task is closed with Failed and PhoneTaskFinished`() = runTest(UnconfinedTestDispatcher()) {
        lateinit var s: AgentSession
        val agent = AskingAgent { s }
        s = session(agent)
        assertTrue(s.runPhoneTask("goal", null, "r2"))
        assertFalse(s.runPhoneTask("second", null, "r3")) // busy: r3 is closed right away
        assertEquals(listOf("Failed", "PhoneTaskFinished"), traced.filter { it.taskId == "r3" }.map { it::class.simpleName })
        agent.gate.complete(Unit)
        advanceUntilIdle()
        val r2 = traced.filter { it.taskId == "r2" }.map { it::class.simpleName }
        assertEquals(listOf("Failed", "PhoneTaskFinished"), r2)
        assertFalse(s.busy.value)
    }

    @Test fun `approval card answers and stop denies`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(null)
        val request = ApprovalRequest("t", Action.Tap(nodeId = 1, target = "支付"), "确认支付？", "confirmation word '支付'")
        val first = backgroundScope.launch { assertEquals(ApprovalAnswer(true, ApprovalScope.TASK), s.request(request)) }
        val pending = assertNotNull(s.approval.value)
        s.answerApproval(ApprovalAnswer(false), approvalId = pending.id + 100) // stale id: ignored
        s.answerApproval(ApprovalAnswer(true, ApprovalScope.TASK), approvalId = pending.id)
        first.join()
        assertEquals(null, s.approval.value)
        assertTrue(s.items.value.last() is ChatItem.Progress)
    }

    @Test fun `reacting to her image tells the model`() = runTest(UnconfinedTestDispatcher()) {
        val agent = NoteAgent()
        val s = session(agent)
        s.postAssistantImage("/tmp/她发的图.png")
        val id = s.items.value.last().id
        s.react(id, "❤️")
        advanceUntilIdle()
        assertEquals("❤️", s.items.value.last().reactionOrNull())
        assertEquals(listOf("[用户给你贴了 ❤️]"), agent.notes)

        s.react(id, null)
        advanceUntilIdle()
        assertEquals(null, s.items.value.last().reactionOrNull())
        assertTrue(agent.notes.last().contains("取消"))
    }

    @Test fun `feed notice reaches the model without starting a reply`() = runTest(UnconfinedTestDispatcher()) {
        val agent = NoteAgent()
        val s = session(agent)

        s.noteFeed("[动态通知] 用户刚发了一条动态（fd-1）：今天去了书店。")
        advanceUntilIdle()

        assertEquals(1, agent.notes.size)
        assertTrue("[动态通知]" in agent.notes.single())
        // 只是让她知道，不自动回、不自动点赞评论。
        assertTrue(s.items.value.isEmpty())
    }

    @Test fun `reacting to my own message stays local`() = runTest(UnconfinedTestDispatcher()) {
        val agent = NoteAgent()
        val s = session(agent)
        assertIs<AgentSession.Submit.Started>(s.submit("在吗"))
        val userId = s.items.value.filterIsInstance<ChatItem.User>().single().id
        s.react(userId, "😂")
        advanceUntilIdle()
        assertEquals("😂", s.items.value.first { it.id == userId }.reactionOrNull())
        assertTrue(agent.notes.isEmpty())
    }

    @Test fun `her reply can react to the user message`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(ReplyAgent("好呀 [[react:😂]]"))
        assertIs<AgentSession.Submit.Started>(s.submit("晚安"))
        advanceUntilIdle()
        assertEquals("😂", s.items.value.filterIsInstance<ChatItem.User>().single().reaction)
        assertEquals("好呀", s.items.value.filterIsInstance<ChatItem.Assistant>().single().text)
    }

    @Test fun `forwarded rows land in the target session with their type`() = runTest(UnconfinedTestDispatcher()) {
        val target = session(null)
        target.postForwardedText("这句转给你")
        target.postForwardedSticker("/tmp/表情.png")
        target.postForwardedFeed(ChatItem.UserFeedShare(1, "p", "她", false, "看", emptyList(), 1L))
        assertEquals(3, target.items.value.size)
        assertIs<ChatItem.User>(target.items.value[0])
        assertIs<ChatItem.UserSticker>(target.items.value[1])
        assertIs<ChatItem.UserFeedShare>(target.items.value[2])
    }

    @Test fun `phone task failure is visible and typed`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(null)
        val cases = listOf(
            AccessibilityDevice.NOT_CONNECTED to "前置条件不满足",
            PaymentSafety.REFUSAL to "安全策略拦下",
            "用户已停止任务" to "已由你中止",
            "还没有配置模型。" to "没有这个能力",
            "操作模型暂时不可用，任务中止。" to "执行失败",
        )
        cases.forEachIndexed { index, (reason, label) ->
            val id = "t$index"
            s.listener.onEvent(AgentEvent.PhoneTaskStarted(id, "目标", null))
            s.listener.onEvent(AgentEvent.Failed(id, reason))
            s.listener.onEvent(AgentEvent.PhoneTaskFinished(id, false, reason, 2))

            val row = s.items.value.filterIsInstance<ChatItem.Error>().last()
            assertTrue(row.text.contains(label), "expected <$label> in <${row.text}>")
            assertFalse(row.text.isBlank())
        }
    }

    @Test fun `unconfigured phone task is presented as a capability fact`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(null)
        assertFalse(s.runPhoneTask("打开设置", null, "r-cap"))
        val row = assertNotNull(s.items.value.filterIsInstance<ChatItem.Error>().lastOrNull())
        assertTrue(row.text.contains("没有这个能力"), row.text)
        assertFalse(row.text.contains("网络"), row.text)
    }

    @Test fun `phone task event records the failure kind`() = runTest(UnconfinedTestDispatcher()) {
        val exp = ExperienceLog(File(createTempDirectory("events").toFile(), "events"))
        val s = AgentSession(
            scope = backgroundScope,
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = trace,
            experience = exp,
        )
        s.listener.onEvent(AgentEvent.PhoneTaskStarted("t", "打开设置", null))
        s.listener.onEvent(AgentEvent.Failed("t", AccessibilityDevice.NOT_CONNECTED))
        s.listener.onEvent(AgentEvent.PhoneTaskFinished("t", false, AccessibilityDevice.NOT_CONNECTED, 1))

        val event = assertNotNull(exp.recent(5).lastOrNull { it.channel == EventChannel.PHONE_TASK })
        assertEquals(EventOutcome.BLOCKED, event.outcome)
        assertEquals("precondition", event.meta["failureKind"])
    }

    @Test fun `chat turn exception is recorded even without a Failed event`() = runTest(UnconfinedTestDispatcher()) {
        val exp = ExperienceLog(File(createTempDirectory("events").toFile(), "events"))
        val s = AgentSession(
            scope = backgroundScope,
            agent = { ThrowingAgent() },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = trace,
            experience = exp,
        )
        assertIs<AgentSession.Submit.Started>(s.submit("在吗"))
        advanceUntilIdle()

        val event = assertNotNull(exp.recent(5).lastOrNull { it.channel == EventChannel.CHAT })
        assertEquals(EventOutcome.FAILED, event.outcome)
        assertEquals("网络断了", event.reason)
    }

    private class ThrowingAgent : Agent {
        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            throw IllegalStateException("网络断了")
        }

        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)

        override suspend fun forgetTurn(userMessage: String) = Unit
    }
}
