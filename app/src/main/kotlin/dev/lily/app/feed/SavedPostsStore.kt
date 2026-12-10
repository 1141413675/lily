package dev.lily.app.feed

import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 动态收藏：本机单独一个 JSON 文件，不写动态库、不进记忆、不通知角色。
 * 存的是发布时的快照，原帖被删掉后收藏仍然能看。
 */
class SavedPostsStore(private val file: File) {

    private val issueKey = "saved-posts:${file.absolutePath}"

    data class Saved(
        val id: String,
        val author: String,
        val authorName: String,
        val text: String,
        val images: List<String>,
        val at: Long,
        val savedAt: Long,
    )

    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Saved>> = _items.asStateFlow()

    fun isSaved(id: String): Boolean = _items.value.any { it.id == id }

    /** 导入 / 恢复后重新读收藏。 */
    fun reload() {
        _items.value = load()
    }

    /** 默认角色被彻底删除后清空内存收藏；文件由调用方删除。 */
    fun reset() {
        _items.value = emptyList()
        Persistence.resolved(issueKey)
    }

    /** 收藏 / 取消收藏；收藏只在本机，不触发任何模型或记忆动作。返回是否真正落盘。 */
    fun toggle(post: FeedStore.Post, authorName: String): Boolean {
        val current = _items.value
        val next = if (current.any { it.id == post.id }) {
            current.filterNot { it.id == post.id }
        } else {
            listOf(
                Saved(
                    id = post.id,
                    author = post.author,
                    authorName = authorName,
                    text = post.text,
                    images = post.images,
                    at = post.at,
                    savedAt = System.currentTimeMillis(),
                ),
            ) + current
        }
        _items.value = next
        return persist(next)
    }

    fun remove(id: String): Boolean {
        val next = _items.value.filterNot { it.id == id }
        _items.value = next
        return persist(next)
    }

    private fun load(): List<Saved> {
        if (!file.isFile) return emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return emptyList()
        val arr = runCatching { JSONArray(text) }.getOrNull()
        if (arr == null) {
            // 文件坏了先挪走留证。直接当空列表再写回去，整份收藏会被一次收藏无痕覆盖。
            runCatching {
                file.renameTo(File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}"))
            }
            return emptyList()
        }
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (id.isBlank()) return@mapNotNull null
            Saved(
                id = id,
                author = o.optString("author", FeedStore.AUTHOR_HER),
                authorName = o.optString("authorName"),
                text = o.optString("text"),
                images = o.optJSONArray("images")?.let { images ->
                    (0 until images.length()).map { images.optString(it) }
                }.orEmpty(),
                at = o.optLong("at"),
                savedAt = o.optLong("savedAt"),
            )
        }
    }

    private fun persist(items: List<Saved>): Boolean {
        val payload = runCatching {
            val arr = JSONArray()
            items.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("id", item.id)
                        put("author", item.author)
                        put("authorName", item.authorName)
                        put("text", item.text)
                        put("images", JSONArray(item.images))
                        put("at", item.at)
                        put("savedAt", item.savedAt)
                    },
                )
            }
            arr.toString()
        }.getOrNull()
        if (payload == null || !AtomicFile.write(file, payload)) {
            Persistence.failed(issueKey, "收藏保存", retry = { persist(items) })
            return false
        }
        Persistence.resolved(issueKey)
        return true
    }
}
