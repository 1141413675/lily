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

/** 重试、编辑、重新生成、贴表情、撤回与动态观察。 */
fun AgentSession.retry(id: Long): Boolean {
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
fun AgentSession.edit(id: Long, text: String): Boolean {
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
suspend fun AgentSession.regenerate(): Boolean {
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
fun AgentSession.react(id: Long, emoji: String?) {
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
fun AgentSession.noteFeed(note: String) {
    val line = note.trim()
    if (line.isEmpty()) return
    scope.launch { runCatching { agent()?.noteReaction(line) } }
}

/** 角色那条消息（文字、图片、语音）——用户贴表情时，模型要知道。 */    internal fun isHers(item: ChatItem): Boolean =
    item is ChatItem.Assistant || item is ChatItem.AssistantImage ||
        item is ChatItem.AssistantVoice || item is ChatItem.AssistantSticker

/** 把角色的 `[[react:…]]` 贴到最后一条没被撤回的用户消息上。 */
internal fun AgentSession.applyReactionToLastUser(emoji: String) = thread.reactLastUser(emoji)

/** 撤回自己发过的一条文字消息：原位置留一行提示，并从后续上下文里剔除。 */
fun AgentSession.recall(id: Long) {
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
