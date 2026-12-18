package dev.lily.app.memory
import dev.lily.app.diagnostics.FailureLog

import dev.lily.api.MemoryStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 回音自己写下的一天。 */
internal data class JournalEntry(
    /** `yyyy-MM-dd`。 */
    val date: String,
    val text: String,
)

/** 日记进提示词的样子：纯逻辑，单独拎出来才能一条条钉死。 */
internal object JournalRules {
    const val HEADER = "## 我自己的这几天（你亲手写的，不是他告诉你的）"
    const val MAX_CHARS = 420
    const val MAX_ENTRY_CHARS = 160

    /** 只给最近两天，超长就停，不截半句。 */
    fun render(entries: List<JournalEntry>, limit: Int = MAX_CHARS): String {
        if (entries.isEmpty()) return ""
        val builder = StringBuilder(HEADER)
        for (entry in entries) {
            val next = "\n- ${entry.date.takeLast(5)}：${entry.text.take(MAX_ENTRY_CHARS)}"
            if (builder.length + next.length > limit) break
            builder.append(next)
        }
        return builder.toString()
    }
}

/**
 * 回音自己的日子。
 *
 * 做梦那晚写下的 `journal/<date>` 只是躺在记忆里，不主动看就永远想不起来——
 * 所以最近两天直接摆进回音的上下文：昨天做了什么，今天开口时心里有数。
 *
 * 读的是本地文件，读一次缓存一会儿。日记是昨天写的，晚几分钟看到没有关系；
 * 每分钟重读一遍才是有问题。
 */
internal class Journal(
    private val memory: MemoryStore,
    private val scope: CoroutineScope,
    private val today: () -> String = { LocalDate.now().toString() },
    /** 摆进上下文几天。两天够回音说「昨天」，再往前翻会影响别的。 */
    private val days: Int = 2,
) {
    private val _entries = MutableStateFlow<List<JournalEntry>>(emptyList())
    val entries: StateFlow<List<JournalEntry>> = _entries.asStateFlow()

    private var loading = false
    private var loadedAt = 0L

    /** 首次用到时读一次。 */
    fun load() = refresh(force = true)

    /**
     * 进提示词的易变段。
     *
     * 顺手做过期检查：跨过午夜、或离上次读太久，就异步再读一遍，
     * 这一轮先用手里的；下一轮才是新的。
     */
    fun section(limit: Int = JournalRules.MAX_CHARS): String {
        refresh(force = false)
        return JournalRules.render(_entries.value, limit)
    }

    private fun refresh(force: Boolean) {
        if (loading) return
        if (!force && System.currentTimeMillis() - loadedAt < TTL_MS) return
        loadedAt = System.currentTimeMillis()
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                _entries.value = read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { FailureLog.record("journal", e)
                // 读不出来就维持现状：少一段日记，不该影响对话。
            } finally {
                loading = false
            }
        }
    }

    private suspend fun read(): List<JournalEntry> {
        val base = runCatching { LocalDate.parse(today()) }.getOrNull() ?: return emptyList()
        val found = mutableListOf<JournalEntry>()
        for (back in 0 until days) {
            val date = base.minusDays(back.toLong()).toString()
            val note = runCatching { memory.read("journal/$date") }.getOrNull() ?: continue
            val text = note.body.trim().replace("\n", " ").take(JournalRules.MAX_ENTRY_CHARS)
            if (text.isNotEmpty()) found += JournalEntry(date, text)
        }
        return found
    }

    private companion object {
        /** 三分钟内不重读：同一轮里回音可能问好几次，别每次都翻盘。 */
        const val TTL_MS = 3 * 60_000L
    }
}
