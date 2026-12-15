package dev.lily.app.voice

import dev.lily.app.session.noteImageSendReceipt
import android.content.Context
import android.content.Intent
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.lily.app.R
import dev.lily.app.chat.Emoji
import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.persona.PersonaPrompt
import dev.lily.app.relationship.RelationshipStore
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.settings.AsrSettings
import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.session.AgentSession
import dev.lily.app.session.CallOutcome
import dev.lily.app.session.ChatItem
import dev.lily.app.text.TextPolicy
import dev.lily.app.vision.StillFrameSource
import dev.lily.app.vision.VisionDescriber
import dev.lily.app.vision.VisionWatcher
import dev.lily.app.vision.WatchResult
import dev.lily.api.ModelRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.time.ZoneId
import kotlin.random.Random

internal sealed interface CallReply {
    data class Text(val text: String) : CallReply
    /** [spokenText] 是这条语音实际朗读的文本，用于自回声比对；可能为空。 */
    data class Voice(val file: String, val spokenText: String?) : CallReply
    data class Failed(val text: String) : CallReply
}

/**
 * 通话回合的等待规则。
 *
 * 聊天层会先插入 `file=""` 的语音占位，再异步合成；看到占位就返回会让通话拿到空路径并静默。
 * 因此必须等同一条语音文件就绪，或它已经退回文字。独立出来便于用虚拟时间覆盖竞态。
 */
internal object CallReplyWaiter {
    suspend fun await(
        items: StateFlow<List<ChatItem>>,
        busy: StateFlow<Boolean>,
        before: Long,
        turnTimeoutMs: Long = TURN_TIMEOUT_MS,
        voiceReadyTimeoutMs: Long = VOICE_READY_TIMEOUT_MS,
    ): CallReply? {
        val finished = withTimeoutOrNull(turnTimeoutMs) {
            combine(items, busy) { rows, working -> rows to working }
                .first { (rows, working) ->
                    !working && rows.any {
                        it.id > before &&
                            (it is ChatItem.Assistant || it is ChatItem.AssistantVoice || it is ChatItem.Error)
                    }
                }
                .first
        } ?: return null
        val fresh = finished.filter { it.id > before }
        fresh.lastOrNull { it is ChatItem.Assistant && it.text.isNotBlank() }?.let {
            return CallReply.Text((it as ChatItem.Assistant).text)
        }
        fresh.lastOrNull { it is ChatItem.AssistantVoice }?.let { item ->
            val voice = item as ChatItem.AssistantVoice
            // 语音合成是异步的：空 file 只是占位，不能立刻拿去播放。
            val readyRow = if (voice.file.isBlank()) {
                withTimeoutOrNull(voiceReadyTimeoutMs) {
                    items.first { rows ->
                        val current = rows.firstOrNull { it.id == voice.id }
                        (current is ChatItem.AssistantVoice && current.file.isNotBlank()) ||
                            (current is ChatItem.Assistant && current.text.isNotBlank())
                    }.firstOrNull { it.id == voice.id }
                }
            } else {
                voice
            }
            when (readyRow) {
                is ChatItem.AssistantVoice -> if (readyRow.file.isNotBlank()) {
                    return CallReply.Voice(readyRow.file, readyRow.spokenText)
                }
                is ChatItem.Assistant -> if (readyRow.text.isNotBlank()) {
                    return CallReply.Text(readyRow.text)
                }
                else -> Unit
            }
            // 合成失败且还没来得及换回文字，或等待超时：用已有的朗读原文兜底。
            val text = voice.spokenText.orEmpty()
            if (text.isNotBlank()) return CallReply.Text(text)
        }
        fresh.lastOrNull { it is ChatItem.Error }?.let { return CallReply.Failed((it as ChatItem.Error).text) }
        return null
    }

    const val TURN_TIMEOUT_MS = 180_000L
    const val VOICE_READY_TIMEOUT_MS = 20_000L
}

/**
 * 语音通话。两条通道共用同一套界面：
 *
 * - 实时通道（[RealtimeClient]）：持续上下行音频、服务端判停、可插话；配置了实时端点时使用。
 * - 免提通道（[Recorder] + [VoiceApi]）：录音、判停、转写、提交会话、朗读回复；
 *   未配置实时端点或实时通道失败时使用。
 *
 * 两条通道都不替换 Agent、记忆、技能或 Sentinel，只把用户的话送进去、把回复读出来。
 */
