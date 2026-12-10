package dev.lily.app.style

import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * 用户自定义的口头禅。
 *
 * 和旧的自动样本不同：这里只存用户亲手写下的句子，
 * 是否使用由用户逐条开关决定——不再从回复里自动收集，也不自动统计。
 *
 * 每个角色一份（`<files>/agents/<id>/catchphrases.json`）。
 */
class CatchphraseStore(private val file: File) {

    @Serializable
    data class Entry(
        val id: String,
        val text: String,
        val enabled: Boolean = true,
    )

    private val json = Json { ignoreUnknownKeys = true }
    private val issueKey = "catchphrases:${file.absolutePath}"
    private val _entries = MutableStateFlow<List<Entry>>(emptyList())

    val entries: StateFlow<List<Entry>> = _entries.asStateFlow()

    init {
        load()
    }

    /** 注入提示词的句子：只取启用的，去掉重复，最多 [MAX_INJECTED] 条。 */
    fun enabled(limit: Int = MAX_INJECTED): List<String> =
        _entries.value
            .asSequence()
            .filter { it.enabled }
            .map { it.text.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(limit)
            .toList()

    /** 新增一条；空串和完全重复的句子不收。 */
    fun add(text: String, enabled: Boolean = true): Boolean {
        val clean = clean(text) ?: return false
        if (_entries.value.any { it.text == clean }) return false
        _entries.value = _entries.value + Entry(
            id = UUID.randomUUID().toString(),
            text = clean,
            enabled = enabled,
        )
        return save()
    }

    /** 改文字或开关；改文字后与已有条目重复则拒绝。 */
    fun update(id: String, text: String? = null, enabled: Boolean? = null): Boolean {
        val list = _entries.value
        val current = list.firstOrNull { it.id == id } ?: return false
        val nextText = text?.let { clean(it) ?: return false } ?: current.text
        if (nextText != current.text && list.any { it.id != id && it.text == nextText }) return false
        _entries.value = list.map {
            if (it.id == id) it.copy(text = nextText, enabled = enabled ?: it.enabled) else it
        }
        return save()
    }

    fun setEnabled(id: String, enabled: Boolean): Boolean = update(id, enabled = enabled)

    fun remove(id: String): Boolean {
        val list = _entries.value
        if (list.none { it.id == id }) return false
        _entries.value = list.filterNot { it.id == id }
        return save()
    }

    private fun clean(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return text.take(MAX_TEXT)
    }

    private fun load() {
        if (!file.isFile) return
        runCatching {
            val data = json.decodeFromString<Stored>(file.readText())
            _entries.value = data.entries.filter { it.text.isNotBlank() }
        }
    }

    private fun save(): Boolean {
        val payload = runCatching {
            json.encodeToString(Stored(entries = _entries.value))
        }.getOrNull()
        if (payload == null || !AtomicFile.write(file, payload)) {
            Persistence.failed(issueKey, "口头禅保存", retry = { save() })
            return false
        }
        Persistence.resolved(issueKey)
        return true
    }

    @Serializable
    private data class Stored(val entries: List<Entry> = emptyList())

    companion object {
        /** 单条最长 20 字，和原型里的输入上限一致。 */
        const val MAX_TEXT = 20

        /** 注入提示词最多几条，避免挤掉上下文。 */
        const val MAX_INJECTED = 6
    }
}
