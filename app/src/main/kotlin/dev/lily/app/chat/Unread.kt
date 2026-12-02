package dev.lily.app.chat

import android.content.Context
import android.content.SharedPreferences
import dev.lily.app.session.ChatItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 每个对话读到哪一条：只记最后一个「角色开口」的 id，不回写聊天记录本身。
 *
 * 私聊按角色 id 记，群聊按 [groupKey] 记，两种 key 不会撞。
 * 存在本机 SharedPreferences（`unread`），进程重启后红点不会凭空消失；
 * 打开着的对话由 [dev.lily.app.ui.LilyRoot] 和群聊页持续标成已读。
 */
object Unread {

    private const val FILE = "unread"
    private const val KEY_PREFIX = "read:"
    private const val GROUP_PREFIX = "group:"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _readAt = MutableStateFlow<Map<String, Long>>(emptyMap())

    /** 每个会话读到哪一条；界面收这个 Flow 来重算红点。 */
    val readAt: StateFlow<Map<String, Long>> = _readAt.asStateFlow()

    /** 群聊在已读表里的 key：角色 id 是 UUID 或 primary，不会跟这个前缀撞。 */
    fun groupKey(groupId: String): String = GROUP_PREFIX + groupId

    fun install(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            prefs = p
            _readAt.value = readAll(p)
        }
    }

    /** 重读磁盘上的已读标记：外部写入或恢复备份后，下拉刷新时角标能立刻对齐。 */
    fun reload() {
        val p = prefs ?: return
        _readAt.value = readAll(p)
    }

    private fun readAll(p: SharedPreferences): Map<String, Long> =
        p.all.mapNotNull { (key, value) ->
            if (!key.startsWith(KEY_PREFIX)) return@mapNotNull null
            val id = key.removePrefix(KEY_PREFIX)
            val at = (value as? Long) ?: return@mapNotNull null
            id to at
        }.toMap()

    /** 打开着的对话：角色刚说的那句也算读过了。 */
    fun markRead(conversation: String, items: List<ChatItem>) {
        val last = items.maxOfOrNull { item -> if (item.speaksToUser()) item.id else 0L }
            ?.takeIf { it > 0 } ?: return
        if (last <= (_readAt.value[conversation] ?: 0L)) return
        prefs?.edit()?.putLong(KEY_PREFIX + conversation, last)?.apply()
        _readAt.value = _readAt.value + (conversation to last)
    }

    /** 未读数：只算角色开口的那几条；自己的消息不产生红点。 */
    fun count(items: List<ChatItem>, lastReadId: Long): Int =
        items.count { it.speaksToUser() && it.id > lastReadId }

    /**
     * 角色主动送到眼前的那些行：文字、语音、图片、表情都算，群聊里也一样。
     * 进度、错误、提问是过程行，不产生红点。
     */
    private fun ChatItem.speaksToUser(): Boolean = when (this) {
        is ChatItem.Assistant,
        is ChatItem.AssistantVoice,
        is ChatItem.AssistantImage,
        is ChatItem.AssistantSticker,
        -> true

        else -> false
    }
}
