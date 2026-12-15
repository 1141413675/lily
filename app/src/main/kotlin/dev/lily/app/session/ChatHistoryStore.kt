package dev.lily.app.session

import dev.lily.app.MessageSource
import dev.lily.app.storage.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 聊天记录落盘：一个会话一个 JSON 文件，只存重启后还该看见的行。
 *
 * 进度、错误、提问、通话条目这类过场行不落盘——它们要么是任务过程中的噪声，
 * 要么重启后已经没有对应的挂起对象。引用的图片/语音/表情文件如果已经不在，
 * 这一行仍然保留并标记原路径，界面降级显示「已删除」占位——素材被清理不能吞掉整条消息。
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
            // 时间戳单独回填：早期版本没存，读回来 at=0，界面上按"不知道"处理。
            val at = row.optLong("at")
            runCatching { read(row) }.getOrNull()?.let { items.add(it.stampedAt(at)) }
        }
        return items
    }

    /**
     * 整段历史落盘。
     *
     * 返回 false 表示这次没写进去——调用方不能当成功；[ChatThread] 会保留旧签名，
     * 下一条消息或用户点重试时再写。行级解析失败不进 rows，与磁盘无关。
     */
    fun save(items: List<ChatItem>): Boolean {
        val rows = JSONArray()
        items.forEach { item ->
            runCatching {
                write(item)?.let { row -> if (item.at > 0) row.put("at", item.at); row }
            }.getOrNull()?.let(rows::put)
        }
        return AtomicFile.write(file, rows.toString())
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
                item.turnId?.let { put("turnId", it) }
            }

        is ChatItem.Assistant -> JSONObject()
            .put("kind", "assistant")
            .put("id", item.id)
            .put("text", item.text)
            .apply {
                item.reaction?.let { put("reaction", it) }
                item.from?.let { put("from", it) }
                if (item.source != MessageSource.REPLY) put("source", item.source.name)
                if (item.streaming) put("streaming", true)
            }

        is ChatItem.UserImage -> fileRow("user-image", item.id, item.file)?.apply {
            putReaction(item.reaction)
            item.turnId?.let { put("turnId", it) }
            item.description?.let { put("description", it) }
            item.quote?.let { putQuote(it) }
            if (item.failed) put("failed", true)
        }
        is ChatItem.AssistantImage -> fileRow("assistant-image", item.id, item.file)?.putReaction(item.reaction)
        is ChatItem.UserSticker -> fileRow("sticker", item.id, item.file)?.apply {
            item.stickerId?.let { put("stickerId", it) }
            item.name?.let { put("name", it) }
            if (item.tags.isNotEmpty()) put("tags", JSONArray(item.tags))
            if (item.failed) put("failed", true)
            item.turnId?.let { put("turnId", it) }
            item.quote?.let { putQuote(it) }
            putReaction(item.reaction)
        }
        is ChatItem.AssistantSticker -> fileRow("assistant-sticker", item.id, item.file)?.apply {
            // 群聊里要记住这句表情是谁发的；私聊恒为 null，不写。
            item.from?.let { put("from", it) }
            putReaction(item.reaction)
        }

        is ChatItem.UserVoice -> fileRow("user-voice", item.id, item.file)?.apply {
            put("durationMs", item.durationMs)
            put("transcript", item.transcript)
            item.reaction?.let { put("reaction", it) }
            item.turnId?.let { put("turnId", it) }
            if (item.transcribing) put("transcribing", true)
            item.transcriptionError?.let { put("transcriptionError", it) }
            item.quote?.let { putQuote(it) }
            if (item.failed) put("failed", true)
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

        is ChatItem.CallRecord -> JSONObject()
            .put("kind", "call-record")
            .put("id", item.id)
            .put("startedAt", item.startedAt)
            .put("connectedAt", item.connectedAt)
            .put("endedAt", item.endedAt)
            .put("outcome", item.outcome.name)
            .put("incoming", item.incoming)
            .apply { item.reason?.let { put("reason", it) } }

        // Progress / Error / Question 是过程行，不落盘。
        else -> null
    }

    /**
     * 引用本地文件的行：路径非空就落盘。
     *
     * 文件此刻可能已经不在（用户清理过图片 / 删过表情），但这一行仍是聊天记录的一部分；
     * 丢掉它等于丢一条消息。界面按路径加载失败时显示「已删除」占位。
     */
    private fun fileRow(kind: String, id: Long, path: String): JSONObject? {
        if (path.isBlank()) return null
        return JSONObject().put("kind", kind).put("id", id).put("file", path)
    }

    private fun JSONObject.putReaction(emoji: String?): JSONObject = apply {
        emoji?.let { put("reaction", it) }
    }

    private fun JSONObject.reaction(): String? = optString("reaction").ifBlank { null }

    private fun JSONObject.putQuote(quote: ChatItem.Quote): JSONObject = put(
        "quote",
        JSONObject().put("fromMe", quote.fromMe).put("text", quote.text),
    )

    private fun JSONObject.quote(): ChatItem.Quote? = optJSONObject("quote")?.let {
        ChatItem.Quote(it.optBoolean("fromMe"), it.optString("text"))
    }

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
                turnId = row.optString("turnId").ifBlank { null },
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
                streaming = row.optBoolean("streaming"),
            )

            "user-image" -> ChatItem.UserImage(
                id,
                existingFile(row),
                row.reaction(),
                turnId = row.optString("turnId").ifBlank { null },
                description = row.optString("description").ifBlank { null },
                quote = row.quote(),
                failed = row.optBoolean("failed"),
            )
            "assistant-image" -> ChatItem.AssistantImage(id, existingFile(row), row.reaction())
            "sticker" -> ChatItem.UserSticker(
                id = id,
                file = existingFile(row),
                stickerId = row.optString("stickerId").ifBlank { null },
                name = row.optString("name").ifBlank { null },
                tags = row.optJSONArray("tags")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                }.orEmpty(),
                failed = row.optBoolean("failed"),
                reaction = row.reaction(),
                turnId = row.optString("turnId").ifBlank { null },
                quote = row.quote(),
            )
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
                turnId = row.optString("turnId").ifBlank { null },
                transcribing = row.optBoolean("transcribing"),
                transcriptionError = row.optString("transcriptionError").ifBlank { null },
                quote = row.quote(),
                failed = row.optBoolean("failed"),
            )

            "assistant-voice" -> ChatItem.AssistantVoice(
                id,
                existingFile(row),
                row.optInt("durationMs"),
                row.optString("songLyrics").ifBlank { null },
                row.optString("songEmotion").ifBlank { null },
                reaction = row.reaction(),
            )

            "call-record" -> ChatItem.CallRecord(
                id = id,
                startedAt = row.optLong("startedAt"),
                connectedAt = row.optLong("connectedAt"),
                endedAt = row.optLong("endedAt"),
                outcome = row.optString("outcome").takeIf { it.isNotBlank() }
                    ?.let { name -> runCatching { CallOutcome.valueOf(name) }.getOrNull() }
                    ?: CallOutcome.CONNECTED,
                reason = row.optString("reason").ifBlank { null },
                incoming = row.optBoolean("incoming", false),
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

    /** 引用文件的路径；文件不存在也保留，交给界面降级显示，不能因此丢掉整行。 */
    private fun existingFile(row: JSONObject): String {
        val path = row.optString("file")
        require(path.isNotBlank())
        return path
    }

    companion object {
        /** 这一行会不会落盘；进度、错误、提问不落，通话事件与正常聊天消息落盘。 */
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
            is ChatItem.CallRecord,
            -> true

            else -> false
        }
    }
}
