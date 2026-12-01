package dev.lily.app.chat

import dev.lily.app.session.ChatEffect
import dev.lily.app.session.ChatEffects
import dev.lily.app.session.ChatHistoryStore
import dev.lily.app.session.ChatItem
import dev.lily.app.session.ReplyPresentation
import dev.lily.app.session.reactionOrNull
import dev.lily.app.session.withReaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * 一间群聊。
 *
 * 规则只有一条：你说一句，群里每个人各得到一次说话的机会，依次来。
 * 她可以说话，也可以选择不说 —— 真人在群里也常常看一眼就走，
 * 所以模型回「…」时我们就当她没出声，不硬凑一句附和。
 *
 * 群聊不写私聊记录，也不碰她的来电、发布和主动消息；自己的记录一屋一文件，
 * 走跟私聊同一套 [ChatHistoryStore]，重启后读回原话。
 */
class GroupRoom(
    private val group: () -> GroupChat?,
    private val nameOf: (String) -> String,
    private val ask: suspend (String, String) -> String?,
    private val scope: CoroutineScope,
    /** 表情库查询：群里谁写 [[sticker:id]]，就用它换本地图片。 */
    private val stickerFile: (String) -> String? = { null },
    /** 表情目录，追加在群提示词末尾；空串表示还没有表情。 */
    private val stickerNote: () -> String = { "" },
    /** 这间群的聊天记录文件；null 表示不落盘（测试用）。 */
    private val historyFile: File? = null,
    /** 她的时区：群里接话也按她所在地的时间。 */
    private val zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
) {
    private val ids = AtomicLong(0)
    private val _items = MutableStateFlow<List<ChatItem>>(emptyList())
    val items: StateFlow<List<ChatItem>> = _items.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 群聊彩蛋：谁触发都在这一间群里放一次。 */
    private val _effects = MutableStateFlow<ChatEffect?>(null)
    val effects: StateFlow<ChatEffect?> = _effects.asStateFlow()

    private var job: Job? = null

    private val historyStore: ChatHistoryStore? = historyFile?.let(::ChatHistoryStore)
    private var saveJob: Job? = null
    private var savedSignature = 0

    init {
        // 跟私聊一样：重启后读回原话，id 接着往后排，新消息不会改到旧行上。
        val restored = historyStore?.load().orEmpty()
        if (restored.isNotEmpty()) {
            _items.value = restored.takeLast(MAX_ITEMS)
            ids.set(restored.maxOf { it.id })
            savedSignature = signatureOf(_items.value)
        }
    }

    /**
     * 你说一句，依次给每个成员一次机会。返回 false 表示空消息或正在忙。
     *
     * [quote] 是长按「回复」带上的引用块，和私聊同一条数据。
     */
    fun send(text: String, quote: ChatItem.Quote? = null): Boolean {
        val chat = group() ?: return false
        val message = text.trim()
        if (message.isEmpty() || _busy.value) return false
        val rowId = ids.incrementAndGet()
        _items.update { (it + ChatItem.User(rowId, message, quote = quote)).takeLast(MAX_ITEMS) }
        scheduleSave()
        ChatEffects.forMessage(message)?.let { _effects.value = it }
        startReplies(chat, message, rowId)
        return true
    }

    /** 重发一条没送出去的群消息：沿用原气泡，不新加一条。 */
    fun retry(id: Long): Boolean {
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User
            ?: return false
        if (!target.failed || target.recalled || _busy.value) return false
        val chat = group() ?: return false
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(failed = false) else it }
        }
        scheduleSave()
        startReplies(chat, target.text, id)
        return true
    }

    /** 改一条已经发出去的文字；只换正文，引用、表情、失败态原样留着。 */
    fun edit(id: Long, text: String): Boolean {
        val message = text.trim()
        if (message.isEmpty()) return false
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User
            ?: return false
        if (target.recalled || target.text == message) return false
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(text = message, edited = true) else it }
        }
        scheduleSave()
        return true
    }

    /** 撤回自己发过的一条文字消息：原位置留一行提示。 */
    fun recall(id: Long) {
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User
            ?: return
        if (target.recalled) return
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(recalled = true, reaction = null) else it }
        }
        scheduleSave()
    }

    /** 给一条群消息贴表情，或在同一处取消。 */
    fun react(id: Long, emoji: String?) {
        val target = _items.value.firstOrNull { it.id == id } ?: return
        if (target.reactionOrNull() == emoji) return
        _items.update { list -> list.map { if (it.id == id) it.withReaction(emoji) else it } }
        scheduleSave()
    }

    /** 只从本机删掉这一条。 */
    fun removeItem(id: Long) {
        _items.update { list -> list.filterNot { it.id == id } }
        scheduleSave()
    }

    /**
     * 依次让成员接话。
     *
     * 一个都没答上来（多半是模型还没配好）就把这条标成没发出去，
     * 跟私聊一样在气泡下给「重试」；主动停掉不算失败。
     */
    private fun startReplies(chat: GroupChat, message: String, userRowId: Long) {
        _busy.value = true
        job = scope.launch {
            var delivered = false
            try {
                chat.memberIds.forEachIndexed { index, member ->
                    // 回复可能带着 `[语音]` / `[文字]` 标记，先剥掉再判「她没说话」，
                    // 否则「[语音] …」匹配不上「…」，群里就多一个空气泡。
                    val raw = try {
                        ask(member, buildPrompt(chat, message))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (raw != null) delivered = true
                    val parsed = ReplyPresentation.parse(raw?.trim().orEmpty()).first
                    // 表情、彩蛋、贴表情都是私聊同一套协议；群里同样剥掉再渲染。
                    val (withoutReact, reactTo) = ReplyPresentation.parseReaction(parsed)
                    val (withoutEffect, effectTo) = ReplyPresentation.parseEffect(withoutReact)
                    val (withoutSticker, stickerId) = ReplyPresentation.parseSticker(withoutEffect)
                    val reply = withoutSticker.trim()
                    if (reply.isEmpty() && stickerId == null) return@forEachIndexed
                    if (reply !in SILENT) {
                        _items.update {
                            (it + ChatItem.Assistant(ids.incrementAndGet(), reply, from = member)).takeLast(MAX_ITEMS)
                        }
                        scheduleSave()
                    }
                    reactTo?.let { emoji -> applyReaction(emoji) }
                    effectTo?.let { _effects.value = it }
                    stickerId?.let(stickerFile)?.takeIf { it.isNotBlank() }?.let { file ->
                        _items.update {
                            (it + ChatItem.AssistantSticker(ids.incrementAndGet(), file, from = member)).takeLast(MAX_ITEMS)
                        }
                        scheduleSave()
                    }
                    if (index != chat.memberIds.lastIndex) delay(BETWEEN_MS)
                }
            } finally {
                val cancelled = !isActive
                _busy.value = false
                if (!delivered && !cancelled) markFailed(userRowId)
            }
        }
    }

    private fun markFailed(id: Long) {
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(failed = true) else it }
        }
        scheduleSave()
    }

    /** 往群里发一个表情：不改动谁在说话，也不占模型回合。 */
    fun sendSticker(file: String): Boolean {
        if (file.isBlank() || _busy.value) return false
        _items.update { (it + ChatItem.UserSticker(ids.incrementAndGet(), file)).takeLast(MAX_ITEMS) }
        scheduleSave()
        return true
    }

    /** 群里最后一条没撤回的我的话，贴上某个成员给的反应。 */
    private fun applyReaction(emoji: String) {
        _items.update { list ->
            val index = list.indexOfLast { it is ChatItem.User && !it.recalled }
            if (index < 0) list
            else list.toMutableList().also { it[index] = it[index].withReaction(emoji) }
        }
        scheduleSave()
    }

    /**
     * 落盘：攒一小会儿再写，期间有新消息就续写最新快照。
     * 只写不读，失败由 [ChatHistoryStore] 自己吞掉——存不下历史不能影响聊天。
     * 进度、错误、提问这些过程行由 [ChatHistoryStore] 过滤，跟私聊同一套规则。
     */
    private fun scheduleSave() {
        val store = historyStore ?: return
        synchronized(this) {
            if (saveJob?.isActive == true) return
            saveJob = scope.launch(Dispatchers.IO) {
                delay(SAVE_DEBOUNCE_MS)
                while (true) {
                    val snapshot = _items.value
                    val signature = signatureOf(snapshot)
                    if (signature != savedSignature) {
                        store.save(snapshot)
                        savedSignature = signature
                    }
                    synchronized(this@GroupRoom) {
                        if (_items.value == snapshot) {
                            saveJob = null
                            return@launch
                        }
                    }
                }
            }
        }
    }

    private fun signatureOf(items: List<ChatItem>): Int = items.fold(1) { hash, item ->
        if (!ChatHistoryStore.persists(item)) hash else 31 * hash + item.hashCode()
    }

    /** 彩蛋放完清掉，下一次同一种还能再触发。 */
    fun effectShown() {
        _effects.value = null
    }

    fun stop() {
        job?.cancel()
        _busy.value = false
    }

    /** 解散或清空时把内存里的消息和落盘记录一起放掉；群本身由 GroupChatStore 管。 */
    fun clear() {
        stop()
        synchronized(this) {
            saveJob?.cancel()
            saveJob = null
        }
        _items.value = emptyList()
        savedSignature = 0
        runCatching { historyFile?.delete() }
    }

    private fun buildPrompt(chat: GroupChat, message: String): String {
        val transcript = _items.value.takeLast(TRANSCRIPT).mapNotNull { item ->
            when (item) {
                is ChatItem.User -> "我：${item.text}"
                is ChatItem.Assistant -> "${item.from?.let(nameOf)?.takeIf { it.isNotBlank() } ?: "某人"}：${item.text}"
                else -> null
            }
        }.joinToString("\n")
        val members = chat.memberIds.joinToString("、") { nameOf(it) }
        return buildString {
            append("你现在在一个群聊里，群名「${chat.displayName(nameOf)}」，群里的人：$members，还有我。")
            // 群里也要知道此刻的时间，按她所在的城市算，不然接话会接错时段。
            append("\n").append(dev.lily.agent.LocalTimeContext.describe(System.currentTimeMillis(), zone()))
            if (transcript.isNotBlank()) {
                append("\n最近的发言：\n")
                append(transcript)
            }
            append("\n\n我刚刚说：「$message」")
            append("\n\n用你自己平时说话的方式接一句，像真人在群里随手回：短，口语，最多两行。")
            append("如果你此刻没什么想说的、或者说了也只是附和，就只回一个「…」，别的什么都别写。")
            append("不要在话里提到你是 AI、模型、设定或群聊规则。")
            val stickers = stickerNote().trim()
            if (stickers.isNotEmpty()) {
                append("\n\n")
                append(stickers)
            }
        }
    }

    companion object {
        private const val MAX_ITEMS = 300
        private const val TRANSCRIPT = 14
        private const val BETWEEN_MS = 400L
        private const val SAVE_DEBOUNCE_MS = 250L
        private val SILENT = setOf("…", "...", "。", "……")
    }
}
