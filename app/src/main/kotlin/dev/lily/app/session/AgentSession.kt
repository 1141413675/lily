package dev.lily.app.session

import dev.lily.agent.PaymentSafety
import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.api.ApprovalAnswer
import dev.lily.api.ApprovalGateway
import dev.lily.api.ApprovalRequest
import dev.lily.api.SafetyAudit
import dev.lily.api.SafetyBlock
import dev.lily.api.UserChannel
import dev.lily.app.MessageSource
import dev.lily.app.RunIds
import dev.lily.hands.MutableStopSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Texts the session adds to the chat itself; resolved from resources by the app. */
data class SessionTexts(
    val notConfigured: String = "还没有配置模型。",
    val busy: String = "已有任务在运行。",
    val stopped: String = "已停止",
    val approvedOnce: (String) -> String = { "已允许：$it" },
    val approvedTask: (String) -> String = { "本次任务都允许：$it" },
    val denied: (String) -> String = { "已拒绝：$it" },
)

class PendingQuestion(val id: Long, val taskId: String, val question: String, val takeover: Boolean) {
    internal val answer = CompletableDeferred<String>()
}

class PendingApproval(val id: Long, val request: ApprovalRequest) {
    internal val answer = CompletableDeferred<ApprovalAnswer>()
}

/**
 * The one conversation with the agent: runs chat turns and phone tasks one at a time in [scope],
 * keeps the chat list, and is the agent's [UserChannel] (the next chat input answers a question)
 * and [ApprovalGateway] (the approval card / notification answers it).
 *
 * [AgentService][dev.lily.app.AgentService] keeps the process in the foreground while [busy].
 *
 * Every phone task ends with a terminal event in the trace: when the agent cannot run (not
 * configured, busy, crashed, cancelled) the session emits `Failed` + `PhoneTaskFinished` itself.
 */
class AgentSession(
    private val scope: CoroutineScope,
    private val agent: () -> Agent?,
    private val runIds: RunIds,
    val stopSignal: MutableStopSignal,
    private val trace: AgentListener,
    private val onTaskEnd: (String) -> Unit = {},
    private val texts: SessionTexts = SessionTexts(),
    private val ready: suspend () -> Unit = {},
    /** Local audit of hard refusals; the message layer refuses even before the agent is configured. */
    private val safetyAudit: SafetyAudit = SafetyAudit.NONE,
    /** 这个会话的聊天记录文件；null 表示不落盘。 */
    private val historyFile: File? = null,
    /** 表情库查询：模型写 `[[sticker:id]]` 时用它换成本地图片路径。 */
    private val stickerFile: (String) -> String? = { null },
) : UserChannel, ApprovalGateway {

    private val ids = AtomicLong()
    private val running = AtomicBoolean(false)

    private val _items = MutableStateFlow<List<ChatItem>>(emptyList())
    val items: StateFlow<List<ChatItem>> = _items.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _status = MutableStateFlow<String?>(null)

    /** Short text of the current step for the overlay and the notification. */
    val status: StateFlow<String?> = _status.asStateFlow()

    private val _question = MutableStateFlow<PendingQuestion?>(null)
    val question: StateFlow<PendingQuestion?> = _question.asStateFlow()

    private val _approval = MutableStateFlow<PendingApproval?>(null)
    val approval: StateFlow<PendingApproval?> = _approval.asStateFlow()

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    /** 聊天彩蛋：用户发关键词或她的回复带标记时发一次，聊天页放完就丢。 */
    private val _effects = MutableSharedFlow<ChatEffect>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val effects: SharedFlow<ChatEffect> = _effects.asSharedFlow()

    /** Phone tasks started but without PhoneTaskFinished yet. */
    private val openRuns = LinkedHashSet<String>()

    /** Trace first, then the UI. */
    val listener = AgentListener { event ->
        try {
            trace.onEvent(event)
        } catch (e: Exception) {
            // A full disk must not stop the task.
        }
        synchronized(openRuns) {
            when (event) {
                is AgentEvent.PhoneTaskStarted -> openRuns += event.taskId
                is AgentEvent.PhoneTaskFinished -> openRuns -= event.taskId
                else -> Unit
            }
        }
        if (event is AgentEvent.PhoneTaskFinished) onTaskEnd(event.taskId)
        StepText.status(event)?.let { _status.value = it }
        if (event is AgentEvent.Reply) {
            // The message layer may swap the text reply for a voice bubble (or open the call screen).
            val id = ids.incrementAndGet()
            // 「看情况」的 [语音]/[文字] 标记只给客户端用，去掉后再入列、入记忆。
            val (parsed, hint) = ReplyPresentation.parse(event.text)
            // 她给用户消息贴的表情也从正文里剥掉，落到用户那条上。
            val (withoutReact, reactTo) = ReplyPresentation.parseReaction(parsed)
            // 彩蛋与表情包同样是客户端协议标记，不留在正文里。
            val (withoutEffect, effectTo) = ReplyPresentation.parseEffect(withoutReact)
            val (withoutSticker, stickerId) = ReplyPresentation.parseSticker(withoutEffect)
            // 出口检查：系统提示/技能说明残留不进气泡，也不进语音；标记按原样补回给语音层。
            val clean = ReplyGuard.sanitize(withoutSticker)
            if (reactTo != null) applyReactionToLastUser(reactTo)
            effectTo?.let { _effects.tryEmit(it) }
            val sticker = stickerId?.let(stickerFile)?.takeIf { it.isNotBlank() }
            if (clean.isNotBlank()) {
                val rendered = hint?.let { if (it) "[语音]\n$clean" else "[文字]\n$clean" } ?: clean
                (renderReply?.invoke(rendered, id) ?: ChatItem.Assistant(id, clean))?.let(::add)
                logUtterance("assistant", clean, MessageSource.REPLY)
                try {
                    onReply?.invoke(lastUserText, clean)
                } catch (e: Exception) {
                    // 生活分享失败不能影响回复。
                }
            }
            sticker?.let { add(ChatItem.AssistantSticker(ids.incrementAndGet(), it)) }
            _events.tryEmit(event.copy(text = clean))
        } else {
            StepText.chatItem(event, ids.incrementAndGet())?.let(::add)
            _events.tryEmit(event)
        }
    }

    /**
     * The chat layer's presentation hook for [AgentEvent.Reply]: return the row to add, or null for
     * the plain text reply. A voice bubble is added empty and later rewritten with [replace].
     */
    @Volatile
    var renderReply: ((text: String, id: Long) -> ChatItem?)? = null

    /**
     * Mirrors user/assistant text into the local conversation log used by the dream job. A failure
     * here is swallowed: logging must never affect the turn. [source] is null for the user's lines.
     */
    @Volatile
    var onUtterance: ((role: String, text: String, source: MessageSource?) -> Unit)? = null

    private fun logUtterance(role: String, text: String, source: MessageSource? = null) {
        try {
            onUtterance?.invoke(role, text, source)
        } catch (e: Exception) {
            // Ignored on purpose.
        }
    }

    sealed class Submit {
        data object Answered : Submit()
        data object Started : Submit()
        data object Busy : Submit()
        data object NotConfigured : Submit()
        data object Empty : Submit()
        data object Refused : Submit()
    }

    /**
     * Chat input: answers a pending question, else starts a chat turn. [display] builds the user's
     * row from its new id (voice messages need it for the audio file name); null is a plain text row.
     */
    /**
     * 借她一次完整回合，只把回复文本交出来 —— 不写进这个会话的消息行。
     * 群聊用：每个人各说一句，私聊记录里不该多出这些。
     * 模型选择不说话时返回 null。
     */
    internal suspend fun sayOnce(prompt: String): String? {
        val target = agent() ?: return null
        val text = StringBuilder()
        val collector = AgentListener { event -> if (event is AgentEvent.Reply) text.append(event.text) }
        try {
            target.handle(prompt, collector, stopSignal)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return null
        }
        return text.toString().trim().ifEmpty { null }
    }

    fun submit(text: String, display: ((Long) -> ChatItem)? = null, quote: ChatItem.Quote? = null): Submit {
        val message = text.trim()
        if (message.isEmpty()) return Submit.Empty
        // 像微信一样：整句就是「小星星」这类词时，聊天页放一次彩蛋；不进模型上下文。
        ChatEffects.forMessage(message)?.let { _effects.tryEmit(it) }
        val pending = _question.value
        if (pending != null && pending.answer.complete(message)) {
            addUser(message, display, quote)
            return Submit.Answered
        }
        // Hard refusal at the message layer: works even while the models are not configured yet.
        PaymentSafety.instruction(message)?.let { hit ->
            addUser(message, display, quote)
            safetyAudit.blocked(SafetyBlock("chat", message, hit.rule, hit.matched))
            add(ChatItem.Assistant(ids.incrementAndGet(), PaymentSafety.REFUSAL))
            logUtterance("assistant", PaymentSafety.REFUSAL, MessageSource.REPLY)
            return Submit.Refused
        }
        // 取 Agent 可能因为配置坏掉而抛——那也该是「这一条没发出去」，
        // 不该把整个 App 打死（尤其在通话里，一句话就崩掉）。
        val agent = runCatching { agent() }.getOrNull()
        if (agent == null) {
            val id = addUser(message, display, quote)
            markFailed(id)
            return Submit.NotConfigured
        }
        // 先把回合占住、把用户气泡落进列表，再启动 agent。
        // 反过来的话，模型够快时她的回复会插到用户消息前面。
        if (!claim()) return Submit.Busy
        val userRowId = addUser(message, display, quote)
        startTurn(null, userRowId = userRowId) { agent.handle(message, listener, stopSignal) }
        return Submit.Started
    }

    private fun addUser(message: String, display: ((Long) -> ChatItem)?, quote: ChatItem.Quote? = null): Long {
        lastUserText = message
        val id = ids.incrementAndGet()
        // 语音气泡要先把录音存进会话目录；这一步失败就退回文字气泡，不能把消息一起丢掉。
        val row = display?.let { runCatching { it(id) }.getOrNull() } ?: ChatItem.User(id, message, quote)
        add(row)
        logUtterance("user", message)
        return id
    }

    /**
     * 这条没送出去：气泡下方显示失败与重试。
     *
     * 失败态跟着这条消息落盘，重启后还能接着重试；重试成功就清掉。
     * 返回 false 表示这不是一条文字消息（比如语音），调用方仍然写一行失败提示。
     */
    private fun markFailed(id: Long): Boolean {
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User
            ?: return false
        if (!target.failed) {
            _items.update { list ->
                list.map { if (it is ChatItem.User && it.id == id) it.copy(failed = true) else it }
            }
            scheduleSave()
        }
        return true
    }

    /**
     * 重发一条没送出去的消息：沿用原气泡，不新加一条。
     *
     * 返回 false 表示没重发（不在失败态、正忙、或模型还没配置）；界面据此提示「还没连上」。
     */
    fun retry(id: Long): Boolean {
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User ?: return false
        if (!target.failed || target.recalled) return false
        val agent = runCatching { agent() }.getOrNull() ?: return false
        if (!claim()) return false
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(failed = false) else it }
        }
        scheduleSave()
        startTurn(null, userRowId = id) { agent.handle(target.text, listener, stopSignal) }
        return true
    }

    /**
     * 改一条已经发出去的文字。
     *
     * 只改正文与「已编辑」记号；引用、表情、失败态都原样留着。
     * 模型历史里的那一句同步换掉（[onEdit]），否则下一轮它会看见旧版本。
     */
    fun edit(id: Long, text: String): Boolean {
        val message = text.trim()
        if (message.isEmpty()) return false
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User ?: return false
        if (target.recalled || target.text == message) return false
        _items.update { list ->
            list.map {
                if (it is ChatItem.User && it.id == id) it.copy(text = message, edited = true) else it
            }
        }
        lastUserText = if (_items.value.lastOrNull { it is ChatItem.User && !it.recalled }?.id == id) {
            message
        } else {
            lastUserText
        }
        scheduleSave()
        try {
            onEdit?.invoke(target.text, message)
        } catch (e: Exception) {
            // 改历史失败不影响界面上的这次编辑。
        }
        return true
    }

    /** 编辑后的清理钩子：把模型历史里那句话换成新正文。 */
    @Volatile
    var onEdit: ((oldText: String, newText: String) -> Unit)? = null

    /**
     * 重新生成：删掉她那条回复，用同一句话再问一次。
     *
     * 她在等你回答问题时不能重摇——那会把提问一起丢掉。
     */
    suspend fun regenerate(): Boolean {
        if (_question.value != null) return false
        val items = _items.value
        val userIndex = items.indexOfLast { it is ChatItem.User && !it.recalled }
        if (userIndex < 0) return false
        val user = items[userIndex] as ChatItem.User
        // 只认「这句用户消息之后、她自己回的那条」。
        // 之前取的是整列表最后一条 Assistant，会把主动开口、甚至上一轮的回复删掉；
        // 而这句还没被回复时，什么都不该删。
        val replyIndex = items.indices.lastOrNull { index ->
            index > userIndex && when (val item = items[index]) {
                is ChatItem.Assistant -> item.source == MessageSource.REPLY
                is ChatItem.AssistantVoice, is ChatItem.AssistantImage -> true
                else -> false
            }
        } ?: return false
        val agent = agent() ?: return false
        // 先占住回合再删：占不到（比如手机任务在跑）就原样返回，回复不能先被删掉。
        if (!claim()) return false
        _items.update { list ->
            list.filterIndexed { index, item ->
                if (index == replyIndex) return@filterIndexed false
                // 顺带去掉这一轮之后的错误提示。
                if (index > userIndex && item is ChatItem.Error) return@filterIndexed false
                true
            }
        }
        scheduleSave()
        // 上一轮也从模型的上下文里去掉，否则它会看见两版答案。
        runCatching { agent.forgetTurn(user.text) }
        startTurn(null, userRowId = user.id) { agent.handle(user.text, listener, stopSignal) }
        return true
    }

    /**
     * 给一条消息贴上表情，或在同一处再点一次取消。
     *
     * 文字、图片、语音、表情、动态卡都能贴；贴在她那几条上的表情会告诉模型，
     * 让她下一轮知道自己被贴了什么。
     */
    fun react(id: Long, emoji: String?) {
        val target = _items.value.firstOrNull { it.id == id } ?: return
        if (target.reactionOrNull() == emoji) return
        _items.update { list -> list.map { if (it.id == id) it.withReaction(emoji) else it } }
        scheduleSave()
        if (isHers(target)) {
            val note = if (emoji != null) "[用户给你贴了 $emoji]" else "[用户把给你的表情取消了]"
            scope.launch { runCatching { agent()?.noteReaction(note) } }
        }
    }

    /** 她那条消息（文字、图片、语音）——用户贴表情时，模型要知道。 */
    private fun isHers(item: ChatItem): Boolean =
        item is ChatItem.Assistant || item is ChatItem.AssistantImage ||
            item is ChatItem.AssistantVoice || item is ChatItem.AssistantSticker

    /** 把她的 `[[react:…]]` 贴到最后一条没被撤回的用户消息上。 */
    private fun applyReactionToLastUser(emoji: String) {
        _items.update { list ->
            val index = list.indexOfLast { it is ChatItem.User && !it.recalled }
            if (index < 0) list
            else list.toMutableList().also { it[index] = it[index].withReaction(emoji) }
        }
        scheduleSave()
    }

    /** 撤回自己发过的一条文字消息：原位置留一行提示，并从后续上下文里剔除。 */
    fun recall(id: Long) {
        val target = _items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User ?: return
        if (target.recalled) return
        _items.update { list ->
            list.map { if (it is ChatItem.User && it.id == id) it.copy(recalled = true, reaction = null) else it }
        }
        scheduleSave()
        try {
            onRecall?.invoke(target.text)
        } catch (e: Exception) {
            // 撤回提示必须留下，上下文剔除失败不影响界面。
        }
    }

    /** 撤回后的清理钩子：把原话从模型历史与做梦日志里删掉。 */
    @Volatile
    var onRecall: ((String) -> Unit)? = null

    /** 最近一条用户文本；生活分享按上下文挑图时用它。 */
    @Volatile
    private var lastUserText: String = ""

    private val historyStore: ChatHistoryStore? = historyFile?.let(::ChatHistoryStore)
    private var saveJob: Job? = null
    private var savedSignature: Int = 0

    init {
        // 恢复上次的气泡。id 接着用，否则新消息会拿到已经用过的 id，
        // 之后 replace/react/remove 会改到恢复出来的旧行上。
        val restored = historyStore?.load().orEmpty()
        if (restored.isNotEmpty()) {
            _items.value = restored.takeLast(MAX_ITEMS)
            ids.set(restored.maxOf { it.id })
            lastUserText = (restored.lastOrNull { it is ChatItem.User && !it.recalled } as? ChatItem.User)
                ?.text.orEmpty()
        }
    }

    /**
     * 落盘：一条消息写一次太重，攒 [SAVE_DEBOUNCE_MS] 再写；等待期间又有变化就续写最新快照。
     * 只写不读，失败由 [ChatHistoryStore] 自己吞掉——存不下历史不能影响聊天。
     */
    private fun scheduleSave() {
        val store = historyStore ?: return
        synchronized(this) {
            if (saveJob?.isActive == true) return
            saveJob = scope.launch(Dispatchers.IO) {
                delay(SAVE_DEBOUNCE_MS)
                while (true) {
                    val snapshot = _items.value
                    // 只比较会落盘的那些行：任务过程中的进度行不该触发整段历史重写。
                    val signature = signatureOf(snapshot)
                    if (signature != savedSignature) {
                        store.save(snapshot)
                        savedSignature = signature
                    }
                    synchronized(this@AgentSession) {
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

    /**
     * 每轮助手回复落进聊天后回调（用户这条 + 她的回复），用于「生活分享」按地点挑图。
     * 抛异常会被吞掉，不能影响回复本身。
     */
    @Volatile
    var onReply: ((userText: String, replyText: String) -> Unit)? = null

    /** Rewrites the row [id] in place (a voice bubble after its audio is ready); no-op when it is gone. */
    fun replace(id: Long, item: ChatItem) {
        _items.update { list -> list.map { if (it.id == id) item else it } }
        scheduleSave()
    }

    /**
     * Adds an assistant row that did not come from an agent turn (a proactive opening). The text is
     * also mirrored to the conversation log so the dream job sees it, with [source] telling where
     * the line came from.
     */
    fun postAssistant(text: String, source: MessageSource = MessageSource.PROACTIVE) {
        val message = text.trim()
        if (message.isEmpty()) return
        add(ChatItem.Assistant(ids.incrementAndGet(), message, source = source))
        logUtterance("assistant", message, source)
    }

    /** 本地发送的表情：只进聊天列表，不触发模型回合。 */
    fun postSticker(file: String) {
        if (file.isBlank()) return
        add(ChatItem.UserSticker(ids.incrementAndGet(), file))
    }

    /** 她分享的生活/景区图：左对齐，与用户照片共用气泡尺寸和看图流程。 */
    fun postAssistantImage(file: String) {
        if (file.isBlank()) return
        add(ChatItem.AssistantImage(ids.incrementAndGet(), file))
    }

    /** 本地发送的照片：只进聊天列表，不触发模型回合。 */
    fun postImage(file: String) {
        if (file.isBlank()) return
        add(ChatItem.UserImage(ids.incrementAndGet(), file))
    }

    // —— 转发落点：从另一个会话转过来的内容，以「我发的」落进这里，不触发模型回合。 ——

    fun postForwardedText(text: String) {
        val message = text.trim()
        if (message.isEmpty()) return
        add(ChatItem.User(ids.incrementAndGet(), message))
    }

    fun postForwardedImage(file: String) {
        if (file.isBlank()) return
        add(ChatItem.UserImage(ids.incrementAndGet(), file))
    }

    fun postForwardedSticker(file: String) {
        if (file.isBlank()) return
        add(ChatItem.UserSticker(ids.incrementAndGet(), file))
    }

    fun postForwardedVoice(file: String, durationMs: Int, transcript: String) {
        if (file.isBlank()) return
        add(ChatItem.UserVoice(ids.incrementAndGet(), file, durationMs, transcript))
    }

    fun postForwardedFeed(item: ChatItem.UserFeedShare) {
        add(
            ChatItem.UserFeedShare(
                id = ids.incrementAndGet(),
                postId = item.postId,
                authorName = item.authorName,
                authorIsMe = item.authorIsMe,
                text = item.text,
                images = item.images,
                at = item.at,
            ),
        )
    }

    /** 删除一行（看图页的「删除」）；不存在的 id 忽略。 */
    fun removeItem(id: Long) {
        _items.update { list -> list.filterNot { it.id == id } }
        scheduleSave()
    }

    /**
     * Runs one phone task directly (debug bridge). [runId] becomes the task id and trace folder;
     * an invalid or missing one is replaced. Returns false when it could not start; the trace then
     * already holds Failed + PhoneTaskFinished for that run.
     */
    fun runPhoneTask(goal: String, skill: String?, runId: String?): Boolean {
        val id = runId?.takeIf(RunIds::isValid) ?: runIds.generate()
        // Same hard refusal as the agent, so a debug/skill entry cannot bypass it even unconfigured.
        PaymentSafety.instruction(goal)?.let { hit ->
            safetyAudit.blocked(SafetyBlock("task", goal, hit.rule, hit.matched))
            fail(id, PaymentSafety.REFUSAL)
            return false
        }
        val agent = agent()
        if (agent == null) {
            fail(id, texts.notConfigured)
            return false
        }
        val started = launch(id) {
            runIds.prime(id)
            agent.runPhoneTask(goal, skill, listener, stopSignal)
        }
        if (!started) fail(id, texts.busy)
        return started
    }

    /** Emits Failed + PhoneTaskFinished for a run that cannot (or could not) complete. */
    fun fail(runId: String, message: String) {
        listener.onEvent(AgentEvent.Failed(runId, message))
        listener.onEvent(AgentEvent.PhoneTaskFinished(runId, false, message, 0))
    }

    /** Overlay Stop / notification Stop / debug STOP: cooperative stop, pending prompts released. */
    fun stop() {
        if (!_busy.value) return
        stopSignal.stop()
        _approval.value?.answer?.complete(ApprovalAnswer(approved = false))
        _question.value?.answer?.complete(texts.stopped)
        _status.value = texts.stopped
    }

    /**
     * 默认角色被彻底删除后调用：消息行、挂起的问题/审批和最近一句都清掉，
     * 界面立刻回到空对话，不会留着旧气泡等她「重生」。
     */
    internal fun resetConversation() {
        stop()
        _approval.value = null
        _question.value = null
        _status.value = null
        lastUserText = ""
        _items.value = emptyList()
        scheduleSave()
    }

    fun answerApproval(answer: ApprovalAnswer, approvalId: Long? = null) {
        val pending = _approval.value ?: return
        if (approvalId != null && pending.id != approvalId) return
        pending.answer.complete(answer)
    }

    override suspend fun ask(taskId: String, question: String, takeover: Boolean): String {
        val pending = PendingQuestion(ids.incrementAndGet(), taskId, question, takeover)
        if (stopSignal.stopped) return texts.stopped
        _question.value = pending
        try {
            return pending.answer.await()
        } finally {
            _question.compareAndSet(pending, null)
        }
    }

    override suspend fun request(request: ApprovalRequest): ApprovalAnswer {
        if (stopSignal.stopped) return ApprovalAnswer(approved = false)
        val pending = PendingApproval(ids.incrementAndGet(), request)
        val before = _status.value
        _approval.value = pending
        _status.value = "等待确认：${request.prompt}"
        try {
            val answer = pending.answer.await()
            val line = when {
                !answer.approved -> texts.denied(request.prompt)
                answer.scope == dev.lily.api.ApprovalScope.TASK -> texts.approvedTask(request.prompt)
                else -> texts.approvedOnce(request.prompt)
            }
            add(ChatItem.Progress(ids.incrementAndGet(), line, answer.approved))
            return answer
        } finally {
            _approval.compareAndSet(pending, null)
            if (!stopSignal.stopped) _status.value = before
        }
    }

    /** 占住这一轮；返回 false 说明已有任务在跑。拿到之后必须紧接着 [startTurn]。 */
    private fun claim(): Boolean {
        if (!running.compareAndSet(false, true)) return false
        stopSignal.reset()
        _status.value = null
        _busy.value = true
        return true
    }

    /** Starts [block] unless something is running. [runId] is pre-registered as open (debug runs). */
    private fun launch(runId: String?, block: suspend () -> Unit): Boolean {
        if (!claim()) return false
        startTurn(runId, block = block)
        return true
    }

    /**
     * 在已经 [claim] 过的回合里跑 [block]。
     *
     * [userRowId] 是这一轮对应的用户消息：失败且她一句话都没说出来时，
     * 把那条标成「没发出去」，界面直接在气泡下面给重试。
     */
    private fun startTurn(runId: String?, userRowId: Long? = null, block: suspend () -> Unit) {
        if (runId != null) synchronized(openRuns) { openRuns += runId }
        scope.launch {
            var failure: String? = null
            var stopped = false
            try {
                ready()
                block()
            } catch (e: CancellationException) {
                failure = texts.stopped
                stopped = true
                throw e
            } catch (e: Exception) {
                failure = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            } finally {
                withContext(NonCancellable) {
                    val open = synchronized(openRuns) { openRuns.toList().also { openRuns.clear() } }
                    open.forEach { fail(it, failure ?: texts.stopped) }
                    if (failure != null && open.isEmpty()) {
                        // 用户主动停下不算发送失败；只有真正没送出去、她也没回时才标失败。
                        val unanswered = userRowId != null && !spokeAfter(userRowId)
                        if (unanswered && !stopped) {
                            // 语音气泡没有重试入口，标不上就退回一行提示。
                            if (userRowId?.let(::markFailed) != true) {
                                add(ChatItem.Error(ids.incrementAndGet(), failure))
                            }
                        } else if (!unanswered) {
                            add(ChatItem.Error(ids.incrementAndGet(), failure))
                        }
                    }
                    _question.value?.answer?.cancel()
                    _approval.value?.answer?.cancel()
                    _question.value = null
                    _approval.value = null
                    _status.value = null
                    running.set(false)
                    _busy.value = false
                }
            }
        }
    }

    /** 这条用户消息之后她有没有开口：文字、语音、图片、表情都算。 */
    private fun spokeAfter(userRowId: Long): Boolean = _items.value.any { item ->
        item.id > userRowId && when (item) {
            is ChatItem.Assistant, is ChatItem.AssistantVoice, is ChatItem.AssistantImage,
            is ChatItem.AssistantSticker -> true
            else -> false
        }
    }

    private fun add(item: ChatItem) {
        _items.update { (it + item).takeLast(MAX_ITEMS) }
        scheduleSave()
    }

    companion object {
        const val MAX_ITEMS = 500

        /** 连续几条消息只写一次盘，避免每来一行都做一次文件替换。 */
        private const val SAVE_DEBOUNCE_MS = 250L
    }
}
