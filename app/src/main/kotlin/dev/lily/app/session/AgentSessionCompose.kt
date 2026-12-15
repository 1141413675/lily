package dev.lily.app.session

import dev.lily.app.MessageSource
import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel

/** 主动开口、表情发送与重试：把消息落进聊天并绑定本轮。 */
fun AgentSession.postAssistant(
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
 * 返回 [AgentSession.Submit.NotConfigured] 时表情仍然落进聊天并标成没发出去，界面给重试入口，
 * 不能假装已经发出去了。
 */
fun AgentSession.sendSticker(info: UserStickerInfo, quote: ChatItem.Quote? = null): AgentSession.Submit {
    if (info.file.isBlank()) return AgentSession.Submit.Empty
    val prompt = stickerPrompt(info.name, info.tags)
    val pending = _question.value
    if (pending != null && pending.answer.complete(prompt)) {
        addUserSticker(info, failed = false, quote = quote)
        return AgentSession.Submit.Answered
    }
    val agent = runCatching { agent() }.getOrNull()
    if (agent == null) {
        addUserSticker(info, failed = true, quote = quote)
        return AgentSession.Submit.NotConfigured
    }
    val rowId = addUserSticker(info, failed = false, quote = quote)
    val turnId = enqueueInput(listOf(rowId)) ?: return AgentSession.Submit.NotConfigured
    setTurnId(rowId, turnId)
    return AgentSession.Submit.Started(rowId, turnId)
}

/** 重发一条没送出去的表情；沿用原气泡，不新加一条。 */
fun AgentSession.retrySticker(id: Long): Boolean {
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

private fun AgentSession.addUserSticker(info: UserStickerInfo, failed: Boolean, quote: ChatItem.Quote? = null): Long {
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
