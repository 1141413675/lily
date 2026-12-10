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
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
        advanceTimeBy(2_000)
        advanceUntilIdle()
        val assistants = s.items.value.filterIsInstance<ChatItem.Assistant>()
        assertEquals(1, assistants.size)
        assertEquals("你好呀", assistants.single().text)
    }

    @Test fun `call turns stay available to the controller but not to the chat timeline`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(ReplyAgent("我在"))
        assertIs<AgentSession.Submit.Started>(s.submit("喂", immediate = true, fromCall = true))
        advanceUntilIdle()

        assertEquals(2, s.items.value.size, "控制器要靠完整列表等待这一轮回复")
        assertTrue(s.visibleItemsNow().isEmpty(), "通话逐句内容不进入普通聊天")

        s.postCallRecord(
            startedAt = 10,
            connectedAt = 20,
            endedAt = 30,
            outcome = CallOutcome.CONNECTED,
            reason = null,
            incoming = false,
        )
        val record = assertIs<ChatItem.CallRecord>(s.visibleItemsNow().single())
        assertEquals(20, record.connectedAt)
        assertFalse(record.incoming)
    }

    @Test fun `legacy call cleanup only removes single-turn rows matching a call transcript`() = runTest(UnconfinedTestDispatcher()) {
        val dir = createTempDirectory("legacy-call").toFile()
        try {
            val history = File(dir, "history.json")
            ChatHistoryStore(history).save(
                listOf(
                    ChatItem.User(1, "喂", turnId = "u:1"),
                    ChatItem.Assistant(2, "我在"),
                    ChatItem.User(4, "喂", turnId = "b:4"),
                    ChatItem.Assistant(5, "普通聊天的回复"),
                ),
            )
            val s = AgentSession(
                scope = backgroundScope,
                agent = { null },
                runIds = RunIds(),
                stopSignal = MutableStopSignal(),
                trace = trace,
                historyFile = history,
            )

            assertEquals(2, s.removeLegacyCallTurns(setOf("喂")))
            assertEquals(listOf(4L, 5L), s.items.value.map { it.id })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `a failed stream keeps the partial text instead of dropping it`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(StreamingAgent(fail = true))
        assertIs<AgentSession.Submit.Started>(s.submit("hi"))
        advanceTimeBy(2_000)
        advanceUntilIdle()
        val assistants = s.items.value.filterIsInstance<ChatItem.Assistant>()
        assertEquals(1, assistants.size)
        assertEquals("你好", assistants.single().text)
        assertTrue(s.items.value.any { it is ChatItem.Error })
        assertFalse(s.busy.value)
    }

    /** 进程在回复中途被杀：重启后把那句标成没发出去，半截回复不留下。 */
    @Test fun `an interrupted turn comes back retryable`() = runTest(UnconfinedTestDispatcher()) {
        val dir = createTempDirectory("session").toFile()
        try {
            val history = File(dir, "history.json")
            history.writeText(
                """[{"kind":"user","id":1,"text":"在吗"},""" +
                    """{"kind":"assistant","id":2,"text":"你","streaming":true}]""",
            )
            File(dir, "history.json.turn").writeText("1")

            val s = AgentSession(
                scope = backgroundScope,
                agent = { null },
                runIds = RunIds(),
                stopSignal = MutableStopSignal(),
                trace = trace,
                historyFile = history,
            )
            val user = s.items.value.filterIsInstance<ChatItem.User>().single()
            assertTrue(user.failed)
            assertTrue(s.items.value.none { it is ChatItem.Assistant })
        } finally {
            dir.deleteRecursively()
        }
    }

    /** 已经收到完整回复（只是没来得及删标记）的，不该被误标成失败。 */
    @Test fun `a completed turn is not marked failed by a stale marker`() = runTest(UnconfinedTestDispatcher()) {
        val dir = createTempDirectory("session").toFile()
        try {
            val history = File(dir, "history.json")
            history.writeText(
                """[{"kind":"user","id":1,"text":"在吗"},""" +
                    """{"kind":"assistant","id":2,"text":"在的"}]""",
            )
            File(dir, "history.json.turn").writeText("1")

            val s = AgentSession(
                scope = backgroundScope,
                agent = { null },
                runIds = RunIds(),
                stopSignal = MutableStopSignal(),
                trace = trace,
                historyFile = history,
            )
            assertFalse(s.items.value.filterIsInstance<ChatItem.User>().single().failed)
            assertEquals("在的", s.items.value.filterIsInstance<ChatItem.Assistant>().single().text)
        } finally {
            dir.deleteRecursively()
        }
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
        advanceTimeBy(2_000)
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
        advanceTimeBy(2_000)
        advanceUntilIdle()
        assertEquals("😂", s.items.value.filterIsInstance<ChatItem.User>().single().reaction)
        assertEquals("好呀", s.items.value.filterIsInstance<ChatItem.Assistant>().single().text)
    }

    @Test fun `her reply sends a sticker by id from the library`() = runTest(UnconfinedTestDispatcher()) {
        val dir = createTempDirectory("sticker").toFile()
        try {
            val file = File(dir, "st-fluent-happy.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            val s = AgentSession(
                scope = backgroundScope,
                agent = { ReplyAgent("[[sticker:st-fluent-happy]]") },
                runIds = RunIds(),
                stopSignal = MutableStopSignal(),
                trace = trace,
                stickerFile = { id -> file.absolutePath.takeIf { id == "st-fluent-happy" } },
            )
            assertIs<AgentSession.Submit.Started>(s.submit("今天很开心"))
            advanceTimeBy(2_000)
            advanceUntilIdle()
            val sticker = assertIs<ChatItem.AssistantSticker>(s.items.value.last())
            assertEquals(file.absolutePath, sticker.file)
        } finally {
            dir.deleteRecursively()
        }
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
        advanceTimeBy(2_000)
        advanceUntilIdle()

        val event = assertNotNull(exp.recent(5).lastOrNull { it.channel == EventChannel.CHAT })
        assertEquals(EventOutcome.FAILED, event.outcome)
        assertEquals("网络断了", event.reason)
    }

    @Test fun `user sticker is sent as a sentence and kept in the chat`() = runTest(UnconfinedTestDispatcher()) {
        val agent = CapturingAgent()
        val s = session(agent)

        assertIs<AgentSession.Submit.Started>(
            s.sendSticker(UserStickerInfo("st-fluent-hug", "/tmp/hug.png", "抱抱", listOf("安慰", "难过"))),
        )
        advanceTimeBy(2_000)
        advanceUntilIdle()

        val row = assertIs<ChatItem.UserSticker>(s.items.value.single { it is ChatItem.UserSticker })
        assertEquals("st-fluent-hug", row.stickerId)
        assertEquals("抱抱", row.name)
        assertEquals(listOf("安慰", "难过"), row.tags)
        assertFalse(row.failed)
        // 角色收到的不是路径，而是一句能接住的话：名字 + 情绪场景。
        assertEquals(1, agent.prompts.size)
        assertTrue(agent.prompts.single().contains("抱抱"))
        assertTrue(agent.prompts.single().contains("安慰"))
        assertTrue(agent.prompts.single().contains("难过"))
    }

    @Test fun `restored sticker still seeds the model context`() = runTest(UnconfinedTestDispatcher()) {
        val dir = createTempDirectory("sticker-context").toFile()
        val file = File(dir, "chat.json")
        ChatHistoryStore(file).save(
            listOf(ChatItem.UserSticker(1, "/tmp/hug.png", "st-fluent-hug", "抱抱", listOf("安慰", "难过"))),
        )
        val seeded = mutableListOf<dev.lily.api.ChatMessage>()

        AgentSession(
            scope = backgroundScope,
            agent = { null },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = trace,
            historyFile = file,
            seedMemory = { seeded += it },
        )

        val message = seeded.single()
        assertEquals(dev.lily.api.ChatRole.USER, message.role)
        assertTrue(message.text.contains("抱抱"))
        assertTrue(message.text.contains("安慰"))
        assertTrue(message.text.contains("难过"))
    }

    @Test fun `sticker without a model is kept and marked failed`() = runTest(UnconfinedTestDispatcher()) {
        val s = session(null)
        assertEquals(
            AgentSession.Submit.NotConfigured,
            s.sendSticker(UserStickerInfo("st-x", "/tmp/x.png", "抱抱", listOf("安慰"))),
        )
        val row = assertIs<ChatItem.UserSticker>(s.items.value.single { it is ChatItem.UserSticker })
        assertTrue(row.failed)
    }

    private class CapturingAgent(
        private val failFirst: Boolean = false,
        private val gate: CompletableDeferred<Unit>? = null,
        var failAll: Boolean = false,
    ) : Agent {
        data class Call(val turnKey: String?, val prompt: String, val retry: Boolean)

        val prompts = mutableListOf<String>()
        val calls = mutableListOf<Call>()
        val forgotten = mutableListOf<Pair<String?, String>>()
        private var attempts = 0

        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            perform(null, userMessage, listener)
        }

        override suspend fun handleTurn(
            turnKey: String,
            userMessage: String,
            listener: AgentListener,
            stop: StopSignal,
        ) {
            perform(turnKey, userMessage, listener)
        }

        private suspend fun perform(turnKey: String?, userMessage: String, listener: AgentListener) {
            attempts++
            prompts += userMessage
            calls += Call(turnKey, userMessage, false)
            gate?.await()
            if (failAll || (failFirst && attempts == 1)) throw IllegalStateException("网络断了")
            listener.onEvent(AgentEvent.Reply("t", "抱抱你"))
        }

        override suspend fun retryTurn(
            turnKey: String,
            userMessage: String,
            listener: AgentListener,
            stop: StopSignal,
        ) {
            calls += Call(turnKey, userMessage, true)
            attempts++
            listener.onEvent(AgentEvent.Reply("retry", "这次好了"))
        }

        override suspend fun forgetTurn(turnKey: String, userMessage: String) {
            forgotten += turnKey to userMessage
        }

        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)

        override suspend fun forgetTurn(userMessage: String) = Unit
    }

    @Test fun `quick consecutive messages become one numbered batch with one turn key`() =
        runTest(UnconfinedTestDispatcher()) {
            val agent = CapturingAgent()
            val s = session(agent)

            val first = assertIs<AgentSession.Submit.Started>(s.submit("我想"))
            advanceTimeBy(800)
            val second = assertIs<AgentSession.Submit.Started>(s.submit("问你一件事"))
            advanceTimeBy(800)
            val third = assertIs<AgentSession.Submit.Started>(s.submit("周末有空吗"))
            assertEquals(first.turnId, second.turnId)
            assertEquals(first.turnId, third.turnId)
            assertTrue(s.busy.value)

            advanceTimeBy(2_000)
            advanceUntilIdle()

            assertEquals(1, agent.calls.size)
            val call = agent.calls.single()
            assertEquals(first.turnId, call.turnKey)
            assertTrue(call.prompt.contains("1. 我想"))
            assertTrue(call.prompt.contains("2. 问你一件事"))
            assertTrue(call.prompt.contains("3. 周末有空吗"))
            assertFalse(call.retry)
            assertFalse(s.busy.value)
        }

    @Test fun `a single message keeps its original prompt and gets a stable batch key`() =
        runTest(UnconfinedTestDispatcher()) {
            val agent = CapturingAgent()
            val s = session(agent)
            val submitted = assertIs<AgentSession.Submit.Started>(s.submit("在吗"))
            advanceTimeBy(2_000)
            advanceUntilIdle()

            assertEquals("在吗", agent.calls.single().prompt)
            assertEquals(submitted.turnId, agent.calls.single().turnKey)
        }

    @Test fun `messages during a reply wait and form the next batch`() =
        runTest(UnconfinedTestDispatcher()) {
            val gate = CompletableDeferred<Unit>()
            val agent = CapturingAgent(gate = gate)
            val s = session(agent)
            assertIs<AgentSession.Submit.Started>(s.submit("第一条"))
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals(1, agent.calls.size)
            assertTrue(s.replyingForTest())

            val queued = assertIs<AgentSession.Submit.Started>(s.submit("第二条"))
            advanceTimeBy(2_000)
            runCurrent()
            assertEquals(1, agent.calls.size, "当前回合没结束前不能开始下一批")
            gate.complete(Unit)
            advanceUntilIdle()

            assertEquals(2, agent.calls.size)
            assertEquals(queued.turnId, agent.calls.last().turnKey)
            assertEquals("第二条", agent.calls.last().prompt)
            assertFalse(s.busy.value)
        }

    @Test fun `voice image quote and sticker are assembled in row order`() =
        runTest(UnconfinedTestDispatcher()) {
            val agent = CapturingAgent()
            val s = session(agent)
            val quote = ChatItem.Quote(false, "上一句")
            assertIs<AgentSession.Submit.Started>(s.submit("你看", quote = quote))
            val imageId = s.postImage("/tmp/cat.jpg")
            assertNotNull(imageId)
            s.updateImageDescription(imageId, "一只橘猫")
            val voice = s.items.value.filterIsInstance<ChatItem.UserVoice>()
            assertTrue(voice.isEmpty())
            assertIs<AgentSession.Submit.Started>(
                s.sendSticker(UserStickerInfo("st", "/tmp/st.png", "开心", listOf("笑")), quote),
            )
            advanceTimeBy(2_000)
            advanceUntilIdle()

            val prompt = agent.calls.single().prompt
            assertTrue(prompt.indexOf("1. 你看") >= 0)
            assertTrue(prompt.indexOf("2. （我发了一张图片") > prompt.indexOf("1. 你看"))
            assertTrue(prompt.indexOf("一只橘猫") > 0)
            assertTrue(prompt.indexOf("3. （我发了一个表情包「开心」") > prompt.indexOf("2. （我发了一张图片"))
            assertTrue(prompt.contains("这一段回复引用：上一句"))
        }

    @Test fun `failed batch retries every segment once with the same key`() =
        runTest(UnconfinedTestDispatcher()) {
            val agent = CapturingAgent(failAll = true)
            val s = session(agent)
            val first = assertIs<AgentSession.Submit.Started>(s.submit("第一段"))
            assertIs<AgentSession.Submit.Started>(s.submit("第二段"))
            advanceTimeBy(2_000)
            advanceUntilIdle()
            assertEquals(1, agent.calls.size)
            val rows = s.items.value.filterIsInstance<ChatItem.User>()
            assertTrue(rows.all { it.failed })

            // 重试使用假 Agent 的成功 retryTurn；把失败开关关掉后验证整批只执行一次。
            agent.failAll = false
            assertTrue(s.retry(rows.last().id))
            advanceUntilIdle()

            assertEquals(2, agent.calls.size)
            val retry = agent.calls.last()
            assertTrue(retry.retry)
            assertEquals(first.turnId, retry.turnKey)
            assertTrue(retry.prompt.contains("1. 第一段") && retry.prompt.contains("2. 第二段"))
            assertEquals(first.turnId, agent.forgotten.single().first)
            assertTrue(s.items.value.filterIsInstance<ChatItem.User>().none { it.failed })
        }

    @Test fun `regenerate rebuilds the complete batch`() = runTest(UnconfinedTestDispatcher()) {
        val agent = CapturingAgent()
        val s = session(agent)
        val first = assertIs<AgentSession.Submit.Started>(s.submit("第一段"))
        assertIs<AgentSession.Submit.Started>(s.submit("第二段"))
        advanceTimeBy(2_000)
        advanceUntilIdle()

        assertTrue(s.regenerate())
        advanceUntilIdle()

        val retry = agent.calls.last()
        assertTrue(retry.retry)
        assertEquals(first.turnId, retry.turnKey)
        assertTrue(retry.prompt.contains("1. 第一段") && retry.prompt.contains("2. 第二段"))
    }

    @Test fun `recalling one segment removes it from the rebuilt batch prompt`() =
        runTest(UnconfinedTestDispatcher()) {
            val agent = CapturingAgent()
            val s = session(agent)
            var recalled: Triple<String, String?, String>? = null
            s.onRecall = { old, key, remaining -> recalled = Triple(old, key, remaining) }
            val first = assertIs<AgentSession.Submit.Started>(s.submit("第一段"))
            val second = assertIs<AgentSession.Submit.Started>(s.submit("第二段"))
            s.recall(second.rowId)

            val event = assertNotNull(recalled)
            assertEquals("第二段", event.first)
            assertEquals(first.turnId, event.second)
            assertEquals("第一段", event.third)
            advanceTimeBy(2_000)
            advanceUntilIdle()
            assertEquals("第一段", agent.calls.single().prompt)
        }

    private fun AgentSession.replyingForTest(): Boolean = answering.value

    @Test fun `stopping before flush leaves the batch retryable instead of sending it`() =
        runTest(UnconfinedTestDispatcher()) {
            val agent = CapturingAgent()
            val s = session(agent)
            val submitted = assertIs<AgentSession.Submit.Started>(s.submit("先别回"))
            s.stop()
            advanceUntilIdle()

            assertTrue(agent.calls.isEmpty())
            val row = s.items.value.filterIsInstance<ChatItem.User>().single()
            assertTrue(row.failed)
            assertEquals(submitted.turnId, row.turnId)
            assertFalse(s.busy.value)

            assertTrue(s.retry(row.id))
            advanceUntilIdle()
            assertEquals(1, agent.calls.size)
            assertTrue(agent.calls.single().retry)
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
