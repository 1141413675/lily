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
import dev.lily.app.storage.AtomicFile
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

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
    internal val scope: CoroutineScope,
    internal val agent: () -> Agent?,
    internal val runIds: RunIds,
    val stopSignal: MutableStopSignal,
    private val trace: AgentListener,
    private val onTaskEnd: (String) -> Unit = {},
    internal val texts: SessionTexts = SessionTexts(),
    private val ready: suspend () -> Unit = {},
    /** Local audit of hard refusals; the message layer refuses even before the agent is configured. */
    internal val safetyAudit: SafetyAudit = SafetyAudit.NONE,
    /** 这个会话的聊天记录文件；null 表示不落盘。 */
    private val historyFile: File? = null,
    /** 表情库查询：模型写 `[[sticker:id]]` 时用它换成本地图片路径。 */
    private val stickerFile: (String) -> String? = { null },
    /** 角色经历事件流；null 表示不记录（旧装配与部分单测）。 */
    internal val experience: ExperienceLog? = null,
    /** 角色的心率；null 表示这个会话不跑心率（旧装配、群聊与单测）。 */
    internal val heart: HeartConversationListener? = null,
    /**
     * 还没有落盘快照时，用恢复出来的聊天记录补齐模型上下文。
     *
     * 升级到「上下文落盘」之前的旧用户、或刚清过上下文文件时，界面里的历史还能让模型接着聊。
     */
    private val seedMemory: ((List<dev.lily.api.ChatMessage>) -> Unit)? = null,
    /**
     * 角色在没有模型回合的情况下说了一句（主动开口、看图问答）：写进这个会话的上下文。
     *
     * 私聊会话传自己的 ChatMemory；群聊有自己的上下文，不经过这里。
     */
    internal val rememberAssistant: ((String) -> Unit)? = null,
    /** 通话等非聊天回合产生的工具状态：只写模型上下文，不增加聊天气泡。 */
    internal val rememberToolStatus: ((String) -> Unit)? = null,
) : UserChannel, ApprovalGateway {

    internal val running = AtomicBoolean(false)
    /** 实际持有运行门的回合；释放时校验 token，避免旧回合误清新回合。 */
    private val turnOwner = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private val ownerSequence = java.util.concurrent.atomic.AtomicLong(0)

    /** 消息线程：列表、id、落盘防抖与增删改撤回表情都在这里，和群聊共用。 */
    internal val thread = ChatThread(scope, historyFile, MAX_ITEMS) { _callItemIds.value }
    val items: StateFlow<List<ChatItem>> = thread.items

    /** 通话期间产生的用户行、助手行与过程行；只在本进程内有效，不落盘。 */
    private val _callItemIds = MutableStateFlow<Set<Long>>(emptySet())
    private var callTurnActive = false

    /** 普通聊天页可见的行；通话临时回合只供通话控制器等待，不进入聊天时间线。 */
    val visibleItems: kotlinx.coroutines.flow.Flow<List<ChatItem>> = combine(items, _callItemIds) { rows, callIds ->
        rows.filterNot { it.id in callIds }
    }

    /** 聊天页首次订阅前的快照，避免首帧先空一下。 */
    fun visibleItemsNow(): List<ChatItem> = items.value.filterNot { it.id in _callItemIds.value }

    /**
     * 「这一轮还没走完」的标记：只写当前用户消息的 id。
     *
     * 进程在流式回复中途被杀时，startTurn 的 finally 不会执行；下次启动据它把那条消息
     * 标成没发出去，界面照常给重试入口，而不是留下一条永远等不到回复的消息。
     */
    internal val turnMarker = historyFile?.let { File(it.parentFile, "${it.name}.turn") }
    /** 当前执行批次的 turnId；失败时整批标记，而不是只标第一条。 */
    @Volatile internal var turnBatchId: String? = null

    internal val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 模型正在执行回合；等待合批的 1.5 秒不算“正在回复”，不能把发送键变成停止键。 */
    internal val _answering = MutableStateFlow(false)
    internal val answering: StateFlow<Boolean> = _answering.asStateFlow()

    /** 已上屏但还没开始执行的输入；主动开口与调试任务仍应避开这段时间。 */
    internal val _inputPending = MutableStateFlow(false)
    internal val inputPending: StateFlow<Boolean> = _inputPending.asStateFlow()

    /** 用户正在输入框里打字、草稿非空；主动开口判断时只作参考，不做硬拦截。 */
    private val _userDrafting = MutableStateFlow(false)
    val userDrafting: StateFlow<Boolean> = _userDrafting.asStateFlow()

    private fun markCallItem(id: Long) {
        _callItemIds.value = _callItemIds.value + id
    }

    /** 聊天页把草稿状态同步过来；离开页面时设为 false，避免留下过期的「正在输入」。 */
    fun noteDraft(active: Boolean) {
        _userDrafting.value = active
    }

    private val _status = MutableStateFlow<String?>(null)

    /** Short text of the current step for the overlay and the notification. */
    val status: StateFlow<String?> = _status.asStateFlow()

    internal val _question = MutableStateFlow<PendingQuestion?>(null)
    val question: StateFlow<PendingQuestion?> = _question.asStateFlow()

    private val _approval = MutableStateFlow<PendingApproval?>(null)
    val approval: StateFlow<PendingApproval?> = _approval.asStateFlow()

    private val _events = MutableSharedFlow<AgentEvent>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val events: SharedFlow<AgentEvent> = _events.asSharedFlow()

    /** 聊天彩蛋：用户发关键词或角色的回复带标记时发一次，聊天页放完就丢。 */
    private val _effects = MutableSharedFlow<ChatEffect>(extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val effects: SharedFlow<ChatEffect> = _effects.asSharedFlow()

    /** Phone tasks started but without PhoneTaskFinished yet. */
    internal val openRuns = LinkedHashSet<String>()

    /** 手机任务的元信息：目标、技能、最近一次失败原因，按 taskId 暂存到任务结束。 */
    internal val taskGoals = HashMap<String, String>()
    internal val taskSkills = HashMap<String, String?>()
    internal val taskFailures = HashMap<String, String>()
    internal val phoneTaskIds = HashSet<String>()

    /** 主动开口这类调用者要拿到结果才能决定说什么：按 runId 等 PhoneTaskFinished。 */
    internal val runWaiters = HashMap<String, kotlinx.coroutines.CompletableDeferred<AgentEvent.PhoneTaskFinished>>()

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
                        runWaiters.remove(event.taskId)?.complete(event)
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
                // 这一轮已经有结论（失败/可重试），不再需要「进程被杀」的兜底标记。
                clearTurnMarker()
            }
            StepText.status(event)?.let { _status.value = it }
            if (event is AgentEvent.Reply && !event.final) {
                // 工具轮里的「先说一句再动手」：保留成过程展示，不朗读、不记成对话、不触发生活分享。
                val streamId = streamingId?.takeIf { streamingTask == event.taskId }
                clearStreaming()
                val id = streamId ?: thread.nextId()
                val parts = ReplyParser.parse(event.text)
                if (parts.display.isNotBlank()) {
                    if (callTurnActive || (streamId != null && streamId in _callItemIds.value)) markCallItem(id)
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
                if (callTurnActive || (streamId != null && streamId in _callItemIds.value)) markCallItem(id)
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
                sticker?.let {
                    val stickerId = thread.nextId()
                    if (callTurnActive) markCallItem(stickerId)
                    thread.add(ChatItem.AssistantSticker(stickerId, it))
                }
                recordChatReply(parts, sticker)
                // 真正的一轮完成：把原文交给心率模块，由角色自己判断要不要留下永久位移。
                heart?.onAssistantReply(lastUserText, parts.display)
                // 正式回复已经落地：这一轮不再需要「进程被杀」的兜底标记。
                clearTurnMarker()
                callTurnActive = false
                _events.tryEmit(event.copy(text = parts.display))
            } else {
                // 失败时保留已经显示的内容，只把「这一行还在长」的状态清掉。
                if (event is AgentEvent.Failed) clearStreaming()
                val terminalPhoneFailure = event is AgentEvent.PhoneTaskFinished && !event.success
                // 手机任务的过程失败不单独刷一行；结束时按类型给一句可见的结果。
                if (!terminalPhoneFailure && !phoneEventFailed) {
                    StepText.chatItem(event, thread.nextId())?.let { row ->
                        if (callTurnActive) markCallItem(row.id)
                        thread.add(row)
                    }
                }
                if (terminalPhoneFailure) {
                    val kind = phoneFailure ?: PhoneTaskFailure.EXECUTION
                    val reason = finishedFailure?.takeIf { it.isNotBlank() }
                        ?: event.summary.takeIf { it.isNotBlank() }
                        ?: "执行失败"
                    val failureId = thread.nextId()
                    if (callTurnActive) markCallItem(failureId)
                    thread.add(ChatItem.Error(failureId, PhoneTaskOutcome.text(kind, event.steps, reason)))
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
                    if (callTurnActive) markCallItem(it)
                }
            }
            val row = if (voicePreview?.invoke(text) == true) {
                // 语音回复：流式阶段只给声纹占位，不把要念的文字提前显示出来。
                ChatItem.AssistantVoice(id, "", 0, spokenText = text)
            } else {
                ChatItem.Assistant(id, text, streaming = true)
            }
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

    /** 通话结束后只往聊天流补一条事件；逐句内容留在独立通话详情里。 */
    fun postCallRecord(
        startedAt: Long,
        connectedAt: Long,
        endedAt: Long,
        outcome: CallOutcome,
        reason: String?,
        incoming: Boolean,
    ) {
        thread.add(
            ChatItem.CallRecord(
                id = thread.nextId(),
                startedAt = startedAt,
                connectedAt = connectedAt,
                endedAt = endedAt,
                outcome = outcome,
                reason = reason,
                incoming = incoming,
            ),
        )
    }

    /**
     * 清掉升级前已经落盘的免提通话气泡。
     *
     * 旧免提回合使用稳定键 `u:<用户行 id>`，普通聊天批次是 `b:<首行 id>`。
     * 再要求用户原文能在独立通话明细里找到，避免把早期版本的普通单聊误删。
     * 只删该用户行之后、下一条用户输入之前的回复/过程行；主动开口等非回复行保留。
     */
    fun removeLegacyCallTurns(callUserTexts: Set<String>): Int {
        val texts = callUserTexts.mapTo(HashSet()) { it.trim() }
        if (texts.isEmpty()) return 0
        val removed = HashSet<Long>()
        var hiding = false
        for (row in thread.items.value) {
            when (row) {
                is ChatItem.User -> {
                    hiding = row.turnId?.startsWith("u:") == true && row.text.trim() in texts
                    if (hiding) removed += row.id
                }
                is ChatItem.UserVoice, is ChatItem.UserImage, is ChatItem.UserSticker,
                is ChatItem.UserFeedShare -> hiding = false
                is ChatItem.CallRecord -> Unit
                else -> if (hiding) {
                    val proactive = row is ChatItem.Assistant && row.source != MessageSource.REPLY
                    if (proactive) hiding = false else removed += row.id
                }
            }
        }
        if (removed.isEmpty()) return 0
        thread.update { rows -> rows.filterNot { it.id in removed } }
        return removed.size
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
        val kind = if (event.success) null else PhoneTaskOutcome.classify(reason.orEmpty(), texts)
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
    /**
     * The chat layer's presentation hook for [AgentEvent.Reply]: return the row to add, or null for
     * the plain text reply. A voice bubble is added empty and later rewritten with [replace].
     * 已经解析好的 [ReplyParts] 直接交出去，语音层不再自己解析一遍标记。
     */
    @Volatile
    var renderReply: ((parts: ReplyParts, id: Long) -> ChatItem?)? = null

    /**
     * 最终回复是否会以语音气泡呈现。
     *
     * 流式阶段还拿不到完整的呈现标记，但已能根据设置与已收到的文本判断；
     * 返回 true 时逐字预览也用同一个空语音占位，避免先闪一下要说的文字。
     */
    var voicePreview: ((text: String) -> Boolean)? = null

    /**
     * Mirrors user/assistant text into the local conversation log used by the dream job. A failure
     * here is swallowed: logging must never affect the turn. [source] is null for the user's lines.
     */
    @Volatile
    var onUtterance: ((role: String, text: String, source: MessageSource?) -> Unit)? = null

    internal fun logUtterance(role: String, text: String, source: MessageSource? = null) {
        try {
            onUtterance?.invoke(role, text, source)
        } catch (e: Exception) {
            // Ignored on purpose.
        }
    }

    sealed class Submit {
        data object Answered : Submit()
        /** 已落入聊天并加入批次；[rowId] 供语音/图片异步识别后更新同一行。 */
        data class Started(val rowId: Long, val turnId: String) : Submit()
        data object Busy : Submit()
        data object NotConfigured : Submit()
        data object Empty : Submit()
        data object Refused : Submit()
    }

    /**
     * Chat input: answers a pending question, else starts a chat turn. [display] builds the user's
     * row from its new id (voice messages need it for the audio file name); null is a plain text row.
     */
    fun submit(
        text: String,
        display: ((Long) -> ChatItem)? = null,
        quote: ChatItem.Quote? = null,
        allowEmpty: Boolean = false,
        immediate: Boolean = false,
        fromCall: Boolean = false,
    ): Submit {
        callTurnActive = fromCall
        val message = text.trim()
        if (message.isEmpty() && !allowEmpty) {
            callTurnActive = false
            return Submit.Empty
        }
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
            val refusalId = thread.nextId()
            if (fromCall) markCallItem(refusalId)
            thread.add(ChatItem.Assistant(refusalId, PaymentSafety.REFUSAL))
            logUtterance("assistant", PaymentSafety.REFUSAL, MessageSource.REPLY)
            callTurnActive = false
            return Submit.Refused
        }
        // 取 Agent 可能因为配置坏掉而抛——那也该是「这一条没发出去」，
        // 不该把整个 App 打死（尤其在通话里，一句话就崩掉）。
        val agent = runCatching { agent() }.getOrNull()
        if (agent == null) {
            val id = addUser(message, display, quote)
            markFailed(id)
            callTurnActive = false
            return Submit.NotConfigured
        }
        // 通话仍保留旧语义：抢不到模型门就返回 Busy，且不留下“没发出去”的气泡。
        // 已有聊天批次在等待时也不能被通话插队，否则用户会感到回复顺序错乱。
        var immediateOwner: String? = null
        if (immediate) {
            val hasPendingChat = synchronized(batchLock) { pendingRows.isNotEmpty() || activeBatches > 0 }
            immediateOwner = claim()
            if (hasPendingChat || immediateOwner == null) {
                if (immediateOwner != null) releaseClaim(immediateOwner)
                callTurnActive = false
                return Submit.Busy
            }
        }
        // 每条消息立即上屏并加入批次；模型忙时由调度器排队，不再返回 Busy 丢弃输入。
        val userRowId = addUser(message, display, quote)
        if (immediate) {
            // 通话降级链路每轮只有一句话，并且要立即等待回复；不参与聊天 debounce。
            return startImmediateTurn(userRowId, message, immediateOwner!!)
        }
        val turnId = enqueueInput(listOf(userRowId)) {
            val row = thread.items.value.firstOrNull { it.id == userRowId }
            row !is ChatItem.UserVoice || !row.transcribing
        }
        if (turnId == null) return Submit.NotConfigured
        setTurnId(userRowId, turnId)
        return Submit.Started(userRowId, turnId)
    }

    /** 回合键：用户消息在聊天记录里的 id，重试/重新生成时保持不变。 */
    internal fun turnKey(userRowId: Long): String = "u:$userRowId"

    /** 通话等非聊天入口：提交前已占住模型门，这里直接启动回合。 */
    private fun startImmediateTurn(userRowId: Long, message: String, owner: String): Submit {
        val key = turnKey(userRowId)
        setTurnId(userRowId, key)
        startTurn(null, userRowId, owner = owner) {
            agent()?.handleTurn(key, message, listener, stopSignal)
                ?: throw IllegalStateException(texts.notConfigured)
        }
        return Submit.Started(userRowId, key)
    }

    private fun addUser(message: String, display: ((Long) -> ChatItem)?, quote: ChatItem.Quote? = null): Long {
        lastUserText = message
        val id = thread.nextId()
        if (callTurnActive) markCallItem(id)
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
    /** 撤回后的清理钩子：旧单条删原话；批次按 turnId 替换/删除整段模型输入。 */
    @Volatile
    var onRecall: ((oldText: String, turnId: String?, remainingPrompt: String) -> Unit)? = null

    /** 最近一条用户文本；生活分享按上下文挑图时用它。 */
    @Volatile
    internal var lastUserText: String = ""

    /**
     * 还没告诉模型的画面。
     *
     * 用户发图时视觉模型先读一遍；如果角色正忙（或模型还没配好）就先攒着，
     * 下一句开口前一起带上——不然角色下一轮会看不见这张图。
     */
    /** 等待语音/图片就绪与串行执行的输入批次；与模型运行门分离。 */
    internal var batcher: ConversationBatcher? = null
    internal val pendingRows = LinkedHashSet<Long>()
    internal var activeBatches = 0
    internal val batchLock = Any()
    /** 已送进模型的批次；用于判断迟到的图片识别是否需要补到下一轮。 */
    internal val dispatchedBatches = LinkedHashSet<String>()

    internal fun wasBatchDispatched(turnId: String?): Boolean =
        turnId != null && synchronized(batchLock) { turnId in dispatchedBatches }
    /** 回合键 → 该轮额外的看图说明；重试时复用，不依赖全局待消费队列。 */
    internal val turnImageNotes = HashMap<String, MutableList<String>>()

    internal val pendingImageNotes = mutableListOf<String>()

    /** 把全局看图说明绑定到本次回合键；同一回合重试仍能还原第一次的完整输入。 */
    internal fun withPendingImageNotes(turnKey: String, prompt: String): String {
        val notes = synchronized(pendingImageNotes) {
            pendingImageNotes.toList().also { pendingImageNotes.clear() }
        }
        if (notes.isNotEmpty()) {
            synchronized(turnImageNotes) {
                turnImageNotes.getOrPut(turnKey) { mutableListOf() }.addAll(notes)
            }
        }
        return promptWithImageNotes(turnKey, prompt)
    }

    internal fun promptWithImageNotes(turnKey: String, prompt: String): String {
        val notes = synchronized(turnImageNotes) { turnImageNotes[turnKey]?.toList().orEmpty() }
        if (notes.isEmpty()) return prompt
        return prompt + "\n（补充：我刚发过图片或问过画面，供你理解的内容：" +
            notes.joinToString("；") + "）"
    }

    init {
        // 气泡的恢复由 ChatThread 负责；这里只把「最近一句」接着用上。
        lastUserText = thread.lastUserMessage()?.text.orEmpty()
        restoreInterruptedTurn()
        // 上下文快照为空时，从恢复出来的聊天记录补一轮，别让界面有历史而模型是空的。
        seedMemory?.invoke(thread.items.value.mapNotNull(::seedMessage))
    }

    /**
     * 上次进程在回复中途被杀：把那条用户消息标成没发出去，清掉半截的流式气泡。
     *
     * 已经收到完整回复的（哪怕只是还没来得及删标记）保持原样，不误标失败。
     */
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
    /** 角色分享的生活/景区图：左对齐，与用户照片共用气泡尺寸和看图流程。 */
    /**
     * Runs one phone task directly (debug bridge). [runId] becomes the task id and trace folder;
     * an invalid or missing one is replaced. Returns false when it could not start; the trace then
     * already holds Failed + PhoneTaskFinished for that run.
     */
    /** Overlay Stop / notification Stop / debug STOP: cooperative stop, pending prompts released. */
    fun stop() {
        if (!_busy.value) return
        val waiting = synchronized(batchLock) {
            val old = batcher
            val rowIds = old?.drainPending().orEmpty()
            // 连同正在等待模型门的 onFlush 一起取消；当前 startTurn 由 stopSignal 停止。
            old?.stop()
            batcher = null
            rowIds.forEach(pendingRows::remove)
            rowIds
        }
        // 尚未执行的后续输入不是“已停止的回复”：保留气泡并给重试，不自动发给模型。
        waiting.forEach { rowId ->
            val turnId = thread.items.value.firstOrNull { it.id == rowId }?.turnIdOfUser()
            if (turnId != null) thread.markBatchFailed(turnId)
        }
        if (waiting.isNotEmpty()) updateBusy()
        if (running.get()) {
            stopSignal.stop()
            _approval.value?.answer?.complete(ApprovalAnswer(approved = false))
            _question.value?.answer?.complete(texts.stopped)
            _status.value = texts.stopped
        } else if (waiting.isNotEmpty()) {
            // 只取消了等待中的批次：停止信号也复位，用户下一次重试不会被立即取消。
            stopSignal.reset()
        }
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

    /**
     * 导入 / 恢复前调用：停掉这一轮并丢弃内存里的消息，但**不删磁盘上的历史**。
     *
     * 导入完成后 AppGraph 会丢掉旧会话对象，下次按恢复后的文件重建，
     * 内存里的模型上下文也跟着换新，不会出现「界面有记录但回音看不见」。
     */
    internal fun discardInMemory() {
        stop()
        _approval.value = null
        _question.value = null
        _status.value = null
        lastUserText = ""
        thread.discardInMemory()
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

    /** 占住这一轮并返回持有者 token；返回 null 说明已有任务在跑。 */
    internal fun claim(): String? {
        if (!running.compareAndSet(false, true)) return null
        val owner = "turn-${ownerSequence.incrementAndGet()}"
        turnOwner.set(owner)
        turnFailureRecorded = false
        stopSignal.reset()
        _status.value = null
        updateBusy()
        return owner
    }

    internal fun releaseClaim(owner: String) {
        if (!turnOwner.compareAndSet(owner, null)) return
        running.set(false)
        updateBusy()
    }

    /**
     * 借这个会话跑一次别的窗口的回合（群聊等），和私聊、通话、主动开口共用同一个忙碌门。
     *
     * 拿不到（已有任务在跑）返回 null，调用方按「这次没说成」处理；
     * 不需要聊天行、回合标记与失败呈现，所以不进 [startTurn]。
     */
    internal suspend fun <T> exclusive(block: suspend () -> T): T? {
        val owner = claim() ?: return null
        return try {
            block()
        } finally {
            _question.value?.answer?.cancel()
            _approval.value?.answer?.cancel()
            _question.value = null
            _approval.value = null
            _status.value = null
            releaseClaim(owner)
        }
    }

    /** Starts [block] unless something is running. [runId] is pre-registered as open (debug runs). */
    internal fun launch(runId: String?, block: suspend () -> Unit): Boolean {
        val owner = claim() ?: return false
        startTurn(runId, owner = owner, block = block)
        return true
    }

    /**
     * 在已经 [claim] 过的回合里跑 [block]。
     *
     * [userRowId] 是这一轮对应的用户消息：失败且角色一句话都没说出来时，
     * 把那条标成「没发出去」，界面直接在气泡下面给重试。
     */
    internal suspend fun startTurnAndAwait(userRowId: Long, owner: String, block: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
        startTurn(null, userRowId, owner = owner, onFinished = { done.complete(Unit) }, block)
        done.await()
    }

    internal fun startTurn(
        runId: String?,
        userRowId: Long? = null,
        owner: String,
        onFinished: (() -> Unit)? = null,
        block: suspend () -> Unit,
    ) {
        turnUserRowId = userRowId
        if (runId != null) synchronized(openRuns) { openRuns += runId }
        scope.launch {
            // 先写「这一轮还没走完」：进程在回复中途被杀，下次启动才知道哪条消息没等到结果。
            if (userRowId != null) writeTurnMarker(userRowId)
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
                            // 同一批的文字/语音/表情一起标失败；旧的单条回合仍走原逻辑。
                            val batchId = turnBatchId
                            if (batchId != null) {
                                thread.markBatchFailed(batchId)
                            } else if (userRowId?.let(::markFailed) != true) {
                                val failureId = thread.nextId()
                                if (callTurnActive) markCallItem(failureId)
                                thread.add(ChatItem.Error(failureId, failure))
                            }
                        } else if (!unanswered) {
                            val failureId = thread.nextId()
                            if (callTurnActive) markCallItem(failureId)
                            thread.add(ChatItem.Error(failureId, failure))
                        }
                    }
                    _question.value?.answer?.cancel()
                    _approval.value?.answer?.cancel()
                    _question.value = null
                    _approval.value = null
                    _status.value = null
                    turnUserRowId = null
                    turnBatchId = null
                    callTurnActive = false
                    clearTurnMarker()
                    releaseClaim(owner)
                    onFinished?.invoke()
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
