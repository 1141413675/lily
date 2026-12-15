package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.voice.DoubaoTts3
import dev.lily.app.voice.SampleRecorder
import dev.lily.app.voice.Speaker
import dev.lily.app.voice.VoiceApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

private data class Segment(val file: File, val ms: Long)

private const val SEGMENT_COUNT = 3
private const val MAX_SEGMENT_MS = 60_000L
private const val MIN_SEGMENT_MS = 2_000L

/**
 * 克隆声音的录音页：同一句念三段，三段齐了才提交。
 *
 * 三段拼成一个 wav 再上传，供应商只认一个样本文件；拼完的本机副本在生成后删掉。
 */
@Composable
internal fun VoiceCloneRecordScreen(
    graph: AppGraph,
    settings: RoleSettings,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalLilyPalette.current
    val api = remember { VoiceApi() }
    val speaker = remember { Speaker(File(context.cacheDir, "voice").apply { mkdirs() }) }
    val recorder = remember { SampleRecorder(context) }
    val mic = rememberMicPermission()
    // 统一接入下语音密钥存在 runtime 里，不能只看 byVendor 的原始配置。
    val currentTts = settings.runtime.tts(settings.persona.voice, settings.persona.gender)
    val silicon = currentTts.takeIf { it.vendor == VoiceVendor.SILICONFLOW }
        ?: settings.tts.configOf(VoiceVendor.SILICONFLOW)
    val volcano = currentTts.takeIf { it.vendor == VoiceVendor.DOUBAO3 }
        ?: settings.tts.configOf(VoiceVendor.DOUBAO3)
    // 优先跟随当前朗读引擎；没配才在两家支持复刻的引擎里找一家。
    val vendor = when (settings.runtime.voiceVendor) {
        VoiceVendor.DOUBAO3 -> VoiceVendor.DOUBAO3.takeIf { volcano.apiKey.isNotBlank() }
        VoiceVendor.SILICONFLOW -> VoiceVendor.SILICONFLOW.takeIf { silicon.configured }
        else -> when {
            volcano.apiKey.isNotBlank() -> VoiceVendor.DOUBAO3
            silicon.configured -> VoiceVendor.SILICONFLOW
            else -> null
        }
    }

    var segments by remember { mutableStateOf<List<Segment?>>(List(SEGMENT_COUNT) { null }) }
    var recording by remember { mutableStateOf<Int?>(null) }
    var elapsed by remember { mutableLongStateOf(0L) }
    var playing by remember { mutableStateOf<Int?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var uploading by remember { mutableStateOf(false) }
    var consentOpen by remember { mutableStateOf(false) }
    var consent by remember { mutableStateOf(false) }

    val tooShort = stringResource(R.string.voice_record_too_short)
    val micDenied = stringResource(R.string.voice_record_denied)
    val micBusy = stringResource(R.string.voice_record_failed)
    val sentence = stringResource(R.string.voice_record_sentence)
    val generateFailed = stringResource(R.string.voice_record_generate_failed)
    val allRecorded = segments.all { it != null }
    val nextIndex = segments.indexOfFirst { it == null }
    val shownIndex = recording ?: nextIndex.takeIf { it >= 0 } ?: 0

    fun stopRecording() {
        val index = recording ?: return
        val ms = recorder.elapsedMs()
        recording = null
        elapsed = 0L
        val file = recorder.stop()
        if (file == null || ms < MIN_SEGMENT_MS) {
            file?.delete()
            error = tooShort
            return
        }
        error = null
        segments = segments.toMutableList().also { it[index] = Segment(file, ms) }
    }

    fun startRecording(index: Int) {
        if (!mic.granted) {
            mic.request()
            error = micDenied
            return
        }
        speaker.stop()
        playing = null
        if (!recorder.start()) {
            error = micBusy
            return
        }
        segments = segments.toMutableList().also {
            it[index]?.file?.deleteSafely()
            it[index] = null
        }
        error = null
        elapsed = 0L
        recording = index
    }

    fun togglePlay(index: Int) {
        val segment = segments[index] ?: return
        if (playing == index) {
            speaker.stop()
            playing = null
            return
        }
        speaker.stop()
        playing = index
        speaker.play(segment.file) { playing = null }
    }

    fun submit() {
        if (!allRecorded || vendor == null) return
        val chosen = vendor
        val total = segments.sumOf { it?.ms ?: 0L }
        val minMs = if (chosen == VoiceVendor.DOUBAO3) 10_000L else 8_000L
        val maxMs = if (chosen == VoiceVendor.DOUBAO3) 60_000L else 30_000L
        if (total < minMs || total > maxMs) {
            error = context.getString(
                R.string.voice_record_length,
                (total / 1000).toInt(),
                chosen.displayName,
                (minMs / 1000).toInt(),
                (maxMs / 1000).toInt(),
            )
            return
        }
        error = null
        consent = false
        consentOpen = true
    }

    fun generate() {
        consentOpen = false
        val files = segments.mapNotNull { it?.file }
        val chosen = vendor ?: return
        if (files.size != SEGMENT_COUNT) return
        uploading = true
        error = null
        scope.launch {
            var merged: File? = null
            try {
                merged = withContext(Dispatchers.IO) { concatWav(files) }
                    ?: throw IllegalStateException(generateFailed)
                var cloneDemoUrl = ""
                val uri = if (chosen == VoiceVendor.DOUBAO3) {
                    val first = withContext(Dispatchers.IO) {
                        DoubaoTts3.cloneVoice(volcano, merged.readBytes(), List(SEGMENT_COUNT) { sentence }.joinToString(""))
                    }
                    cloneDemoUrl = first.demoAudioUrl.orEmpty()
                    if (first.ready) {
                        first.speakerId
                    } else {
                        awaitVoiceReady(volcano, first.speakerId)
                    }
                } else {
                    val name = "我的声音 ${graph.clones.voices.value.size + 1}"
                    withContext(Dispatchers.IO) { api.cloneVoice(silicon, name, sentence, merged) }
                }
                withContext(Dispatchers.Main) {
                    graph.clones.add(
                        uri,
                        "我的声音 ${graph.clones.voices.value.size + 1}",
                        vendor = chosen,
                        demoUrl = cloneDemoUrl,
                    )
                    uploading = false
                    files.forEach { it.deleteSafely() }
                    segments = List(SEGMENT_COUNT) { null }
                    onDone()
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    uploading = false
                    error = e.message ?: generateFailed
                }
            } finally {
                merged?.deleteSafely()
            }
        }
    }

    // 录音时每 120ms 刷一次计时；到 60 秒自动收尾，避免样本过长。
    LaunchedEffect(recording) {
        if (recording == null) return@LaunchedEffect
        while (true) {
            delay(120)
            elapsed = recorder.elapsedMs()
            if (elapsed >= MAX_SEGMENT_MS) {
                stopRecording()
                break
            }
        }
    }

    val segmentsState = rememberUpdatedState(segments)
    DisposableEffect(Unit) {
        onDispose {
            recorder.cancel()
            speaker.stop()
            segmentsState.value.forEach { it?.file?.deleteSafely() }
        }
    }

    LilySubpage(title = stringResource(R.string.voice_clone_title), onBack = onBack) {
        LilySection {
            LilyCard(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                    Text(
                        "念这句话",
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                    )
                    Text(
                        sentence,
                        color = palette.ink,
                        fontSize = TypeScale.headline.size,
                        lineHeight = TypeScale.headline.line,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = Space.sm),
                    )
                    Text(
                        stringResource(R.string.voice_record_hint),
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                        modifier = Modifier.padding(top = Space.sm),
                    )
                }
            }
        }
        if (uploading) {
            Column(
                Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                SpinningArc(size = 28.dp, color = palette.accent, description = "正在生成音色")
                Text(
                    stringResource(R.string.voice_record_generating),
                    color = palette.ink2,
                    fontSize = TypeScale.body.size,
                    lineHeight = TypeScale.body.line,
                    modifier = Modifier.padding(top = Space.lg),
                )
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(start = Space.page, end = Space.page, top = Space.xxl),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Surface(shape = CircleShape, color = palette.accent, modifier = Modifier.size(88.dp)) {
                    IconButton(
                        onClick = {
                            when {
                                recording != null -> stopRecording()
                                allRecorded -> Unit
                                else -> startRecording(nextIndex)
                            }
                        },
                        enabled = !allRecorded || recording != null,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Icon(
                            if (recording != null) Icons.Outlined.Stop else Icons.Outlined.Mic,
                            contentDescription = if (recording != null) "停止录音" else "开始录音",
                            tint = palette.accentInk,
                            modifier = Modifier.size(IconSize.xl),
                        )
                    }
                }
                VoiceBars(
                    playing = recording != null || playing != null,
                    dimmed = recording == null && playing == null,
                    modifier = Modifier.padding(top = Space.lg),
                )
                Text(
                    if (recording != null) formatClock(elapsed) else if (allRecorded) {
                        stringResource(R.string.voice_record_all)
                    } else {
                        stringResource(R.string.voice_record_tip_tap)
                    },
                    color = palette.ink2,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = Space.sm),
                )
                if (!allRecorded) {
                    Text(
                        stringResource(R.string.voice_record_segment, shownIndex + 1),
                        color = palette.ink3,
                        fontSize = TypeScale.label.size,
                        lineHeight = TypeScale.label.line,
                        modifier = Modifier.padding(top = Space.xs),
                    )
                }
            }
        }
        error?.let { message ->
            Text(
                message,
                color = palette.danger,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(start = Space.page, end = Space.page, top = Space.lg),
            )
        }
        LilySection(stringResource(R.string.voice_record_section)) {
            LilyList {
                repeat(SEGMENT_COUNT) { index ->
                    val segment = segments[index]
                    LilyRow(
                        title = stringResource(R.string.voice_record_seg_title, index + 1),
                        subtitle = when {
                            recording == index -> stringResource(R.string.voice_record_recording)
                            segment != null -> formatClock(segment.ms)
                            else -> stringResource(R.string.voice_record_unrecorded)
                        },
                        showChevron = false,
                        trailing = {
                            if (segment != null) {
                                LilyIconButton(
                                    icon = Icons.Outlined.PlayArrow,
                                    contentDescription = stringResource(R.string.voice_record_play),
                                    onClick = { togglePlay(index) },
                                    tone = if (playing == index) IconButtonTone.PRIMARY else IconButtonTone.GHOST,
                                )
                                LilyIconButton(
                                    icon = Icons.Outlined.Refresh,
                                    contentDescription = stringResource(R.string.voice_record_redo),
                                    onClick = {
                                        if (recording != null) stopRecording()
                                        startRecording(index)
                                    },
                                    tone = IconButtonTone.GHOST,
                                )
                            }
                        },
                    )
                }
            }
        }
        if (!uploading) {
            LilySection {
                LilyButton(
                    text = stringResource(R.string.voice_record_submit),
                    onClick = ::submit,
                    enabled = allRecorded && vendor != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    when {
                        vendor == null -> stringResource(R.string.voice_record_not_configured)
                        !mic.granted -> stringResource(R.string.voice_record_need_mic)
                        else -> stringResource(R.string.voice_record_submit_hint)
                    },
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(top = Space.sm),
                )
            }
        }
        Spacer(Modifier.height(Space.group))
    }

    if (consentOpen) {
        LilySheet(onDismiss = { consentOpen = false }, title = stringResource(R.string.voice_record_consent_title)) {
            Text(
                stringResource(R.string.voice_record_consent),
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
            )
            Text(
                stringResource(R.string.voice_record_privacy),
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(top = Space.sm),
            )
            Row(
                Modifier.fillMaxWidth().padding(top = Space.lg),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LilySwitch(checked = consent, onCheckedChange = { consent = it })
                Text(
                    stringResource(R.string.voice_record_consent),
                    color = palette.ink2,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(start = Space.lg).weight(1f),
                )
            }
            LilyButton(
                text = stringResource(R.string.voice_record_generate),
                onClick = { if (consent) generate() },
                enabled = consent,
                modifier = Modifier.fillMaxWidth().padding(top = Space.xl),
            )
        }
    }
}

private fun File.deleteSafely() {
    runCatching { delete() }
}

private fun formatClock(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

/** 三段一样是 16k 单声道 16bit，只要去掉各自 44 字节头再拼起来。 */
private fun concatWav(files: List<File>): File? {
    if (files.isEmpty()) return null
    val data = ByteArrayOutputStream()
    files.forEach { file ->
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        if (bytes.size <= 44 || bytes[0] != 'R'.code.toByte() || bytes[1] != 'I'.code.toByte()) return null
        data.write(bytes, 44, bytes.size - 44)
    }
    val pcm = data.toByteArray()
    if (pcm.isEmpty()) return null
    val out = ByteArrayOutputStream(44 + pcm.size)
    fun le32(v: Int) = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(),
        ((v shr 24) and 0xFF).toByte(),
    )
    fun le16(v: Int) = byteArrayOf((v and 0xFF).toByte(), ((v shr 8) and 0xFF).toByte())
    out.write("RIFF".toByteArray())
    out.write(le32(36 + pcm.size))
    out.write("WAVEfmt ".toByteArray())
    out.write(le32(16))
    out.write(le16(1))
    out.write(le16(1))
    out.write(le32(16_000))
    out.write(le32(32_000))
    out.write(le16(2))
    out.write(le16(16))
    out.write("data".toByteArray())
    out.write(le32(pcm.size))
    out.write(pcm)
    val file = runCatching { File.createTempFile("voice-clone-", ".wav", files.first().parentFile) }.getOrNull() ?: return null
    return runCatching { file.apply { writeBytes(out.toByteArray()) } }.getOrNull()
}

private suspend fun awaitVoiceReady(config: VoiceSettings, speakerId: String): String {
    val deadline = System.currentTimeMillis() + 120_000L
    while (System.currentTimeMillis() < deadline) {
        delay(3_000L)
        val state = withContext(Dispatchers.IO) { DoubaoTts3.queryVoice(config, speakerId) }
        if (state.ready) return state.speakerId.ifBlank { speakerId }
    }
    throw IllegalStateException("音色还在训练，稍后再来生成一次。")
}
