package dev.lily.app.relationship

import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 主动开口运行记录：
 * - active-run.json：正在执行的一趟，进程被杀后保留最后阶段；
 * - last-run.json：最近一次完成的检查；
 * - runs.jsonl：最近 [MAX_HISTORY] 次完成记录。
 *
 * 所有写入都尽量不影响主动开口本身；诊断不能反过来把主流程打挂。
 */
class ProactiveTraceStore(private val dir: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val historyJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val lock = Any()
    private val activeFile = File(dir, "active-run.json")
    private val lastFile = File(dir, "last-run.json")
    private val historyFile = File(dir, "runs.jsonl")
    private val snapshotIssueKey = "proactive-trace:${dir.absolutePath}:snapshot"
    private val activeIssueKey = "$snapshotIssueKey:active"
    private val lastIssueKey = "$snapshotIssueKey:last"
    private val historyWriteIssueKey = "$snapshotIssueKey:history-write"
    private val historyReadIssueKey = "$snapshotIssueKey:history-read"

    fun start(record: ProactiveRunRecord) {
        synchronized(lock) { write(activeFile, record) }
    }

    /** 完成一次运行；同一 runId 重复 finish 时不重复追加历史。 */
    fun finish(record: ProactiveRunRecord) {
        synchronized(lock) {
            val runId = record.runId
            val already = historyLines().any { line ->
                runCatching { historyJson.decodeFromString<ProactiveRunRecord>(line).runId == runId }
                    .getOrDefault(false)
            }
            if (!already) appendHistory(record)
            write(lastFile, record)
            // 清理 active 只是收尾；删除失败也不能把异常抛回主动开口主流程。
            runCatching { activeFile.delete() }
        }
    }

    fun loadLast(): ProactiveRunRecord? = synchronized(lock) { read(lastFile, lastIssueKey) }

    /**
     * 进程重启后收口上次没来得及结束的运行。
     *
     * 只处理 active-run.json：若它已经有终态，或同一 runId 已在 last/history 中收尾，
     * 说明 finish 已生成完整记录，只是在删除 active 前中断，这时直接清理即可；
     * 否则补一条 INCOMPLETE。重复调用与多次冷启动都不会重复追加。
     * 不重放检查，避免重启后重复开口。PENDING 通知只能标 UNKNOWN，不能猜成失败。
     * 损坏的 active 会隔离成 .corrupt 文件，不挡下一次检查。
     */
    fun recoverInterrupted(now: Long): ProactiveRunRecord? = synchronized(lock) {
        if (!activeFile.isFile) return@synchronized null
        val active = read(activeFile, activeIssueKey) ?: run {
            if (activeFile.exists()) quarantineCorruptActive(now)
            return@synchronized null
        }
        val finishedElsewhere = active.status == ProactiveRunRecord.STATUS_FINISHED ||
            historyLines().any { line ->
                runCatching {
                    val record = historyJson.decodeFromString<ProactiveRunRecord>(line)
                    record.runId == active.runId && record.status == ProactiveRunRecord.STATUS_FINISHED
                }.getOrDefault(false)
            } ||
            read(lastFile, lastIssueKey)?.let {
                it.runId == active.runId && it.status == ProactiveRunRecord.STATUS_FINISHED
            } == true
        if (finishedElsewhere) {
            runCatching { activeFile.delete() }
            return@synchronized null
        }
        val recovered = active.copy(
            finishedAt = now,
            durationMs = (now - active.startedAt).coerceAtLeast(0),
            status = ProactiveRunRecord.STATUS_FINISHED,
            action = ProactiveAction.INCOMPLETE,
            conclusion = "interrupted:process-restart",
            error = "进程重启，上次检查未完成；未自动重放",
            notification = if (active.notification == ProactiveNotificationStatus.PENDING) {
                ProactiveNotificationStatus.UNKNOWN
            } else {
                active.notification
            },
            stages = active.stages + ProactiveTraceEvent(now, "finish", "interrupted:process-restart"),
        )
        finish(recovered)
        recovered
    }

    fun loadHistory(limit: Int = 50): List<ProactiveRunRecord> = synchronized(lock) {
        historyLines().takeLast(limit.coerceIn(1, MAX_HISTORY)).mapNotNull { line ->
            runCatching { historyJson.decodeFromString<ProactiveRunRecord>(line) }.getOrNull()
        }
    }

    private fun appendHistory(record: ProactiveRunRecord) {
        runCatching {
            dir.mkdirs()
            val line = historyJson.encodeToString(record)
            historyFile.appendText(line + "\n", Charsets.UTF_8)
            trimHistory()
            Persistence.resolved(historyWriteIssueKey)
        }.onFailure {
            // 不能因为 last-run 写成功就把历史追加失败标记为恢复：两者是不同文件。
            Persistence.failed(historyWriteIssueKey, "主动开口历史记录保存", it)
        }
    }

    private fun trimHistory() {
        val lines = historyFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() }
        if (lines.size <= MAX_HISTORY) return
        historyFile.writeText(lines.takeLast(MAX_HISTORY).joinToString("\n") + "\n", Charsets.UTF_8)
    }

    private fun historyLines(): List<String> = runCatching {
        if (historyFile.isFile) historyFile.readLines(Charsets.UTF_8).filter { it.isNotBlank() } else emptyList()
    }.onSuccess {
        Persistence.resolved(historyReadIssueKey)
    }.onFailure {
        Persistence.failed(historyReadIssueKey, "主动开口历史记录读取", it)
    }.getOrDefault(emptyList())

    private fun read(file: File, issueKey: String): ProactiveRunRecord? = runCatching {
        if (!file.isFile) null else json.decodeFromString<ProactiveRunRecord>(file.readText(Charsets.UTF_8))
    }.onSuccess {
        Persistence.resolved(issueKey)
    }.onFailure {
        Persistence.failed(issueKey, "主动开口运行记录读取", it)
    }.getOrNull()

    private fun quarantineCorruptActive(now: Long) {
        val quarantined = File(dir, "active-run.corrupt-$now.json")
        // 隔离是避免反复卡住，但不在这里清除读取异常；下一次 active 成功写入才视为恢复。
        runCatching { activeFile.renameTo(quarantined) }
    }

    private fun write(file: File, record: ProactiveRunRecord) {
        val issueKey = if (file == activeFile) activeIssueKey else lastIssueKey
        val ok = runCatching {
            dir.mkdirs()
            AtomicFile.write(file, json.encodeToString(record).toByteArray(Charsets.UTF_8))
        }.getOrDefault(false)
        if (ok) Persistence.resolved(issueKey) else Persistence.failed(issueKey, "主动开口运行记录保存")
    }

    companion object {
        const val MAX_HISTORY = 500
    }
}
