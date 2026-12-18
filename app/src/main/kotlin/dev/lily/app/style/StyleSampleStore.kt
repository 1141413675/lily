package dev.lily.app.style

import dev.lily.agent.StyleSample
import dev.lily.agent.StyleSamplePicker
import dev.lily.agent.StyleSamplePicker.isUsable
import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 少样本示例库：角色过去说过的话。
 *
 * 存在本机，一个 JSON 文件。每条是「用户说了什么 / 角色怎么回的」。
 *
 * 采样的来源是**角色自己刚说出口的回复**——不是从别处抄来的模板，
 * 所以示范出来的语气就是角色自己的语气。
 */
class StyleSampleStore(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true }
    private val issueKey = "style-samples:${file.absolutePath}"

    /** 候选池：所有收集到的、还没被选中的回复。 */
    private val _candidates = MutableStateFlow<List<StyleSample>>(emptyList())

    /** 用户手动钉住的示例——永远优先用这些。 */
    private val _pinned = MutableStateFlow<List<StyleSample>>(emptyList())

    /** 短句频次：候选池按句去重，但「这句话说过多少次」单独记，用来长出口头禅。 */
    private val _phraseCounts = mutableMapOf<String, Int>()

    val candidates: StateFlow<List<StyleSample>> = _candidates.asStateFlow()
    val pinned: StateFlow<List<StyleSample>> = _pinned.asStateFlow()

    init {
        load()
    }

    /** 选出来的示例：用户钉的优先，不够再用自动挑的。 */
    fun selected(limit: Int = 4): List<StyleSample> {
        val pinned = _pinned.value.take(limit)
        if (pinned.size >= limit) return pinned
        val rest = StyleSamplePicker.pick(_candidates.value, limit - pinned.size)
        return pinned + rest
    }

    /**
     * 从回音自己说过的话里长出「口头禅」：反复出现的短句。
     *
     * 至少重复 2 次才叫口头禅，按出现次数降序，最多 [limit] 个。
     * 频次在 [collect] 里按句累计（候选池去重不影响计数）。
     */
    fun catchphrases(limit: Int = 3): List<String> =
        _phraseCounts.entries
            .filter { it.value >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .take(limit)
            .map { it.key }

    /** 记一笔「说过这句话」，供口头禅统计；只记像口头禅的短句。 */
    private fun notePhrase(reply: String) {
        val r = reply.trim()
        if (r.length !in CATCHPHRASE_MIN..CATCHPHRASE_MAX) return
        if (r.any { it == '？' || it == '?' || it == '\n' }) return
        if (r.startsWith("[")) return
        if (r.contains("[[react") || r.contains("[[effect")) return
        if (CATCHPHRASE_REJECT.any { r.contains(it, ignoreCase = true) }) return
        _phraseCounts[r] = (_phraseCounts[r] ?: 0) + 1
        // 控制规模：只留出现最多的前 MAX_CANDIDATES 个短句，避免无限膨胀。
        if (_phraseCounts.size > MAX_CANDIDATES) {
            val kept = _phraseCounts.entries
                .sortedByDescending { it.value }
                .take(MAX_CANDIDATES)
                .associateTo(LinkedHashMap()) { it.key to it.value }
            _phraseCounts.clear()
            _phraseCounts.putAll(kept)
        }
    }

    /**
     * 收一条新的回复进候选池。
     *
     * 只收「像样」的：太短没信息，太长是长篇大论，
     * 带工具失败痕迹的更不能收——那会把失败的语气示范出去。
     */
    fun collect(user: String, reply: String): Boolean {
        val sample = StyleSample(user.trim(), reply.trim())
        // 先记频次，再决定进不进候选池：重复说出口头禅，池子里只留一条。
        notePhrase(sample.reply)
        if (!sample.isUsable()) return false
        val list = _candidates.value
        if (list.any { it.reply == sample.reply }) return save()
        _candidates.value = (list + sample).takeLast(MAX_CANDIDATES)
        return save()
    }

    /** 钉住 / 取消钉住。 */
    fun togglePin(sample: StyleSample) {
        val list = _pinned.value
        _pinned.value = if (list.any { it.reply == sample.reply }) {
            list.filterNot { it.reply == sample.reply }
        } else {
            list + sample
        }
        save()
    }

    /** 删掉一条候选。 */
    fun remove(sample: StyleSample) {
        _candidates.value = _candidates.value.filterNot { it.reply == sample.reply }
        _pinned.value = _pinned.value.filterNot { it.reply == sample.reply }
        save()
    }

    fun clear() {
        _candidates.value = emptyList()
        _pinned.value = emptyList()
        save()
    }

    private fun load() {
        if (!file.isFile) return
        runCatching {
            val data = json.decodeFromString<Stored>(file.readText())
            _candidates.value = data.candidates.map { StyleSample(it.user, it.reply) }
            _pinned.value = data.pinned.map { StyleSample(it.user, it.reply) }
            _phraseCounts.clear()
            _phraseCounts.putAll(data.phraseCounts)
        }
    }

    private fun save(): Boolean {
        val payload = runCatching {
            val data = Stored(
                candidates = _candidates.value.map { StoredSample(it.user, it.reply) },
                pinned = _pinned.value.map { StoredSample(it.user, it.reply) },
                phraseCounts = _phraseCounts.toMap(),
            )
            json.encodeToString(data)
        }.getOrNull()
        if (payload == null || !AtomicFile.write(file, payload)) {
            Persistence.failed(issueKey, "风格示例保存", retry = { save() })
            return false
        }
        Persistence.resolved(issueKey)
        return true
    }

    @Serializable
    private data class Stored(
        val candidates: List<StoredSample> = emptyList(),
        val pinned: List<StoredSample> = emptyList(),
        val phraseCounts: Map<String, Int> = emptyMap(),
    )

    @Serializable
    private data class StoredSample(val user: String, val reply: String)

    private companion object {
        const val MAX_CANDIDATES = 200
        const val CATCHPHRASE_MIN = 4
        const val CATCHPHRASE_MAX = 12
        val CATCHPHRASE_REJECT = listOf("未找到", "TODO", "（工具", "工具执行")
    }
}
