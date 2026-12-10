package dev.lily.api

/** Events streamed from the agent to the UI and the trace. */
sealed class AgentEvent {
    abstract val taskId: String

    /**
     * Assistant text for the chat.
     *
     * [final] 为 false 表示这是工具轮里「先说一句再动手」的过程文字，不是这一轮给用户的正式回复：
     * 界面可以把它当过程展示，但不应朗读、不应写进对话历史。
     */
    data class Reply(override val taskId: String, val text: String, val final: Boolean = true) : AgentEvent()

    /** A short, non-fatal note for the chat (for example "这句被模型拦了"). */
    data class Notice(override val taskId: String, val text: String) : AgentEvent()

    data class SkillChosen(override val taskId: String, val skillName: String) : AgentEvent()

    data class PhoneTaskStarted(override val taskId: String, val goal: String, val skillName: String?) : AgentEvent()

    data class StepPlanned(override val taskId: String, val stepIndex: Int, val action: Action) : AgentEvent()

    data class StepExecuted(override val taskId: String, val stepIndex: Int, val action: Action, val result: ActionResult) : AgentEvent()

    data class StepBlocked(override val taskId: String, val stepIndex: Int, val action: Action, val decision: Decision) : AgentEvent()

    /** The loop paused for the user: a question or a takeover (login, captcha, secure page). */
    data class NeedsUser(override val taskId: String, val question: String, val takeover: Boolean) : AgentEvent()

    data class MemoryUpdated(override val taskId: String, val permalink: String) : AgentEvent()

    /** A [ToolProvider] tool (for example an MCP server) ran; [summary] is short and never contains secrets. */
    data class ToolCalled(override val taskId: String, val tool: String, val ok: Boolean, val summary: String) : AgentEvent()

    data class PhoneTaskFinished(override val taskId: String, val success: Boolean, val summary: String, val steps: Int) : AgentEvent()

    data class Failed(override val taskId: String, val message: String) : AgentEvent()
}

fun interface AgentListener {
    fun onEvent(event: AgentEvent)

    /**
     * 真流式增量：同一轮的累计文本（不是单块增量），界面按它原地更新一行。
     *
     * 默认空实现，旧的 lambda 监听器（CLI、群聊、web）不用改；
     * 聊天页的会话层覆写它来逐字显示。
     */
    fun onDelta(taskId: String, text: String) {}
}

/** Answers [Action.AskUser] questions; the app routes this to the chat input. */
fun interface UserChannel {
    suspend fun ask(taskId: String, question: String, takeover: Boolean): String
}

data class AgentConfig(
    val maxSteps: Int = 30,
    /** The same screen this many times in a row after acting counts as stuck. */
    val stuckRepeats: Int = 3,
    /** How many earlier steps are replayed to the operator model as text. */
    val historyWindow: Int = 8,
    /** Max nodes of the accessibility tree sent per step. */
    val maxNodes: Int = 120,
    /** Write a "how to" note into memory after a successful phone task. */
    val learnFromSuccess: Boolean = true,
    /** Platform notes appended to the operator system prompt, e.g. how back and launch work on iOS. */
    val operatorNotes: String = "",
    /** Offer `phone_task` to the chat model. Off where there is no phone to operate, e.g. the web version. */
    val phoneTasks: Boolean = true,
    /** 闲聊的思考强度：默认关掉，省时省钱；复杂任务再调高。 */
    val chatThinking: ThinkingEffort = ThinkingEffort.OFF,
    /** 操作手机（读屏、点按钮）属于复杂任务，默认开高。 */
    val operatorThinking: ThinkingEffort = ThinkingEffort.HIGH,
    /** 聊天里看图（发图、通话镜头）的精细度：默认只看大意，省 token。 */
    val chatImageDetail: ImageDetail = ImageDetail.LOW,
    /** 读屏截图要看清小字，默认高精细度。 */
    val operatorImageDetail: ImageDetail = ImageDetail.HIGH,
)

/** Cooperative cancellation from the overlay's Stop button. */
interface StopSignal {
    val stopped: Boolean
}

interface Agent {
    /** Handles one chat turn: replies, memory tools, or a phone task. Suspends until the turn is done. */
    suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal)

    /**
     * 重试同一句话：语义与 [handle] 相同，但已经成功执行过的副作用（发图、发动态、手机任务）
     * 不应在这个回合里再做一遍。默认退化成 [handle]，没有回合记忆的实现不用改。
     */
    suspend fun handleRetry(userMessage: String, listener: AgentListener, stop: StopSignal) =
        handle(userMessage, listener, stop)

    /**
     * 带稳定回合键的一轮对话。
     *
     * [turnKey] 通常是那条用户消息在聊天记录里的 id：重试/重新生成用同一个键，
     * 历史与副作用都能按它对齐，不依赖用户正文（可能被图片备注改写过）。
     * 不关心回合记忆的实现可以只实现 [handle]，它默认退回无键版本。
     */
    suspend fun handleTurn(turnKey: String, userMessage: String, listener: AgentListener, stop: StopSignal) =
        handle(userMessage, listener, stop)

    /** 带回合键的重试；默认退回 [handleRetry]。 */
    suspend fun retryTurn(turnKey: String, userMessage: String, listener: AgentListener, stop: StopSignal) =
        handleRetry(userMessage, listener, stop)

    /** 按回合键删掉上一轮；默认退回按用户正文删。 */
    suspend fun forgetTurn(turnKey: String, userMessage: String) = forgetTurn(userMessage)

    /** Runs one phone task directly (used by the developer CLI and skill tests). */
    suspend fun runPhoneTask(goal: String, skillName: String?, listener: AgentListener, stop: StopSignal): AgentEvent.PhoneTaskFinished

    /**
     * 把上一轮从对话历史里删掉：用户那句话与角色紧接着的回复一起删。
     *
     * 「重新生成」用它——否则同一句话再问一次时，模型会同时看到旧回复和新回复，
     * 容易顺着旧答案往下写，就不是"重新生成"了。
     */
    suspend fun forgetTurn(userMessage: String)

    /**
     * 记下用户对某条消息的反应（例如贴了一个表情），下一轮对话会带上。
     *
     * 不触发回复，也不算一轮对话；不需要这个能力的实现可以不管。
     */
    suspend fun noteReaction(note: String) {}
}
