package dev.lily.app.relationship

import dev.lily.app.storage.Persistence
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProactiveTraceStoreTest {
    @org.junit.After
    fun clearPersistenceIssues() = Persistence.clearForTest()

    private fun tempDir(): File = kotlin.io.path.createTempDirectory("proactive-trace").toFile()

    private fun record(runId: String, conclusion: String = "no-send:quiet") = ProactiveRunRecord(
        runId = runId,
        agentId = "a1",
        source = ProactiveSource.ALARM,
        startedAt = 1_000L,
        finishedAt = 1_010L,
        durationMs = 10,
        status = ProactiveRunRecord.STATUS_FINISHED,
        action = ProactiveAction.SKIPPED,
        conclusion = conclusion,
    )

    @Test
    fun activeLastAndHistoryHaveDistinctLifecycle() {
        val dir = tempDir()
        try {
            val store = ProactiveTraceStore(dir)
            val running = record("r1").copy(status = ProactiveRunRecord.STATUS_RUNNING, finishedAt = null)
            store.start(running)
            assertTrue(File(dir, "active-run.json").isFile)
            assertNull(store.loadLast())

            store.finish(record("r1"))
            assertFalse(File(dir, "active-run.json").exists())
            assertEquals("r1", store.loadLast()?.runId)
            assertEquals(listOf("r1"), store.loadHistory().map { it.runId })

            store.finish(record("r1"))
            assertEquals(1, store.loadHistory().size, "同一 runId 重复收尾不能重复追加")
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun oldOrPartialJsonUsesDefaults() {
        val dir = tempDir()
        try {
            dir.mkdirs()
            File(dir, "last-run.json").writeText(
                """{"runId":"old","agentId":"a1","source":"MANUAL","startedAt":1}""",
            )
            val loaded = ProactiveTraceStore(dir).loadLast()
            assertEquals("old", loaded?.runId)
            assertNull(loaded?.action)
            assertEquals(1, loaded?.schemaVersion)
            assertEquals(ProactiveNotificationStatus.NOT_REQUIRED, loaded?.notification)
            assertTrue(loaded?.stages.orEmpty().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun unreadableHistoryDoesNotBreakFinishOrLastRun() {
        val dir = tempDir()
        try {
            dir.mkdirs()
            // 用目录占据 runs.jsonl，让读历史与追加都失败；finish 仍应尽力写 last-run。
            File(dir, "runs.jsonl").mkdirs()
            val store = ProactiveTraceStore(dir)
            store.start(record("r1").copy(status = ProactiveRunRecord.STATUS_RUNNING))
            store.finish(record("r1"))

            assertEquals("r1", store.loadLast()?.runId)
            assertTrue(store.loadHistory().isEmpty())
            val issue = Persistence.issues.value.singleOrNull { it.key.endsWith(":history-write") }
            assertNotNull(issue, "历史文件读写失败必须留下可见的存储健康提示")
            assertTrue(Persistence.issues.value.none { it.key == "proactive-trace:${dir.absolutePath}" })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun interruptedPendingRunIsClosedWithoutReplayAndMarkedUnknown() {
        val dir = tempDir()
        try {
            val store = ProactiveTraceStore(dir)
            val running = record("r1").copy(
                status = ProactiveRunRecord.STATUS_RUNNING,
                finishedAt = null,
                durationMs = null,
                notification = ProactiveNotificationStatus.PENDING,
                stages = listOf(ProactiveTraceEvent(1_000, "notification", "pending")),
            )
            store.start(running)

            val recovered = assertNotNull(store.recoverInterrupted(2_500))
            assertEquals("r1", recovered.runId)
            assertEquals(ProactiveAction.INCOMPLETE, recovered.action)
            assertEquals("interrupted:process-restart", recovered.conclusion)
            assertEquals(ProactiveNotificationStatus.UNKNOWN, recovered.notification)
            assertEquals(ProactiveRunRecord.STATUS_FINISHED, recovered.status)
            assertEquals(1_500, recovered.durationMs)
            assertFalse(File(dir, "active-run.json").exists())
            assertEquals("r1", store.loadLast()?.runId)
            assertEquals(listOf("r1"), store.loadHistory().map { it.runId })

            assertNull(store.recoverInterrupted(3_000), "没有 active 时不能重复恢复")
            assertEquals(1, store.loadHistory().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun finishedActiveLeftBehindIsOnlyCleanedUp() {
        val dir = tempDir()
        try {
            val store = ProactiveTraceStore(dir)
            store.start(record("finished"))
            assertNull(store.recoverInterrupted(2_000))
            assertFalse(File(dir, "active-run.json").exists())
            assertNull(store.loadLast(), "只有 active 时清理，不凭空生成 last-run")
            assertTrue(store.loadHistory().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun recoveryIsIdempotentWhenFinishedRecordAlreadyExistsButActiveRemains() {
        val dir = tempDir()
        try {
            val store = ProactiveTraceStore(dir)
            val finished = record("r1", "sent").copy(
                action = ProactiveAction.SPEAK,
                chatAppended = true,
                notification = ProactiveNotificationStatus.SHOWN,
            )
            // 模拟 last/history 已写完、删除 active 前进程被杀。
            store.finish(finished)
            val active = File(dir, "active-run.json")
            active.writeText("""{"runId":"r1","agentId":"a1","source":"ALARM","startedAt":1000,"status":"running"}""")

            assertNull(store.recoverInterrupted(2_000))
            assertFalse(active.exists())
            assertEquals(ProactiveAction.SPEAK, store.loadLast()?.action)
            assertEquals(listOf(ProactiveAction.SPEAK), store.loadHistory().map { it.action })

            active.writeText("""{"runId":"r1","agentId":"a1","source":"ALARM","startedAt":1000,"status":"running"}""")
            assertNull(store.recoverInterrupted(3_000), "多次冷启动也不能补写第二条 INCOMPLETE")
            assertEquals(1, store.loadHistory().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun corruptActiveIsQuarantinedAndDoesNotBlockNewRuns() {
        val dir = tempDir()
        try {
            val store = ProactiveTraceStore(dir)
            File(dir, "active-run.json").writeText("""{"runId":"broken" """)
            assertNull(store.recoverInterrupted(2_000))
            assertFalse(File(dir, "active-run.json").exists())
            assertTrue(dir.listFiles().orEmpty().any { it.name.startsWith("active-run.corrupt-") })

            store.start(record("r2"))
            assertTrue(File(dir, "active-run.json").isFile)
            store.finish(record("r2"))
            assertEquals("r2", store.loadLast()?.runId)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun lastRunSuccessDoesNotClearActiveWriteFailure() {
        val dir = tempDir()
        try {
            File(dir, "active-run.json").mkdirs()
            val store = ProactiveTraceStore(dir)
            store.start(record("r1"))
            val activeKey = "proactive-trace:${dir.absolutePath}:snapshot:active"
            assertNotNull(Persistence.issues.value.singleOrNull { it.key == activeKey })

            store.finish(record("r1"))
            assertNotNull(
                Persistence.issues.value.singleOrNull { it.key == activeKey },
                "last-run 写成功不能冒充 active 已恢复；两个写入口各自清除自己的健康项",
            )
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun historyIsBoundedToMostRecentRuns() {
        val dir = tempDir()
        try {
            val store = ProactiveTraceStore(dir)
            repeat(ProactiveTraceStore.MAX_HISTORY + 5) { index ->
                store.finish(record("r$index"))
            }
            val history = store.loadHistory(ProactiveTraceStore.MAX_HISTORY)
            assertEquals(ProactiveTraceStore.MAX_HISTORY, history.size)
            assertEquals("r5", history.first().runId)
            assertEquals("r504", history.last().runId)
        } finally {
            dir.deleteRecursively()
        }
    }
}
