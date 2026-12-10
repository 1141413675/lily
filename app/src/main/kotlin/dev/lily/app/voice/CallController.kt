package dev.lily.app.voice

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

/** 通话状态与迁移见 [CallState]、[CallLifecycle]；界面只订阅，不自行推断。 */

/** 免提通话等到的角色回复：文字、已合成好的语音，或明确失败。 */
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
class CallController(
    private val context: Context,
    private val session: AgentSession,
    private val settings: () -> RoleSettings,
    private val scope: CoroutineScope,
    private val relationship: RelationshipStore,
    private val logs: CallLogStore,
    private val random: Random = Random.Default,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val canStart: () -> Boolean = { true },
    /** 设备是否支持回声消除；实时模式依赖它做插话，不支持就回落轮次。 */
    private val echoCancellationAvailable: () -> Boolean = {
        android.media.audiofx.AcousticEchoCanceler.isAvailable()
    },
    /** 聊天页同一个发图执行器；实时通话复用它，成功后图片会真实出现在聊天里。 */
    private val chatImages: () -> dev.lily.app.image.ChatImages? = { null },
    /** 角色经历事件流；null 表示不记录。 */
    private val experience: ExperienceLog? = null,
    /** 她此刻在做什么（优先按天的日程，其次按作息推导）；每轮注入通话指令。 */
    private val lifeContext: () -> String = { "" },
) {
    private val recorder = AecRecorder(context)
    private val api = VoiceApi()
    private val engine = TtsEngine(api)
    private val sounds = CallSounds(context)

    private val _state = MutableStateFlow(CallState())
    val state: StateFlow<CallState> = _state.asStateFlow()

    /** 0..1 的当前输入或播放音量，保留给需要整体能量的地方。 */
    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    /** 七段真实频谱，驱动通话圆内的声纹；麦克风与角色播放共用一条数据流。 */
    private val _spectrum = MutableStateFlow(FloatArray(CallSpectrum.BARS))
    val spectrum: StateFlow<FloatArray> = _spectrum.asStateFlow()
    private val inputSpectrum = CallSpectrum(SAMPLE_RATE)
    private val outputSpectrum = CallSpectrum(OUTPUT_RATE)

    private fun publishInputPcm(bytes: ByteArray, length: Int = bytes.size) {
        _spectrum.value = inputSpectrum.analyze(bytes, length)
    }

    private fun publishOutputPcm(bytes: ByteArray, length: Int = bytes.size) {
        if (_state.value.phase == CallState.Phase.SPEAKING) {
            _spectrum.value = outputSpectrum.analyze(bytes, length)
        }
    }

    private fun publishWaveform(waveform: ByteArray, samplingRate: Int) {
        _spectrum.value = outputSpectrum.analyzeUnsigned(waveform, samplingRate)
    }

    private fun resetSpectrum() {
        inputSpectrum.reset()
        outputSpectrum.reset()
        _spectrum.value = FloatArray(CallSpectrum.BARS)
    }

    private val speaker = Speaker(
        File(context.cacheDir, "voice").apply { mkdirs() },
        onLevel = { if (_state.value.phase == CallState.Phase.SPEAKING) _level.value = it },
        onPcm = ::publishOutputPcm,
        onWaveform = ::publishWaveform,
        onSilence = ::resetSpectrum,
    )

    @Volatile private var muted = false

    private var job: Job? = null
    private var realtime: RealtimeClient? = null
    private var mode = CallState.Mode.HANDSFREE

    /** 这一句话的豆包流式识别连接；麦没开或不是豆包时为空。 */
    private var asrStream: DoubaoAsr.Session? = null
    /** 连接没建起来时的可读原因，收尾时随录音一起交给转写环节做兜底说明。 */
    private var asrStreamError: String? = null

    private var callStartedAt = 0L
    private var connectedAt = 0L
    private var missStreak = 0
    /** 本轮语音识别连续失败的次数：偶发一次不打扰，连续失败才把整通判为不可继续。 */
    private var asrFailStreak = 0
    private var lastAsrFailure: String? = null
    private var recorded = false
    private var pendingSpeech: String? = null

    /** 振铃时定下的通话方式；接通后按它建链路，避免中途再问一次设备能力得到不同答案。 */
    private var plannedMode = CallMode.TURN
    private var plannedFallback: String? = null
    private var currentMood = AgentMood.CALM

    /** 本通电话的逐句往来与用户录音序号，只写进独立通话明细，不进聊天列表。 */
    private val turns = mutableListOf<CallTurn>()
    private var turnSerial = 0

    /** 通话期间的音频路由：通信模式 + 外放（无耳机时），结束后恢复。 */
    private val audio: AudioManager? = context.getSystemService(AudioManager::class.java)
    private var previousMode = AudioManager.MODE_NORMAL
    private var previousSpeaker = false
    private var callAudioActive = false

    /** 一句话的录音文件，以及录音期间跑着的豆包识别连接（硅基时为空）。 */
    private class Utterance(
        val file: File,
        val stream: DoubaoAsr.Session?,
        val streamError: String?,
    )

    /** 最近几句播报文本；免提与实时通道都写到这里，只用于自回声比对。 */
    private val spoken = SpokenBaseline()

    /**
     * 「给角色看」的视觉链路：只读当前聊天模型，失败返回 null；
     * 与通话的轮次、记忆、工具完全解耦，出问题也不会卡住通话。
     */
    private val vision = VisionDescriber(
        config = {
            settings().runtime.visionModel()
                .toModelConfig(ModelRole.CHAT)
                .takeIf { it.model.isNotBlank() && it.baseUrl.isNotBlank() }
        },
        systemPrompt = ::visionPersona,
    )
    private val watcher = VisionWatcher()
    private var watchJob: Job? = null

    @Volatile
    private var watching = false

    /** 本地来电等用户接听后才进入音频会话。 */
    fun ringIncoming(opening: String? = null): Boolean = startRinging(incoming = true, opening = opening)

    /**
     * 拨号：先振铃，只按心情决定等待时长与是否接听。
     * 免打扰只约束主动消息，不拦来电，也不按时段自动挂断。
     */
    fun startCall() { startRinging(incoming = false, opening = null) }

    private fun startRinging(incoming: Boolean, opening: String?): Boolean {
        if (_state.value.active || !canStart()) return false
        val s = settings()
        val runtime = s.runtime
        val turnReady = runtime.asr().configured &&
            runtime.tts(s.persona.voice, s.persona.gender).configured
        // 选的是实时就按实时判前置条件；不满足会回落轮次，轮次再缺配置才真的不能打。
        // 音色也要能被实时通道原样接受，否则宁可走轮次，也不能偷偷换成另一个声音。
        val realtime = runtime.realtime()
        val selectedVoice = runtime.speechVoice()
        val plan = CallModePolicy.resolve(
            selected = if (s.realtimeEnabled) CallMode.REALTIME else CallMode.TURN,
            realtimeConfigured = realtime.configured,
            echoCancellationAvailable = runCatching(echoCancellationAvailable).getOrDefault(false),
            voiceSupported = VoiceRouting.realtimeSupports(realtime.baseUrl, selectedVoice),
        )
        val canCall = plan.mode == CallMode.REALTIME || turnReady
        if (!canCall) {
            _state.value = CallLifecycle.failed(
                CallState(),
                "通话需要语音识别与语音朗读；实时模式还要求实时语音已配置、设备支持回声消除。",
            )
            return false
        }
        Log.i(TAG, "call plan: mode=${plan.mode} fallback=${plan.fallback != null} voice=$selectedVoice")
        plannedMode = plan.mode
        plannedFallback = plan.fallback
        val now = clock()
        callStartedAt = now
        connectedAt = 0
        recorded = false
        muted = false
        currentMood = AgentMood.CALM
        pendingSpeech = opening
        turns.clear()
        turnSerial = 0
        _level.value = 0f
        _state.value = CallLifecycle.ringing(incoming = incoming, mode = mode, now = now)
        job?.cancel()
        if (incoming) sounds.startIncoming() else sounds.startRingback()
        job = scope.launch(Dispatchers.Main.immediate) {
            val reading = try {
                withContext(Dispatchers.IO) { refreshMood(now) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MoodReading(AgentMood.CALM, "暂时读不到关系档案")
            }
            // 状态可能已经被挂断或重拨：以 dialStartedAt + status 为准，别用旧协程继续推进。
            if (!_state.value.ringing || _state.value.dialStartedAt != now) return@launch
            currentMood = reading.mood
            _state.value = _state.value.copy(mood = reading.mood)
            if (incoming) {
                // 来电只等用户接：超时按未接处理，绝不自动替用户接通。
                delay(INCOMING_TIMEOUT_MS)
                if (_state.value.status == CallState.Status.INCOMING) miss(reading)
                return@launch
            }
            val plan = CallRinging.plan(reading.mood, now, missStreak, random, zone)
            delay(plan.delayMs)
            if (_state.value.status != CallState.Status.OUTGOING) return@launch
            if (plan.answer) connect(reading.mood) else miss(reading)
        }
        return true
    }

    /** 结束通话：能接通的记录时长，振铃中挂断记「已取消」。 */
    fun endCall() {
        if (!_state.value.active) return
        val wasConnected = connectedAt > 0
        stopAll()
        muted = false
        _level.value = 0f
        sounds.ended()
        _state.value = CallLifecycle.ended(_state.value)
        record(if (wasConnected) CallOutcome.CONNECTED else CallOutcome.CANCELED)
    }

    /** 振铃中点「接听」：只有来电可以接，跳过等待立刻进入通话。 */
    fun connectNow() {
        if (_state.value.status != CallState.Status.INCOMING) return
        job?.cancel()
        connect(currentMood)
    }

    /** 点屏幕插话：实时通道取消当前回复，免提通道停止朗读，都回到「听」。 */
    fun interrupt() {
        if (!_state.value.active) return
        when (mode) {
            CallState.Mode.REALTIME -> realtime?.interrupt()
            CallState.Mode.HANDSFREE -> {
                if (_state.value.phase == CallState.Phase.SPEAKING) {
                    scope.launch(Dispatchers.Main) { speaker.stop() }
                    _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
                }
            }
        }
    }

    fun dismissMessage() {
        if (_state.value.message == null) return
        _state.value = _state.value.copy(message = null)
    }

    /** 静音：免提通道停掉采集，实时通道停上报麦克风；都不打断正在进行的回合。 */
    fun setMuted(value: Boolean) {
        muted = value
        _state.value = _state.value.copy(muted = value)
        realtime?.setMuted(value)
        if (value) {
            cancelCapture()
            if (_state.value.phase != CallState.Phase.SPEAKING) {
                _level.value = 0f
                resetSpectrum()
            }
        }
    }

    /**
     * 免提 / 听筒：真正改通话音频路由（isSpeakerphoneOn），并让回声抑制跟着走。
     * 免提时打开采集侧 AEC，避免角色自己的声音从外放绕回麦克风被当成用户输入；
     * 文本层的 [SpokenBaseline] 不重置，切换瞬间仍能挡掉残留回声。
     */
    fun setSpeaker(on: Boolean) {
        val manager = audio ?: return
        if (!callAudioActive) return
        runCatching { manager.isSpeakerphoneOn = on }
        recorder.setEchoCancellation(on)
        _state.value = _state.value.copy(speakerOn = on)
        Log.i(TAG, "call audio: speaker=$on aec=$on")
    }

    /**
     * 开始「给角色看」：只取静帧，按预算采样并请模型描述，用通话的朗读念出来。
     * 返回 false 表示现在看不了，界面不该开相机。
     */
    fun startWatching(source: StillFrameSource): Boolean {
        val current = _state.value
        // 只有真正接通后才允许取景；振铃、连接中都不行。
        if (!current.connected) return false
        if (mode == CallState.Mode.REALTIME) {
            say("这个通话通道看不了画面，换成免提再试。")
            return false
        }
        if (watching) return true
        watching = true
        _state.value = _state.value.copy(watching = true, message = null)
        watchJob?.cancel()
        watchJob = scope.launch {
            try {
                val result: WatchResult = watcher.run(
                    source = source,
                    active = { _state.value.active && watching },
                    describe = { jpeg, previous ->
                        // 失败时 describe 自己返回 null，这里不再抛。
                        vision.describe(jpeg, VisionWatcher.CALL_QUESTION, previous)
                    },
                    onLine = { line ->
                        _state.value = _state.value.copy(reply = line)
                        speak(line)
                    },
                )
                if (result.failed) {
                    // 静默降级：看不清就不硬说画面，只回一句文字，不中断通话。
                    val line = vision.answerTextOnly("刚才想给你看点东西，随口答我一句。")
                    if (line != null) speak(line) else say("刚才没看清。")
                }
            } finally {
                watching = false
                source.release()
                _state.value = _state.value.copy(watching = false)
                if (_state.value.active && _state.value.phase == CallState.Phase.SPEAKING) {
                    _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
                }
            }
        }
        return true
    }

    /** 用户点「先不看了」，或离开通话页：立刻停采样并关相机。 */
    fun stopWatching() {
        watching = false
        watchJob?.cancel()
        watchJob = null
        if (_state.value.watching) _state.value = _state.value.copy(watching = false)
    }

    private fun visionPersona(): String {
        val current = settings()
        return PersonaPrompt.section(
            current.persona,
            current.emojiStyle,
            fallbackName = context.getString(R.string.app_name),
            replyMode = current.replyMode,
            life = current.life,
            // 中性档在人格段就压掉亲近/更亲密，看画面时也别冒出亲昵称呼。
            neutralTone = current.relation.neutralTone,
        )
    }

    // ---------------------------------------------------------------- ring / connect / miss

    private suspend fun refreshMood(now: Long): MoodReading {
        val busy = session.busy.value
        val stored = relationship.load()
        val saved = AgentMood.from(stored.mood)
        if (!busy && saved != null && now >= stored.moodAt && now - stored.moodAt < MoodInference.FRESH_MS) {
            return MoodReading(saved, stored.moodBasis)
        }
        val reading = MoodInference.infer(recentUserTexts(), now, busy, zone)
        if (!busy) runCatching { relationship.setMood(reading.mood.name, reading.basis, now) }
        return reading
    }

    /** User wording only: this is the evidence the mood is inferred from. */
    private fun recentUserTexts(): List<String> = session.items.value.mapNotNull {
        when (it) {
            is ChatItem.User -> it.text
            is ChatItem.UserVoice -> it.transcript
            else -> null
        }
    }

    private fun connect(mood: AgentMood) {
        connectedAt = clock()
        missStreak = 0
        asrFailStreak = 0
        lastAsrFailure = null
        // 接通就切到通信音频路径：播放走 VOICE_COMMUNICATION，系统回声消除才有参考信号。
        enterCallAudio()
        startCallService(connectedAt)
        // 接通的一刻就停回铃并给一声接通提示。
        sounds.connected()
        val speech = pendingSpeech
        pendingSpeech = null
        _state.value = CallLifecycle.connecting(_state.value, connectedAt)
        val s = settings()
        val runtime = s.runtime
        // 通话方式在振铃时定下；实时模式缺配置或缺回声消除时明确告知，并回落轮次。
        // 有指定要说的那句、且轮次链路齐全时按轮次读出来：实时通道不能保证照读。
        val mustSpeakLine = speech != null &&
            runtime.asr().configured &&
            runtime.tts(s.persona.voice, s.persona.gender).configured
        when {
            mustSpeakLine -> startHandsfree(message = plannedFallback, opening = speech)
            plannedMode == CallMode.REALTIME -> startRealtime()
            else -> startHandsfree(plannedFallback, speech ?: openingLine(mood))
        }
    }

    private fun miss(reading: MoodReading) {
        val incoming = _state.value.incoming
        if (!incoming) missStreak++
        val now = clock()
        val late = MoodInference.lateNight(now, zone)
        // 没接只和心情/忙闲有关，不再按时段判断；免打扰不拦来电。
        val text = if (incoming) "这通来电未接听，可以回拨或继续聊天。" else missText(reading.mood)
        stopAll()
        sounds.ended()
        _state.value = CallLifecycle.missed(_state.value, text)
        record(CallOutcome.MISSED, text, now)
        // 原因只写进通话明细；聊天里只留一条通话事件，不放逐句内容。
        if (late && !incoming) {
            scope.launch { runCatching { relationship.scheduleGreeting(MoodInference.nextMorning(now, zone)) } }
        }
    }

    /** Based on the inferred state only; no invented events, no guilt. */
    private fun missText(mood: AgentMood): String = when (mood) {
        AgentMood.BUSY -> "刚才在忙别的事，没接到。你可以再打一次，或者直接在这里说。"
        AgentMood.LOW -> "刚才没什么精神，没接到。现在可以聊。"
        else -> "刚才没接到你的电话，你可以再打一次。"
    }

    private fun openingLine(mood: AgentMood): String = when {
        MoodInference.lateNight(clock(), zone) -> "这个点还没睡呀。"
        mood == AgentMood.ENTHUSIASTIC -> "来了，正好想听你说。"
        mood == AgentMood.LOW -> "在的，慢慢说。"
        mood == AgentMood.BUSY -> "刚忙完，现在可以说了。"
        else -> "嗯，我在。"
    }

    private fun record(outcome: CallOutcome, reason: String? = null, endedAt: Long = clock()) {
        if (recorded || callStartedAt <= 0) return
        recorded = true
        // 只落独立明细：聊天流不再放通话条目，通话记录页读这台存储。
        logs.save(
            CallLog(
                startedAt = callStartedAt,
                connectedAt = connectedAt,
                endedAt = endedAt,
                outcome = outcome.name,
                reason = reason,
                turns = turns.toList(),
                incoming = _state.value.incoming,
            ),
        )
        recordCallEnd(outcome, reason, endedAt)
        // 微信式通话事件：接通、未接、取消和失败都只在聊天里留一条记录。
        session.postCallRecord(
            startedAt = callStartedAt,
            connectedAt = connectedAt,
            endedAt = endedAt,
            outcome = outcome,
            reason = reason,
            incoming = _state.value.incoming,
        )
    }

    /** 一通电话的收尾：接通 / 未接 / 取消 / 失败分开记，原因照抄现有通话结果。 */
    private fun recordCallEnd(outcome: CallOutcome, reason: String?, endedAt: Long) {
        val log = experience ?: return
        val eventOutcome = when (outcome) {
            CallOutcome.CONNECTED -> EventOutcome.SUCCESS
            CallOutcome.CANCELED -> EventOutcome.ABORTED
            else -> EventOutcome.FAILED
        }
        val reasonText = when (outcome) {
            CallOutcome.CONNECTED -> null
            CallOutcome.CANCELED -> reason ?: "振铃中取消"
            CallOutcome.MISSED -> reason ?: "未接听"
            CallOutcome.FAILED -> reason ?: "通话失败"
        }
        val summary = when (outcome) {
            CallOutcome.CONNECTED -> "通话结束"
            CallOutcome.CANCELED -> "通话取消"
            CallOutcome.MISSED -> "通话未接听"
            CallOutcome.FAILED -> "通话失败"
        }
        log.record(
            actor = EventActor.SELF,
            channel = EventChannel.CALL,
            action = EventAction.CALL,
            target = "user",
            summary = summary,
            outcome = eventOutcome,
            reason = reasonText,
            artifacts = listOf("call:$callStartedAt"),
            meta = buildMap {
                put("result", outcome.name.lowercase())
                put("mode", mode.name.lowercase())
                put("turns", turns.size.toString())
                put("incoming", _state.value.incoming.toString())
                if (connectedAt > 0) put("durationMs", (endedAt - connectedAt).coerceAtLeast(0).toString())
            },
        )
    }

    private fun noteTurn(fromMe: Boolean, text: String, audio: String? = null) {
        val line = text.trim()
        if (line.isEmpty()) return
        turns += CallTurn(clock(), fromMe, line, audio)
        // 逐轮记录：免提与实时两条通道都经过这里。
        experience?.record(
            actor = if (fromMe) EventActor.USER else EventActor.SELF,
            channel = EventChannel.CALL,
            action = EventAction.CALL,
            target = "user",
            summary = line,
            artifacts = listOfNotNull(audio),
            meta = buildMap {
                put("mode", mode.name.lowercase())
                put("from", if (fromMe) "user" else "self")
            },
        )
    }

    private fun stopAll() {
        job?.cancel()
        job = null
        watching = false
        watchJob?.cancel()
        watchJob = null
        pendingSpeech = null
        _level.value = 0f
        resetSpectrum()
        stopCallService()
        stopChannels()
    }

    /** 通话开始即挂上前台服务；失败也不影响通话本身，只是后台可能被系统限流。 */
    private fun startCallService(startedAt: Long) {
        val intent = Intent(context, CallService::class.java).putExtra(CallService.EXTRA_STARTED_AT, startedAt)
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { Log.w(TAG, "call service start failed: ${it.message}") }
    }

    /** 挂断/未接后撤掉服务与持续通知。 */
    private fun stopCallService() {
        runCatching { context.stopService(Intent(context, CallService::class.java)) }
    }

    private fun stopChannels() {
        sounds.stopRingback()
        realtime?.stop()
        realtime = null
        cancelCapture()
        scope.launch(Dispatchers.Main) { speaker.stop() }
        exitCallAudio()
    }

    /** 通话接通后切 MODE_IN_COMMUNICATION；没有耳机时默认免提，结束后恢复原状。 */
    private fun enterCallAudio() {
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

    private fun exitCallAudio() {
        val manager = audio ?: return
        if (!callAudioActive) return
        callAudioActive = false
        runCatching { manager.isSpeakerphoneOn = previousSpeaker }
        runCatching { manager.mode = previousMode }
        Log.i(TAG, "call audio: restored mode=$previousMode speaker=$previousSpeaker")
    }

    /** 有线/蓝牙/USB 耳机在用时不改外放开关，通信路径会自然走耳机。 */
    private fun hasHeadset(manager: AudioManager): Boolean = runCatching {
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

    private fun startRealtime() {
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

    private fun realtimeActive(): Boolean = _state.value.active && mode == CallState.Mode.REALTIME

    private fun onRealtimePhase(phase: RealtimeClient.Phase) {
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
    private fun onRealtimeFailure(reason: String) {
        if (!realtimeActive()) return
        realtime?.stop()
        realtime = null
        startHandsfree("实时通道不可用（$reason），已切换免提。", openingLine(currentMood))
    }

    // ---------------------------------------------------------------- hands-free fallback

    private fun startHandsfree(message: String? = null, opening: String? = null) {
        val s = settings()
        val runtime = s.runtime
        if (!runtime.asr().configured || !runtime.tts(s.persona.voice, s.persona.gender).configured) {
            // Say both things: which channel failed, and why the fallback cannot start either.
            failCall(
                message?.let { "$it 免提也用不了：需要填写语音识别与语音朗读。" }
                    ?: "免提通话需要先在设置里填写语音识别和语音朗读。",
            )
            return
        }
        mode = CallState.Mode.HANDSFREE
        _state.value = CallLifecycle.active(
            _state.value.copy(
                phase = if (opening != null) CallState.Phase.SPEAKING else CallState.Phase.LISTENING,
                mode = CallState.Mode.HANDSFREE,
                message = message,
            ),
        )
        job?.cancel()
        job = scope.launch {
            try {
                if (opening != null) speak(opening)
                if (_state.value.active) {
                    _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
                    handsfreeLoop()
                }
            } finally {
                cancelCapture()
            }
        }
    }

    private suspend fun handsfreeLoop() {
        while (_state.value.active) {
            val turnStart = clock()
            val utterance = listen() ?: break
            val listenedAt = clock()
            val recording = utterance.file
            // 识别会删掉原始录音，先把这一句复制进通话明细目录，详情页才能回放。
            val userAudio = withContext(Dispatchers.IO) {
                logs.saveAudio(callStartedAt, turnSerial++, recording)
            }
            val text = transcribe(utterance)
            if (text == null) {
                // 逐轮识别失败不把技术细节甩到用户脸上；连续失败才明确说整通进行不下去。
                asrFailStreak++
                if (asrFailStreak >= 2) {
                    failCall("语音识别连续失败，通话无法继续：${lastAsrFailure ?: "识别不可用"}")
                    break
                }
                _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
                continue
            }
            asrFailStreak = 0
            lastAsrFailure = null
            if (spoken.isEcho(text)) {
                // 外放残响被识别成用户的话：整轮丢弃，不上屏、不进对话。
                userAudio?.let { runCatching { File(it).delete() } }
                Log.i(TAG, "call echo dropped: heard=<$text> spoken=<${spoken.snapshot().joinToString(" | ")}>")
                _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
                delay(ECHO_TAIL_MS)
                continue
            }
            noteTurn(fromMe = true, text = text, audio = userAudio)
            val transcribedAt = clock()
            _state.value = _state.value.copy(phase = CallState.Phase.THINKING, heard = text, message = null)
            val before = session.items.value.maxOfOrNull { it.id } ?: 0L
            when (session.submit(text, immediate = true, fromCall = true)) {
                AgentSession.Submit.Busy -> {
                    say("手上还有事没做完，等一下再说。")
                    continue
                }
                AgentSession.Submit.NotConfigured -> {
                    say("还没有配置聊天模型和操作模型。")
                    continue
                }
                AgentSession.Submit.Empty -> continue
                else -> Unit
            }
            val reply = awaitReply(before)
            val repliedAt = clock()
            when (reply) {
                null -> say("这句话没有回复，再试一次。")
                is CallReply.Failed -> say(reply.text)
                is CallReply.Text -> {
                    // 角色的回复也可能带 emoji；通话气泡不显示，朗读本来也会剔掉。
                    val line = Emoji.strip(reply.text)
                    _state.value = _state.value.copy(reply = line.takeIf { it.isNotBlank() })
                    speak(line)
                }
                is CallReply.Voice -> {
                    // 语音回复只展示真正说了什么；没有文本时留空，不写「（语音回复）」这类内部标记。
                    val line = Emoji.strip(reply.spokenText.orEmpty())
                    _state.value = _state.value.copy(
                        reply = line.takeIf { it.isNotBlank() },
                        phase = CallState.Phase.SPEAKING,
                    )
                    noteTurn(fromMe = false, text = line.ifBlank { "（语音回复）" })
                    // 语音文件走 MediaPlayer：同样要把这句话记进比对基准，否则外放回声会被当成用户输入。
                    spoken.remember(line)
                    playVoice(reply.file)
                }
            }
            Log.i(
                TAG,
                "call turn: listen=${listenedAt - turnStart}ms asr=${transcribedAt - listenedAt}ms " +
                    "reply=${repliedAt - transcribedAt}ms speak=${clock() - repliedAt}ms",
            )
            if (_state.value.active) {
                _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
                // 播完再等房间残响，之后才重新开麦。
                delay(ECHO_TAIL_MS)
            }
        }
    }

    /**
     * Records until the endpoint: waits for speech, then for [END_SILENCE_MS] of silence, and
     * restarts the file every [QUIET_RESTART_MS] while nobody speaks so nothing grows unbounded.
     * 豆包引擎时，每一段录音都同时挂一条流式识别连接，边录边发。
     */
    private suspend fun listen(): Utterance? {
        if (!_state.value.active) return null
        _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
        if (!startCapture()) {
            abort("打不开麦克风，检查录音权限。")
            return null
        }
        var heard = false
        var quiet = 0L
        var elapsed = 0L
        var recording = true
        try {
            while (true) {
                if (!_state.value.active) return null
                delay(POLL_MS)
                // 「给角色看」期间不开麦：避免把相机操作声和角色的描述录成用户的话。
                if (watching) {
                    if (recording) {
                        cancelCapture()
                        recording = false
                    }
                    heard = false
                    quiet = 0
                    elapsed = 0
                    _level.value = 0f
                    continue
                }
                // 静音：摘掉麦克风并重置这一句的判定；取消静音后从新的一句重新开始。
                if (muted) {
                    if (recording) {
                        cancelCapture()
                        recording = false
                    }
                    heard = false
                    quiet = 0
                    elapsed = 0
                    _level.value = 0f
                    continue
                }
                if (!recording) {
                    if (!startCapture()) {
                        abort("麦克风中断了。")
                        return null
                    }
                    recording = true
                    elapsed = 0
                }
                elapsed += POLL_MS
                val amplitude = recorder.amplitude()
                _level.value = amplitude / 32767f
                if (!heard) {
                    if (amplitude >= SPEECH_PEAK) {
                        heard = true
                        quiet = 0
                    } else if (elapsed >= QUIET_RESTART_MS) {
                        cancelCapture()
                        if (!startCapture()) {
                            abort("麦克风中断了。")
                            return null
                        }
                        elapsed = 0
                    }
                } else if (amplitude >= SPEECH_PEAK) {
                    quiet = 0
                } else {
                    quiet += POLL_MS
                    if (quiet >= END_SILENCE_MS) return finishUtterance()
                }
                if (heard && elapsed >= MAX_UTTERANCE_MS) return finishUtterance()
            }
        } finally {
            // Cancellation (end call / leaving the screen) also stops the microphone.
            // 成功收尾时 finishUtterance 已经把文件和连接取走，这里是取消/静音/异常时的兜底。
            cancelCapture()
            _level.value = 0f
        }
    }

    /** 开麦；豆包时同时连一条流式识别，`onChunk` 把 PCM 直接推出去。 */
    private fun startCapture(): Boolean {
        cancelCapture()
        val asr = settings().runtime.asr()
        val session = if (asr.vendor == VoiceVendor.DOUBAO) openAsrStream(asr) else null
        val sink: ((ByteArray, Int) -> Unit) = { bytes, count ->
            publishInputPcm(bytes, count)
            session?.sendPcm(bytes, 0, count)
        }
        if (!recorder.start(onChunk = sink)) {
            session?.cancel()
            return false
        }
        asrStream = session
        return true
    }

    private fun openAsrStream(asr: AsrSettings): DoubaoAsr.Session? = try {
        DoubaoAsr.open(asr.active.copy(resourceId = asr.resourceId))
    } catch (e: Exception) {
        // 连不上也继续录，收尾时用硅基兜底，并把原因带上。
        asrStreamError = e.message ?: "豆包语音识别连接失败"
        Log.w(TAG, "call asr: doubao open failed: ${e.message}")
        null
    }

    /** 停止采集，并取消这一句还没收尾的识别连接；临时文件一并删掉。 */
    private fun cancelCapture() {
        val session = asrStream
        asrStream = null
        asrStreamError = null
        session?.cancel()
        recorder.stop()?.delete()
    }

    private fun finishUtterance(): Utterance? {
        val stream = asrStream
        val streamError = asrStreamError
        asrStream = null
        asrStreamError = null
        val file = recorder.stop()
        if (file == null || file.length() <= 0) {
            file?.delete()
            stream?.cancel()
            return null
        }
        return Utterance(file, stream, streamError)
    }

    private suspend fun transcribe(utterance: Utterance): String? {
        _state.value = _state.value.copy(phase = CallState.Phase.TRANSCRIBING)
        val recording = utterance.file
        try {
            val asr = settings().runtime.asr()
            var failure: String? = null
            val stream = utterance.stream
            if (stream != null) {
                // 流式识别已经在录音过程中跑完了：这里只发负包取最终文本。
                val raw = try {
                    withContext(Dispatchers.IO) { stream.finish() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e.message ?: "语音识别失败"
                    null
                }
                // 豆包只取文本，不显示情绪/语速；表情同样剥掉，避免空气泡。
                val line = raw?.let { Emoji.strip(it) }
                if (!line.isNullOrBlank()) return line
                if (failure == null) failure = "语音识别失败：豆包没有识别出内容。"
            } else if (asr.vendor == VoiceVendor.DOUBAO) {
                failure = utterance.streamError ?: "语音识别失败：豆包连接没有建立。"
            } else if (asr.vendor == VoiceVendor.DEEPSEEK) {
                // DeepSeek 没有流式识别：整段 WAV 一次上传，回来就是完整一句。
                val text = try {
                    withContext(Dispatchers.IO) { DeepSeekVoice.transcribe(asr.active, recording) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = e.message ?: "语音识别失败"
                    null
                }
                val line = text?.let { Emoji.strip(it) }
                if (!line.isNullOrBlank()) return line
                if (failure == null) failure = "语音识别失败：DeepSeek 没有识别出内容。"
            }

            // DeepSeek 失败先回豆包、再回硅基；豆包失败回硅基。
            // 录音一直是 WAV，这几家都能直接用。
            val fallbacks = when (asr.vendor) {
                VoiceVendor.DEEPSEEK -> asr.voiceFallbacks()
                else -> buildList {
                    // 通话里流式识别被拒（403 requested resource not granted）时，
                    // 同一把 Key 往往还能用文件识别：先把 sauc 的几个资源 ID 试完，
                    // 再退到 auc；别把「换资源」的活留给用户。
                    if (failure != null && DoubaoAsr.isNotGranted(failure)) {
                        add(asr.active.copy(resourceId = ""))
                    }
                    addAll(listOfNotNull(asr.siliconFallback))
                }
            }
            if (fallbacks.isEmpty()) {
                lastAsrFailure = failure?.let { "$it 兜底也没有配置，去设置里补上语音识别。" }
                    ?: "还没有配置语音识别。"
                return null
            }
            var last = failure
            for (config in fallbacks) {
                val text = try {
                    val raw = when (config.vendor) {
                        VoiceVendor.DOUBAO -> DoubaoAsr.transcribeFile(config, recording)
                        VoiceVendor.DEEPSEEK -> DeepSeekVoice.transcribe(config, recording)
                        else -> api.transcribe(config, recording)
                    }
                    Emoji.strip(raw)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    last = (last ?: "识别失败") + " 兜底 ${config.vendor.displayName} 也失败：${e.message ?: "识别失败"}"
                    continue
                }
                if (text.isNotBlank()) return text
                last = (last ?: "识别失败") + " 兜底 ${config.vendor.displayName} 也没有识别出内容。"
            }
            lastAsrFailure = last ?: "没有识别出内容。"
            return null
        } finally {
            recording.delete()
        }
    }

    /** Waits until this turn has actual assistant content, not merely the user's new row. */
    private suspend fun awaitReply(before: Long): CallReply? =
        CallReplyWaiter.await(session.items, session.busy, before)

    /**
     * 和聊天气泡共用一套分句合成：第一句就绪就播，后面的句子在这句播放时已经在合成。
     * 括号旁白、Markdown、列表符号在 [TextPolicy.Speech] 里剔掉，不会被念出来。
     */
    private suspend fun speak(text: String) {
        _state.value = _state.value.copy(phase = CallState.Phase.SPEAKING, message = null)
        _level.value = 0f
        val current = settings()
        val runtime = current.runtime
        // 按当前朗读引擎换算音色；硅基与豆包 的 voice id 不通用。
        val tts = runtime.tts(current.persona.voice, current.persona.gender)
        val fallback = runtime.ttsFallback(current.persona.voice, current.persona.gender)
        runtime.voiceNotice(current.persona.voice)?.let { android.util.Log.w("Lily", "voice: $it") }
        // 通话字幕与朗读共用同一份正文：先剥 emoji，空了就当作没有可说内容，直接回到听。
        val line = Emoji.strip(text)
        if (!TextPolicy.Speech.readable(line)) {
            // 整条都在括号里，没什么可念的：直接回到听。
            _state.value = _state.value.copy(phase = CallState.Phase.LISTENING)
            return
        }
        val turnIndex = turns.size
        noteTurn(fromMe = false, text = line)
        spoken.remember(line)
        if (tts.vendor == VoiceVendor.DEEPSEEK) {
            // DeepSeek 是流式合成：整条送进去，收到一段播一段，不按句切。
            speakDeepSeek(tts, line, fallback)
            return
        }
        // 边播边攒一份：这一句念完存进通话目录，详情页才能逐句回放原声。
        val captured = java.io.ByteArrayOutputStream()
        try {
            engine.stream(tts, line, fallback = fallback) { _, bytes ->
                if (captured.size() < MAX_CAPTURED_AUDIO) captured.write(bytes)
                if (!_state.value.active || _state.value.phase != CallState.Phase.SPEAKING) return@stream
                playClip { done -> speaker.play(bytes, done) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 主用与兜底朗读都失败：整通已经无法继续，明确结束并说明原因，不再逐轮刷提示。
            failCall("语音朗读不可用，通话无法继续：${e.message ?: "朗读失败"}")
        } finally {
            if (captured.size() > 0) {
                logs.saveReplyAudio(callStartedAt, turnIndex, captured.toByteArray())?.let { path ->
                    if (turnIndex in turns.indices && !turns[turnIndex].fromMe) {
                        turns[turnIndex] = turns[turnIndex].copy(audio = path)
                    }
                }
            }
        }
    }

    /**
     * DeepSeek 流式朗读：PCM 到了就写进 AudioTrack，句间没有等待。
     *
     * 只有在这条回复还没出过任何声音时，才整条退回豆包兜底；
     * 已经播了一半就不再重念，避免同一句说两遍。
     */
    private suspend fun speakDeepSeek(tts: VoiceSettings, line: String, fallback: VoiceSettings?) {
        val stopped = object : Exception() {}
        var any = false
        try {
            if (!speaker.startPcm()) throw IllegalStateException("播放器打不开")
            engine.streamPcm(tts, line) { pcm ->
                if (!_state.value.active || _state.value.phase != CallState.Phase.SPEAKING) throw stopped
                if (!speaker.writePcm(pcm)) throw stopped
                any = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e === stopped) return
            if (!any && fallback != null) {
                try {
                    engine.stream(fallback, line, fallback = null) { _, bytes ->
                        if (!_state.value.active || _state.value.phase != CallState.Phase.SPEAKING) return@stream
                        playClip { done -> speaker.play(bytes, done) }
                    }
                    return
                } catch (e2: CancellationException) {
                    throw e2
                } catch (e2: Exception) {
                    failCall("语音朗读不可用，通话无法继续：${e2.message ?: "朗读失败"}")
                    return
                }
            }
            failCall("语音朗读不可用，通话无法继续：${e.message ?: "朗读失败"}")
        } finally {
            speaker.stopPcm()
        }
    }

    private suspend fun playVoice(path: String) {
        _level.value = 0f
        val file = File(path)
        if (!file.isFile) {
            // 文件被清理属于内部状态：只记日志，不在通话页说这句话。
            Log.w(TAG, "call voice missing: $path")
            return
        }
        playClip { done -> speaker.play(file, done) }
    }

    /**
     * Plays a clip to the end without opening the microphone: recording during playback would
     * pick up her own voice. Returns when playback finishes or the call ends.
     */
    private suspend fun playClip(start: (onDone: () -> Unit) -> Unit) {
        val done = CompletableDeferred<Unit>()
        withContext(Dispatchers.Main) { start { done.complete(Unit) } }
        try {
            while (_state.value.active && _state.value.phase == CallState.Phase.SPEAKING &&
                !done.isCompleted) delay(POLL_MS)
        } finally {
            withContext(Dispatchers.Main) { speaker.stop() }
            _level.value = 0f
        }
    }

    private fun say(message: String) {
        _state.value = _state.value.copy(phase = CallState.Phase.LISTENING, message = message)
    }

    private fun abort(message: String) {
        stopAll()
        _state.value = CallLifecycle.failed(_state.value, message)
        // 接通后发生麦克风中断也是通话级失败，结果记 FAILED 并带上原因，不记成正常结束。
        record(CallOutcome.FAILED, message)
    }

    private fun failCall(message: String) {
        stopAll()
        _state.value = CallLifecycle.failed(_state.value, message)
        record(CallOutcome.FAILED, message)
    }

    private companion object {
        const val TAG = "Lily"
        const val SAMPLE_RATE = 16_000
        const val OUTPUT_RATE = 24_000
        const val POLL_MS = 100L
        const val SPEECH_PEAK = 1_800
        /** 句中停顿也要容下：连续静音 1.5 秒才认为用户说完，避免抢下半句。 */
        const val END_SILENCE_MS = 1_500L
        const val QUIET_RESTART_MS = 10_000L
        const val MAX_UTTERANCE_MS = 30_000L
        /** 来电最多响 30 秒，没人接就记为未接。 */
        const val INCOMING_TIMEOUT_MS = 30_000L

        /** 播完后等多久再开麦，留一点房间残响。 */
        const val ECHO_TAIL_MS = 300L

        /** 单句朗读最多攒这么多字节（防异常长音频撑爆内存）。 */
        const val MAX_CAPTURED_AUDIO = 8 * 1024 * 1024
    }
}
