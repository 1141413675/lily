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
    val fallbackDefault = when (provider) {
        VoiceVendor.DOUBAO -> Voices.doubaoDefault(persona.gender)
        VoiceVendor.DOUBAO3 -> Voices.doubao3Default(persona.gender)
        VoiceVendor.DEEPSEEK -> Voices.deepseekDefault(persona.gender)
        VoiceVendor.SILICONFLOW -> Voices.defaultVoice(persona.gender)
        else -> provider.defaultVoice
    }
    // 显示人设里真实选中的音色；不为了好看换成默认值。
    val current = picked.ifBlank { fallbackDefault }
    val voiceMismatch = picked.isNotBlank() && Voices.vendorOf(picked) != provider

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

        if (voiceMismatch) {
            Text(
                "当前音色不属于${provider.displayName}，请从下面重新选一个；不会自动换成别的音色。",
                color = palette.danger,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(horizontal = Space.page, vertical = Space.sm),
            )
        }

        val options = femaleVoices + maleVoices
        if (provider == VoiceVendor.DOUBAO3) {
            // 3.0 音色多、语种杂：按「中文 / 英语 / 方言」分组，别让人滚七十多行。
            options.groupBy { it.desc.removePrefix("豆包 3.0 · ") }.forEach { (group, voices) ->
                LilySection(group) {
                    LilyList {
                        voices.forEach { option ->
                            VoiceRow(
                                title = option.label,
                                subtitle = null,
                                selected = option.id == current,
                                onClick = { select(option.id) },
                            )
                        }
                    }
                }
            }
            if (cloneVoices.isNotEmpty()) {
                LilySection("克隆音色") {
                    LilyList {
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
            }
        } else {
            LilySection("音色") {
                LilyList {
                    options.forEach { option ->
                        VoiceRow(
                            title = option.label,
                            subtitle = option.desc,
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
                        select(fallbackDefault)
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
                    Text(stringResource(R.string.ui_auto_9aadfb4500), color = palette.ink3, fontSize = TypeScale.caption.size)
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
                    Text(stringResource(R.string.ui_auto_e6e99d0e57), color = palette.ink3, fontSize = TypeScale.caption.size)
                }
            }
        }

        // 克隆音色只在支持复刻的引擎下有意义；豆包 2.0 只提示需要 3.0，避免克隆完却选不了。
        if (onOpenClone != null) {
            LilySection {
                LilyList {
                    if (provider.supportsVoiceCloning) {
                        LilyRow(
                            "克隆我的声音",
                            value = if (cloneVoices.isEmpty()) "未克隆" else "已克隆 ${cloneVoices.size} 个",
                            onClick = { onOpenClone.invoke() },
                            showChevron = true,
                        )
                    } else {
                        LilyRow(
                            "克隆我的声音",
                            value = "需要豆包 3.0",
                            showChevron = false,
                        )
                    }
                }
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
    subtitle: String?,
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
