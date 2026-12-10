package dev.lily.app.voice

import android.content.Context
import dev.lily.app.settings.ReplyMode
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.session.AgentSession
import dev.lily.app.session.ChatItem
import dev.lily.app.text.ReplyParts
import dev.lily.app.text.ReplyParser
import dev.lily.app.text.SongReply
import dev.lily.app.text.TextPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** State of the chat input while a voice message is being recorded or transcribed. */
sealed interface VoiceSend {
    data object Idle : VoiceSend
    data object Recording : VoiceSend
    data object Transcribing : VoiceSend
    data class Failed(val message: String) : VoiceSend
}

/**
 * The chat-side voice layer: record → transcribe → `session.submit(text)` with a
 * [ChatItem.UserVoice] bubble that plays the original recording, and replies presented according
 * to the locked [ReplyMode]. The agent, memory, skills and Sentinel are untouched.
 *
 * Audio lives in [AudioStore] (`<files>/audio`), never in memory; the chat rows only keep paths.
 */
class VoiceMessages(
    context: Context,
    private val session: AgentSession,
    private val settings: () -> RoleSettings,
    private val scope: CoroutineScope,
    private val call: () -> CallController,
    private val openCall: () -> Unit,
    audioDir: File = File(context.filesDir, "audio"),
) {
    val audio = AudioStore(audioDir)
    val player = AudioPlayer()
    private val recorder = Recorder(context)
    private val api = VoiceApi()
    private val engine = TtsEngine(api)

    private val _send = MutableStateFlow<VoiceSend>(VoiceSend.Idle)
    val send: StateFlow<VoiceSend> = _send.asStateFlow()

    /** Pressed the mic: start capturing; the recording stays local until it is transcribed. */
    fun startRecording(): Boolean {
        if (_send.value == VoiceSend.Recording) return true
        val asr = settings().runtime.asr()
        if (!asr.configured) {
            val missing = asr.missing.joinToString("、")
            _send.value = VoiceSend.Failed("还没有配置语音识别，去设置里补上：$missing。")
            return false
        }
        player.stop()
        if (!recorder.start()) {
            _send.value = VoiceSend.Failed("打不开麦克风，检查录音权限。")
            return false
        }
        _send.value = VoiceSend.Recording
        return true
    }

    /** Released the mic: transcribe, keep the audio, and hand only the text to the agent. */
    fun stopAndSend(quote: ChatItem.Quote? = null) {
        if (_send.value != VoiceSend.Recording) return
        pendingQuote = quote
        val recording = recorder.stop()
        if (recording == null) {
            _send.value = VoiceSend.Failed("没有录到声音，再试一次。")
            return
        }
        _send.value = VoiceSend.Transcribing
        val duration = AudioStore.durationMs(recording)
        // 先占住聊天顺序：语音和随后发出的文字属于同一批，不能等 ASR 回来再排队。
        val submission = submitPlaceholder(recording, duration)
        if (submission == null) {
            recording.delete()
            return
        }
        transcribe(submission.rowId, recording, reportGlobalState = true)
    }

    /** 上滑取消或录音过短：停掉采集、删掉临时文件，不发也不落盘。 */
    fun cancelRecording() {
        if (_send.value != VoiceSend.Recording) return
        recorder.stop()?.delete()
        _send.value = VoiceSend.Idle
    }

    fun dismiss() {
        if (_send.value is VoiceSend.Failed || _send.value == VoiceSend.Transcribing) _send.value = VoiceSend.Idle
    }

    private data class PendingVoice(val rowId: Long, val turnId: String)

    /** 语音发送时输入栏选中的引用；由聊天页在停止录音前传入。 */
    @Volatile
    private var pendingQuote: ChatItem.Quote? = null

    /** 空转写先入批；ready 取决于该行不再处于 transcribing。 */
    private fun submitPlaceholder(recording: File, durationMs: Int): PendingVoice? {
        var adoptedPath: String? = null
        val quote = pendingQuote
        val result = session.submit("", allowEmpty = true, quote = quote, display = { id ->
            val saved = audio.adoptUser(id, recording)
            adoptedPath = saved?.absolutePath
            if (saved == null) {
                ChatItem.UserVoice(id, "", durationMs, "", transcribing = true, quote = quote)
            } else {
                val ms = durationMs.takeIf { it > 0 } ?: AudioStore.durationMs(saved)
                ChatItem.UserVoice(id, saved.absolutePath, ms, "", transcribing = true, quote = quote)
            }
        })
        pendingQuote = null
        return when (result) {
            is AgentSession.Submit.Started -> {
                audio.cleanup()
                PendingVoice(result.rowId, result.turnId)
            }
            AgentSession.Submit.NotConfigured -> {
                _send.value = VoiceSend.Failed("还没有配置聊天模型和操作模型。")
                null
            }
            else -> null
        }
    }

    /** 语音识别失败后点“重试”：复用原录音，不新建气泡、不把失败提示当正文。 */
    fun retryTranscription(rowId: Long): Boolean {
        val row = voiceRow(rowId) ?: return false
        if (row.transcribing || row.file.isBlank()) return false
        val file = File(row.file)
        if (!file.isFile) return false
        session.replace(rowId, row.copy(transcribing = true))
        transcribe(rowId, file, reportGlobalState = false)
        return true
    }

    private fun transcribe(rowId: Long, recording: File, reportGlobalState: Boolean) {
        val turnId = voiceRow(rowId)?.turnId
        scope.launch {
            val text = try {
                api.transcribe(settings().runtime.asr(), recording)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                markTranscriptionFailed(rowId, e.message ?: "识别失败")
                if (reportGlobalState) _send.value = VoiceSend.Failed(e.message ?: "识别失败")
                return@launch
            }
            completeTranscript(rowId, text)
            if (reportGlobalState) _send.value = VoiceSend.Idle
            // 批次可能已经按超时后的“转写失败”进入过模型；识别成功后补一句给下一轮。
            if (session.wasBatchDispatched(turnId)) {
                session.noteImageContext("刚才那条语音的完整转写：$text")
            }
        }
    }

    private fun voiceRow(rowId: Long): ChatItem.UserVoice? =
        session.items.value.firstOrNull { it.id == rowId } as? ChatItem.UserVoice

    private fun completeTranscript(rowId: Long, text: String) {
        val row = voiceRow(rowId) ?: return
        session.replace(rowId, row.copy(transcript = text.trim(), transcribing = false, transcriptionError = null))
    }

    private fun markTranscriptionFailed(rowId: Long, reason: String) {
        val row = voiceRow(rowId) ?: return
        session.replace(rowId, row.copy(transcribing = false, transcriptionError = reason))
    }

    /**
     * 流式预览阶段判断这条回复最终会不会变成语音气泡。
     *
     * 只读取已到达的文本与当前回复模式，不触发合成/播放；判断结果与 [onReply] 保持一致，
     * 这样语音回复从第一个字开始就显示声纹占位，而不是先闪现文字再换成气泡。
     */
    fun prefersVoice(raw: String): Boolean {
        val mode = settings().replyMode
        if (mode == ReplyMode.TEXT || mode == ReplyMode.CALL) return false
        val parts = ReplyParser.parse(raw)
        if (parts.song != null) return true
        if (mode == ReplyMode.VOICE) return true
        // AUTO：标记优先；没写标记时和最终判定一样看长短与结构。
        parts.presentation?.let { return it }
        val speakable = parts.speech.any { it.isLetterOrDigit() }
        if (!speakable) {
            // 开头可能是还没接收完整的 [语音] 标记，先占位，避免标记或旁白闪成文字。
            return raw.trimStart().startsWith("[")
        }
        return TextPolicy.shouldSpeak(parts.speech)
    }

    /**
     * 统一解析后的回复落到聊天：按 [ReplyParts] 的字段决定清唱、语音还是文字。
     *
     * 标记已经在 [dev.lily.app.text.ReplyParser] 里解析过一次，这里不再解析正文，
     * 因此清唱不会被出口守卫误删。
     */
    fun onReply(reply: ReplyParts, id: Long): ChatItem? {
        val display = reply.display
        val song = reply.song
        val mode = settings().replyMode
        // 剔除旁白后还剩没剩能念的字；整条都在括号里就退回文字气泡。
        val speakable = reply.speech.any { it.isLetterOrDigit() }
        if (song != null) return when (mode) {
            ReplyMode.TEXT -> ChatItem.Assistant(id, song.lyrics)
            ReplyMode.CALL -> {
                if (speakable) offerIncomingReply(song.lyrics)
                ChatItem.Assistant(id, song.lyrics)
            }
            ReplyMode.AUTO, ReplyMode.VOICE ->
                if (speakable) voiceReply(song.lyrics, id, song) else ChatItem.Assistant(id, song.lyrics)
        }
        return when (mode) {
            // 看情况：优先信模型的标记；没写标记时只把短句当语音。
            ReplyMode.AUTO -> when {
                !speakable -> null
                reply.presentation == true -> voiceReply(display, id)
                reply.presentation == false -> null
                TextPolicy.shouldSpeak(reply.speech) -> voiceReply(display, id)
                else -> null
            }
            ReplyMode.TEXT -> null
            ReplyMode.VOICE -> if (speakable) voiceReply(display, id) else null
            ReplyMode.CALL -> {
                if (speakable) offerIncomingReply(display)
                ChatItem.Assistant(id, display)
            }
        }
    }

    private fun offerIncomingReply(text: String) {
        scope.launch(Dispatchers.Main.immediate) {
            if (call().ringIncoming(text)) openCall()
        }
    }

    /**
     * Adds the bubble immediately (so ordering is kept), then synthesizes the full audio.
     * 聊天里的语音气泡不自动播放：合成完成后落盘，等用户点击再由 [AudioPlayer] 播放。
     * - DeepSeek：一条 WebSocket 流，按 PCM 收集；
     * - 其余家：逐句合成并拼接。
     */
    private fun voiceReply(text: String, id: Long, song: SongReply? = null): ChatItem {
        fun fallback() = ChatItem.Assistant(id, song?.let {
            "给你唱两句 · TTS 清唱\n${it.lyrics}\n语音合成失败，先给你看歌词。"
        } ?: text)
        scope.launch {
            val startedAt = System.nanoTime()
            val current = settings()
            val runtime = current.runtime
            // 按当前引擎换算音色（硅基 / 豆包 的 voice id 不通用），切换后立刻用新引擎。
            val tts = runtime.tts(current.persona.voice, current.persona.gender)
            val ttsFallback = runtime.ttsFallback(current.persona.voice, current.persona.gender)
            runtime.voiceNotice(current.persona.voice)?.let { android.util.Log.w("Lily", "voice: $it") }
            if (!tts.configured) {
                session.replace(id, fallback())
                return@launch
            }
            // 一条回复只用一个表演指令：CosyVoice2 的情绪只能写在 input 里（没有 emotion 参数）。
            // 指令只写情绪，不写语速/音量；模型给的 emotion 若带了这类说明，一并剔除。
            val instruction = song?.let { "用${it.emotion}的情绪清唱以下歌词。" }
                ?.let { TextPolicy.Speech.withoutDirection(it).ifBlank { "语气自然。" } }
                ?: TextPolicy.Speech.performance(text)
            val buffer = java.io.ByteArrayOutputStream()
            // DeepSeek 走流式 PCM；其余家仍是一句一个完整音频。
            var pcmPath = false
            if (tts.vendor == dev.lily.app.settings.VoiceVendor.DEEPSEEK) {
                pcmPath = true
                var any = false
                try {
                    engine.streamPcm(tts, text) { chunk ->
                        buffer.write(chunk)
                        any = true
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 已经收到部分音频就保留已合成的部分；一点没收到才回落豆包或文字。
                    if (!any) {
                        val alt = ttsFallback
                        if (alt == null) {
                            session.replace(id, fallback())
                            return@launch
                        }
                        buffer.reset()
                        pcmPath = false
                        try {
                            engine.stream(alt, text, instruction, null) { _, bytes ->
                                buffer.write(bytes)
                            }
                        } catch (e2: CancellationException) {
                            throw e2
                        } catch (e2: Exception) {
                            if (buffer.size() == 0) {
                                session.replace(id, fallback())
                                return@launch
                            }
                        }
                    }
                }
            } else {
                try {
                    engine.stream(tts, text, instruction, ttsFallback) { _, bytes ->
                        buffer.write(bytes)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 已经合成出部分音频就保留前半段；一句都没成功才退回文字。
                    if (buffer.size() == 0) {
                        session.replace(id, fallback())
                        return@launch
                    }
                }
            }
            val raw = if (pcmPath) PcmStreamPlayer.wav(buffer.toByteArray()) else buffer.toByteArray()
            val file = audio.saveReply(id, raw) ?: run {
                session.replace(id, fallback())
                return@launch
            }
            session.replace(id, ChatItem.AssistantVoice(
                id = id,
                file = file.absolutePath,
                durationMs = AudioStore.durationMs(file),
                songLyrics = song?.lyrics,
                songEmotion = song?.emotion,
                spokenText = text,
            ))
            android.util.Log.i(
                "Lily",
                "voice: ready id=$id chars=${text.length} elapsed=${(System.nanoTime() - startedAt) / 1_000_000}ms",
            )
            audio.cleanup()
        }
        return ChatItem.AssistantVoice(id, "", 0, songLyrics = song?.lyrics, songEmotion = song?.emotion, spokenText = text)
    }
}
