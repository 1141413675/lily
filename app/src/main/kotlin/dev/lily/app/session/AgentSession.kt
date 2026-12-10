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

/** Texts the session adds to the chat itself; resolved from resources by the app. */
data class SessionTexts(
    val notConfigured: String = "还没有配置模型。",
    val busy: String = "已有任务在运行。",
    val stopped: String = "已停止",
    val approvedOnce: (String) -> String = { "已允许：$it" },
    val approvedTask: (String) -> String = { "本次任务都允许：$it" },
    val denied: (String) -> String = { "已拒绝：$it" },
    /** 进程在回复中途被杀：文本消息会给重试入口，语音/图片这类没有重试的退回一句提示。 */
    val interrupted: String = "上次的回复中断了，请再发一次。",
)

/** 用户从表情库发出的一个表情：名字与标签会写成模型能接住的一句话。 */
data class UserStickerInfo(
    val id: String?,
    val file: String,
    val name: String,
    val tags: List<String> = emptyList(),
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
    private val rememberAssistant: ((String) -> Unit)? = null,
    /** 通话等非聊天回合产生的工具状态：只写模型上下文，不增加聊天气泡。 */
    private val rememberToolStatus: ((String) -> Unit)? = null,
) : UserChannel, ApprovalGateway {

    private val running = AtomicBoolean(false)
    /** 实际持有运行门的回合；释放时校验 token，避免旧回合误清新回合。 */
    private val turnOwner = java.util.concurrent.atomic.AtomicReference<String?>(null)
    private val ownerSequence = java.util.concurrent.atomic.AtomicLong(0)

    /** 消息线程：列表、id、落盘防抖与增删改撤回表情都在这里，和群聊共用。 */
    private val thread = ChatThread(scope, historyFile, MAX_ITEMS) { _callItemIds.value }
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
    private val turnMarker = historyFile?.let { File(it.parentFile, "${it.name}.turn") }
    /** 当前执行批次的 turnId；失败时整批标记，而不是只标第一条。 */
    @Volatile private var turnBatchId: String? = null

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /** 模型正在执行回合；等待合批的 1.5 秒不算“正在回复”，不能把发送键变成停止键。 */
    private val _answering = MutableStateFlow(false)
    internal val answering: StateFlow<Boolean> = _answering.asStateFlow()

    /** 已上屏但还没开始执行的输入；主动开口与调试任务仍应避开这段时间。 */
    private val _inputPending = MutableStateFlow(false)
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
                    thread.add(ChatItem.Error(failureId, phoneFailureText(kind, event.steps, reason)))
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

    private fun logUtterance(role: String, text: String, source: MessageSource? = null) {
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
    private fun turnKey(userRowId: Long): String = "u:$userRowId"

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
    fun retry(id: Long): Boolean {
        val target = thread.items.value.firstOrNull { it.id == id } ?: return false
        // 转写失败由 VoiceMessages 复用原录音重新识别，不能把失败提示当成用户正文发给模型。
        if (target is ChatItem.UserVoice && target.transcriptionError != null && !target.failed) return false
        val failed = when (target) {
            is ChatItem.User -> target.failed && !target.recalled
            is ChatItem.UserVoice -> target.failed || target.transcriptionError != null
            is ChatItem.UserSticker -> target.failed
            is ChatItem.UserImage -> target.failed
            else -> false
        }
        if (!failed || running.get()) return false
        val agent = runCatching { agent() }.getOrNull() ?: return false
        val batchId = target.turnIdOfUser()
        if (batchId != null) {
            val rows = thread.batchRows(batchId)
            val prompt = buildBatchPrompt(rows)
            if (prompt.isBlank() || pendingRows.isNotEmpty()) return false
            val owner = claim() ?: return false
            thread.clearBatchFailed(batchId)
            turnBatchId = batchId
            val finalPrompt = promptWithImageNotes(batchId, prompt)
            startTurn(null, userRowId = rows.firstOrNull()?.id ?: id, owner = owner) {
                runCatching { agent.forgetTurn(batchId, finalPrompt) }
                agent.retryTurn(batchId, finalPrompt, listener, stopSignal)
            }
            return true
        }
        if (target !is ChatItem.User) return false
        val owner = claim() ?: return false
        thread.clearFailed(id)
        // 旧的单条消息：回合键保持 u:<rowId>，与升级前的副作用记录兼容。
        val legacyKey = turnKey(id)
        startTurn(null, userRowId = id, owner = owner) {
            runCatching { agent.forgetTurn(legacyKey, target.text) }
            agent.retryTurn(legacyKey, target.text, listener, stopSignal)
        }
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
        // 最后一段可能是表情/语音/图片；重新生成要找它所属批次里最早的文字行，
        // 否则会把同批多条误判为“最后一条 User”，只重建其中一句。
        val lastInputIndex = items.indexOfLast {
            when (it) {
                is ChatItem.User -> !it.recalled
                is ChatItem.UserSticker, is ChatItem.UserImage, is ChatItem.UserVoice -> true
                else -> false
            }
        }
        if (lastInputIndex < 0) return false
        val lastInput = items[lastInputIndex]
        val batchId = lastInput.turnIdOfUser()
        val batchRows = if (batchId != null) items.filter { it.turnIdOfUser() == batchId } else emptyList()
        val userIndex = if (batchId != null) {
            // 回复一定在整批最后一个输入行之后；用它查找，末尾是图片/表情也不会漏。
            items.indexOfLast { it.id == batchRows.lastOrNull()?.id }
        } else {
            items.indexOfLast { it is ChatItem.User && !it.recalled }
        }
        if (userIndex < 0) return false
        val legacyUser = if (batchId == null) items[userIndex] as? ChatItem.User ?: return false else null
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
        val turnKey = batchId ?: turnKey(legacyUser!!.id)
        val batchPrompt = if (batchId != null) {
            buildBatchPrompt(batchRows)
        } else {
            legacyUser!!.text
        }
        // 先占住回合再删：占不到（比如手机任务在跑）就原样返回，回复不能先被删掉。
        val owner = claim() ?: return false
        thread.update { list ->
            list.filterIndexed { index, item ->
                if (index == replyIndex) return@filterIndexed false
                // 顺带去掉这一轮之后的错误提示。
                if (index > userIndex && item is ChatItem.Error) return@filterIndexed false
                true
            }
        }
        // 上一轮也从模型的上下文里去掉；批次重试仍用原批次键和完整多段文本。
        val finalPrompt = promptWithImageNotes(turnKey, batchPrompt)
        runCatching { agent.forgetTurn(turnKey, finalPrompt) }
        turnBatchId = batchId
        startTurn(null, userRowId = batchRows.firstOrNull()?.id ?: legacyUser!!.id, owner = owner) {
            agent.retryTurn(turnKey, finalPrompt, listener, stopSignal)
        }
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
        val turnId = target.turnId
        val remainingPrompt = turnId?.let { buildBatchPrompt(thread.batchRows(it)) }.orEmpty()
        try {
            // 批次在模型里是一整条用户消息：撤回其中一段后，用剩余批次文本替换它；
            // 整批撤空才删除这一轮。旧的单条消息仍按原话删除。
            onRecall?.invoke(target.text, turnId, remainingPrompt)
        } catch (e: Exception) {
            // 撤回提示必须留下，上下文剔除失败不影响界面。
        }
    }

    /** 撤回后的清理钩子：旧单条删原话；批次按 turnId 替换/删除整段模型输入。 */
    @Volatile
    var onRecall: ((oldText: String, turnId: String?, remainingPrompt: String) -> Unit)? = null

    /** 最近一条用户文本；生活分享按上下文挑图时用它。 */
    @Volatile
    private var lastUserText: String = ""

    /**
     * 还没告诉模型的画面。
     *
     * 用户发图时视觉模型先读一遍；如果角色正忙（或模型还没配好）就先攒着，
     * 下一句开口前一起带上——不然角色下一轮会看不见这张图。
     */
    /** 等待语音/图片就绪与串行执行的输入批次；与模型运行门分离。 */
    private var batcher: ConversationBatcher? = null
    private val pendingRows = LinkedHashSet<Long>()
    private var activeBatches = 0
    private val batchLock = Any()
    /** 已送进模型的批次；用于判断迟到的图片识别是否需要补到下一轮。 */
    private val dispatchedBatches = LinkedHashSet<String>()

    internal fun wasBatchDispatched(turnId: String?): Boolean =
        turnId != null && synchronized(batchLock) { turnId in dispatchedBatches }
    /** 回合键 → 该轮额外的看图说明；重试时复用，不依赖全局待消费队列。 */
    private val turnImageNotes = HashMap<String, MutableList<String>>()

    private fun enqueueInput(rowIds: List<Long>, ready: () -> Boolean = { true }): String? {
        if (rowIds.isEmpty()) return null
        return synchronized(batchLock) {
            val current = batcher ?: ConversationBatcher(scope = scope, onFlush = ::flushBatch)
                .also { batcher = it }
            pendingRows += rowIds
            updateBusy()
            var key: String? = null
            rowIds.forEach { key = current.enqueue(it, ready) }
            key
        }
    }

    private suspend fun flushBatch(batch: ConversationBatcher.Batch) {
        var rowIds = batch.rowIds
        var becameActive = false
        var claimed = false
        try {
            // 外部手机任务、通话回合可能正占着运行门。批次已经脱离 debounce，
            // 不能在这里直接丢掉：等它结束后重新取行、重新组装，再进入同一个回合。
            while (true) {
                val rows = thread.batchRows(batch.key).ifEmpty {
                    thread.items.value.filter { it.id in rowIds }
                }
                rowIds = rows.map { it.id }.ifEmpty { rowIds }
                val prompt = buildBatchPrompt(rows)
                val firstRowId = rows.minOfOrNull { it.id } ?: rowIds.first()
                if (prompt.isBlank()) return
                if (!becameActive) {
                    beginBatch(rowIds)
                    becameActive = true
                }
                val owner = claim()
                if (owner != null) {
                    claimed = true
                    turnBatchId = batch.key
                    synchronized(batchLock) {
                        dispatchedBatches += batch.key
                        while (dispatchedBatches.size > 20) dispatchedBatches.remove(dispatchedBatches.first())
                    }
                    val finalPrompt = withPendingImageNotes(batch.key, prompt)
                    try {
                        startTurnAndAwait(firstRowId, owner) {
                            agent()?.handleTurn(batch.key, finalPrompt, listener, stopSignal)
                                ?: throw IllegalStateException(texts.notConfigured)
                        }
                    } finally {
                        finishBatch(rowIds)
                        becameActive = false
                    }
                    return
                }
                // 没抢到门：继续算作 active，等待期间不会被当成空闲或重复执行。
                delay(50)
            }
        } catch (e: CancellationException) {
            // stop() 会取消等待运行门的调度协程；还没进入模型的输入必须保留重试入口。
            if (!claimed) thread.markBatchFailed(batch.key)
            throw e
        } finally {
            if (becameActive) finishBatch(rowIds)
        }
    }

    private fun beginBatch(rowIds: List<Long>) = synchronized(batchLock) {
        pendingRows.removeAll(rowIds.toSet())
        activeBatches++
        updateBusy()
    }

    private fun finishBatch(rowIds: List<Long>) = synchronized(batchLock) {
        pendingRows.removeAll(rowIds.toSet())
        activeBatches = (activeBatches - 1).coerceAtLeast(0)
        updateBusy()
    }

    private fun updateBusy() {
        val waiting = synchronized(batchLock) { pendingRows.isNotEmpty() || activeBatches > 0 }
        val answering = running.get()
        _answering.value = answering
        _inputPending.value = waiting
        _busy.value = waiting || answering
    }

    private fun setTurnId(rowId: Long, turnId: String) {
        val item = thread.items.value.firstOrNull { it.id == rowId } ?: return
        val updated = when (item) {
            is ChatItem.User -> item.copy(turnId = turnId)
            is ChatItem.UserVoice -> item.copy(turnId = turnId)
            is ChatItem.UserSticker -> item.copy(turnId = turnId)
            is ChatItem.UserImage -> item.copy(turnId = turnId)
            else -> null
        }
        if (updated != null) thread.replace(rowId, updated)
    }

    /** 多条按发送顺序编号；每条保留自己的引用。单条文本保持原样。 */
    private fun buildBatchPrompt(rows: List<ChatItem>): String {
        val segments = rows.sortedBy { it.id }.mapNotNull { item ->
            when (item) {
                is ChatItem.User -> if (item.recalled || item.text.isBlank()) null else {
                    item.text.trim() + quoteLine(item.quote)
                }
                is ChatItem.UserVoice -> {
                    val text = item.transcript.trim().ifEmpty {
                        if (item.transcriptionError != null) "语音转写失败，没有识别出内容" else "语音尚未转写清楚"
                    }
                    text + quoteLine(item.quote)
                }
                is ChatItem.UserSticker -> item.promptText() + quoteLine(item.quote)
                is ChatItem.UserImage -> {
                    val description = item.description?.trim().orEmpty()
                    "（我发了一张图片，画面内容：${description.ifEmpty { "图片尚未识别清楚，请如实说明没看清" }}）" +
                        quoteLine(item.quote)
                }
                else -> null
            }
        }.filter { it.isNotBlank() }
        return if (segments.size <= 1) {
            segments.singleOrNull().orEmpty()
        } else {
            buildString {
                append("以下是我连续发送的几段消息，请把它们当成同一句话的不同部分，理解完整意思后统一回复，不要逐条机械回复：\n")
                segments.forEachIndexed { index, text ->
                    append(index + 1).append(". ").append(text)
                    if (index != segments.lastIndex) append('\n')
                }
            }
        }
    }

    private fun quoteLine(quote: ChatItem.Quote?): String =
        if (quote == null) "" else "\n（这一段回复引用：${quote.text}）"

    private val pendingImageNotes = mutableListOf<String>()

    /** 把全局看图说明绑定到本次回合键；同一回合重试仍能还原第一次的完整输入。 */
    private fun withPendingImageNotes(turnKey: String, prompt: String): String {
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

    private fun promptWithImageNotes(turnKey: String, prompt: String): String {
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

    /** 恢复历史时只取真正进过模型上下文的那几类行；过程行、撤回、半截回复都不算。 */
    private fun seedMessage(item: ChatItem): dev.lily.api.ChatMessage? = when (item) {
        is ChatItem.User -> if (item.recalled || item.text.isBlank()) null else dev.lily.api.ChatMessage.user(item.text)
        is ChatItem.Assistant ->
            if (item.streaming || item.source != MessageSource.REPLY || item.text.isBlank()) null
            else dev.lily.api.ChatMessage.assistant(item.text)
        // 用户发的表情也是一句话：重启后上下文里不能只剩一个本地文件路径。
        is ChatItem.UserSticker -> dev.lily.api.ChatMessage.user(item.promptText())
        is ChatItem.UserVoice -> item.transcript.takeIf { it.isNotBlank() }?.let(dev.lily.api.ChatMessage::user)
        is ChatItem.UserImage -> item.description?.takeIf { it.isNotBlank() }?.let {
            dev.lily.api.ChatMessage.user("（我发了一张图片，画面内容：$it）")
        }
        else -> null
    }

    /**
     * 上次进程在回复中途被杀：把那条用户消息标成没发出去，清掉半截的流式气泡。
     *
     * 已经收到完整回复的（哪怕只是还没来得及删标记）保持原样，不误标失败。
     */
    private fun restoreInterruptedTurn() {
        val file = turnMarker ?: return
        if (!file.isFile) return
        val userRowId = runCatching { file.readText().trim().toLongOrNull() }.getOrNull()
        runCatching { file.delete() }
        if (userRowId == null) return
        val completed = thread.items.value.any { item ->
            item.id > userRowId && when (item) {
                is ChatItem.Assistant -> !item.streaming && item.source == MessageSource.REPLY
                is ChatItem.AssistantVoice, is ChatItem.AssistantImage, is ChatItem.AssistantSticker -> true
                else -> false
            }
        }
        if (completed) return
        // 半截的逐字行没有保留价值：留着会像一句已经说完的话。
        thread.update { list -> list.filterNot { it is ChatItem.Assistant && it.streaming && it.id > userRowId } }
        // 语音/图片气泡没有重试入口，标不上失败就退回一行提示，别让这一轮凭空消失。
        val interruptedTurnId = thread.items.value.firstOrNull { it.id == userRowId }?.turnIdOfUser()
        if (interruptedTurnId != null) {
            thread.markBatchFailed(interruptedTurnId)
        } else if (!thread.markFailed(userRowId)) {
            thread.add(ChatItem.Error(thread.nextId(), texts.interrupted))
        }
    }

    private fun writeTurnMarker(userRowId: Long) {
        turnMarker?.let { AtomicFile.write(it, userRowId.toString()) }
    }

    private fun clearTurnMarker() {
        turnMarker?.let { runCatching { it.delete() } }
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
        // 下一轮模型要看得见自己刚说的这句，否则主动开口会像没发生过一样重复。
        runCatching { rememberAssistant?.invoke(message) }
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

    /**
     * 用户发来一个表情：和说一句话一样占一个回合，角色要看见名字与情绪标签再接着聊。
     *
     * 返回 [Submit.NotConfigured] 时表情仍然落进聊天并标成没发出去，界面给重试入口，
     * 不能假装已经发出去了。
     */
    fun sendSticker(info: UserStickerInfo, quote: ChatItem.Quote? = null): Submit {
        if (info.file.isBlank()) return Submit.Empty
        val prompt = stickerPrompt(info.name, info.tags)
        val pending = _question.value
        if (pending != null && pending.answer.complete(prompt)) {
            addUserSticker(info, failed = false, quote = quote)
            return Submit.Answered
        }
        val agent = runCatching { agent() }.getOrNull()
        if (agent == null) {
            addUserSticker(info, failed = true, quote = quote)
            return Submit.NotConfigured
        }
        val rowId = addUserSticker(info, failed = false, quote = quote)
        val turnId = enqueueInput(listOf(rowId)) ?: return Submit.NotConfigured
        setTurnId(rowId, turnId)
        return Submit.Started(rowId, turnId)
    }

    /** 重发一条没送出去的表情；沿用原气泡，不新加一条。 */
    fun retrySticker(id: Long): Boolean {
        val target = thread.items.value.firstOrNull { it is ChatItem.UserSticker && it.id == id }
            as? ChatItem.UserSticker ?: return false
        if (!target.failed || running.get()) return false
        val agent = runCatching { agent() }.getOrNull() ?: return false
        target.turnId?.let { return retry(id) }
        val owner = claim() ?: return false
        thread.clearFailed(id)
        val prompt = target.promptText()
        startTurn(null, userRowId = id, owner = owner) {
            runCatching { agent.forgetTurn(turnKey(id), prompt) }
            agent.retryTurn(turnKey(id), prompt, listener, stopSignal)
        }
        return true
    }

    private fun addUserSticker(info: UserStickerInfo, failed: Boolean, quote: ChatItem.Quote? = null): Long {
        val prompt = stickerPrompt(info.name, info.tags)
        lastUserText = prompt
        val id = thread.nextId()
        thread.add(
            ChatItem.UserSticker(
                id = id,
                file = info.file,
                stickerId = info.id,
                name = info.name,
                tags = info.tags,
                failed = failed,
                quote = quote,
            ),
        )
        logUtterance("user", prompt)
        heart?.onUserMessage(prompt)
        return id
    }

    /** 角色分享的生活/景区图：左对齐，与用户照片共用气泡尺寸和看图流程。 */
    fun postAssistantImage(file: String) {
        if (file.isBlank()) return
        thread.add(ChatItem.AssistantImage(thread.nextId(), file))
    }

    /** 实时通话里的发图结果：同步给后续文字对话，不让下一轮以为没发过或重复发送。 */
    fun noteImageSendReceipt(result: String, sent: Boolean) {
        val status = if (sent) {
            "send_image status=sent；通话中图片已真实生成并插入聊天。除非用户再次明确要求，不要重复发送。回执：$result"
        } else {
            "send_image status=failed；通话中图片没有发送成功，不得声称已经发图。回执：$result"
        }
        runCatching { rememberToolStatus?.invoke(status) }
    }

    /** 本地发送的照片：立即上屏并入队；返回 rowId 供视觉识别后回填。 */
    fun postImage(file: String, quote: ChatItem.Quote? = null): Long? {
        if (file.isBlank()) return null
        val rowId = thread.nextId()
        thread.add(ChatItem.UserImage(rowId, file, quote = quote))
        val turnId = enqueueInput(listOf(rowId)) {
            val row = thread.items.value.firstOrNull { it.id == rowId } as? ChatItem.UserImage
            // description 为 null 表示仍在识别；空串是失败后的明确占位。
            row?.description != null
        }
        if (turnId != null) setTurnId(rowId, turnId)
        return rowId
    }

    fun imageRowId(path: String): Long? = thread.items.value.lastOrNull {
        it is ChatItem.UserImage && it.file == path
    }?.id

    /** 视觉模型识别完成（或失败）后更新对应图片行；失败传空串，避免批次无限等待。 */
    fun updateImageDescription(rowId: Long?, description: String?) {
        if (rowId == null) {
            // 兼容旧调用：没有 rowId 时只作为下一条文字的补充语境。
            description?.trim()?.takeIf { it.isNotBlank() }?.let {
                pendingImageNotes += it
                while (pendingImageNotes.size > 4) pendingImageNotes.removeAt(0)
            }
            return
        }
        val item = thread.items.value.firstOrNull { it.id == rowId } as? ChatItem.UserImage ?: return
        val line = description?.trim().orEmpty()
        thread.replace(rowId, item.copy(description = line))
        // 批次已经把“未识别清楚”送进模型后，识别结果才回来：
        // 作为一次只消费的画面补充排到下一轮，不让她对一张其实看过的图继续说没看清。
        if (line.isNotBlank() && item.description.isNullOrBlank()) {
            val turnId = item.turnId
            val alreadySent = turnId != null && synchronized(batchLock) { turnId in dispatchedBatches }
            if (alreadySent) noteImageContext(line)
        }
    }

    /** 看图问答等不对应某张新图片的场景：保留下一条文字的补充语境。 */
    fun noteImageContext(description: String) {
        val note = description.trim()
        if (note.isBlank()) return
        pendingImageNotes += note
        while (pendingImageNotes.size > 4) pendingImageNotes.removeAt(0)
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
     * 内存里的模型上下文也跟着换新，不会出现「界面有记录但她看不见」。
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
    private fun claim(): String? {
        if (!running.compareAndSet(false, true)) return null
        val owner = "turn-${ownerSequence.incrementAndGet()}"
        turnOwner.set(owner)
        turnFailureRecorded = false
        stopSignal.reset()
        _status.value = null
        updateBusy()
        return owner
    }

    private fun releaseClaim(owner: String) {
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
    private fun launch(runId: String?, block: suspend () -> Unit): Boolean {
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
    private suspend fun startTurnAndAwait(userRowId: Long, owner: String, block: suspend () -> Unit) {
        val done = CompletableDeferred<Unit>()
        startTurn(null, userRowId, owner = owner, onFinished = { done.complete(Unit) }, block)
        done.await()
    }

    private fun startTurn(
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
