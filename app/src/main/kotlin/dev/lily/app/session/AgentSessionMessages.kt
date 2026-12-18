package dev.lily.app.session

import dev.lily.app.session.ChatItem

/** 图片与转发消息的落盘入口：只改聊天行，不触发模型回合。 */
fun AgentSession.postAssistantImage(file: String) {
    if (file.isBlank()) return
    thread.add(ChatItem.AssistantImage(thread.nextId(), file))
}

/** 实时通话里的发图结果：同步给后续文字对话，不让下一轮以为没发过或重复发送。 */
fun AgentSession.noteImageSendReceipt(result: String, sent: Boolean) {
    val status = if (sent) {
        "send_image status=sent；通话中图片已真实生成并插入聊天。除非用户再次明确要求，不要重复发送。回执：$result"
    } else {
        "send_image status=failed；通话中图片没有发送成功，不得声称已经发图。回执：$result"
    }
    runCatching { rememberToolStatus?.invoke(status) }
}

/** 本地发送的照片：立即上屏并入队；返回 rowId 供视觉识别后回填。 */
fun AgentSession.postImage(file: String, quote: ChatItem.Quote? = null): Long? {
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

fun AgentSession.imageRowId(path: String): Long? = thread.items.value.lastOrNull {
    it is ChatItem.UserImage && it.file == path
}?.id

/** 视觉模型识别完成（或失败）后更新对应图片行；失败传空串，避免批次无限等待。 */
fun AgentSession.updateImageDescription(rowId: Long?, description: String?) {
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
    // 作为一次只消费的画面补充排到下一轮，不让回音对一张其实看过的图继续说没看清。
    if (line.isNotBlank() && item.description.isNullOrBlank()) {
        val turnId = item.turnId
        val alreadySent = turnId != null && synchronized(batchLock) { turnId in dispatchedBatches }
        if (alreadySent) noteImageContext(line)
    }
}

/** 看图问答等不对应某张新图片的场景：保留下一条文字的补充语境。 */
fun AgentSession.noteImageContext(description: String) {
    val note = description.trim()
    if (note.isBlank()) return
    pendingImageNotes += note
    while (pendingImageNotes.size > 4) pendingImageNotes.removeAt(0)
}


/** 删除一行（看图页的「删除」）；不存在的 id 忽略。 */
fun AgentSession.removeItem(id: Long) {
    thread.remove(id)
}
