package dev.lily.app.voice

/**
 * 通话的唯一状态：控制器写，界面只读。
 *
 * 以前「现在到底是来电、呼出、接通还是挂了」由界面自己从 [phase]、`active`、`missed`、
 * `message` 拼出来，控制器里也各写各的，于是出现过界面显示和实际状态不一致、
 * 挂断后按键还停在接通态。[status] 由 [CallLifecycle] 统一迁移，
 * 其余判断（是否振铃、是否接通、何时结束）都从它派生，界面不再自行推断。
 */
data class CallState(
    /** 通话生命周期；只有 [CallLifecycle] 会改它。 */
    val status: Status = Status.IDLE,
    /** 接通之后当前这一回合在做什么（听 / 想 / 说）；只用于舞台与字幕。 */
    val phase: Phase = Phase.IDLE,
    /** Which voice channel is actually carrying this call. */
    val mode: Mode = Mode.HANDSFREE,
    /** One line under the status, e.g. an error or why the real-time channel was dropped. */
    val message: String? = null,
    /** Last recognized sentence (hands-free) or input transcript (real-time). */
    val heard: String? = null,
    /** Last assistant reply, text or "(语音回复)". */
    val reply: String? = null,
    /** Wall clock of the call start, for the duration timer. */
    val startedAt: Long = 0L,
    /** When the call actually connected; 0 while ringing. Talk duration counts from here. */
    val connectedAt: Long = 0L,
    /** Ringing started at; the ringing timer counts from here. */
    val dialStartedAt: Long = 0L,
    /** Mood used for this call's ring timing. */
    val mood: AgentMood? = null,
    /** 呼叫方向：来电（角色打过来）只有接听/挂断，呼出（我拨出去）只有取消。 */
    val incoming: Boolean = false,
    /** 通话页的静音开关；只影响麦克风采集，不打断当前回合。 */
    val muted: Boolean = false,
    /** 外放状态：true 是免提，false 是听筒；跟真实音频路由一致，不是装饰。 */
    val speakerOn: Boolean = true,
    /** 「给角色看」是否正在取帧；界面据此开/关取景浮层。 */
    val watching: Boolean = false,
) {
    enum class Status {
        /** 没有通话。 */
        IDLE,
        /** 角色打过来，等我接听或拒接。 */
        INCOMING,
        /** 我拨出去，等角色接。 */
        OUTGOING,
        /** 已接通，正在建音频通道。 */
        CONNECTING,
        /** 通话中。 */
        ACTIVE,
        /** 我挂断了；界面收尾回到会话。 */
        ENDED,
        /** 没接起来（角色拒绝 / 来电超时）；界面显示未接。 */
        MISSED,
        /** 通道起不来或中途失败；界面显示原因与重试。 */
        FAILED,
    }

    enum class Phase { IDLE, CONNECTING, LISTENING, TRANSCRIBING, THINKING, SPEAKING }

    enum class Mode { REALTIME, HANDSFREE }

    /** 是否还有一通电话在场（含振铃、连接中、通话中）。 */
    val active: Boolean
        get() = status == Status.INCOMING || status == Status.OUTGOING ||
            status == Status.CONNECTING || status == Status.ACTIVE

    /** 是否在等角色接 / 等角色响。 */
    val ringing: Boolean get() = status == Status.INCOMING || status == Status.OUTGOING

    /** 来电振铃：只有这一态出现「接听」。 */
    val incomingRinging: Boolean get() = status == Status.INCOMING

    /** 已经接通（含正在建音频通道），通话页显示语音舞台。 */
    val connected: Boolean get() = status == Status.CONNECTING || status == Status.ACTIVE

    /** 角色没接起来。 */
    val missed: Boolean get() = status == Status.MISSED

    /** 计时起点：接通后按接通时刻算，振铃时按拨号时刻算。 */
    val since: Long get() = if (connectedAt > 0) connectedAt else startedAt
}

/**
 * 通话状态迁移的唯一入口。
 *
 * 来电、呼出、接通、挂断、未接、失败都只在这里改 [CallState.status]，
 * 控制器不再各处 `copy(active = …)`，界面也不再自己拼「现在算不算接通」。
 */
internal object CallLifecycle {

    /** 开始振铃：来电等角色接，呼出等角色响。 */
    fun ringing(incoming: Boolean, mode: CallState.Mode, now: Long): CallState = CallState(
        status = if (incoming) CallState.Status.INCOMING else CallState.Status.OUTGOING,
        phase = CallState.Phase.IDLE,
        mode = mode,
        incoming = incoming,
        startedAt = now,
        dialStartedAt = now,
    )

    /** 接通：记下接通时刻，进入建音频通道。 */
    fun connecting(state: CallState, at: Long): CallState = state.copy(
        status = CallState.Status.CONNECTING,
        phase = CallState.Phase.CONNECTING,
        connectedAt = at,
        message = null,
    )

    /** 音频通道已起来，真正通话中。只从「连接中/通话中」推进，挂了之后不会被迟到的事件拉回接通态。 */
    fun active(state: CallState): CallState =
        if (state.status == CallState.Status.CONNECTING || state.status == CallState.Status.ACTIVE) {
            state.copy(status = CallState.Status.ACTIVE)
        } else {
            state
        }

    /** 我挂断 / 取消：界面据此收尾。 */
    fun ended(state: CallState): CallState = state.copy(
        status = CallState.Status.ENDED,
        phase = CallState.Phase.IDLE,
        muted = false,
        watching = false,
    )

    /** 没接起来：保留原因，界面显示未接。 */
    fun missed(state: CallState, reason: String): CallState = state.copy(
        status = CallState.Status.MISSED,
        phase = CallState.Phase.IDLE,
        message = reason,
    )

    /** 通道失败：保留原因，界面显示错误与重试。 */
    fun failed(state: CallState, reason: String): CallState = state.copy(
        status = CallState.Status.FAILED,
        phase = CallState.Phase.IDLE,
        message = reason,
    )
}
