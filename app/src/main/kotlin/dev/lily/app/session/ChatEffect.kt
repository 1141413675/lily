package dev.lily.app.session

/**
 * 聊天彩蛋：一次放完就收，不落盘、不占消息位。
 *
 * 用户 side 靠固定短句触发（发「小星星」），角色 side 靠回复里的 `[[effect:stars]]`。
 * 两边都只是让聊天页放一次全屏动效，所以谁发都一样看得见。
 */
enum class ChatEffect {
    BALLOONS,
    CONFETTI,
    HEARTS,
    STARS,
}

object ChatEffects {
    /** 只有整句就是这些词才触发，避免普通句子里的「星星」也满屏撒。 */
    private val keywords = mapOf(
        "小星星" to ChatEffect.STARS,
        "星星" to ChatEffect.STARS,
        "生日快乐" to ChatEffect.BALLOONS,
        "恭喜" to ChatEffect.CONFETTI,
        "想你" to ChatEffect.HEARTS,
    )

    fun forMessage(text: String): ChatEffect? {
        val line = text.trim().trimEnd('。', '！', '!', '～', '~', '）', ')')
        return keywords[line]
    }

    /** `[[effect:stars]]` 里的名字；大小写不敏感。 */
    fun fromMarker(name: String): ChatEffect? =
        ChatEffect.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
}
