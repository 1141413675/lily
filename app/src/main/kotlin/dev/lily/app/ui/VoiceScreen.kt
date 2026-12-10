package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.persona.Gender
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.persona.Voices
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.voice.Speaker
import dev.lily.app.voice.VoiceApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

private const val VOICE_PREVIEW_LINE = "那就慢一点，不用赶。"

/**
 * 「声音」页：试听、音色、语速、克隆入口。
 *
 * 只列当前引擎自己的音色——豆包 2.0 的 id 在 3.0 上会直接报错，混在一起只会让人选坏。
 */
@Composable
internal fun VoiceScreen(
    graph: AppGraph,
    settings: RoleSettings,
    onSaveSettings: (RoleSettings) -> Boolean,
    onBack: () -> Unit,
    onOpenClone: (() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    val persona = settings.persona
    val runtime = settings.runtime
    val provider = runtime.voiceVendor
    val clones by graph.clones.voices.collectAsStateWithLifecycle()
    val cloneVoices = clones.filter { it.vendor == provider }

    val picked = persona.voice.trim()
    val current = when (provider) {
        VoiceVendor.DOUBAO -> picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.doubaoDefault(persona.gender)
        VoiceVendor.DOUBAO3 -> picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.doubao3Default(persona.gender)
        VoiceVendor.DEEPSEEK -> picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.deepseekDefault(persona.gender)
        VoiceVendor.SILICONFLOW -> picked.takeIf { Voices.vendorOf(it) == provider } ?: Voices.defaultVoice(persona.gender)
        else -> picked.ifBlank { provider.defaultVoice }
    }

    val (femaleVoices, maleVoices) = Voices.forVendor(provider)
    val currentGender = Voices.of(current)?.gender
    var previewing by remember { mutableStateOf(false) }
    var hint by remember { mutableStateOf<String?>(null) }
    var speed by remember(settings.speechSpeed) { mutableStateOf(settings.speechSpeed) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val speaker = remember { Speaker(File(context.cacheDir, "voice").apply { mkdirs() }) }
    val api = remember { VoiceApi() }
    DisposableEffect(speaker) { onDispose { speaker.stop() } }

    fun select(id: String) {
        onSaveSettings(settings.copy(persona = persona.copy(voice = id, voiceChosen = true)))
    }

    LilySubpage(title = stringResource(R.string.persona_voice), onBack = onBack) {
        LilySection {
            LilyCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(Space.xl)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LilyIconButton(
                            icon = if (previewing) Icons.Outlined.Stop else Icons.Outlined.PlayArrow,
                            contentDescription = if (previewing) "停止试听" else "试听",
                            tone = IconButtonTone.SECONDARY,
                            onClick = {
                                if (previewing) {
                                    speaker.stop()
                                    previewing = false
                                } else {
                                    hint = null
                                    previewing = true
                                    val voice = runtime.tts(current, persona.gender)
                                    scope.launch {
                                        try {
                                            val audio = withContext(Dispatchers.IO) { api.speak(voice, VOICE_PREVIEW_LINE) }
                                            withContext(Dispatchers.Main) {
                                                speaker.play(audio) { previewing = false }
                                            }
                                        } catch (e: Exception) {
                                            previewing = false
                                            hint = e.message ?: context.getString(R.string.persona_voice_preview_need_tts)
                                        }
                                    }
                                }
                            },
                        )
                        Spacer(Modifier.padding(start = Space.lg))
                        VoiceBars(
                            playing = previewing,
                            dimmed = !previewing,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (previewing) "播放中" else "0:12",
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                        )
                    }
                    Text(
                        "试听：$VOICE_PREVIEW_LINE",
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                        modifier = Modifier.padding(top = Space.sm),
                    )
                }
            }
        }

        LilySection("音色") {
            LilyList {
                listOf(femaleVoices, maleVoices).flatten().forEach { option ->
                    VoiceRow(
                        title = option.label,
                        subtitle = option.id.substringAfterLast(':'),
                        selected = option.id == current,
                        onClick = { select(option.id) },
                    )
                }
                cloneVoices.forEach { clone ->
                    VoiceRow(
                        title = clone.name,
                        subtitle = "克隆音色",
                        selected = clone.uri == current,
                        onClick = { select(clone.uri) },
                    )
                }
            }
        }

        if (currentGender != null && persona.gender != Gender.UNSPECIFIED && currentGender != persona.gender) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.persona_voice_group_changed, currentGender.label),
                    color = palette.danger,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.weight(1f),
                )
                LilyTextButton(
                    text = "换成${persona.gender.label}声",
                    onClick = {
                        val fallback = when (provider) {
                            VoiceVendor.DOUBAO -> Voices.doubaoDefault(persona.gender)
                            VoiceVendor.DOUBAO3 -> Voices.doubao3Default(persona.gender)
                            VoiceVendor.DEEPSEEK -> Voices.deepseekDefault(persona.gender)
                            else -> Voices.defaultVoice(persona.gender)
                        }
                        select(fallback)
                    },
                )
            }
        }

        LilySection("语速") {
            LilyCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("慢", color = palette.ink3, fontSize = TypeScale.caption.size)
                    Slider(
                        value = speed,
                        onValueChange = { speed = ((it * 10).roundToInt() / 10f).coerceIn(0.8f, 1.2f) },
                        valueRange = 0.8f..1.2f,
                        steps = 3,
                        onValueChangeFinished = {
                            if (settings.speechSpeed != speed) {
                                if (!onSaveSettings(settings.copy(speechSpeed = speed))) {
                                    speed = settings.speechSpeed
                                }
                            }
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = Space.sm),
                    )
                    Text("快", color = palette.ink3, fontSize = TypeScale.caption.size)
                }
            }
        }

        LilySection {
            LilyList {
                LilyRow(
                    "克隆我的声音",
                    value = if (cloneVoices.isEmpty()) "未克隆" else "已克隆 ${cloneVoices.size} 个",
                    onClick = { onOpenClone?.invoke() },
                    showChevron = onOpenClone != null,
                )
            }
        }

        Text(
            stringResource(R.string.persona_voice_hint),
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            modifier = Modifier.padding(horizontal = Space.page, vertical = Space.lg),
        )
        hint?.let {
            Text(
                it,
                color = palette.danger,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(horizontal = Space.page),
            )
        }
        Spacer(Modifier.padding(bottom = Space.group))
    }
}

@Composable
private fun VoiceRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilyRow(
        title = title,
        subtitle = subtitle,
        showChevron = false,
        onClick = onClick,
        trailing = if (selected) {
            {
                Icon(
                    Icons.Outlined.Check,
                    contentDescription = "正在使用",
                    tint = palette.ink,
                    modifier = Modifier.size(IconSize.md),
                )
            }
        } else {
            null
        },
    )
}
