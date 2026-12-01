package dev.lily.app.session

import dev.lily.app.MessageSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 聊天记录落盘：一个会话一个 JSON 文件，只存重启后还该看见的行。
 *
 * 进度、错误、提问、通话条目这类过场行不落盘——它们要么是任务过程中的噪声，
 * 要么重启后已经没有对应的挂起对象。引用的图片/语音文件如果已经不在，恢复时一并不取。
 *
 * 写盘先写 `.tmp` 再改名：进程写到一半被杀也不会留下半截 JSON 把整段历史读坏。
 */
class ChatHistoryStore(private val file: File) {

    /** 读回历史；文件不存在返回空列表。内容坏了先挪走留证，再按空历史处理。 */
    fun load(): List<ChatItem> {
        if (!file.isFile) return emptyList()
        val rows = try {
            JSONArray(file.readText())
        } catch (e: Exception) {
            runCatching {
                file.renameTo(File(file.parentFile, "${file.name}.corrupt-${System.currentTimeMillis()}"))
            }
            return emptyList()
        }
        val items = ArrayList<ChatItem>(rows.length())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            runCatching { read(row) }.getOrNull()?.let(items::add)
        }
        return items
    }

    fun save(items: List<ChatItem>) {
        val rows = JSONArray()
        items.forEach { item -> runCatching { write(item) }.getOrNull()?.let(rows::put) }
        val parent = file.parentFile ?: return
        parent.mkdirs()
        val temp = File(parent, "${file.name}.tmp")
        try {
            temp.writeText(rows.toString())
            if (!temp.renameTo(file)) {
                // 个别文件系统上改名到已存在的文件会失败，退回直接覆盖。
                file.writeText(rows.toString())
                temp.delete()
            }
        } catch (e: Exception) {
            temp.delete()
        }
    }

    private fun write(item: ChatItem): JSONObject? = when (item) {
        is ChatItem.User -> JSONObject()
            .put("kind", "user")
            .put("id", item.id)
            .put("text", item.text)
            .apply {
                item.quote?.let { put("quote", JSONObject().put("fromMe", it.fromMe).put("text", it.text)) }
                item.reaction?.let { put("reaction", it) }
                if (item.recalled) put("recalled", true)
                if (item.edited) put("edited", true)
                if (item.failed) put("failed", true)
            }

        is ChatItem.Assistant -> JSONObject()
            .put("kind", "assistant")
            .put("id", item.id)
            .put("text", item.text)
            .apply {
                item.reaction?.let { put("reaction", it) }
                item.from?.let { put("from", it) }
                if (item.source != MessageSource.REPLY) put("source", item.source.name)
            }

        is ChatItem.UserImage -> fileRow("user-image", item.id, item.file)?.putReaction(item.reaction)
        is ChatItem.AssistantImage -> fileRow("assistant-image", item.id, item.file)?.putReaction(item.reaction)
        is ChatItem.UserSticker -> fileRow("sticker", item.id, item.file)?.putReaction(item.reaction)
        is ChatItem.AssistantSticker -> fileRow("assistant-sticker", item.id, item.file)?.apply {
            // 群聊里要记住这句表情是谁发的；私聊恒为 null，不写。
            item.from?.let { put("from", it) }
            putReaction(item.reaction)
        }

        is ChatItem.UserVoice -> fileRow("user-voice", item.id, item.file)?.apply {
            put("durationMs", item.durationMs)
            put("transcript", item.transcript)
            item.reaction?.let { put("reaction", it) }
        }

        is ChatItem.AssistantVoice -> fileRow("assistant-voice", item.id, item.file)?.apply {
            put("durationMs", item.durationMs)
            item.songLyrics?.let { put("songLyrics", it) }
            item.songEmotion?.let { put("songEmotion", it) }
            item.reaction?.let { put("reaction", it) }
        }

        is ChatItem.UserFeedShare -> JSONObject()
            .put("kind", "feed-share")
            .put("id", item.id)
            .put("postId", item.postId)
            .put("authorName", item.authorName)
            .put("authorIsMe", item.authorIsMe)
            .put("text", item.text)
            .put("images", JSONArray(item.images))
            .put("at", item.at)
            .apply { item.reaction?.let { put("reaction", it) } }

        // Progress / Error / Question / CallRecord 是过程行，不落盘。
        else -> null
    }

    /** 引用本地文件的行：文件已经不在就没有恢复的意义。 */
    private fun fileRow(kind: String, id: Long, path: String): JSONObject? {
        if (path.isBlank() || !File(path).isFile) return null
        return JSONObject().put("kind", kind).put("id", id).put("file", path)
    }

    private fun JSONObject.putReaction(emoji: String?): JSONObject = apply {
        emoji?.let { put("reaction", it) }
    }

    private fun JSONObject.reaction(): String? = optString("reaction").ifBlank { null }

    private fun read(row: JSONObject): ChatItem? {
        val id = row.optLong("id")
        if (id <= 0) return null
        return when (row.optString("kind")) {
            "user" -> ChatItem.User(
                id = id,
                text = row.optString("text"),
                quote = row.optJSONObject("quote")?.let {
                    ChatItem.Quote(it.optBoolean("fromMe"), it.optString("text"))
                },
                reaction = row.optString("reaction").ifBlank { null },
                recalled = row.optBoolean("recalled"),
                edited = row.optBoolean("edited"),
                failed = row.optBoolean("failed"),
            )

            "assistant" -> ChatItem.Assistant(
                id = id,
                text = row.optString("text"),
                reaction = row.optString("reaction").ifBlank { null },
                from = row.optString("from").ifBlank { null },
                source = row.optString("source")
                    .takeIf { it.isNotBlank() }
                    ?.let { name -> runCatching { MessageSource.valueOf(name) }.getOrNull() }
                    ?: MessageSource.REPLY,
            )

            "user-image" -> ChatItem.UserImage(id, existingFile(row), row.reaction())
            "assistant-image" -> ChatItem.AssistantImage(id, existingFile(row), row.reaction())
            "sticker" -> ChatItem.UserSticker(id, existingFile(row), row.reaction())
            "assistant-sticker" -> ChatItem.AssistantSticker(
                id,
                existingFile(row),
                from = row.optString("from").ifBlank { null },
                reaction = row.reaction(),
            )
            "user-voice" -> ChatItem.UserVoice(
                id,
                existingFile(row),
                row.optInt("durationMs"),
                row.optString("transcript"),
                row.reaction(),
            )

            "assistant-voice" -> ChatItem.AssistantVoice(
                id,
                existingFile(row),
                row.optInt("durationMs"),
                row.optString("songLyrics").ifBlank { null },
                row.optString("songEmotion").ifBlank { null },
                reaction = row.reaction(),
            )

            "feed-share" -> ChatItem.UserFeedShare(
                id = id,
                postId = row.optString("postId"),
                authorName = row.optString("authorName"),
                authorIsMe = row.optBoolean("authorIsMe"),
                text = row.optString("text"),
                images = row.optJSONArray("images")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }
                }.orEmpty(),
                at = row.optLong("at"),
                reaction = row.reaction(),
            )

            else -> null
        }
    }

    private fun existingFile(row: JSONObject): String {
        val path = row.optString("file")
        require(path.isNotBlank() && File(path).isFile)
        return path
    }

    companion object {
        /** 这一行会不会落盘；进度、错误、提问、通话条目都不落。 */
        fun persists(item: ChatItem): Boolean = when (item) {
            is ChatItem.User,
            is ChatItem.Assistant,
            is ChatItem.UserImage,
            is ChatItem.AssistantImage,
            is ChatItem.UserSticker,
            is ChatItem.AssistantSticker,
            is ChatItem.UserVoice,
            is ChatItem.AssistantVoice,
            is ChatItem.UserFeedShare,
            -> true

            else -> false
        }
    }
}
