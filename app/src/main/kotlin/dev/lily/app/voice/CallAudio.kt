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

/** 通话音频路由、前台服务与实时通道的生命周期。 */
private const val TAG = "Lily"
internal fun CallController.startCallService(startedAt: Long) {
    val intent = Intent(context, CallService::class.java).putExtra(CallService.EXTRA_STARTED_AT, startedAt)
    runCatching { ContextCompat.startForegroundService(context, intent) }
        .onFailure { Log.w(TAG, "call service start failed: ${it.message}") }
}

/** 挂断/未接后撤掉服务与持续通知。 */
internal fun CallController.stopCallService() {
    runCatching { context.stopService(Intent(context, CallService::class.java)) }
}

internal fun CallController.stopChannels() {
    sounds.stopRingback()
    realtime?.stop()
    realtime = null
    cancelCapture()
    scope.launch(Dispatchers.Main) { speaker.stop() }
    exitCallAudio()
}

/** 通话接通后切 MODE_IN_COMMUNICATION；没有耳机时默认免提，结束后恢复原状。 */
internal fun CallController.enterCallAudio() {
    val manager = audio ?: return
    if (callAudioActive) return
    callAudioActive = true
    previousMode = manager.mode
    previousSpeaker = manager.isSpeakerphoneOn
    runCatching { manager.mode = AudioManager.MODE_IN_COMMUNICATION }
    val headset = hasHeadset(manager)
    // 通信模式默认走听筒；没有耳机时显式留在外放，保持原来的通话体验。
    if (!headset) runCatching { manager.isSpeakerphoneOn = true }
    // 外放才需要采集侧 AEC；听筒/耳机不打开，避免无谓的音频处理。
    recorder.setEchoCancellation(!headset)
    _state.value = _state.value.copy(speakerOn = !headset)
    Log.i(
        TAG,
        "call audio: mode=IN_COMMUNICATION speaker=${manager.isSpeakerphoneOn} headset=$headset",
    )
}

internal fun CallController.exitCallAudio() {
    val manager = audio ?: return
    if (!callAudioActive) return
    callAudioActive = false
    runCatching { manager.isSpeakerphoneOn = previousSpeaker }
    runCatching { manager.mode = previousMode }
    Log.i(TAG, "call audio: restored mode=$previousMode speaker=$previousSpeaker")
}

/** 有线/蓝牙/USB 耳机在用时不改外放开关，通信路径会自然走耳机。 */
internal fun CallController.hasHeadset(manager: AudioManager): Boolean = runCatching {
    manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type in setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_USB_HEADSET,
        )
    }
}.getOrDefault(false)

// ---------------------------------------------------------------- real-time channel

internal fun CallController.startRealtime() {
    mode = CallState.Mode.REALTIME
    _state.value = CallLifecycle.connecting(_state.value.copy(mode = CallState.Mode.REALTIME), connectedAt)
    val client = RealtimeClient(
        scope = scope,
        onPhase = ::onRealtimePhase,
        onUserText = { text ->
            // 通话字幕不显示 emoji：ASR（SenseVoice）会把情绪表情一并写进 text。
            val line = Emoji.strip(text)
            if (realtimeActive() && line.isNotBlank()) {
                _state.value = _state.value.copy(heard = line)
                noteTurn(fromMe = true, text = line)
            }
        },
        onAssistantText = { text ->
            val line = Emoji.strip(text)
            if (realtimeActive() && line.isNotBlank()) {
                _state.value = _state.value.copy(reply = line)
                noteTurn(fromMe = false, text = line)
            }
        },
        onPhoneTask = { goal -> session.submit(goal) },
        onSendImage = { description, selfie ->
            val images = chatImages()
            if (images == null) {
                "{\"status\":\"failed\",\"sent\":false,\"message\":\"当前通话没有发图能力。\"}"
            } else {
                val receipt = images.send(description, selfie)
                val result = receipt.toToolResult()
                session.noteImageSendReceipt(result, receipt.sent)
                result
            }
        },
        onFailure = ::onRealtimeFailure,
        onLevel = { _level.value = it },
        onInputSpectrum = { bytes, count ->
            // 抢话时 phase 仍是 SPEAKING，但这包麦克风数据就是用户正在插话；
            // 允许它驱动声纹，角色音频会在打断后停止上行。
            if (_state.value.phase != CallState.Phase.THINKING) publishInputPcm(bytes, count)
        },
        onOutputSpectrum = { bytes, count ->
            if (_state.value.phase == CallState.Phase.SPEAKING) publishOutputPcm(bytes, count)
        },
        selfName = settings().persona.nameOr(context.getString(R.string.app_name)),
        // 通话里也知道「此刻角色在做什么/是否已经睡了」；优先按天的日程，其次按作息推算。
        lifeContext = lifeContext,
        timeZone = {
            dev.lily.app.life.CharacterTime.zone(settings().life)
        },
    )
    realtime = client
    // 能进到这里，说明通话判定已经确认该音色被实时通道接受；原样使用，不再替换。
    val runtime = settings().runtime
    val config = runtime.realtime().copy(voice = runtime.speechVoice())
    client.start(config)
}

internal fun CallController.realtimeActive(): Boolean = _state.value.active && mode == CallState.Mode.REALTIME

internal fun CallController.onRealtimePhase(phase: RealtimeClient.Phase) {
    if (!realtimeActive()) return
    _level.value = 0f
    val next = _state.value.copy(
        phase = when (phase) {
            RealtimeClient.Phase.CONNECTING -> CallState.Phase.CONNECTING
            RealtimeClient.Phase.LISTENING -> CallState.Phase.LISTENING
            RealtimeClient.Phase.THINKING -> CallState.Phase.THINKING
            RealtimeClient.Phase.SPEAKING -> CallState.Phase.SPEAKING
        },
        message = if (phase == RealtimeClient.Phase.LISTENING) null else _state.value.message,
    )
    // 实时通道一旦开始收音/出声，才算真正接通；仍在建连就保持 CONNECTING。
    _state.value = if (phase == RealtimeClient.Phase.CONNECTING) next else CallLifecycle.active(next)
}

/** 实时连不上/鉴权失败/中途断开：退回免提，并在界面说明。 */
internal fun CallController.onRealtimeFailure(reason: String) {
    if (!realtimeActive()) return
    realtime?.stop()
    realtime = null
    startHandsfree("实时通道不可用（$reason），已切换免提。", openingLine(currentMood))
}
