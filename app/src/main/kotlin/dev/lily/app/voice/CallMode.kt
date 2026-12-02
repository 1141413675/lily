package dev.lily.app.voice

/** 用户能理解、能选的一档通话方式。 */
enum class CallMode {
    /** 轮次模式：说完一句，角色才回应。稳、省流量。 */
    TURN,

    /** 实时模式：可以随时插话打断，更费流量与额度，依赖设备回声消除。 */
    REALTIME,
}

/** 这次通话实际走哪条链路；[fallback] 非空表示用户选了实时但没能用上，要明确告诉用户。 */
data class CallModePlan(
    val mode: CallMode,
    val fallback: String? = null,
) {
    val isFallback: Boolean get() = fallback != null
}

/**
 * 通话方式的唯一判定：选了实时但前置条件不满足时，明确给出原因并回落到轮次，
 * 而不是开着一路半双工让用户以为能插话。
 *
 * 前置条件只有两条：实时语音通道配置完整、设备支持回声消除（外放时自己的声音不会被当成用户说话）。
 */
object CallModePolicy {

    fun resolve(
        selected: CallMode,
        realtimeConfigured: Boolean,
        echoCancellationAvailable: Boolean,
    ): CallModePlan = when {
        selected == CallMode.TURN -> CallModePlan(CallMode.TURN)

        !realtimeConfigured -> CallModePlan(
            CallMode.TURN,
            "实时模式还没配置好（需要豆包实时语音的密钥），这次先用轮次模式：说完一句我才会回应。",
        )

        !echoCancellationAvailable -> CallModePlan(
            CallMode.TURN,
            "这台设备的回声消除不可用，外放插话会把自己的声音听回去，这次先用轮次模式。",
        )

        else -> CallModePlan(CallMode.REALTIME)
    }
}
