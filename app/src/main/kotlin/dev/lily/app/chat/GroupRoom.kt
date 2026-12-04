package dev.lily.app.chat

import dev.lily.app.session.ChatItem
import dev.lily.app.session.ChatThread
import dev.lily.app.text.ChatEffect
import dev.lily.app.text.ChatEffects
import dev.lily.app.text.ReplyParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/**
 * 一间群聊。
 *
 * 规则只有一条：你说一句，群里每个人各得到一次说话的机会，依次来。
 * 角色可以说话，也可以选择不说 —— 真人在群里也常常看一眼就走，
 * 所以模型回「…」时我们就当角色没出声，不硬凑一句附和。
 *
 * 群聊不写私聊记录，也不碰角色的来电、发布和主动消息；自己的记录一屋一文件，
 * 走跟私聊同一套 [ChatThread]，重启后读回原话。
 *
 * 回复的协议标记（呈现方式、贴表情、彩蛋、表情包）和私聊共用同一个 [ReplyParser]，
 * 出口守卫也照常生效，不会把系统提示漏进群里。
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
    /** 时区按**正在说话的成员**取：每个人有自己的城市。 */
    private val zone: (String) -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
    /** 提示词里的「此刻」；测试可以钉住，平时就是系统时间。 */
    private val clock: () -> Long = System::currentTimeMillis,
    /** 群里的角色真的发出了一行：交给各自的经历事件流。 */
    private val recordReply: (agentId: String, text: String, sticker: String?) -> Unit = { _, _, _ -> },
) {
    /** 消息线程：列表、id、落盘防抖与增删改撤回表情，和私聊共用同一份实现。 */
    private val thread = ChatThread(scope, historyFile, MAX_ITEMS)
    val items: StateFlow<List<ChatItem>> = thread.items

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 群聊彩蛋：谁触发都在这一间群里放一次。 */
    private val _effects = MutableStateFlow<ChatEffect?>(null)
    val effects: StateFlow<ChatEffect?> = _effects.asStateFlow()

    private var job: Job? = null

    /**
     * 你说一句，依次给每个成员一次机会。返回 false 表示空消息或正在忙。
     *
     * [quote] 是长按「回复」带上的引用块，和私聊同一条数据。
     */
    fun send(text: String, quote: ChatItem.Quote? = null): Boolean {
        val chat = group() ?: return false
        val message = text.trim()
        if (message.isEmpty() || _busy.value) return false
        val rowId = thread.nextId()
        thread.add(ChatItem.User(rowId, message, quote = quote))
        ChatEffects.forMessage(message)?.let { _effects.value = it }
        startReplies(chat, message, rowId)
        return true
    }

    /** 重发一条没送出去的群消息：沿用原气泡，不新加一条。 */
    fun retry(id: Long): Boolean {
        val target = thread.items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User
            ?: return false
        if (!target.failed || target.recalled || _busy.value) return false
        val chat = group() ?: return false
        thread.clearFailed(id)
        startReplies(chat, target.text, id)
        return true
    }

    /** 改一条已经发出去的文字；只换正文，引用、表情、失败态原样留着。 */
    fun edit(id: Long, text: String): Boolean = thread.edit(id, text) != null

    /** 撤回自己发过的一条文字消息：原位置留一行提示。 */
    fun recall(id: Long) {
        thread.recall(id)
    }

    /** 给一条群消息贴表情，或在同一处取消。 */
    fun react(id: Long, emoji: String?) {
        thread.react(id, emoji)
    }

    /** 只从本机删掉这一条。 */
    fun removeItem(id: Long) {
        thread.remove(id)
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
                    val raw = try {
                        ask(member, buildPrompt(chat, message, member))
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (raw != null) delivered = true
                    // 跟私聊同一套解析：呈现标记、贴表情、彩蛋、表情包都只解析一次，
                    // 展示文本经出口守卫，系统提示不会漏进群里。
                    val parts = ReplyParser.parse(raw?.trim().orEmpty())
                    val reply = parts.display
                    val sticker = parts.stickerId?.let(stickerFile)?.takeIf { it.isNotBlank() }
                    if (reply.isEmpty() && sticker == null) return@forEachIndexed
                    if (reply !in SILENT) {
                        thread.add(ChatItem.Assistant(thread.nextId(), reply, from = member))
                    }
                    parts.reaction?.let { emoji -> thread.reactLastUser(emoji) }
                    parts.effect?.let { _effects.value = it }
                    sticker?.let { file ->
                        thread.add(ChatItem.AssistantSticker(thread.nextId(), file, from = member))
                    }
                    val shown = reply.takeIf { it !in SILENT }.orEmpty()
                    if (shown.isNotEmpty() || sticker != null) recordReply(member, shown, sticker)
                    if (index != chat.memberIds.lastIndex) delay(BETWEEN_MS)
                }
            } finally {
                val cancelled = !isActive
                _busy.value = false
                if (!delivered && !cancelled) thread.markFailed(userRowId)
            }
        }
    }

    /** 往群里发一个表情：不改动谁在说话，也不占模型回合。 */
    fun sendSticker(file: String): Boolean {
        if (file.isBlank() || _busy.value) return false
        thread.add(ChatItem.UserSticker(thread.nextId(), file))
        return true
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
        thread.clear()
    }

    private fun buildPrompt(chat: GroupChat, message: String, speaker: String): String {
        val transcript = thread.items.value.takeLast(TRANSCRIPT).mapNotNull { item ->
            when (item) {
                is ChatItem.User -> "我：${item.text}"
                is ChatItem.Assistant -> "${item.from?.let(nameOf)?.takeIf { it.isNotBlank() } ?: "某人"}：${item.text}"
                else -> null
            }
        }.joinToString("\n")
        val members = chat.memberIds.joinToString("、") { nameOf(it) }
        return buildString {
            append("你现在在一个群聊里，群名「${chat.displayName(nameOf)}」，群里的人：$members，还有我。")
            // 群里也要知道此刻的时间，按**这次说话的成员**所在城市算，不然会接错时段。
            append("\n").append(dev.lily.agent.LocalTimeContext.describe(clock(), zone(speaker)))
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
        private val SILENT = setOf("…", "...", "。", "……")
    }
}
