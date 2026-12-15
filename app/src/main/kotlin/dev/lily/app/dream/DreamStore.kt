package dev.lily.app.dream

import dev.lily.api.Note
import dev.lily.app.MessageSource
import dev.lily.memory.BasicMemoryFormat
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Files of the dream feature (`<external files>/dream`):
 *
 * - `days/<date>.json` — one proposal list + summary per night;
 * - `log/<date>.jsonl` — the last days of chat text, 24h are read per dream;
 * - `trash/<date>/<note>.md` + `.json` — deleted notes, restorable;
 * - `history/<date>/<note>.md` — the version a contradiction replaced, kept for review;
 * - `config.json` — enabled, time, auto mode, last run date.
 *
 * Nothing here touches memory files: deletes go through the recycle bin and every write is done by
 * [dev.lily.api.MemoryStore] in [DreamEngine].
 */
class DreamStore(
    private val root: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val defaultConfig: DreamConfig = DreamConfig(),
) {
    private val daysDir = File(root, DAYS)
    private val logDir = File(root, LOGS)
    private val trashDir = File(root, TRASH)
    private val historyDir = File(root, HISTORY)
    private val configFile = File(root, CONFIG)
    private val runFile = File(root, RUN)

    /** 每一天已经用过的日志 id；同毫秒同内容撞车时好让开。 */
    private val idsByDate = mutableMapOf<String, MutableSet<String>>()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val logJson = Json(json) { prettyPrint = false }

    fun today(): String = LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE)

    @Synchronized
    fun config(): DreamConfig = readJson(configFile, defaultConfig) ?: defaultConfig

    @Synchronized
    fun saveConfig(config: DreamConfig) {
        writeAtomic(configFile, json.encodeToString(config))
    }

    /** 上一次做梦的结果；从没跑过就是 null。 */
    @Synchronized
    fun lastRun(): DreamRun? = readJson(runFile, null)

    /** 记下这一次的结果。写不进去不算错：它只是给人看的，不该影响做梦本身。 */
    @Synchronized
    fun saveRun(run: DreamRun) {
        runCatching { writeAtomic(runFile, json.encodeToString(run)) }
    }

    @Synchronized
    fun days(): List<DreamDay> = dayFiles()
        .mapNotNull { readJson(it, null as DreamDay?) }
        .sortedByDescending { it.date }

    @Synchronized
    fun day(date: String): DreamDay? = readJson(File(daysDir, "$date.json"), null as DreamDay?)

    @Synchronized
    fun saveDay(day: DreamDay) {
        writeAtomic(File(daysDir, "${day.date}.json"), json.encodeToString(day))
    }

    /**
     * Appends one chat line to today's log; capped per day so a long conversation cannot fill the disk.
     * Returns the line's stable id (null when the line was dropped).
     */
    fun record(role: String, text: String, source: MessageSource? = null): String? {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return null
        val body = trimmed.take(MAX_LOG_CHARS)
        val date = today()
        val at = clock()
        synchronized(this) {
            try {
                val file = File(logDir, "$date.jsonl")
                if (file.length() > MAX_LOG_BYTES) return null
                val id = lineId(date, at, role, body)
                val line = logJson.encodeToString(LogLine(at, role, body, source?.name.orEmpty(), id))
                logDir.mkdirs()
                file.appendText(line + "\n")
                return id
            } catch (e: Exception) {
                // Logging is best-effort; a full disk must not affect the chat.
                return null
            }
        }
    }

    /**
     * 稳定 id：`<日期>#<内容哈希>`。由日期、时间、角色和正文派生，写下后不再变——
     * 删掉别的行也不会让它漂移，所以钩子登记簿可以一直指着它。
     *
     * 同一毫秒里说出同样一句话时，末尾补一个序号免得撞车。
     */
    private fun lineId(date: String, at: Long, role: String, text: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("$at|$role|$text".toByteArray(Charsets.UTF_8))
        val base = "$date#" + digest.joinToString("") { "%02x".format(it) }.take(12)
        val taken = idsOf(date)
        if (base !in taken) {
            taken.add(base)
            return base
        }
        var n = 2
        while ("$base-$n" in taken) n++
        val id = "$base-$n"
        taken.add(id)
        return id
    }

    /** 某一天已经用过的日志 id；同毫秒同内容撞车时好让开。每个进程每天只读一次盘。 */
    private fun idsOf(date: String): MutableSet<String> = idsByDate.getOrPut(date) {
        val file = File(logDir, "$date.jsonl")
        if (!file.isFile) mutableSetOf()
        else readLog(file).mapNotNull { it.entry }.mapNotNull { it.i.takeIf(String::isNotBlank) }.toMutableSet()
    }

    /**
     * 最近一条正文包含 [quote] 的用户原话。
     *
     * 那是「用户确实这么说过」的证据：找得到才敢把这句话当作原话记下来。
     * 只翻最近几天——角色记的事多半是刚聊完的，翻太远是白费力气。
     */
    @Synchronized
    fun findUserLine(quote: String, before: Long = Long.MAX_VALUE): LoggedLine? {
        val needle = quote.trim()
        if (needle.isEmpty()) return null
        var best: LoggedLine? = null
        for (file in logFiles().take(RECENT_LOG_FILES)) {
            for (record in readLog(file)) {
                val entry = record.entry ?: continue
                if (entry.r != "user" || entry.t > before) continue
                if (!entry.x.contains(needle)) continue
                val line = entry.toLogged()
                if (best == null || line.at > best.at) best = line
            }
        }
        return best
    }

    /** 最近一条用户消息；记下「刚才说的那件事」时用它当锚。 */
    @Synchronized
    fun latestUserLine(before: Long = Long.MAX_VALUE): LoggedLine? {
        var best: LoggedLine? = null
        for (file in logFiles().take(RECENT_LOG_FILES)) {
            for (record in readLog(file)) {
                val entry = record.entry ?: continue
                if (entry.r != "user" || entry.t > before) continue
                val line = entry.toLogged()
                if (best == null || line.at > best.at) best = line
            }
        }
        return best
    }

    /** 那一行前后几句对话；兑现钩子时照着它问。 */
    @Synchronized
    fun contextAround(id: String, before: Int = 3, after: Int = 3): List<LoggedLine> {
        val date = id.substringBefore('#').takeIf { it.isNotBlank() } ?: return emptyList()
        val day = runCatching { LocalDate.parse(date) }.getOrNull() ?: return emptyList()
        val previous = day.minusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE)
        val entries = listOf(previous, date)
            .flatMap { readLog(File(logDir, "$it.jsonl")).mapNotNull { record -> record.entry } }
            .sortedBy { it.t }
        val index = entries.indexOfFirst { it.i == id }
        if (index < 0) return emptyList()
        return entries.subList(maxOf(0, index - before), minOf(entries.size, index + after + 1)).map { it.toLogged() }
    }

    /** 那一行前后几句对话，读成一段可以直接读给角色听的文字。 */
    @Synchronized
    fun contextText(id: String, before: Int = 3, after: Int = 3): String =
        contextAround(id, before, after).joinToString("\n") { line ->
            val who = if (line.role == "user") "用户" else "角色"
            "$who：${line.text}"
        }

    private fun LogLine.toLogged(): LoggedLine =
        LoggedLine(i, t, r, x, if (s.isBlank()) null else MessageSource.entries.firstOrNull { it.name == s })

    /** 按 id 回读那一行；id 带着日期，直接去那天的文件里找。 */
    @Synchronized
    fun findLine(id: String): LoggedLine? {
        val date = id.substringBefore('#').takeIf { it.isNotBlank() } ?: return null
        val file = File(logDir, "$date.jsonl")
        if (!file.isFile) return null
        return readLog(file).mapNotNull { it.entry }.firstOrNull { it.i == id }?.toLogged()
    }

    /**
     * 撤回一条原话：从日志里删掉它，夜里做梦不再读到。
     *
     * 只看最近几天——聊天记录本身只在内存里，撤得回的都是这几天说的话。
     */
    fun forget(role: String, text: String) {
        val trimmed = text.trim().take(MAX_LOG_CHARS)
        if (trimmed.isEmpty()) return
        synchronized(this) {
            for (file in logFiles().take(FORGET_SCAN_DAYS)) {
                if (!file.isFile) continue
                val records = readLog(file).toMutableList()
                val index = records.indexOfLast { record ->
                    record.entry?.let { it.r == role && it.x == trimmed } == true
                }
                if (index < 0) continue
                records.removeAt(index)
                runCatching {
                    writeAtomic(file, if (records.isEmpty()) "" else records.joinToString("\n", postfix = "\n") { it.source })
                }
                return
            }
        }
    }

    /** The chat text of the last 24 hours, oldest first, at most [maxChars] characters (newest kept). */
    @Synchronized
    fun recentConversation(maxChars: Int = MAX_CONVERSATION_CHARS): String {
        val since = clock() - TimeUnit.HOURS.toMillis(24)
        val days = listOf(today(), LocalDate.now().minusDays(1).format(DateTimeFormatter.ISO_LOCAL_DATE))
        val lines = mutableListOf<Pair<Long, String>>()
        for (date in days.distinct()) {
            val file = File(logDir, "$date.jsonl")
            if (!file.isFile) continue
            readLog(file).forEach { record ->
                val entry = record.entry ?: return@forEach
                if (entry.t < since) return@forEach
                lines += entry.t to "[${time(entry.t)} ${if (entry.r == "user") "用户" else "角色"}] ${entry.x}"
            }
        }
        val text = lines.sortedBy { it.first }.joinToString("\n") { it.second }
        return if (text.length > maxChars) text.takeLast(maxChars) else text
    }

    /** Older versions appended pretty-printed objects to JSONL. Preserve even unreadable records when editing. */
    private fun readLog(file: File): List<LogRecord> {
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        val records = mutableListOf<LogRecord>()
        fun add(source: String) {
            val entry = runCatching { logJson.decodeFromString<LogLine>(source) }.getOrNull()
            records += LogRecord(source, entry)
        }

        var legacy: StringBuilder? = null
        for (line in lines) {
            val token = line.trim()
            val block = legacy
            when {
                token.startsWith("{") -> {
                    block?.let { add(it.toString()) }
                    legacy = if (token == "{") StringBuilder(line) else null
                    if (legacy == null) add(line)
                }
                block == null -> add(line)
                else -> {
                    block.append('\n').append(line)
                    if (token == "}") {
                        add(block.toString())
                        legacy = null
                    }
                }
            }
        }
        legacy?.let { add(it.toString()) }
        return records
    }

    /** Stages a durable copy of [note] and returns its path only after both files are written. */
    @Synchronized
    fun trash(note: Note, reason: String, date: String): String? {
        val dir = File(trashDir, date).apply { mkdirs() }
        val base = note.permalink.replace('/', '_').ifBlank { "note" }
        var file = File(dir, "$base.md")
        var n = 2
        while (file.exists() || File(file.path + ".json").exists()) file = File(dir, "$base-${n++}.md")
        val metadata = File(file.path + ".json")
        return try {
            writeAtomic(file, BasicMemoryFormat.render(note))
            val entry = TrashEntry(date, file.relativeTo(root).invariantSeparatorsPath, note.permalink, note.title, clock(), reason)
            writeAtomic(metadata, json.encodeToString(entry))
            file.absolutePath
        } catch (e: Exception) {
            file.delete()
            metadata.delete()
            null
        }
    }

    @Synchronized
    fun trashed(): List<TrashEntry> = trashDir.walkTopDown()
        .filter { it.isFile && it.name.endsWith(".json") }
        .mapNotNull { readJson(it, null as TrashEntry?) }
        .sortedByDescending { it.deletedAt }
        .toList()

    fun pathOf(entry: TrashEntry): String = File(root, entry.file).absolutePath

    /** Parses the note stored at [entry] (absolute path) and its metadata. */
    @Synchronized
    fun readTrash(path: String): Pair<TrashEntry, Note>? {
        val file = File(path)
        val entry = readJson(File("$path.json"), null as TrashEntry?) ?: return null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        val note = BasicMemoryFormat.parse(text, entry.permalink, clock())
        return entry to note
    }

    @Synchronized
    fun dropTrash(path: String) {
        File(path).delete()
        File("$path.json").delete()
    }

    /** Copies [note] before a contradiction replaces it; returns the absolute backup path. */
    @Synchronized
    fun backupHistory(note: Note, date: String): String? = try {
        val dir = File(historyDir, date).apply { mkdirs() }
        val base = note.permalink.replace('/', '_').ifBlank { "note" }
        var file = File(dir, "$base.md")
        var n = 2
        while (file.exists()) file = File(dir, "$base-${n++}.md")
        file.writeText(BasicMemoryFormat.render(note), Charsets.UTF_8)
        file.absolutePath
    } catch (e: Exception) {
        null
    }

    /** Deletes logs older than 30 days, recycle bin / history older than 30 days. */
    fun cleanup() {
        val today = LocalDate.now()
        synchronized(this) {
            logDir.listFiles()?.forEach { file ->
                val date = file.name.removeSuffix(".jsonl").let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@forEach
                if (date.isBefore(today.minusDays(LOG_DAYS))) file.delete()
            }
            listOf(trashDir, historyDir).forEach { dir ->
                dir.listFiles()?.forEach { folder ->
                    val date = runCatching { LocalDate.parse(folder.name) }.getOrNull() ?: return@forEach
                    if (date.isBefore(today.minusDays(KEEP_DAYS))) folder.deleteRecursively()
                }
            }
        }
    }

    private fun dayFiles(): List<File> = daysDir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()

    /** Chat log files, newest first (the file name is the local date). */
    private fun logFiles(): List<File> = logDir.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".jsonl") }
        ?.sortedByDescending { it.name }
        .orEmpty()

    private fun time(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    private inline fun <reified T> readJson(file: File, default: T?): T? = try {
        if (file.isFile) json.decodeFromString<T>(file.readText(Charsets.UTF_8)) else default
    } catch (e: Exception) {
        default
    }

    private fun writeAtomic(file: File, text: String) {
        val dir = file.parentFile ?: throw IOException("无法确定文件目录")
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("无法创建文件目录")
        val temp = File.createTempFile(".${file.name}.", ".tmp", dir)
        try {
            FileOutputStream(temp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            try {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            temp.delete()
        }
    }

    @Serializable
    private data class LogLine(
        val t: Long,
        val r: String,
        val x: String,
        /** 这句的来路（[MessageSource] 名称）；旧行没有这一项。 */
        val s: String = "",
        /** 稳定 id；旧行没有这一项。 */
        val i: String = "",
    )
    private data class LogRecord(val source: String, val entry: LogLine?)

    companion object {
        const val DAYS = "days"
        const val LOGS = "log"
        const val TRASH = "trash"
        const val HISTORY = "history"
        const val CONFIG = "config.json"
        const val RUN = "last-run.json"

        /** Reading cap of one dream, requirements: bounded input. */
        const val MAX_CONVERSATION_CHARS = 12_000
        const val MAX_MEMORY_CHARS = 16_000
        const val MAX_MEMORY_NOTES = 25

        private const val MAX_LOG_BYTES = 512L * 1024
        private const val MAX_LOG_CHARS = 1500
        /** 聊天原文留多久：钩子登记簿要指着几天前的那一句，所以比「昨天」留得久。 */
        private const val LOG_DAYS = 30L
        private const val KEEP_DAYS = 30L
        /** 撤回时从新到旧翻几个文件；聊天记录只在内存里，翻太多天是白费力气。 */
        private const val FORGET_SCAN_DAYS = 3

        /** 找用户原话时翻几个文件；角色记的事多半是刚聊完的。 */
        private const val RECENT_LOG_FILES = 3
    }
}
