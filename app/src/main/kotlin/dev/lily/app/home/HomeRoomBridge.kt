package dev.lily.app.home

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Web → Kotlin 的唯一动作协议。未知字段忽略，未知 action 拒绝。 */
@Serializable
data class HomeWebEvent(
    val protocol: Int = 1,
    val action: String,
    val instanceId: String? = null,
    val x: Float? = null,
    val y: Float? = null,
    val reason: String? = null,
    val sha256: String? = null,
    val capabilities: HomeAvatarCapabilitiesDto? = null,
    val bubbleX: Float? = null,
    val bubbleY: Float? = null,
)

@Serializable
data class HomeAvatarCapabilitiesDto(
    val idle: Boolean = false,
    val walk: Boolean = false,
    val sit: Boolean = false,
    val cheer: Boolean = false,
    val naturalStand: Boolean = false,
)

sealed interface HomeBridgeAction {
    data object Ready : HomeBridgeAction
    data class Select(val instanceId: String?) : HomeBridgeAction
    data class Move(val instanceId: String, val x: Float, val y: Float) : HomeBridgeAction
    data class Remove(val instanceId: String) : HomeBridgeAction
    data object SelectCharacter : HomeBridgeAction
    data object ReactCharacter : HomeBridgeAction
    data class Walk(val x: Float, val y: Float) : HomeBridgeAction
    data class Error(val reason: String) : HomeBridgeAction
    data class AvatarLoaded(val sha256: String, val capabilities: AvatarCapabilities) : HomeBridgeAction
    data class AvatarFailed(val sha256: String, val reason: String) : HomeBridgeAction
    data class BubbleAnchor(val bubbleX: Float, val bubbleY: Float) : HomeBridgeAction
    data object ClearBubble : HomeBridgeAction
    data class Invalid(val reason: String) : HomeBridgeAction
}

/** Compose 桥只负责把原始字符串送到这里；所有动作与 UI 共用同一分发逻辑。 */
fun dispatchHomeBridgeEvent(
    raw: String?,
    viewModel: HomeRoomViewModel,
    onReady: () -> Unit = {},
    onInvalid: (String) -> Unit = {},
    onBubbleAnchor: (Float, Float) -> Unit = { _, _ -> },
    onBubbleCleared: () -> Unit = {},
) {
    when (val action = HomeRoomBridgeParser.parse(raw)) {
        HomeBridgeAction.Ready -> onReady()
        is HomeBridgeAction.Select -> viewModel.select(action.instanceId)
        is HomeBridgeAction.Move -> {
            viewModel.select(action.instanceId)
            viewModel.moveSelectedTo(action.x, action.y)
        }
        is HomeBridgeAction.Remove -> {
            viewModel.select(action.instanceId)
            viewModel.removeSelected()
        }
        HomeBridgeAction.SelectCharacter -> viewModel.selectCharacter()
        HomeBridgeAction.ReactCharacter -> {
            viewModel.selectCharacter()
            viewModel.reactToCharacter()
        }
        is HomeBridgeAction.Walk -> viewModel.walkCharacterTo(action.x, action.y)
        is HomeBridgeAction.Error -> viewModel.reportRenderError()
        is HomeBridgeAction.AvatarLoaded -> viewModel.confirmAvatarLoaded(action.sha256, action.capabilities)
        is HomeBridgeAction.AvatarFailed -> viewModel.failAvatarScene(action.sha256, action.reason)
        is HomeBridgeAction.BubbleAnchor -> onBubbleAnchor(action.bubbleX, action.bubbleY)
        HomeBridgeAction.ClearBubble -> onBubbleCleared()
        is HomeBridgeAction.Invalid -> {
            onInvalid(action.reason)
            viewModel.reportProtocolError()
        }
    }
}

object HomeRoomBridgeParser {
    private val json = Json { ignoreUnknownKeys = true }
    const val MAX_MESSAGE_CHARS = 4_096

    fun parse(raw: String?): HomeBridgeAction {
        if (raw.isNullOrBlank() || raw.length > MAX_MESSAGE_CHARS) {
            return HomeBridgeAction.Invalid("消息为空或过长")
        }
        val event = try {
            json.decodeFromString<HomeWebEvent>(raw)
        } catch (e: Exception) {
            return HomeBridgeAction.Invalid("JSON 无效")
        }
        if (event.protocol != 1) return HomeBridgeAction.Invalid("协议版本不支持")
        return when (event.action) {
            "ready" -> HomeBridgeAction.Ready
            "select" -> HomeBridgeAction.Select(event.instanceId?.takeIf { it.length <= 128 })
            "move" -> {
                val id = event.instanceId?.takeIf { it.length in 1..128 }
                val x = event.x
                val y = event.y
                if (id == null || x == null || y == null || x !in 0f..8f || y !in 0f..8f) {
                    HomeBridgeAction.Invalid("move 参数无效")
                } else {
                    HomeBridgeAction.Move(id, x, y)
                }
            }
            "remove" -> event.instanceId?.takeIf { it.length in 1..128 }
                ?.let { HomeBridgeAction.Remove(it) }
                ?: HomeBridgeAction.Invalid("remove 缺少 id")
            "selectCharacter" -> HomeBridgeAction.SelectCharacter
            "reactCharacter" -> HomeBridgeAction.ReactCharacter
            "walk" -> {
                val x = event.x
                val y = event.y
                if (x == null || y == null || x !in 0f..8f || y !in 0f..8f) {
                    HomeBridgeAction.Invalid("walk 参数无效")
                } else {
                    HomeBridgeAction.Walk(x, y)
                }
            }
            "error" -> HomeBridgeAction.Error(event.reason.orEmpty().take(160))
            "avatarLoaded" -> {
                val hash = event.sha256?.takeIf { VrmAvatarReference.isValidHash(it) }
                val caps = event.capabilities
                if (hash == null || caps == null) {
                    HomeBridgeAction.Invalid("avatarLoaded 参数无效")
                } else {
                    HomeBridgeAction.AvatarLoaded(
                        hash,
                        AvatarCapabilities(
                            idle = caps.idle,
                            walk = caps.walk,
                            sit = caps.sit,
                            cheer = caps.cheer,
                            naturalStand = caps.naturalStand,
                        ),
                    )
                }
            }
            "avatarFailed" -> event.sha256
                ?.takeIf { VrmAvatarReference.isValidHash(it) }
                ?.let { HomeBridgeAction.AvatarFailed(it, event.reason.orEmpty().take(160)) }
                ?: HomeBridgeAction.Invalid("avatarFailed 参数无效")
            "bubbleAnchor" -> {
                val bx = event.bubbleX
                val by = event.bubbleY
                if (bx == null || by == null) HomeBridgeAction.Invalid("bubbleAnchor 缺少坐标")
                else HomeBridgeAction.BubbleAnchor(bx, by)
            }
            "clearBubble" -> HomeBridgeAction.ClearBubble
            else -> HomeBridgeAction.Invalid("未知 action")
        }
    }
}
