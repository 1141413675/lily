package dev.lily.app.experience

import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 角色级的一条近期经历。
 *
 * 只存要点，不存逐字原文；[source] 标明是在哪个窗口经历的（私聊、某个群）。
 * 这层跟着角色走，跨所有窗口注入，让回音知道自己刚经历过什么，
 * 但不会把另一个窗口的逐字对话带过去。
 */
@Serializable
data class RecentExperience(
    val at: Long,
    /** 来源标注：`私聊` 或 `群聊「…」`。 */
    val source: String,
    /** 一句话要点，已经按 [RecentExperienceStore.MAX_SUMMARY_CHARS] 截断。 */
    val summary: String,
)

/**
 * 角色最近在各窗口经历过什么。
 *
 * 存储：`<角色目录>/recent-experiences.json`，只保留最近若干条。
 * 条数、单条字数与注入总字数都有上限，避免长期占用上下文。
 */
class RecentExperienceStore(
    private val file: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val issueKey = "recent-experiences:${file.absolutePath}"
    private val lock = Any()
    private val entries = ArrayDeque<RecentExperience>()

    init {
        restore()
    }

    /** 记一次窗口里的交流：用户说了什么、回音怎么回。只留要点，不存原文。 */
    fun recordExchange(source: String, userText: String, replyText: String) =
        record(source, exchangeSummary(userText, replyText))

    /** 记一条要点；空白内容直接忽略。 */
    fun record(source: String, summary: String) = synchronized(lock) {
        val line = summary.trim().replace(WHITESPACE, " ").take(MAX_SUMMARY_CHARS)
        if (line.isEmpty()) return@synchronized
        val origin = source.trim().replace(WHITESPACE, " ").take(MAX_SOURCE_CHARS).ifEmpty { UNKNOWN_SOURCE }
        // 重试/重新生成会产生同样的回合，别让近期经历里出现两遍。
        if (entries.lastOrNull()?.let { it.source == origin && it.summary == line } == true) return@synchronized
        entries.addLast(RecentExperience(clock(), origin, line))
        while (entries.size > MAX_ENTRIES) entries.removeFirst()
        persist()
    }

    fun entries(): List<RecentExperience> = synchronized(lock) { entries.toList() }

    /**
     * 注入所有窗口系统提示词的小节。
     *
     * 回音记得最近发生过什么，但知道不等于复述：分寸感写在说明里，靠回音自己判断，
     * 不在这里按关键词屏蔽。
     */
    fun section(): String = synchronized(lock) {
        val recent = entries.takeLast(MAX_INJECTED)
        if (recent.isEmpty()) return ""
        val tail = "\n" + ETIQUETTE
        val budget = (MAX_SECTION_CHARS - HEADER.length - tail.length - 1).coerceAtLeast(0)
        // 预算不够时优先保留最新的：从后往前挑，再按时间正序排回去。
        val picked = ArrayList<RecentExperience>()
        var used = 0
        for (experience in recent.asReversed()) {
            val cost = experience.source.length + experience.summary.length + 5
            if (picked.isNotEmpty() && used + cost > budget) break
            picked += experience
            used += cost
        }
        if (picked.isEmpty()) return ""
        val body = picked.asReversed().joinToString("\n") { "- ${it.source}：${it.summary}" }
        buildString {
            append(HEADER).append('\n').append(body)
            append(tail)
        }
    }

    private fun exchangeSummary(userText: String, replyText: String): String {
        val parts = mutableListOf<String>()
        clip(userText)?.let { parts += "用户提到：$it" }
        clip(replyText)?.let { parts += "回音回应：$it" }
        return parts.joinToString("；")
    }

    /** 单条要点最多这么长；超过就截断加省略号，避免把整段对话搬进另一个窗口。 */
    private fun clip(text: String): String? {
        val line = text.trim().replace(WHITESPACE, " ").take(MAX_CLIP_CHARS)
        if (line.isEmpty()) return null
        return if (line.length >= MAX_CLIP_CHARS) line + "…" else line
    }

    private fun persist() {
        val snapshot = runCatching {
            json.encodeToString(ListSerializer(RecentExperience.serializer()), entries.toList())
        }.getOrNull()
        if (snapshot == null || !AtomicFile.write(file, snapshot)) {
            Persistence.failed(issueKey, "近期经历保存", retry = { synchronized(lock) { persist() } })
        } else {
            Persistence.resolved(issueKey)
        }
    }

    private fun restore() {
        if (!file.isFile) return
        val parsed = runCatching {
            json.decodeFromString(ListSerializer(RecentExperience.serializer()), file.readText(Charsets.UTF_8))
        }.getOrNull() ?: return
        synchronized(lock) {
            entries.clear()
            parsed.takeLast(MAX_ENTRIES).forEach(entries::addLast)
        }
    }

    companion object {
        /** 最多保留多少条；超出丢最旧的。 */
        const val MAX_ENTRIES = 10
        /** 每次注入最多带几条。 */
        const val MAX_INJECTED = 6
        /** 单条要点的上限。 */
        const val MAX_SUMMARY_CHARS = 110
        /** 抽取要点时每一边最多取多少字。 */
        const val MAX_CLIP_CHARS = 40
        /** 注入小节的硬上限，防止提示词被撑大。 */
        const val MAX_SECTION_CHARS = 700
        private const val MAX_SOURCE_CHARS = 24
        private const val UNKNOWN_SOURCE = "某个窗口"
        private val WHITESPACE = Regex("\\s+")

        private const val HEADER = "## 最近的经历（角色级，跨窗口）"
        private const val ETIQUETTE =
            "这些是你自己刚经历过的事，不是逐字记录。你知道它们，但知道不等于复述：" +
                "在群聊里不要主动抖出私聊细节，除非我提起或当下确实相关；" +
                "私聊里可以自然提到群里发生的事。"
    }
}
