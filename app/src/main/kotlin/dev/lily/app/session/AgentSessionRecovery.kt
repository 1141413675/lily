package dev.lily.app.session

import dev.lily.app.MessageSource
import dev.lily.app.storage.AtomicFile

/** 上一轮在回复中途被杀时的恢复与回合标记。 */
internal fun AgentSession.restoreInterruptedTurn() {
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

internal fun AgentSession.writeTurnMarker(userRowId: Long) {
    turnMarker?.let { AtomicFile.write(it, userRowId.toString()) }
}

internal fun AgentSession.clearTurnMarker() {
    turnMarker?.let { runCatching { it.delete() } }
}
