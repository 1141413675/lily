package dev.lily.app

/**
 * 角色这句话是从哪儿来的。
 *
 * 聊天行和梦话日志都记着它：钩子兑现时要读回「当时那一句」，
 * 而不是重新编一句像角色的话。
 */
enum class MessageSource {
    /** 回你刚说的话。 */
    REPLY,

    /** 没人问角色，角色自己开的口（定时检查、主动分享）。 */
    PROACTIVE,

    /** 追一件上次没聊完的事。 */
    FOLLOW_UP,
}
