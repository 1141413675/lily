package dev.lily.app.experience

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/** 谁做的这件事：角色自己、用户，或系统调度。 */
object EventActor {
    const val SELF = "self"
    const val USER = "user"
    const val SYSTEM = "system"
}

/** 这件事发生在哪条出口上。 */
object EventChannel {
    const val CHAT = "chat"
    const val FEED = "feed"
    const val IMAGE = "image"
    const val CALL = "call"
    const val PHONE_TASK = "phone_task"
    const val MEMORY = "memory"

    /** 主动开口相关的判断：有机会但选择沉默、决定开口、开口失败。 */
    const val PROACTIVE = "proactive"

    /** 身体状态的变化：心率基线永久位移、失败与保护性拒绝。 */
    const val HEART = "heart"

    /** 应用自身的维护动作：检查更新、下载安装包、交给系统安装器。 */
    const val UPDATE = "update"
}

/** 动作类型；不是封闭枚举，后续可以继续加。 */
object EventAction {
    const val SEND_MESSAGE = "send_message"
    const val SEND_IMAGE = "send_image"
    const val POST_DYNAMIC = "post_dynamic"

    const val COMMENT = "comment"
    const val REPLY_COMMENT = "reply_comment"
    const val LIKE = "like"
    const val CALL = "call"
    const val RUN_TASK = "run_task"

    /** 给自己排今天/更新今天的作息与日程。 */
    const val DAY_PLAN = "day_plan"

    /** 有机会开口，但这次决定不说。 */
    const val PROACTIVE_SILENT = "proactive_silent"

    /** 有机会开口，但用户正在对话/刚发过消息，回音决定先让路等一等。 */
    const val PROACTIVE_WAIT = "proactive_wait"

    /** 决定开口并真的发出去了。 */
    const val PROACTIVE_OPEN = "proactive_open"

    /** 心率基线 E 的永久位移（成功、被拒或保存失败）。 */
    const val HEART_SHIFT = "heart_shift"

    /** 检查 GitHub Releases 是否有新版本。 */
    const val CHECK_UPDATE = "check_update"

    /** 下载新版本 APK 到应用私有目录。 */
    const val DOWNLOAD_UPDATE = "download_update"

    /** 把 APK 交给系统安装器，或因此失败/被取消。 */
    const val INSTALL_UPDATE = "install_update"
}

/** 结果。失败、被拦、被中止都必须在 [ExperienceEvent.reason] 里说明原因。 */
object EventOutcome {
    const val SUCCESS = "success"
    const val FAILED = "failed"
    const val BLOCKED = "blocked"
    const val ABORTED = "aborted"
}

/**
 * 一条角色经历。
 *
 * 这是后续情景记忆的唯一事实源：只追加、不修改；渲染与摘要留给读取方处理，
 * 所以 [summary] 只写一句客观描述，不要求第一人称。
 */
@Serializable
data class ExperienceEvent(
    val id: String,
    /** 毫秒时间戳。 */
    val ts: Long,
    val actor: String,
    val channel: String,
    val action: String,
    val target: String? = null,
    val summary: String,
    val outcome: String,
    /** 失败、被拦、被中止时的原因；成功时通常为空。 */
    val reason: String? = null,
    /** 图片路径、动态 id、任务 trace 引用等。 */
    val artifacts: List<String> = emptyList(),
    val meta: Map<String, String> = emptyMap(),
)

/**
 * 一个角色的经历事件流。
 *
 * 存储：`<角色目录>/events/YYYY-MM-DD.jsonl`，一行一个事件，只追加。
 * 主角色沿用原来的根目录（`<files>/events/...`），其他角色在 `agents/<roleId>/events/...`。
 *
 * 写入失败只吞掉自己，不影响聊天、发图、通话这些主流程；读取同样尽力而为。
 */
class ExperienceLog(
    private val dir: File,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }
    private val lock = Any()

    /** 事件目录；测试与排障用。 */
    val directory: File get() = dir

    /**
     * 追加一条事件。返回落盘的事件；写不进去时返回 null，不抛异常。
     *
     * 失败类结果没带原因时补一个 `unspecified`，保证「失败必带 reason」这条不变量。
     */
    fun record(
        actor: String,
        channel: String,
        action: String,
        summary: String,
        target: String? = null,
        outcome: String = EventOutcome.SUCCESS,
        reason: String? = null,
        artifacts: List<String> = emptyList(),
        meta: Map<String, String> = emptyMap(),
        at: Long = clock(),
    ): ExperienceEvent? {
        val event = ExperienceEvent(
            id = newId(),
            ts = at,
            actor = actor,
            channel = channel,
            action = action,
            target = target,
            summary = summary.trim(),
            outcome = outcome,
            reason = reason?.trim()?.takeIf { it.isNotEmpty() }
                ?: "unspecified".takeIf { outcome != EventOutcome.SUCCESS },
            artifacts = artifacts.filter { it.isNotBlank() },
            meta = meta.filterValues { it.isNotBlank() },
        )
        return append(event)
    }

    private fun append(event: ExperienceEvent): ExperienceEvent? = synchronized(lock) {
        runCatching {
            val file = fileFor(localDate(event.ts))
            file.parentFile?.mkdirs()
            file.appendText(json.encodeToString(event) + "\n", Charsets.UTF_8)
            event
        }.getOrNull()
    }

    /**
     * 最近 [limit] 条事件，按时间从旧到新返回。
     *
     * 从最新的日文件往回读，凑够就停；读不出来的行跳过。
     */
    fun recent(limit: Int): List<ExperienceEvent> {
        if (limit <= 0) return emptyList()
        val files = dayFilesDescending()
        val collected = ArrayList<ExperienceEvent>()
        for (file in files) {
            val day = read(file).asReversed()
            if (day.isEmpty()) continue
            collected += day
            if (collected.size >= limit) break
        }
        return collected.take(limit).reversed()
    }

    /** 指定日期（本地时区）的事件，按写入顺序返回。 */
    fun eventsOn(date: LocalDate): List<ExperienceEvent> = read(fileFor(date))

    /** 某个事件应落的日文件。 */
    fun fileFor(date: LocalDate): File = File(dir, "$date.jsonl")

    private fun localDate(ts: Long): LocalDate =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate()

    private fun dayFilesDescending(): List<File> {
        val files = runCatching { dir.listFiles() }.getOrNull().orEmpty()
        return files
            .filter { it.isFile && DAY_FILE.matches(it.name) }
            .sortedByDescending { it.name }
    }

    private fun read(file: File): List<ExperienceEvent> {
        if (!file.isFile) return emptyList()
        val lines = runCatching { file.readLines(Charsets.UTF_8) }.getOrNull().orEmpty()
        return lines.mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            runCatching { json.decodeFromString<ExperienceEvent>(line) }.getOrNull()
        }
    }

    private companion object {
        val DAY_FILE = Regex("""^\d{4}-\d{2}-\d{2}\.jsonl$""")
    }
}
