package dev.lily.app.portrait

import dev.lily.app.storage.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 角色的外貌参考图：用户给角色准备的「长这样」的照片，属于角色资料，不是用户自己的照片。
 *
 * 存在角色自己的目录 `<files>/appearance`，只存本机；最多 [MAX] 张。
 * 生图时优先拿这几张锁脸，没有才退回头像。
 */
class AppearanceRefsStore(private val dir: File) {

    /** 一张参考图；[path] 是本机绝对路径。 */
    data class Ref(val path: String, val at: Long)

    private val indexFile = File(dir, "refs.json")
    private val _refs = MutableStateFlow<List<Ref>>(emptyList())
    val refs: StateFlow<List<Ref>> = _refs.asStateFlow()

    init {
        _refs.value = read()
    }

    /** 现在能用的参考图；路径失效或文件被删掉的自动跳过。 */
    fun files(): List<File> = _refs.value.map { File(it.path) }.filter { it.isFile }

    /** 还能再加几张。 */
    val remaining: Int get() = (MAX - _refs.value.size).coerceAtLeast(0)

    /**
     * 收一张相册图：复制进角色目录，文件名固定前缀，删除时只碰这里。
     * 满了、图打不开或保存失败都返回 false，调用方提示用户。
     */
    @Synchronized
    fun add(source: File): Boolean {
        if (!source.isFile || source.length() <= 0) return false
        if (_refs.value.size >= MAX) return false
        if (!dir.exists() && !dir.mkdirs()) return false
        val target = File(dir, "ref-${UUID.randomUUID().toString().take(8)}.jpg")
        val copied = runCatching { source.copyTo(target, overwrite = true) }.isSuccess && target.length() > 0
        if (!copied) {
            runCatching { target.delete() }
            return false
        }
        if (!persist(_refs.value + Ref(target.absolutePath, System.currentTimeMillis()))) {
            runCatching { target.delete() }
            return false
        }
        return true
    }

    /** 删掉一张：索引写成功后才删文件，避免记录还在、图先没了。 */
    @Synchronized
    fun remove(path: String): Boolean {
        val next = _refs.value.filterNot { it.path == path }
        if (next.size == _refs.value.size) return false
        if (!persist(next)) return false
        runCatching { File(path).delete() }
        return true
    }

    private fun read(): List<Ref> {
        if (!indexFile.isFile) return emptyList()
        return runCatching {
            val array = JSONObject(indexFile.readText()).optJSONArray("refs") ?: return emptyList()
            (0 until array.length()).mapNotNull { i ->
                val item = array.optJSONObject(i) ?: return@mapNotNull null
                val path = item.optString("path")
                if (path.isBlank()) null else Ref(path, item.optLong("at"))
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(next: List<Ref>): Boolean {
        val payload = JSONObject()
            .put(
                "refs",
                JSONArray().apply {
                    next.forEach { ref ->
                        put(JSONObject().put("path", ref.path).put("at", ref.at))
                    }
                },
            )
            .toString()
        if (!AtomicFile.write(indexFile, payload)) return false
        _refs.value = next
        return true
    }

    companion object {
        /** 接口支持 2–10 张；4 张够锁住正脸、半身与体型，也不至于让请求体太大。 */
        const val MAX = 4
    }
}
