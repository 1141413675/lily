package dev.lily.app.heart

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** 读盘结果；损坏不冒充「没有」，让调用方自己决定怎么记。 */
sealed interface HeartLoadResult {
    data object Missing : HeartLoadResult
    data class Loaded(val state: HeartPersistedState) : HeartLoadResult
    data class Corrupt(val reason: String) : HeartLoadResult
}

/**
 * E 的跨会话存储。
 *
 * 一个角色一份：主角色在 `<files>/heart/state.json`，其余角色在
 * `agents/<id>/heart/state.json`。只存 [HeartPersistedState]；
 * 写坏了返回 false，由上层回滚并如实记录，不在内存里假装成功。
 */
class HeartStore(private val file: File) {
    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        isLenient = true
    }
    private val lock = Any()

    fun load(): HeartLoadResult = synchronized(lock) {
        if (!file.isFile) return HeartLoadResult.Missing
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrElse { e ->
            return HeartLoadResult.Corrupt(e.message ?: "读不出来")
        }
        if (text.isBlank()) return HeartLoadResult.Corrupt("文件是空的")
        runCatching { json.decodeFromString<HeartPersistedState>(text) }
            .fold(
                onSuccess = { HeartLoadResult.Loaded(it) },
                onFailure = { HeartLoadResult.Corrupt(it.message ?: "格式不对") },
            )
    }

    fun save(state: HeartPersistedState): Boolean = synchronized(lock) {
        runCatching {
            file.parentFile?.mkdirs()
            val temp = File(file.parentFile, "${file.name}.tmp")
            temp.writeText(json.encodeToString(state), Charsets.UTF_8)
            if (!temp.renameTo(file)) {
                // 跨分区或同分区失败：直接覆盖，至少不丢这次状态。
                file.writeText(json.encodeToString(state), Charsets.UTF_8)
                temp.delete()
            }
        }.isSuccess
    }
}
