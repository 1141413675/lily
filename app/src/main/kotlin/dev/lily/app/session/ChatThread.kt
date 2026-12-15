package dev.lily.app.session

import dev.lily.app.storage.Persistence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 消息线程：一个会话的消息列表、id 生成与落盘防抖，以及增删改、撤回、贴表情这些通用操作。
 *
 * 私聊 ([AgentSession]) 使用这一份实现，
 * 各自只往上叠自己的领域逻辑（占回合、成员发言、生活分享等），不再各写一套消息管理。
 */
class ChatThread(
    private val scope: CoroutineScope,
    private val historyFile: File? = null,
    private val maxItems: Int = 500,
    /** 通话临时行仍参与回合等待，但不写入普通聊天历史。 */
    private val excludedIds: () -> Set<Long> = { emptySet() },
) {
    private val ids = AtomicLong(0)
    private val _items = MutableStateFlow<List<ChatItem>>(emptyList())
    val items: StateFlow<List<ChatItem>> = _items.asStateFlow()

    private val historyStore: ChatHistoryStore? = historyFile?.let(::ChatHistoryStore)
    private val issueKey: String? = historyFile?.absolutePath?.let { "chat:$it" }
    private var saveJob: Job? = null
    private var savedSignature = 0

    init {
        // 恢复上次的气泡。id 接着用，否则新消息会拿到已经用过的 id，
        // 之后 replace/react/remove 会改到恢复出来的旧行上。
        val restored = historyStore?.load().orEmpty()
        if (restored.isNotEmpty()) {
            _items.value = restored.takeLast(maxItems)
            ids.set(restored.maxOf { it.id })
            savedSignature = signatureOf(_items.value)
        }
    }

    /** 新消息的 id；接着恢复出来的最大 id 往后排，不会改到旧行上。 */
    fun nextId(): Long = ids.incrementAndGet()

    fun add(item: ChatItem) {
        // 新消息在这里统一打时间戳，构造点不用各自记时钟。
        val stamped = if (item.at > 0) item else item.stampedAt(System.currentTimeMillis())
        _items.update { (it + stamped).takeLast(maxItems) }
        scheduleSave()
    }

    /** 用 [item] 原地替换同 id 的一行；行已经没了就什么都不做。 */
    fun replace(id: Long, item: ChatItem) {
        _items.update { list ->
            list.map { old ->
                // 换行时保住原来的时间：逐字输出改成整句、加表情，都不该让这条消息换到别的时间点。
                if (old.id != id) old
                else if (item.at > 0) item
                else item.stampedAt(old.at)
            }
        }
        scheduleSave()
    }

    fun remove(id: Long) {
        _items.update { list -> list.filterNot { it.id == id } }
        scheduleSave()
    }

    /** 整表改写；进列表与落盘顺序统一交给这里。 */
    fun update(transform: (List<ChatItem>) -> List<ChatItem>) {
        _items.update(transform)
        scheduleSave()
    }

    /**
     * 只丢弃内存里的消息，不碰磁盘上的历史。
     *
     * 导入 / 恢复前调用：先取消还在防抖中的落盘任务，避免旧快照在恢复完成后又写回去；
     * 恢复完成后由会话重新 [load] 磁盘上的新内容。
     */
    fun discardInMemory() {
        synchronized(this) {
            saveJob?.cancel()
            saveJob = null
        }
        _items.value = emptyList()
        ids.set(0)
        savedSignature = 0
    }

    /** 只清内存和这一份落盘记录（解散群聊、重置会话）。 */
    fun clear() {
        synchronized(this) {
            saveJob?.cancel()
            saveJob = null
        }
        _items.value = emptyList()
        savedSignature = 0
        val file = historyFile ?: return
        val key = issueKey ?: return
        if (!file.exists() || file.delete()) {
            Persistence.resolved(key)
        } else {
            Persistence.failed(key, "聊天记录保存", retry = {
                if (!file.exists() || file.delete()) Persistence.resolved(key)
            })
        }
    }

    /** 改一条自己发过的文字；返回改之前的行，没改返回 null。 */
    fun edit(id: Long, text: String): ChatItem.User? {
        val message = text.trim()
        if (message.isEmpty()) return null
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User ?: return null
        if (target.recalled || target.text == message) return null
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(text = message, edited = true) else it }
        }
        scheduleSave()
        return target
    }

    /** 撤回一条自己发过的文字；返回撤回前的行，没撤回返回 null。 */
    fun recall(id: Long): ChatItem.User? {
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User ?: return null
        if (target.recalled) return null
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(recalled = true, reaction = null) else it }
        }
        scheduleSave()
        return target
    }

    /** 贴表情或取消；返回贴之前的行，没有变化返回 null。 */
    fun react(id: Long, emoji: String?): ChatItem? {
        val target = _items.value.firstOrNull { it.id == id } ?: return null
        if (target.reactionOrNull() == emoji) return null
        _items.update { list -> list.map { if (it.id == id) it.withReaction(emoji) else it } }
        scheduleSave()
        return target
    }

    /** 把表情贴到最后一条没撤回、我自己发的消息上。 */
    fun reactLastUser(emoji: String) {
        _items.update { list ->
            val index = list.indexOfLast { it is ChatItem.User && !it.recalled }
            if (index < 0) list
            else list.toMutableList().also { it[index] = it[index].withReaction(emoji) }
        }
        scheduleSave()
    }

    /** 把一条没送出去的文字或表情标成失败；别的行返回 false。 */
    fun markFailed(id: Long): Boolean {
        val target = _items.value.firstOrNull { it.id == id } ?: return false
        val isUser = target is ChatItem.User && !target.recalled
        val isSticker = target is ChatItem.UserSticker
        if (!isUser && !isSticker) return false
        if ((target as? ChatItem.User)?.failed == true || (target as? ChatItem.UserSticker)?.failed == true) {
            return true
        }
        _items.update { list ->
            list.map {
                when {
                    it is ChatItem.User && it.id == id -> it.copy(failed = true)
                    it is ChatItem.UserSticker && it.id == id -> it.copy(failed = true)
                    else -> it
                }
            }
        }
        scheduleSave()
        return true
    }

    /** 同一批次的所有用户输入行；撤回行不参与模型重建。 */
    fun batchRows(turnId: String): List<ChatItem> = _items.value.filter { item ->
        item.turnIdOfUser() == turnId
    }

    /** 回合失败时，把这一批里可重试的输入统一标失败；转写失败原因原样保留。 */
    fun markBatchFailed(turnId: String) {
        _items.update { list ->
            list.map { item ->
                if (item.turnIdOfUser() != turnId) return@map item
                when (item) {
                    is ChatItem.User -> if (!item.recalled) item.copy(failed = true) else item
                    is ChatItem.UserSticker -> item.copy(failed = true)
                    is ChatItem.UserImage -> item.copy(failed = true)
                    is ChatItem.UserVoice -> item.copy(failed = true)
                    else -> item
                }
            }
        }
        scheduleSave()
    }

    fun clearBatchFailed(turnId: String) {
        _items.update { list ->
            list.map { item ->
                if (item.turnIdOfUser() != turnId) return@map item
                when (item) {
                    is ChatItem.User -> item.copy(failed = false)
                    is ChatItem.UserSticker -> item.copy(failed = false)
                    is ChatItem.UserImage -> item.copy(failed = false)
                    is ChatItem.UserVoice -> item.copy(failed = false)
                    else -> item
                }
            }
        }
        scheduleSave()
    }

    /** 重发时清掉失败态。 */
    fun clearFailed(id: Long) {
        _items.update { list ->
            list.map {
                when {
                    it is ChatItem.User && it.id == id -> it.copy(failed = false)
                    it is ChatItem.UserSticker && it.id == id -> it.copy(failed = false)
                    else -> it
                }
            }
        }
        scheduleSave()
    }

    /** 最后一条我发的、没撤回的文字。 */
    fun lastUserMessage(): ChatItem.User? =
        _items.value.lastOrNull { it is ChatItem.User && !it.recalled } as? ChatItem.User

    /**
     * 落盘：一条消息写一次太重，攒 [SAVE_DEBOUNCE_MS] 再写；等待期间又有变化就续写最新快照。
     *
     * 写完才推进 [savedSignature]：写失败时保持旧签名，下一条变化会自然重试；
     * 同时把失败报到 [Persistence]，界面上能提示并手动重试——不能再假装存成功了。
     */
    private fun scheduleSave() {
        val store = historyStore ?: return
        synchronized(this) {
            if (saveJob?.isActive == true) return
            saveJob = scope.launch(Dispatchers.IO) {
                delay(SAVE_DEBOUNCE_MS)
                while (true) {
                    val excluded = excludedIds()
                    val snapshot = _items.value.filterNot { it.id in excluded }
                    // 只比较会落盘的那些行：任务过程中的进度行不该触发整段历史重写。
                    val signature = signatureOf(snapshot)
                    if (signature != savedSignature) writeSnapshot(store, snapshot, signature)
                    synchronized(this@ChatThread) {
                        // 只比较会落盘的行；被排除的通话临时行持续存在，不能让保存循环空转。
                        val current = _items.value.filterNot { it.id in excludedIds() }
                        if (current == snapshot) {
                            saveJob = null
                            return@launch
                        }
                    }
                }
            }
        }
    }

    private fun writeSnapshot(store: ChatHistoryStore, snapshot: List<ChatItem>, signature: Int) {
        if (store.save(snapshot)) {
            savedSignature = signature
            issueKey?.let(Persistence::resolved)
        } else {
            issueKey?.let { key ->
                Persistence.failed(key, "聊天记录保存", retry = { scheduleSave() })
            }
        }
    }

    private fun signatureOf(items: List<ChatItem>): Int = items.fold(1) { hash, item ->
        if (!ChatHistoryStore.persists(item)) hash else 31 * hash + item.hashCode()
    }

    companion object {
        /** 连续几条消息只写一次盘，避免每来一行都做一次文件替换。 */
        private const val SAVE_DEBOUNCE_MS = 250L
    }
}

/** 给一条还没有时间戳的消息补上 [at]；已经有时间的不动。 */
internal fun ChatItem.stampedAt(at: Long): ChatItem {
    if (at <= 0 || this.at > 0) return this
    return when (this) {
        is ChatItem.User -> copy(at = at)
        is ChatItem.Assistant -> copy(at = at)
        is ChatItem.UserImage -> copy(at = at)
        is ChatItem.AssistantImage -> copy(at = at)
        is ChatItem.UserSticker -> copy(at = at)
        is ChatItem.AssistantSticker -> copy(at = at)
        is ChatItem.UserVoice -> copy(at = at)
        is ChatItem.AssistantVoice -> copy(at = at)
        else -> this
    }
}
