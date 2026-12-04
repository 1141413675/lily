package dev.lily.app.session

import dev.lily.agent.PaymentSafety
import dev.lily.agent.Prompts
import dev.lily.hands.AccessibilityDevice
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
import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.heart.HeartConversationListener
import dev.lily.app.text.ChatEffect
import dev.lily.app.text.ChatEffects
import dev.lily.app.text.ReplyParser
import dev.lily.app.text.ReplyParts
import dev.lily.hands.MutableStopSignal
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Texts the session adds to the chat itself; resolved from resources by the app. */
data class SessionTexts(
    val notConfigured: String = "还没有配置模型。",
    val busy: String = "已有任务在运行。",
    val stopped: String = "已停止",
    val approvedOnce: (String) -> String = { "已允许：$it" },
    val approvedTask: (String) -> String = { "本次任务都允许：$it" },
    val denied: (String) -> String = { "已拒绝：$it" },
)

/**
 * 手机任务结束时的失败类型。
 *
 * 原来只有「成功 / 失败 + 一段中文」，界面分不清是没这个能力、条件不满足、被安全策略拦下、
 * 用户自己停下，还是执行中出了错。类型先在这里定出来，界面照它给不同的话。
 */
enum class PhoneTaskFailure {
    /** 没有这个能力：模型没配、技能不存在、聊天技能不能当手机任务跑。 */
    CAPABILITY,

    /** 前置条件不满足：无障碍服务没开、要打开的应用没装。 */
    PRECONDITION,

    /** 被安全策略或系统拦截。 */
    BLOCKED,

    /** 用户主动停止或拒绝确认。 */
    ABORTED,

    /** 能力与条件都在，执行过程中失败（模型报错、卡住、超步数等）。 */
    EXECUTION,
}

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
    /** 角色经历事件流；null 表示不记录（旧装配与部分单测）。 */
    private val experience: ExperienceLog? = null,
    /** 角色的心率；null 表示这个会话不跑心率（旧装配、群聊与单测）。 */
    private val heart: HeartConversationListener? = null,
) : UserChannel, ApprovalGateway {

    private val running = AtomicBoolean(false)

    /** 消息线程：列表、id、落盘防抖与增删改撤回表情都在这里，和群聊共用。 */
    private val thread = ChatThread(scope, historyFile, MAX_ITEMS)
    val items: StateFlow<List<ChatItem>> = thread.items

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 用户正在输入框里打字、草稿非空；主动开口判断时只作参考，不做硬拦截。 */
    private val _userDrafting = MutableStateFlow(false)
    val userDrafting: StateFlow<Boolean> = _userDrafting.asStateFlow()

    /** 聊天页把草稿状态同步过来；离开页面时设为 false，避免留下过期的「正在输入」。 */
    fun noteDraft(active: Boolean) {
        _userDrafting.value = active
    }

    private val _status = MutableStateFlow<String?>(null)

    /** Short text of the current step for the overlay and the notification. */
    val status: StateFlow<String?> = _status.asStateFlow()

    private val _question = MutableStateFlow<PendingQuestion?>(null)
    val question: StateFlow<PendingQuestion?> = _question.asStateFlow()

    private val _approval = MutableStateFlow<PendingApproval?>(null)
    val approval: StateFlow<PendingApproval?> = _approval.asStateFlow()

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    /** 聊天彩蛋：用户发关键词或角色的回复带标记时发一次，聊天页放完就丢。 */
    private val _effects = MutableSharedFlow<ChatEffect>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val effects: SharedFlow<ChatEffect> = _effects.asSharedFlow()

    /** Phone tasks started but without PhoneTaskFinished yet. */
    private val openRuns = LinkedHashSet<String>()

    /** 手机任务的元信息：目标、技能、最近一次失败原因，按 taskId 暂存到任务结束。 */
    private val taskGoals = HashMap<String, String>()
    private val taskSkills = HashMap<String, String?>()
    private val taskFailures = HashMap<String, String>()
    private val phoneTaskIds = HashSet<String>()

    /** 本轮是否已经通过 AgentEvent.Failed 写过失败事件，避免兜底再写一遍。 */
    @Volatile
    private var turnFailureRecorded = false

    /** 这一轮对应的用户消息行；失败且角色还没开口时标成「没发出去」，界面直接给重试。 */
    private var turnUserRowId: Long? = null

    /** Trace first, then the UI. */
    val listener: AgentListener = object : AgentListener {
        override fun onEvent(event: AgentEvent) {
            try {
                trace.onEvent(event)
            } catch (e: Exception) {
                // A full disk must not stop the task.
            }
            var finished: AgentEvent.PhoneTaskFinished? = null
            var finishedGoal: String? = null
            var finishedSkill: String? = null
            var finishedFailure: String? = null
            var chatFailure: String? = null
            var phoneFailure: PhoneTaskFailure? = null
            var phoneEventFailed = false
            synchronized(openRuns) {
                when (event) {
                    is AgentEvent.PhoneTaskStarted -> {
                        openRuns += event.taskId
                        phoneTaskIds += event.taskId
                        taskGoals[event.taskId] = event.goal
                        taskSkills[event.taskId] = event.skillName
                        taskFailures.remove(event.taskId)
                    }
                    is AgentEvent.PhoneTaskFinished -> {
                        openRuns -= event.taskId
                        phoneTaskIds -= event.taskId
                        finished = event
                        finishedGoal = taskGoals.remove(event.taskId)
                        finishedSkill = taskSkills.remove(event.taskId)
                        finishedFailure = taskFailures.remove(event.taskId)
                    }
                    is AgentEvent.Failed -> {
                        if (event.taskId in phoneTaskIds) {
                            taskFailures[event.taskId] = event.message
                            phoneEventFailed = true
                        } else {
                            chatFailure = event.message
                        }
                    }
                    else -> Unit
                }
            }
            if (event is AgentEvent.PhoneTaskFinished) onTaskEnd(event.taskId)
            finished?.let { phoneFailure = recordPhoneTask(it, finishedGoal, finishedSkill, finishedFailure) }
            chatFailure?.let { message ->
                recordChatFailure(message)
                // 角色一句都没说出来就失败了：把用户那条标成没发出去，气泡下直接给重试。
                turnUserRowId?.takeIf { !spokeAfter(it) }?.let(::markFailed)
            }
            StepText.status(event)?.let { _status.value = it }
            if (event is AgentEvent.Reply && !event.final) {
                // 工具轮里的「先说一句再动手」：保留成过程展示，不朗读、不记成对话、不触发生活分享。
                val streamId = streamingId?.takeIf { streamingTask == event.taskId }
                clearStreaming()
                val id = streamId ?: thread.nextId()
                val parts = ReplyParser.parse(event.text)
                if (parts.display.isNotBlank()) {
                    val row = ChatItem.Progress(id, parts.display)
                    if (thread.items.value.any { it.id == id }) thread.replace(id, row) else thread.add(row)
                } else if (streamId != null) {
                    thread.remove(streamId)
                }
                _events.tryEmit(event)
            } else if (event is AgentEvent.Reply) {
                // 真正的那一行要来了：保留逐字显示的位置，用同一 id 换成正稿，避免闪一下。
                val streamId = streamingId?.takeIf { streamingTask == event.taskId }
                clearStreaming()
                // 一条回复只解析一次：各通道各取 ReplyParts 的字段，不再自己解析标记。
                val id = streamId ?: thread.nextId()
                val parts = ReplyParser.parse(event.text)
                // 角色给用户消息贴的表情落到用户那条上；彩蛋与表情包同样只取字段。
                parts.reaction?.let(::applyReactionToLastUser)
                parts.effect?.let { _effects.tryEmit(it) }
                val sticker = parts.stickerId?.let(stickerFile)?.takeIf { it.isNotBlank() }
                if (parts.display.isNotBlank()) {
                    val row = renderReply?.invoke(parts, id) ?: ChatItem.Assistant(id, parts.display)
                    if (streamId != null) thread.replace(id, row) else thread.add(row)
                    logUtterance("assistant", parts.display, MessageSource.REPLY)
                    try {
                        onReply?.invoke(lastUserText, parts.display)
                    } catch (e: Exception) {
                        // 生活分享失败不能影响回复。
                    }
                } else if (streamId != null) {
                    // 只发了表情/彩蛋，没有正文：逐字显示的那行收掉。
                    thread.remove(streamId)
                }
                sticker?.let { thread.add(ChatItem.AssistantSticker(thread.nextId(), it)) }
                recordChatReply(parts, sticker)
                // 真正的一轮完成：把原文交给心率模块，由角色自己判断要不要留下永久位移。
                heart?.onAssistantReply(lastUserText, parts.display)
                _events.tryEmit(event.copy(text = parts.display))
            } else {
                // 失败时保留已经显示的内容，只把「这一行还在长」的状态清掉。
                if (event is AgentEvent.Failed) clearStreaming()
                val terminalPhoneFailure = event is AgentEvent.PhoneTaskFinished && !event.success
                // 手机任务的过程失败不单独刷一行；结束时按类型给一句可见的结果。
                if (!terminalPhoneFailure && !phoneEventFailed) {
                    StepText.chatItem(event, thread.nextId())?.let(thread::add)
                }
                if (terminalPhoneFailure) {
                    val kind = phoneFailure ?: PhoneTaskFailure.EXECUTION
                    val reason = finishedFailure?.takeIf { it.isNotBlank() }
                        ?: event.summary.takeIf { it.isNotBlank() }
                        ?: "执行失败"
                    thread.add(ChatItem.Error(thread.nextId(), phoneFailureText(kind, event.steps, reason)))
                }
                _events.tryEmit(event)
            }
        }

        /**
         * 逐字显示：同一轮固定占一行，原地替换文本。
         *
         * 工具轮也会流式输出，那一轮的完整文本随后会以 Reply 到达，
         * 用同一 id 换成正稿；失败则保留已显示内容，只清掉「还在长」的状态。
         */
        override fun onDelta(taskId: String, text: String) {
            if (text.isBlank()) return
            val id = streamingId?.takeIf { streamingTask == taskId } ?: run {
                streamingId?.let(thread::remove)
                thread.nextId().also {
                    streamingId = it
                    streamingTask = taskId
                }
            }
            val row = ChatItem.Assistant(id, text)
            if (thread.items.value.any { it.id == id }) thread.replace(id, row) else thread.add(row)
        }
    }

    /** 正在逐字显示的那一行；收到完整 Reply/Failed 后清掉指向，行本身交给调用方处理。 */
    private var streamingId: Long? = null
    private var streamingTask: String? = null

    private fun clearStreaming() {
        streamingId = null
        streamingTask = null
    }

    /** 聊天出口：角色真正发出去的那一行（文字、表情，或只贴了一个反应）。 */
    private fun recordChatReply(parts: ReplyParts, sticker: String?) {
        val log = experience ?: return
        val summary = when {
            parts.display.isNotBlank() -> parts.display
            sticker != null -> "发了一个表情"
            parts.reaction != null -> "给用户的消息贴了表情 ${parts.reaction}"
            else -> return
        }
        log.record(
            actor = EventActor.SELF,
            channel = EventChannel.CHAT,
            action = EventAction.SEND_MESSAGE,
            target = "user",
            summary = summary,
            artifacts = listOfNotNull(sticker),
            meta = buildMap {
                parts.reaction?.let { put("reaction", it) }
                parts.stickerId?.let { put("sticker", it) }
            },
        )
    }

    /** 聊天这一轮没发出去：保留原始失败文本，不自己判成功。 */
    private fun recordChatFailure(message: String) {
        turnFailureRecorded = true
        val log = experience ?: return
        val aborted = message == texts.stopped || message == Prompts.STOPPED
        log.record(
            actor = EventActor.SELF,
            channel = EventChannel.CHAT,
            action = EventAction.SEND_MESSAGE,
            target = "user",
            summary = if (aborted) "回复被中止" else "回复失败",
            outcome = if (aborted) EventOutcome.ABORTED else EventOutcome.FAILED,
            reason = message,
        )
    }

    /**
     * 会话之外发生的失败（动态发布、动态配图等）也要在聊天里留一行可见结果，
     * 不能只写进事件流再静默吞掉。
     */
    fun postFailure(text: String) {
        val message = text.trim()
        if (message.isNotEmpty()) thread.add(ChatItem.Error(thread.nextId(), message))
    }

    /**
     * 手机任务结束：成功、被拦（未配置 / 正忙 / 安全拒绝）、被用户停下、执行失败分开记。
     *
     * 失败原因取任务进行中最后一次 `Failed` 的原文；没有就退回结束事件自带的 summary。
     */
    private fun recordPhoneTask(
        event: AgentEvent.PhoneTaskFinished,
        goal: String?,
        skill: String?,
        failure: String?,
    ): PhoneTaskFailure? {
        val reason = failure?.takeIf { it.isNotBlank() } ?: event.summary.takeIf { it.isNotBlank() }
        val kind = if (event.success) null else classifyPhoneTaskFailure(reason.orEmpty())
        val log = experience ?: return kind
        val outcome = when (kind) {
            null -> EventOutcome.SUCCESS
            PhoneTaskFailure.CAPABILITY,
            PhoneTaskFailure.BLOCKED,
            PhoneTaskFailure.PRECONDITION,
            -> EventOutcome.BLOCKED
            PhoneTaskFailure.ABORTED -> EventOutcome.ABORTED
            PhoneTaskFailure.EXECUTION -> EventOutcome.FAILED
        }
        val summary = buildString {
            append("手机任务")
            if (!goal.isNullOrBlank()) append("「").append(goal).append("」")
            append(if (event.success) "完成" else "未完成")
            if (reason != null) append("：").append(reason)
        }
        log.record(
            actor = EventActor.SELF,
            channel = EventChannel.PHONE_TASK,
            action = EventAction.RUN_TASK,
            target = goal,
            summary = summary,
            outcome = outcome,
            reason = reason,
            artifacts = listOf("trace:${event.taskId}"),
            meta = buildMap {
                put("taskId", event.taskId)
                if (event.steps > 0) put("steps", event.steps.toString())
                skill?.let { put("skill", it) }
                kind?.let { put("failureKind", it.name.lowercase()) }
            },
        )
        return kind
    }

    /** 把任务结束时的中文原因归到五类里；归不进去的按执行失败算。 */
    private fun classifyPhoneTaskFailure(reason: String): PhoneTaskFailure {
        val text = reason.trim()
        return when {
            text == texts.stopped || text == Prompts.STOPPED ||
                text == Prompts.CONFIRM_DECLINED || text.contains("用户已停止") ||
                text.contains("用户拒绝") || text.contains("没有确认") -> PhoneTaskFailure.ABORTED

            text == PaymentSafety.REFUSAL || text.startsWith("操作被拦截") ||
                text.contains("安全策略") || text.contains("支付密码") ||
                text.contains("系统保护") -> PhoneTaskFailure.BLOCKED

            text == AccessibilityDevice.NOT_CONNECTED || text.contains("无障碍") ||
                text.contains("未找到应用") || text.contains("没有安装") ||
                text.contains("未安装") -> PhoneTaskFailure.PRECONDITION

            text == texts.busy || text.contains("已有任务") ||
                text.contains("正在执行") -> PhoneTaskFailure.PRECONDITION

            text == texts.notConfigured || text.contains("还没有配置") ||
                text.contains(Prompts.SKILL_NOT_FOUND) ||
                text.contains(Prompts.CHAT_SKILL_PHONE_REFUSED) -> PhoneTaskFailure.CAPABILITY

            else -> PhoneTaskFailure.EXECUTION
        }
    }

    private fun phoneFailureText(kind: PhoneTaskFailure, steps: Int, reason: String): String {
        val why = reason.takeIf { it.isNotBlank() }
        return when (kind) {
            PhoneTaskFailure.CAPABILITY ->
                "手机任务没做成：没有这个能力${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.PRECONDITION ->
                "手机任务没做成：前置条件不满足${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.BLOCKED ->
                "手机任务被安全策略拦下${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.ABORTED ->
                "手机任务已由你中止${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.EXECUTION ->
                "手机任务执行失败（${if (steps > 0) "$steps 步" else "中途"}）${why?.let { "：$it" }.orEmpty()}"
        }
    }

    /**
     * The chat layer's presentation hook for [AgentEvent.Reply]: return the row to add, or null for
     * the plain text reply. A voice bubble is added empty and later rewritten with [replace].
     * 已经解析好的 [ReplyParts] 直接交出去，语音层不再自己解析一遍标记。
     */
    @Volatile
    var renderReply: ((parts: ReplyParts, id: Long) -> ChatItem?)? = null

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
     * 借角色一次完整回合，只把回复文本交出来 —— 不写进这个会话的消息行。
     * 群聊用：每个人各说一句，私聊记录里不该多出这些。
     * 模型选择不说话时返回 null。
     */
    internal suspend fun sayOnce(prompt: String): String? {
        val target = agent() ?: return null
        val text = StringBuilder()
        val collector = AgentListener { event -> if (event is AgentEvent.Reply && event.final) text.append(event.text) }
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
            thread.add(ChatItem.Assistant(thread.nextId(), PaymentSafety.REFUSAL))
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
        // 反过来的话，模型够快时角色的回复会插到用户消息前面。
        if (!claim()) return Submit.Busy
        val userRowId = addUser(message, display, quote)
        // 刚发过的图片画面一起带上：角色得先「看见」，才接得住这句话。
        val seen = pendingImageNotes.toList()
        pendingImageNotes.clear()
        val prompt = if (seen.isEmpty()) {
            message
        } else {
            "（补充：我刚发过图片，画面内容：${seen.joinToString("\n")}）\n$message"
        }
        startTurn(null, userRowId = userRowId) { agent.handle(prompt, listener, stopSignal) }
        return Submit.Started
    }

    private fun addUser(message: String, display: ((Long) -> ChatItem)?, quote: ChatItem.Quote? = null): Long {
        lastUserText = message
        val id = thread.nextId()
        // 语音气泡要先把录音存进会话目录；这一步失败就退回文字气泡，不能把消息一起丢掉。
        val row = display?.let { runCatching { it(id) }.getOrNull() } ?: ChatItem.User(id, message, quote)
        thread.add(row)
        logUtterance("user", message)
        heart?.onUserMessage(message)
        return id
    }

    /**
     * 这条没送出去：气泡下方显示失败与重试。
     *
     * 失败态跟着这条消息落盘，重启后还能接着重试；重试成功就清掉。
     * 返回 false 表示这不是一条文字消息（比如语音），调用方仍然写一行失败提示。
     */
    private fun markFailed(id: Long): Boolean = thread.markFailed(id)

    /**
     * 重发一条没送出去的消息：沿用原气泡，不新加一条。
     *
     * 返回 false 表示没重发（不在失败态、正忙、或模型还没配置）；界面据此提示「还没连上」。
     */
    fun retry(id: Long): Boolean {
        val target = thread.items.value.firstOrNull { it is ChatItem.User && it.id == id } as? ChatItem.User ?: return false
        if (!target.failed || target.recalled) return false
        val agent = runCatching { agent() }.getOrNull() ?: return false
        if (!claim()) return false
        thread.clearFailed(id)
        // 重试同一句：已经成功执行过的副作用不再做一遍。
        startTurn(null, userRowId = id) { agent.handleRetry(target.text, listener, stopSignal) }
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
        val target = thread.edit(id, message) ?: return false
        lastUserText = if (thread.lastUserMessage()?.id == id) message else lastUserText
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
     * 重新生成：删掉角色那条回复，用同一句话再问一次。
     *
     * 角色在等你回答问题时不能重摇——那会把提问一起丢掉。
     */
    suspend fun regenerate(): Boolean {
        if (_question.value != null) return false
        val items = thread.items.value
        val userIndex = items.indexOfLast { it is ChatItem.User && !it.recalled }
        if (userIndex < 0) return false
        val user = items[userIndex] as ChatItem.User
        // 只认「这句用户消息之后、角色自己回的那条」。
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
        thread.update { list ->
            list.filterIndexed { index, item ->
                if (index == replyIndex) return@filterIndexed false
                // 顺带去掉这一轮之后的错误提示。
                if (index > userIndex && item is ChatItem.Error) return@filterIndexed false
                true
            }
        }
        // 上一轮也从模型的上下文里去掉，否则它会看见两版答案。
        runCatching { agent.forgetTurn(user.text) }
        // 只重说这一句：已经成功执行过的副作用不重复。
        startTurn(null, userRowId = user.id) { agent.handleRetry(user.text, listener, stopSignal) }
        return true
    }

    /**
     * 给一条消息贴上表情，或在同一处再点一次取消。
     *
     * 文字、图片、语音、表情、动态卡都能贴；贴在角色那几条上的表情会告诉模型，
     * 让角色下一轮知道自己被贴了什么。
     */
    fun react(id: Long, emoji: String?) {
        val target = thread.react(id, emoji) ?: return
        if (isHers(target)) {
            val note = if (emoji != null) "[用户给你贴了 $emoji]" else "[用户把给你的表情取消了]"
            scope.launch { runCatching { agent()?.noteReaction(note) } }
        }
    }

    /**
     * 动态通知：把一行观察放进角色下一轮的上下文，不触发回复。
     *
     * 复用 [Agent.noteReaction] 的历史通道：它本来就是「记一行、下一轮看得见、不触发回复」；
     * 看不看、回不回，仍由角色自己决定。
     */
    fun noteFeed(note: String) {
        val line = note.trim()
        if (line.isEmpty()) return
        scope.launch { runCatching { agent()?.noteReaction(line) } }
    }

    /** 角色那条消息（文字、图片、语音）——用户贴表情时，模型要知道。 */    private fun isHers(item: ChatItem): Boolean =
        item is ChatItem.Assistant || item is ChatItem.AssistantImage ||
            item is ChatItem.AssistantVoice || item is ChatItem.AssistantSticker

    /** 把角色的 `[[react:…]]` 贴到最后一条没被撤回的用户消息上。 */
    private fun applyReactionToLastUser(emoji: String) = thread.reactLastUser(emoji)

    /** 撤回自己发过的一条文字消息：原位置留一行提示，并从后续上下文里剔除。 */
    fun recall(id: Long) {
        val target = thread.recall(id) ?: return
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

    /**
     * 还没告诉模型的画面。
     *
     * 用户发图时视觉模型先读一遍；如果角色正忙（或模型还没配好）就先攒着，
     * 下一句开口前一起带上——不然角色下一轮会看不见这张图。
     */
    private val pendingImageNotes = mutableListOf<String>()

    init {
        // 气泡的恢复由 ChatThread 负责；这里只把「最近一句」接着用上。
        lastUserText = thread.lastUserMessage()?.text.orEmpty()
    }

    /**
     * 每轮助手回复落进聊天后回调（用户这条 + 角色的回复），用于「生活分享」按地点挑图。
     * 抛异常会被吞掉，不能影响回复本身。
     */
    @Volatile
    var onReply: ((userText: String, replyText: String) -> Unit)? = null

    /** Rewrites the row [id] in place (a voice bubble after its audio is ready); no-op when it is gone. */
    fun replace(id: Long, item: ChatItem) {
        thread.replace(id, item)
    }

    /**
     * Adds an assistant row that did not come from an agent turn (a proactive opening). The text is
     * also mirrored to the conversation log so the dream job sees it, with [source] telling where
     * the line came from.
     */
    fun postAssistant(
        text: String,
        source: MessageSource = MessageSource.PROACTIVE,
        experienceMeta: Map<String, String> = emptyMap(),
    ) {
        val message = text.trim()
        if (message.isEmpty()) return
        thread.add(ChatItem.Assistant(thread.nextId(), message, source = source))
        logUtterance("assistant", message, source)
        // 主动开口、动态私信、看图问答都从这里落进聊天；统一在出口记一条。
        experience?.record(
            actor = EventActor.SELF,
            channel = EventChannel.CHAT,
            action = EventAction.SEND_MESSAGE,
            target = "user",
            summary = message,
            meta = buildMap {
                put("source", source.name.lowercase())
                putAll(experienceMeta)
            },
        )
    }

    /** 本地发送的表情：只进聊天列表，不触发模型回合。 */
    fun postSticker(file: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.UserSticker(thread.nextId(), file))
    }

    /** 角色分享的生活/景区图：左对齐，与用户照片共用气泡尺寸和看图流程。 */
    fun postAssistantImage(file: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.AssistantImage(thread.nextId(), file))
    }

    /** 本地发送的照片：只进聊天列表，不触发模型回合。 */
    fun postImage(file: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.UserImage(thread.nextId(), file))
    }

    /**
     * 用户发来的图片，角色先看见了再开口。
     *
     * 相册和拍照都走这里：只把图放进列表的话，模型那头没有画面，
     * 角色下一句就会说「你还没给我看这张图」。这里把画面内容记下来，
     * 下一句开口时一起带上；不额外插一轮对话，角色的话直接接在图片后面。
     */
    fun noteImageContext(description: String) {
        val note = description.trim()
        if (note.isBlank()) return
        pendingImageNotes += note
        while (pendingImageNotes.size > 4) pendingImageNotes.removeAt(0)
    }

    /**
     * 用户发来一张图，角色先看见再开口。
     *
     * 相册走这条：视觉模型读一遍画面，角色直接应一句。
     * 正忙时只记下画面，等下一句再说，别把图丢掉。
     */
    fun seenImage(description: String) {
        val note = description.trim()
        if (note.isBlank()) return
        val agent = runCatching { agent() }.getOrNull()
        if (agent == null || !claim()) {
            noteImageContext(note)
            return
        }
        startTurn(null) {
            agent.handle("（我刚发给你一张图片，画面内容：$note）", listener, stopSignal)
        }
    }

    // —— 转发落点：从另一个会话转过来的内容，以「我发的」落进这里，不触发模型回合。 ——

    fun postForwardedText(text: String) {
        val message = text.trim()
        if (message.isEmpty()) return
        thread.add(ChatItem.User(thread.nextId(), message))
    }

    fun postForwardedImage(file: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.UserImage(thread.nextId(), file))
    }

    fun postForwardedSticker(file: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.UserSticker(thread.nextId(), file))
    }

    fun postForwardedVoice(file: String, durationMs: Int, transcript: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.UserVoice(thread.nextId(), file, durationMs, transcript))
    }

    fun postForwardedFeed(item: ChatItem.UserFeedShare) {
        thread.add(
            ChatItem.UserFeedShare(
                id = thread.nextId(),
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
        thread.remove(id)
    }

    /**
     * Runs one phone task directly (debug bridge). [runId] becomes the task id and trace folder;
     * an invalid or missing one is replaced. Returns false when it could not start; the trace then
     * already holds Failed + PhoneTaskFinished for that run.
     */
    fun runPhoneTask(goal: String, skill: String?, runId: String?): Boolean {
        val id = runId?.takeIf(RunIds::isValid) ?: runIds.generate()
        // 先登记成手机任务：即使还没开始就被拦下，Failed 也不会被误记成聊天失败。
        synchronized(openRuns) {
            phoneTaskIds += id
            taskGoals[id] = goal
            taskSkills[id] = skill
            taskFailures.remove(id)
        }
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
     * 界面立刻回到空对话，不会留着旧气泡等角色「重生」。
     */
    internal fun resetConversation() {
        stop()
        _approval.value = null
        _question.value = null
        _status.value = null
        lastUserText = ""
        thread.clear()
    }

    fun answerApproval(answer: ApprovalAnswer, approvalId: Long? = null) {
        val pending = _approval.value ?: return
        if (approvalId != null && pending.id != approvalId) return
        pending.answer.complete(answer)
    }

    override suspend fun ask(taskId: String, question: String, takeover: Boolean): String {
        val pending = PendingQuestion(thread.nextId(), taskId, question, takeover)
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
        val pending = PendingApproval(thread.nextId(), request)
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
            thread.add(ChatItem.Progress(thread.nextId(), line, answer.approved))
            return answer
        } finally {
            _approval.compareAndSet(pending, null)
            if (!stopSignal.stopped) _status.value = before
        }
    }

    /** 占住这一轮；返回 false 说明已有任务在跑。拿到之后必须紧接着 [startTurn]。 */
    private fun claim(): Boolean {
        if (!running.compareAndSet(false, true)) return false
        turnFailureRecorded = false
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
     * [userRowId] 是这一轮对应的用户消息：失败且角色一句话都没说出来时，
     * 把那条标成「没发出去」，界面直接在气泡下面给重试。
     */
    private fun startTurn(runId: String?, userRowId: Long? = null, block: suspend () -> Unit) {
        turnUserRowId = userRowId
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
                    // 事件流里已经写过就不再重复；没写过（例如直接抛出的网络/IO 异常）在这里兜底。
                    if (failure != null && !turnFailureRecorded) recordChatFailure(failure)
                    if (failure != null && open.isEmpty()) {
                        // 用户主动停下不算发送失败；只有真正没送出去、角色也没回时才标失败。
                        val unanswered = userRowId != null && !spokeAfter(userRowId)
                        if (unanswered && !stopped) {
                            // 语音气泡没有重试入口，标不上就退回一行提示。
                            if (userRowId?.let(::markFailed) != true) {
                                thread.add(ChatItem.Error(thread.nextId(), failure))
                            }
                        } else if (!unanswered) {
                            thread.add(ChatItem.Error(thread.nextId(), failure))
                        }
                    }
                    _question.value?.answer?.cancel()
                    _approval.value?.answer?.cancel()
                    _question.value = null
                    _approval.value = null
                    _status.value = null
                    turnUserRowId = null
                    running.set(false)
                    _busy.value = false
                }
            }
        }
    }

    /** 这条用户消息之后角色有没有开口：文字、语音、图片、表情都算。 */
    private fun spokeAfter(userRowId: Long): Boolean = thread.items.value.any { item ->
        item.id > userRowId && when (item) {
            is ChatItem.Assistant, is ChatItem.AssistantVoice, is ChatItem.AssistantImage,
            is ChatItem.AssistantSticker -> true
            else -> false
        }
    }

    companion object {
        const val MAX_ITEMS = 500
    }
}
