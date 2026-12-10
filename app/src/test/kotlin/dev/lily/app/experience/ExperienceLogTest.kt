package dev.lily.app.experience

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExperienceLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 3)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day): Long =
        LocalDateTime.of(date, java.time.LocalTime.of(hour, minute))
            .atZone(zone)
            .toInstant()
            .toEpochMilli()

    private fun log(clockMillis: () -> Long): ExperienceLog {
        var serial = 0
        return ExperienceLog(
            dir = File(tmp.root, "events"),
            zone = zone,
            clock = clockMillis,
            newId = { "e-${++serial}" },
        )
    }

    @Test
    fun successAndFailureAreAppendedAndReadBack() {
        var now = at(10)
        val log = log { now }

        val sent = log.record(
            actor = EventActor.SELF,
            channel = EventChannel.CHAT,
            action = EventAction.SEND_MESSAGE,
            target = "user",
            summary = "下午好",
        )
        assertNotNull(sent)
        assertTrue(File(tmp.root, "events/2026-12-03.jsonl").isFile)

        now = at(11)
        val failed = log.record(
            actor = EventActor.SELF,
            channel = EventChannel.IMAGE,
            action = EventAction.SEND_IMAGE,
            summary = "这次没发图",
            outcome = EventOutcome.FAILED,
            reason = "生成超时",
        )
        assertNotNull(failed)

        // 只追加：同一天两行，按写入顺序读回。
        assertEquals(2, File(tmp.root, "events/2026-12-03.jsonl").readLines().size)
        val today = log.eventsOn(day)
        assertEquals(listOf("success", "failed"), today.map { it.outcome })
        assertEquals("生成超时", today.last().reason)

        val recent = log.recent(10)
        assertEquals(listOf(sent.id, failed.id), recent.map { it.id })
        assertEquals(EventActor.SELF, recent.first().actor)
        assertEquals("user", recent.first().target)
    }

    @Test
    fun oldEventWithoutRunIdMetaStillLoads() {
        val now = at(10)
        val log = log { now }
        val file = log.fileFor(day)
        file.parentFile?.mkdirs()
        file.writeText(
            """
            {"id":"old","ts":1700000000000,"actor":"self","channel":"proactive","action":"proactive_silent","summary":"旧记录","outcome":"success"}
            """.trimIndent() + "\n",
        )

        val event = log.recent(1).single()
        assertEquals("old", event.id)
        assertTrue(event.meta.isEmpty(), "旧事件没有 meta/runId 时应回退为空表，而不是整天读取失败")
    }

    @Test
    fun recentSpansDaysAndKeepsOnlyTheNewestInOrder() {
        val third = at(9)
        val fourth = at(9, date = day.plusDays(1))
        val log = log { third }
        log.record(actor = EventActor.SELF, channel = EventChannel.CHAT, action = EventAction.POST_DYNAMIC, summary = "第一条")
        val second = log.record(
            actor = EventActor.SELF,
            channel = EventChannel.CHAT,
            action = EventAction.POST_DYNAMIC,
            summary = "第二条",
            at = fourth,
        )

        val recent = log.recent(1)
        assertEquals(listOf(second?.id), recent.map { it.id })

        val all = log.recent(10)
        assertEquals(listOf("第一条", "第二条"), all.map { it.summary })
        assertEquals(1, log.eventsOn(day).size)
        assertEquals(1, log.eventsOn(day.plusDays(1)).size)
    }

    @Test
    fun failureWithoutReasonGetsAStableFallback() {
        val log = log { at(12) }
        val event = log.record(
            actor = EventActor.SELF,
            channel = EventChannel.CALL,
            action = EventAction.CALL,
            summary = "通话失败",
            outcome = EventOutcome.BLOCKED,
        )
        assertEquals("unspecified", event?.reason)
        assertEquals(EventOutcome.BLOCKED, log.recent(1).single().outcome)
    }

    @Test
    fun unreadableLinesAreSkipped() {
        val dir = File(tmp.root, "events").apply { mkdirs() }
        File(dir, "2026-12-03.jsonl").writeText("not json\n")
        val log = log { at(12) }
        log.record(actor = EventActor.SELF, channel = EventChannel.CHAT, action = EventAction.SEND_MESSAGE, summary = "正常")
        assertEquals(listOf("正常"), log.recent(5).map { it.summary })
    }
}
