package dev.lily.app.session

/** 一条命中：只带够渲染的几项，不复制整段聊天。 */
data class ChatSearchHit(
    val itemId: Long,
    /** 这句话是不是用户自己说的。 */
    val mine: Boolean,
    /** 命中位置前后的摘要。 */
    val snippet: String,
)

/**
 * 聊天记录搜索：只搜真正写在对话里的文字。
 *
 * 语音按识别出的文字搜（那段文字本来就属于对话内容）；
 * 图片、表情、动态卡、过程行不参与——它们没有可检索的正文。
 * 撤回的那条按撤回处理，不把已经收回的话再翻出来。
 */
object ChatSearch {

    const val MAX_HITS = 100

    private const val SNIPPET_RADIUS = 18

    /** 从新到旧找：找旧事的人也通常先看最近一次说到的地方。 */
    fun search(items: List<ChatItem>, query: String, limit: Int = MAX_HITS): List<ChatSearchHit> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val hits = ArrayList<ChatSearchHit>()
        for (item in items.asReversed()) {
            if (hits.size >= limit) break
            val text = searchableText(item) ?: continue
            val index = text.indexOf(q, ignoreCase = true)
            if (index < 0) continue
            hits += ChatSearchHit(item.id, isMine(item), snippet(text, index, q.length))
        }
        return hits
    }

    /** 这一行能被搜到的正文；没有就 null。 */
    fun searchableText(item: ChatItem): String? = when (item) {
        is ChatItem.User -> if (item.recalled) null else item.text.takeIf { it.isNotBlank() }
        is ChatItem.Assistant -> item.text.takeIf { it.isNotBlank() }
        is ChatItem.UserVoice -> item.transcript.takeIf { it.isNotBlank() }
        else -> null
    }

    private fun isMine(item: ChatItem): Boolean = when (item) {
        is ChatItem.User, is ChatItem.UserVoice -> true
        else -> false
    }

    /** 命中词前后各留 [radius] 个字，两端截断处加省略号。 */
    fun snippet(text: String, start: Int, length: Int, radius: Int = SNIPPET_RADIUS): String {
        val from = (start - radius).coerceAtLeast(0)
        val to = (start + length + radius).coerceAtMost(text.length)
        val body = text.substring(from, to).replace('\n', ' ').trim()
        return buildString {
            if (from > 0) append('…')
            append(body)
            if (to < text.length) append('…')
        }
    }
}
