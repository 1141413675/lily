package dev.lily.app.chat

import dev.lily.api.ChatMessage
import dev.lily.app.session.ChatItem
import dev.lily.app.session.ChatThread
import dev.lily.app.session.ConversationBatcher
import dev.lily.app.session.promptText
import dev.lily.app.session.turnIdOfUser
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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.coroutines.coroutineContext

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
    /** 这间群的模型上下文快照；null 表示不落盘（测试用）。解散时连同记录一起删。 */
    private val memoryFile: File? = null,
    /** 时区按**正在说话的成员**取：每个人有自己的城市。 */
    private val zone: (String) -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
    /** 提示词里的「此刻」；测试可以钉住，平时就是系统时间。 */
    private val clock: () -> Long = System::currentTimeMillis,
    /** 群里的角色真的发出了一行：交给各自的经历事件流与角色级近期经历。 */
    private val recordReply: (agentId: String, text: String, sticker: String?, userMessage: String) -> Unit =
        { _, _, _, _ -> },
) {
    /** 消息线程：列表、id、落盘防抖与增删改撤回表情，和私聊共用同一份实现。 */
    private val thread = ChatThread(scope, historyFile, MAX_ITEMS)
    val items: StateFlow<List<ChatItem>> = thread.items

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 群聊彩蛋：谁触发都在这一间群里放一次。 */
    private val _effects = MutableStateFlow<ChatEffect?>(null)
    val effects: StateFlow<ChatEffect?> = _effects.asStateFlow()

    private val stateLock = Any()
    private val pendingRows = LinkedHashSet<Long>()
    private var runningBatches = 0
    private var generation = 0L
    private val legacyJobs = mutableSetOf<Job>()
    private val replyMutex = Mutex()

    private var batcher: ConversationBatcher? = null

    private data class BatchEntry(val text: String, val quote: ChatItem.Quote? = null)

    private data class BatchMessage(
        val prompt: String,
        val recordText: String,
        val count: Int,
    )

    /**
     * 你说一句，依次给每个成员一次机会。返回 false 表示空消息或群已不存在；
     * 正在回复时不再拒绝，新消息会进入下一批。
     *
     * [quote] 是长按「回复」带上的引用块，和私聊同一条数据。
     */
    fun send(text: String, quote: ChatItem.Quote? = null): Boolean {
        group() ?: return false
        val message = text.trim()
        if (message.isEmpty()) return false
        val rowId = thread.nextId()
        thread.add(ChatItem.User(rowId, message, quote = quote))
        ChatEffects.forMessage(message)?.let { _effects.value = it }
        val key = enqueueRows(listOf(rowId)) ?: return false
        retargetRows(listOf(rowId), key)
        return true
    }

    /** 重发一条没送出去的群消息：沿用原气泡，不新加一条。 */
    fun retry(id: Long): Boolean {
        val target = thread.items.value.firstOrNull { it.id == id } ?: return false
        val failed = when (target) {
            is ChatItem.User -> target.failed && !target.recalled
            is ChatItem.UserSticker -> target.failed
            else -> false
        }
        if (!failed || _busy.value) return false
        val chat = group() ?: return false
        val turnId = target.turnIdOfUser()
        if (turnId == null) {
            // 批次功能之前的旧文字行没有 turnId，仍按原来的单条回合重发。
            if (target !is ChatItem.User) return false
            thread.clearFailed(id)
            startSingleReply(chat, target.text, id)
            return true
        }

        val rows = thread.batchRows(turnId)
        if (rows.isEmpty()) return false
        val rowIds = rows.map { it.id }
        val newKey = enqueueRows(rowIds) ?: return false
        // ConversationBatcher 的 key 由首行 id 决定；重试会形成一个新回合，
        // 因此把同批所有行一起迁到新 key，失败标记和上下文排除才能继续按批工作。
        retargetRows(rowIds, newKey)
        thread.clearBatchFailed(newKey)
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

    private fun startSingleReply(chat: GroupChat, message: String, userRowId: Long) {
        val epoch = currentGeneration()
        scope.launch {
            val currentJob = coroutineContext[Job]
            if (!beginExecution(epoch, emptyList(), currentJob)) return@launch
            var delivered = false
            try {
                replyMutex.withLock {
                    if (!coroutineContext.isActive) return@withLock
                    val batch = BatchMessage(message, message, 1)
                    delivered = replyToMembers(
                        chat = chat,
                        batch = batch,
                        currentRowIds = setOf(userRowId),
                        reactionRowId = userRowId,
                    )
                }
            } finally {
                val cancelled = !coroutineContext.isActive
                if (!cancelled) {
                    if (delivered) thread.clearFailed(userRowId) else thread.markFailed(userRowId)
                }
                endExecution(epoch)
                synchronized(stateLock) { currentJob?.let { legacyJobs.remove(it) } }
            }
        }
    }

    /** 处理一个已经脱离 debounce、正在串行执行的批次。 */
    private suspend fun flushBatch(batch: ConversationBatcher.Batch) {
        val epoch = currentGeneration()
        if (!beginExecution(epoch, batch.rowIds)) return
        var message: BatchMessage? = null
        var delivered = false
        try {
            val rows = thread.batchRows(batch.key).sortedBy { it.id }
            val built = buildBatchMessage(rows)
            message = built
            if (built != null) {
                replyMutex.withLock {
                    if (!coroutineContext.isActive) return@withLock
                    val chat = group() ?: return@withLock
                    val reactionRowId = rows.lastOrNull { it is ChatItem.User && !it.recalled }?.id
                        ?: rows.lastOrNull()?.id
                    delivered = replyToMembers(
                        chat = chat,
                        batch = built,
                        currentRowIds = rows.mapTo(linkedSetOf()) { it.id },
                        reactionRowId = reactionRowId,
                    )
                }
            }
        } finally {
            val cancelled = !coroutineContext.isActive
            val built = message
            if (!cancelled && built != null) {
                if (delivered) {
                    thread.clearBatchFailed(batch.key)
                } else {
                    thread.markBatchFailed(batch.key)
                }
            }
            endExecution(epoch)
        }
    }

    /**
     * 依次让成员接话。
     *
     * 一个都没答上来（多半是模型还没配好）就把这一批标成没发出去，
     * 跟私聊一样在气泡下给「重试」；主动停掉不算失败。
     */
    private suspend fun replyToMembers(
        chat: GroupChat,
        batch: BatchMessage,
        currentRowIds: Set<Long>,
        reactionRowId: Long?,
    ): Boolean {
        var delivered = false
        chat.memberIds.forEachIndexed { index, member ->
            val raw = try {
                ask(member, buildPrompt(chat, batch, member, currentRowIds))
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
            // 新消息可能已在 AI 回复期间进入下一批，反应不能贴到那条尚未回应的消息上。
            if (parts.reaction != null && reactionRowId != null) {
                thread.react(reactionRowId, parts.reaction)
            }
            parts.effect?.let { _effects.value = it }
            sticker?.let { file ->
                thread.add(ChatItem.AssistantSticker(thread.nextId(), file, from = member))
            }
            val shown = reply.takeIf { it !in SILENT }.orEmpty()
            if (shown.isNotEmpty() || sticker != null) {
                recordReply(member, shown, sticker, batch.recordText)
            }
            if (index != chat.memberIds.lastIndex) delay(BETWEEN_MS)
        }
        return delivered
    }

    /** 把当前批次的所有输入行整理成模型能读懂的一段话。 */
    private fun buildBatchMessage(rows: List<ChatItem>): BatchMessage? {
        val entries = rows.mapNotNull { item ->
            when (item) {
                is ChatItem.User -> {
                    if (item.recalled || item.text.isBlank()) null
                    else BatchEntry(item.text.trim(), item.quote)
                }
                is ChatItem.UserVoice -> {
                    val transcript = item.transcript.trim()
                    val text = when {
                        transcript.isNotEmpty() -> transcript
                        item.transcriptionError != null -> "语音转写失败，没有识别出内容"
                        else -> "语音尚未转写清楚"
                    }
                    BatchEntry(text)
                }
                is ChatItem.UserSticker -> BatchEntry(item.promptText(), item.quote)
                is ChatItem.UserImage -> {
                    val description = item.description?.trim().orEmpty()
                    BatchEntry(description.ifEmpty { "图片尚未识别清楚" })
                }
                else -> null
            }
        }
        if (entries.isEmpty()) return null

        val segments = entries.map { entry ->
            if (entry.quote == null) {
                entry.text
            } else {
                entry.text + "\n（回复引用：${entry.quote.text}）"
            }
        }
        val recordText = segments.joinToString("\n")
        val prompt = if (segments.size == 1) {
            segments.single()
        } else {
            buildString {
                append("以下是同一用户连续发送的几段话，请作为完整意思统一回应，不要逐条机械回复：")
                append('\n')
                segments.forEachIndexed { index, segment ->
                    if (index > 0) append('\n')
                    append(index + 1).append(". ").append(segment)
                }
            }
        }
        return BatchMessage(prompt, recordText, segments.size)
    }

    /** 往群里发一个表情：与文字一样进入连续消息批次。 */
    fun sendSticker(file: String, quote: ChatItem.Quote? = null): Boolean {
        if (file.isBlank()) return false
        group() ?: return false
        val rowId = thread.nextId()
        thread.add(ChatItem.UserSticker(rowId, file, quote = quote))
        val key = enqueueRows(listOf(rowId)) ?: return false
        retargetRows(listOf(rowId), key)
        return true
    }

    /** 彩蛋放完清掉，下一次同一种还能再触发。 */
    fun effectShown() {
        _effects.value = null
    }

    fun stop() {
        // 正在执行的回合按“主动停止”处理；尚未开始执行的排队批次保留并给重试。
        val jobsToCancel: List<Job>
        val waitingTurns: Set<String>
        synchronized(stateLock) {
            generation++
            waitingTurns = batcher?.drainPending().orEmpty().mapNotNull { rowId ->
                thread.items.value.firstOrNull { it.id == rowId }?.turnIdOfUser()
            }.toSet()
            pendingRows.clear()
            runningBatches = 0
            batcher?.stop()
            batcher = null
            jobsToCancel = legacyJobs.toList()
            legacyJobs.clear()
            _busy.value = false
        }
        waitingTurns.forEach(thread::markBatchFailed)
        jobsToCancel.forEach { it.cancel() }
    }

    /** 解散或清空时把内存里的消息和落盘记录一起放掉；群本身由 GroupChatStore 管。 */
    fun clear() {
        stop()
        thread.clear()
        // 群没了，它的上下文快照也不该留着。
        memoryFile?.let { runCatching { it.delete() } }
    }

    /**
     * 群自己的历史展开成模型上下文行。
     *
     * 升级到群上下文之前的老群没有快照，首次打开时用它补一次；有快照时 seed 不会覆盖。
     * 只取真正进过模型的文字行，过程行、撤回和表情图路径都不算。
     */
    fun seedMessages(): List<ChatMessage> = thread.items.value.mapNotNull { item ->
        when (item) {
            is ChatItem.User -> if (item.recalled || item.text.isBlank()) null else ChatMessage.user(item.text)
            is ChatItem.UserVoice -> item.transcript.takeIf { it.isNotBlank() }?.let(ChatMessage::user)
            is ChatItem.UserImage -> item.description?.takeIf { it.isNotBlank() }?.let {
                ChatMessage.user("（我发了一张图片，画面内容：$it）")
            }
            is ChatItem.UserSticker -> ChatMessage.user(item.promptText())
            is ChatItem.Assistant -> if (item.text.isBlank()) null else ChatMessage.assistant(item.text)
            else -> null
        }
    }

    /** 导入 / 恢复前调用：只丢内存，不删群聊记录文件。 */
    fun discardInMemory() {
        stop()
        thread.discardInMemory()
    }

    private fun buildPrompt(
        chat: GroupChat,
        batch: BatchMessage,
        speaker: String,
        currentRowIds: Set<Long>,
    ): String {
        // 当前批次已经在末尾完整展开；正在排队的后续批次也不能提前漏进模型。
        val excludedIds = currentRowIds + pendingRowIds()
        val transcript = thread.items.value
            .filterNot { it.id in excludedIds }
            .takeLast(TRANSCRIPT)
            .mapNotNull { item ->
                when (item) {
                    is ChatItem.User -> {
                        if (item.recalled || item.text.isBlank()) null else "我：${item.text}"
                    }
                    is ChatItem.UserVoice -> item.transcript.takeIf { it.isNotBlank() }?.let { "我：$it" }
                    is ChatItem.UserImage -> item.description?.takeIf { it.isNotBlank() }?.let { "我发了一张图片：$it" }
                    is ChatItem.UserSticker -> "我：${item.promptText()}"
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
            if (batch.count > 1) {
                append("\n\n我刚刚连续说：\n").append(batch.prompt)
            } else {
                append("\n\n我刚刚说：「").append(batch.prompt).append("」")
            }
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

    private fun enqueueRows(rowIds: List<Long>): String? {
        if (rowIds.isEmpty()) return null
        return synchronized(stateLock) {
            val current = batcher ?: ConversationBatcher(
                scope = scope,
                onFlush = { batch -> flushBatch(batch) },
            ).also { batcher = it }
            pendingRows.addAll(rowIds)
            updateBusyLocked()
            var key: String? = null
            rowIds.forEach { rowId -> key = current.enqueue(rowId) }
            key
        }
    }

    /** enqueue 拿到 key 后写回用户行；重试时同一批所有行一起迁移到新 key。 */
    private fun retargetRows(rowIds: List<Long>, key: String) {
        rowIds.forEach { id ->
            val current = thread.items.value.firstOrNull { it.id == id } ?: return@forEach
            val updated = when (current) {
                is ChatItem.User -> current.copy(turnId = key)
                is ChatItem.UserSticker -> current.copy(turnId = key)
                is ChatItem.UserImage -> current.copy(turnId = key)
                is ChatItem.UserVoice -> current.copy(turnId = key)
                else -> null
            }
            if (updated != null) thread.replace(id, updated)
        }
    }

    private fun currentGeneration(): Long = synchronized(stateLock) { generation }

    private fun beginExecution(epoch: Long, rowIds: List<Long>, legacyJob: Job? = null): Boolean = synchronized(stateLock) {
        if (epoch != generation) return false
        if (legacyJob != null) legacyJobs += legacyJob
        pendingRows.removeAll(rowIds.toSet())
        runningBatches++
        updateBusyLocked()
        true
    }

    private fun endExecution(epoch: Long) {
        synchronized(stateLock) {
            // stop() 已开启新一代并清零计数，旧任务的 finally 不能再改动新状态。
            if (epoch != generation) return
            runningBatches = (runningBatches - 1).coerceAtLeast(0)
            updateBusyLocked()
        }
    }

    private fun pendingRowIds(): Set<Long> = synchronized(stateLock) {
        pendingRows.toSet()
    }

    private fun updateBusyLocked() {
        _busy.value = pendingRows.isNotEmpty() || runningBatches > 0
    }

    companion object {
        private const val MAX_ITEMS = 300
        private const val TRANSCRIPT = 14
        private const val BETWEEN_MS = 400L
        private val SILENT = setOf("…", "...", "。", "……")
    }
}
