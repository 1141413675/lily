package dev.lily.app.heart

import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HeartModuleTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 4)
    private val now = LocalDateTime.of(day, java.time.LocalTime.of(14, 0))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()

    private class FakeJudge(var verdict: HeartVerdict?) : HeartJudge {
        var calls = 0
        override suspend fun judge(request: HeartJudgeRequest): HeartVerdict? {
            calls++
            return verdict
        }
    }

    private fun experience(): ExperienceLog = ExperienceLog(
        dir = File(tmp.root, "events"),
        zone = zone,
        clock = { now },
    )

    @Test
    fun successfulShiftIsPersistedAndRecorded() = runTest {
        val store = HeartStore(File(tmp.root, "heart/state.json"))
        val log = experience()
        val judge = FakeJudge(HeartVerdict(counts = true, shift = 2, axis = "trust"))
        val module = HeartModule(
            scope = this,
            store = store,
            experience = log,
            judge = judge,
            characterName = { "小满" },
            clock = { now },
            zone = zone,
        )

        module.onAssistantReply("谢谢你一直在", "我也是")
        advanceUntilIdle()

        assertEquals(1, judge.calls)
        assertEquals(2.0, module.state().e, 0.001)
        val events = log.eventsOn(day)
        assertEquals(1, events.size)
        assertEquals(EventChannel.HEART, events.single().channel)
        assertEquals(EventOutcome.SUCCESS, events.single().outcome)
        // 不把数值写进记忆摘要。
        assertTrue(events.single().summary.none { it.isDigit() })
        assertEquals("trust", events.single().meta["axis"])

        // 锁定期内不再调用模型。
        module.onAssistantReply("再来一次", "好")
        advanceUntilIdle()
        assertEquals(1, judge.calls)
        assertEquals(2.0, module.state().e, 0.001)
    }

    @Test
    fun refusalDoesNotWriteAnything() = runTest {
        val log = experience()
        val judge = FakeJudge(HeartVerdict(counts = false, shift = 0, axis = ""))
        val module = HeartModule(
            scope = this,
            store = HeartStore(File(tmp.root, "heart/state.json")),
            experience = log,
            judge = judge,
            characterName = { "小满" },
            clock = { now },
            zone = zone,
        )

        module.onAssistantReply("对不起", "这次没关系")
        advanceUntilIdle()

        assertEquals(1, judge.calls)
        assertEquals(0.0, module.state().e, 0.001)
        assertTrue(log.eventsOn(day).isEmpty())
    }

    @Test
    fun judgeUnavailableLeavesTheStateAlone() = runTest {
        val log = experience()
        val module = HeartModule(
            scope = this,
            store = HeartStore(File(tmp.root, "heart/state.json")),
            experience = log,
            judge = null,
            characterName = { "小满" },
            clock = { now },
            zone = zone,
        )

        module.onAssistantReply("你好", "在")
        advanceUntilIdle()

        assertEquals(0.0, module.state().e, 0.001)
        assertTrue(log.eventsOn(day).isEmpty())
    }

    @Test
    fun saveFailureRollsBackAndIsRecordedHonestly() = runTest {
        // 状态路径被一个目录占住：save 必然失败。
        val blocked = File(tmp.root, "heart/state.json").apply { mkdirs() }
        val log = experience()
        val judge = FakeJudge(HeartVerdict(counts = true, shift = 3, axis = "wound"))
        val module = HeartModule(
            scope = this,
            store = HeartStore(blocked),
            experience = log,
            judge = judge,
            characterName = { "小满" },
            clock = { now },
            zone = zone,
        )

        module.onAssistantReply("你走吧", "……")
        advanceUntilIdle()

        assertEquals(0.0, module.state().e, 0.001)
        val event = log.eventsOn(day).single()
        assertEquals(EventOutcome.FAILED, event.outcome)
        assertEquals("心跳状态写入失败", event.reason)
    }

    @Test
    fun corruptStateIsReportedInsteadOfPretendedFresh() {
        val file = File(tmp.root, "heart/state.json")
        file.parentFile?.mkdirs()
        file.writeText("broken")
        val log = experience()
        HeartModule(
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined),
            store = HeartStore(file),
            experience = log,
            judge = null,
            characterName = { "小满" },
            clock = { now },
            zone = zone,
        )
        val event = log.eventsOn(day).single()
        assertEquals(EventOutcome.FAILED, event.outcome)
        assertEquals(EventChannel.HEART, event.channel)
    }
}
