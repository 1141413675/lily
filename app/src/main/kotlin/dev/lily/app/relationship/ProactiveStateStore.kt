package dev.lily.app.relationship

import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 主动开口的本地状态：上次看到的处境、上次考虑过的机会、今天连续沉默了几次。
 *
 * 只服务于「这次有没有由头」的判断，不写进关系档案，也不影响聊天。
 * 写入失败只报给 [Persistence]，不让主动开口本身崩掉。
 */
@Serializable
data class ProactiveState(
    val situation: ProactiveSituation? = null,
    val lastOpportunityKey: String = "",
    val lastOpportunityAt: Long = 0,
    val silentDate: String = "",
    val silentCount: Int = 0,
    /** 连续选择沉默的次数；真正开口后清零。 */
    val silentStreak: Int = 0,
    /** 回音选择 WAIT 后约定再看一眼的时间；用户发来新消息会往后顺延。 */
    val retryAt: Long = 0,
    /** 已经处理过的那次「冷战台阶」；同一个 moodAt 不反复提。 */
    val handledMakeUpMoodAt: Long = 0,
    /**
     * 回音最近几次主动开口的原话。
     *
     * 主动开口是单轮生成，看不到自己说过什么；同一段日程（比如「草坪上有风」）会让回音反复说出同一句。
     * 把原话留在这里，下次拼提示词时一并给回音，让回音换个说法或换件事。
     */
    val recentSaid: List<String> = emptyList(),
) {
    /**
     * 这次没主动找他（SILENT 或 WAIT）：连续沉默 +1，当天次数也 +1。
     *
     * 让路不算开口，所以和沉默一样累计；只有真正说出话才用 [afterSpoke] 清零。
     */
    fun afterSilence(today: String): ProactiveState = copy(
        silentDate = today,
        silentCount = if (silentDate == today) silentCount + 1 else 1,
        silentStreak = silentStreak + 1,
    )

    /** 让路：累计沉默，同时约定 30 分钟后再看一眼。 */
    fun afterWait(today: String, retryAt: Long): ProactiveState =
        afterSilence(today).copy(retryAt = retryAt)

    /** 真正开口了：连续沉默归零，等待中的复查也取消，并记住这句原话。 */
    fun afterSpoke(said: String? = null): ProactiveState {
        val text = said?.trim().orEmpty()
        val kept = if (text.isEmpty() || recentSaid.lastOrNull() == text) recentSaid
        else (recentSaid + text).takeLast(MAX_RECENT_SAID)
        return copy(silentStreak = 0, retryAt = 0, recentSaid = kept)
    }

    companion object {
        /**
         * 留最近几条，够模型看出自己一直在说同一件事。
         *
         * 原来是 6 条，一天最多两条，等于只挡住三天。而回音的日程是按周循环的：
         * 今天在草坪上，后天还在草坪上——第四天「风有点大」就又爬回来了。
         * 十个刚好盖住一周（一天两条 × 五天），再长就成了给模型读回音的小作文。
         */
        const val MAX_RECENT_SAID = 10
    }
}

class ProactiveStateStore(private val file: File) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }
    private val issueKey = "proactive-state:${file.absolutePath}"
    private val lock = Any()
    private var state: ProactiveState = load()

    fun read(): ProactiveState = synchronized(lock) { state }

    fun update(transform: (ProactiveState) -> ProactiveState): ProactiveState = synchronized(lock) {
        val next = transform(state)
        save(next)
        state = next
        next
    }

    /**
     * 用户发来新消息：如果回音正在「等一等」，把复查往后顺延，别在热聊时插进来。
     *
     * 返回是否真的顺延了，调用方据此决定要不要重排闹钟。
     */
    fun noteUserMessage(now: Long = System.currentTimeMillis()): Boolean {
        var postponed = false
        update { current ->
            if (current.retryAt > 0) {
                postponed = true
                current.copy(retryAt = now + ProactiveWakePlanner.WAIT_RECHECK_MS)
            } else {
                current
            }
        }
        return postponed
    }

    private fun load(): ProactiveState = try {
        if (file.isFile) json.decodeFromString<ProactiveState>(file.readText(Charsets.UTF_8)) else ProactiveState()
    } catch (e: Exception) {
        ProactiveState()
    }

    private fun save(next: ProactiveState) {
        val bytes = runCatching { json.encodeToString(next).toByteArray(Charsets.UTF_8) }.getOrNull() ?: return
        if (AtomicFile.write(file, bytes)) {
            Persistence.resolved(issueKey)
        } else {
            Persistence.failed(issueKey, "主动开口状态保存")
        }
    }
}
