package dev.lily.app.relationship

import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.api.ChatRequest
import dev.lily.api.ChatResponse
import dev.lily.api.LlmClient
import dev.lily.api.MemoryStore
import dev.lily.api.ModelRole
import dev.lily.api.Note
import dev.lily.api.SearchHit
import dev.lily.api.StopSignal
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.persona.AgentProfile
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.RoleSettings
import dev.lily.app.session.AgentSession
import dev.lily.app.RunIds
import dev.lily.hands.MutableStopSignal
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 测试夹具：引擎、经历日志和运行记录。 */
private data class EngineHarness(
    val engine: ProactiveEngine,
    val experience: ExperienceLog,
    val traces: ProactiveTraceStore,
)

@OptIn(ExperimentalCoroutinesApi::class)
class ProactiveEngineTraceTest {
    private class Memory : MemoryStore {
        val notes = linkedMapOf<String, Note>()
        override suspend fun write(note: Note): Note = note.also { notes[it.permalink] = it }
        override suspend fun read(identifier: String): Note? = notes[identifier]
        override suspend fun search(query: String, limit: Int): List<SearchHit> = emptyList()
        override suspend fun appendObservation(identifier: String, observation: dev.lily.api.Observation): Note =
            error("not used")
        override suspend fun delete(identifier: String): Boolean = notes.remove(identifier) != null
        override suspend fun list(folder: String?): List<Note> = notes.values.toList()
    }

    private class TestAgent : Agent {
        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) = Unit
        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)
        override suspend fun forgetTurn(userMessage: String) = Unit
    }

    private suspend fun TestScope.engine(
        dir: File,
        proactive: Boolean,
        reply: String = "SILENT: 现在不打扰",
        lastContactAgoHours: Long = 5,
        now: Long = LocalDateTime.of(2026, 12, 7, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
        onComplete: suspend (ChatRequest) -> ChatResponse = { ChatResponse(reply) },
        onFailure: (String) -> Unit = {},
        uiVisible: Boolean = true,
        onNotify: (String) -> Unit = {},
    ): EngineHarness {
        val memory = Memory()
        val relationship = RelationshipStore(memory, backgroundScope, clock = { now }, zone = ZoneOffset.UTC)
        relationship.update {
            it.copy(
                since = "2026-11-01",
                lastContactAt = now - lastContactAgoHours * 3_600_000L,
            )
        }
        val experience = ExperienceLog(File(dir, "events"), ZoneOffset.UTC, clock = { now })
        val session = AgentSession(
            scope = backgroundScope,
            agent = { TestAgent() },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener {},
            experience = experience,
        )
        val traceStore = ProactiveTraceStore(File(dir, "proactive"))
        val profile = AgentProfile("a1", dev.lily.app.persona.PersonaSettings(), relation = RelationSettings(proactive = proactive))
        val settings = RoleSettings(
            AppSettings(
                chat = dev.lily.app.settings.ModelSettings(
                    model = "test-chat",
                    apiKey = "test-key",
                ),
            ),
            profile,
        )
        val client = object : LlmClient {
            override val config get() = settings.chat.toModelConfig(ModelRole.CHAT)
            override suspend fun complete(request: ChatRequest): ChatResponse = onComplete(request)
        }
        val engine = ProactiveEngine(
            store = relationship,
            settings = { settings },
            session = session,
            notify = onNotify,
            llm = LlmClientFactory { client },
            scope = backgroundScope,
            uiVisible = MutableStateFlow(uiVisible),
            appName = "Lily",
            traceStore = traceStore,
            agentId = "a1",
            clock = { now },
            zone = { ZoneOffset.UTC },
            experience = experience,
            log = {},
            reportFailure = onFailure,
        )
        return EngineHarness(engine, experience, traceStore)
    }

    @Test
    fun disabledCheckStillHasFinishedTraceAndPerception() = runTest(UnconfinedTestDispatcher()) {
        val dir = kotlin.io.path.createTempDirectory("proactive-engine").toFile()
        try {
            val (engine, _, traces) = engine(dir, proactive = false)
            var done = false
            engine.check { done = true }
            advanceUntilIdle()
            assertTrue(done)
            val record = assertNotNull(traces.loadLast())
            assertEquals(ProactiveAction.SKIPPED, record.action)
            assertEquals("disabled", record.conclusion)
            assertEquals(ProactiveRunRecord.STATUS_FINISHED, record.status)
            assertNotNull(record.perception)
            assertTrue(record.stages.any { it.stage == "finish" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun noTriggerAndSilentDecisionAreDistinct() = runTest(UnconfinedTestDispatcher()) {
        val dir = kotlin.io.path.createTempDirectory("proactive-engine").toFile()
        try {
            val (engine, _, traces) = engine(dir, proactive = true, lastContactAgoHours = 5)
            engine.check()
            advanceUntilIdle()
            val skipped = assertNotNull(traces.loadLast())
            assertEquals(ProactiveAction.SKIPPED, skipped.action)
            assertEquals("no-send:no-trigger", skipped.conclusion)

            // 久未联系构成真正由头；模型选择沉默后，运行记录与经历事件必须是同一个 runId。
            val (silentEngine, experience, silentTraces) = engine(
                File(dir, "second"),
                proactive = true,
                lastContactAgoHours = 24,
            )
            var done = false
            silentEngine.check(source = ProactiveSource.MANUAL) { done = true }
            advanceUntilIdle()
            assertTrue(done)
            val record = assertNotNull(silentTraces.loadLast())
            assertEquals(ProactiveSource.MANUAL, record.source)
            assertEquals(ProactiveAction.SILENT, record.action)
            assertTrue(record.conclusion.startsWith("silent:"))
            assertEquals("absence:2026-12-07:" + record.perception?.lastContactAt, record.opportunityKey)
            val event = assertNotNull(experience.recent(1).singleOrNull())
            assertEquals("proactive_silent", event.action)
            assertEquals(record.runId, event.meta["runId"])
            assertEquals(record.opportunityKey, event.target)
            assertNotNull(silentTraces.loadHistory(10).singleOrNull { it.runId == record.runId })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun waitAndSpeakHaveDistinctOutcomesAndRunIds() = runTest(UnconfinedTestDispatcher()) {
        val dir = kotlin.io.path.createTempDirectory("proactive-engine").toFile()
        try {
            val waiting = engine(File(dir, "wait"), proactive = true, reply = "WAIT: 他还在聊，先等一等", lastContactAgoHours = 24)
            waiting.engine.check()
            advanceUntilIdle()
            val waitRecord = assertNotNull(waiting.traces.loadLast())
            assertEquals(ProactiveAction.WAIT, waitRecord.action)
            assertTrue(waitRecord.conclusion.startsWith("wait:"))
            assertEquals(waitRecord.runId, waiting.experience.recent(1).single().meta["runId"])

            val speaking = engine(File(dir, "speak"), proactive = true, reply = "刚忙完，想起你了。", lastContactAgoHours = 24)
            speaking.engine.check(source = ProactiveSource.MANUAL)
            advanceUntilIdle()
            val speakRecord = assertNotNull(speaking.traces.loadLast())
            assertEquals(ProactiveAction.SPEAK, speakRecord.action)
            assertEquals("sent", speakRecord.conclusion)
            assertTrue(speakRecord.chatAppended)
            assertTrue(!speakRecord.notificationShown)
            assertEquals(ProactiveNotificationStatus.NOT_REQUIRED, speakRecord.notification)
            assertEquals("刚忙完，想起你了。", speakRecord.text)
            assertTrue(speakRecord.stages.any { it.stage == "chat" && it.detail == "appended" })
            assertTrue(speakRecord.stages.any { it.stage == "model" && it.detail == "answer=Speak" })

            val events = speaking.experience.recent(10)
            val opening = events.single { it.action == "proactive_open" }
            assertEquals(speakRecord.runId, opening.meta["runId"])
            val chat = events.single { it.action == "send_message" }
            assertEquals(speakRecord.runId, chat.meta["runId"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun notificationFailureDoesNotRewriteAppendedMessageAsFailure() = runTest(UnconfinedTestDispatcher()) {
        val dir = kotlin.io.path.createTempDirectory("proactive-engine").toFile()
        try {
            val harness = engine(
                dir,
                proactive = true,
                reply = "我在，别担心。",
                lastContactAgoHours = 24,
                uiVisible = false,
                onNotify = { throw IllegalStateException("no channel") },
            )
            harness.engine.check()
            advanceUntilIdle()
            val record = assertNotNull(harness.traces.loadLast())
            assertEquals(ProactiveAction.SPEAK, record.action)
            assertEquals("sent;notification-failed", record.conclusion)
            assertTrue(record.chatAppended)
            assertTrue(!record.notificationShown)
            assertEquals(ProactiveNotificationStatus.FAILED, record.notification)
            assertTrue(record.stages.any { it.stage == "notification" && it.detail.startsWith("failed:") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun modelFailureIsFinishedAndLinkedToEvent() = runTest(UnconfinedTestDispatcher()) {
        val dir = kotlin.io.path.createTempDirectory("proactive-engine").toFile()
        try {
            val failures = mutableListOf<String>()
            val harness = engine(
                dir,
                proactive = true,
                lastContactAgoHours = 24,
                onComplete = { throw java.io.IOException("offline") },
                onFailure = { failures += it },
            )
            harness.engine.check()
            advanceUntilIdle()
            val record = assertNotNull(harness.traces.loadLast())
            assertEquals(ProactiveAction.FAILED, record.action)
            assertTrue(record.conclusion.startsWith("failed:"))
            assertNotNull(record.error)
            val event = harness.experience.recent(1).single()
            assertEquals("proactive_open", event.action)
            assertEquals("failed", event.outcome)
            assertEquals(record.runId, event.meta["runId"])
            assertEquals(1, failures.size, "失败仍应给用户可见提示")
        } finally {
            dir.deleteRecursively()
        }
    }
}
