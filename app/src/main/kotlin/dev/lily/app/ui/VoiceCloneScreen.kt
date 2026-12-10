package dev.lily.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.persona.Voices
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.voice.ClonedVoiceStore
import dev.lily.app.voice.DoubaoTts3
import dev.lily.app.voice.VoiceApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import dev.lily.app.voice.Speaker
import java.io.File

/**
 * 克隆我的声音：已录好的音色 + 「录三段」入口 + 设计音色。
 *
 * 录音流程在 [VoiceCloneRecordScreen]；生成成功后回到这一页，列表里就能选为默认。
 */
@Composable
internal fun VoiceCloneScreen(
    graph: AppGraph,
    settings: RoleSettings,
    onSaveSettings: (RoleSettings) -> Boolean,
    isVoiceUsedElsewhere: (String) -> Boolean,
    onBack: () -> Unit,
    onOpenRecord: () -> Unit,
) {
    val clones by graph.clones.voices.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { VoiceApi() }
    val speaker = remember { Speaker(File(context.cacheDir, "voice").apply { mkdirs() }) }
    val tts = settings.tts.configOf(VoiceVendor.SILICONFLOW)
    val currentVoice = Voices.effective(settings.persona.voice, settings.persona.gender)
    var deleting by remember { mutableStateOf<ClonedVoiceStore.ClonedVoice?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun setDefault(uri: String) {
        notice = if (onSaveSettings(settings.copy(persona = settings.persona.copy(voice = uri, voiceChosen = true)))) {
            "已设为默认音色"
        } else {
            "保存音色失败，请重试"
        }
    }

    LilySubpage(title = stringResource(R.string.voice_clone_title), onBack = onBack) {
        LilySection {
            LilyList {
                LilyRow(
                    title = stringResource(R.string.voice_clone_record_entry),
                    subtitle = stringResource(R.string.voice_clone_record_hint),
                    onClick = onOpenRecord,
                )
            }
        }
        if (clones.isNotEmpty()) {
            LilySection(stringResource(R.string.voice_clone_saved)) {
                LilyList {
                    clones.forEach { clone ->
                        LilyRow(
                            title = clone.name,
                            subtitle = if (clone.vendor == VoiceVendor.DOUBAO3) {
                                stringResource(R.string.voice_clone_kind_volcano)
                            } else {
                                stringResource(R.string.voice_clone_kind)
                            },
                            value = stringResource(R.string.voice_clone_current).takeIf { clone.uri == currentVoice },
                            onClick = { setDefault(clone.uri) },
                            trailing = {
                                LilyIconButton(
                                    icon = Icons.Outlined.DeleteOutline,
                                    contentDescription = stringResource(R.string.voice_clone_delete),
                                    onClick = { deleting = clone },
                                    tone = IconButtonTone.GHOST,
                                )
                            },
                        )
                    }
                }
            }
        }
        notice?.let { message ->
            Text(
                message,
                color = LocalLilyPalette.current.online,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(start = Space.page, end = Space.page, top = Space.sm),
            )
        }
        error?.let { message ->
            Text(
                message,
                color = LocalLilyPalette.current.danger,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.padding(start = Space.page, end = Space.page, top = Space.sm),
            )
        }
        VoiceDesignCard(graph, settings, onSetDefault = ::setDefault)
        Spacer(Modifier.height(Space.group))
    }

    deleting?.let { clone ->
        ConfirmDangerDialog(
            title = stringResource(R.string.voice_clone_delete_title, clone.name),
            text = if (clone.vendor == VoiceVendor.DOUBAO3) {
                stringResource(R.string.voice_clone_delete_volcano)
            } else {
                stringResource(R.string.voice_clone_delete_text)
            },
            confirmLabel = stringResource(R.string.voice_clone_delete),
            onConfirm = {
                if (isVoiceUsedElsewhere(clone.uri)) {
                    notice = "其他角色正在使用这个音色，请先为这些角色更换音色"
                } else {
                    scope.launch {
                        try {
                            // 火山那边没有删除接口，只删本机记录。
                            if (clone.vendor != VoiceVendor.DOUBAO3 && tts.configured) {
                                withContext(Dispatchers.IO) { api.deleteVoice(tts, clone.uri) }
                            }
                            withContext(Dispatchers.Main) {
                                if (settings.persona.voice == clone.uri) {
                                    onSaveSettings(
                                        settings.copy(
                                            persona = dev.lily.app.persona.PersonaSettings.withoutVoice(settings.persona, clone.uri),
                                        ),
                                    )
                                }
                                graph.clones.remove(clone.id)
                                notice = if (clone.vendor == VoiceVendor.DOUBAO3) {
                                    "已删掉本机记录；云端音色还在火山控制台里，需要的话去那儿删。"
                                } else {
                                    "已删除克隆音色，云端与本机记录一起清理"
                                }
                            }
                        } catch (e: Exception) {
                            withContext(Dispatchers.Main) {
                                error = e.message ?: "删除云端音色失败，本机记录保留"
                            }
                        }
                    }
                }
                deleting = null
            },
            onDismiss = { deleting = null },
        )
    }
}

/**
 * 「设计音色」：用文字描述造一个声音（火山方舟 3.0 能力）。
 *
 * 需要账号下有一个 `S_` 开头的预付费音色 id，这是火山那边要先买的，App 里代劳不了。
 */
@Composable
private fun VoiceDesignCard(
    graph: AppGraph,
    settings: RoleSettings,
    onSetDefault: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val scope = rememberCoroutineScope()
    val volcano = settings.tts.configOf(VoiceVendor.DOUBAO3)
    var speakerId by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var designText by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var created by remember { mutableStateOf<ClonedVoiceStore.ClonedVoice?>(null) }

    LilySection("设计音色") {
        LilyCard(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                Text(
                    "不用录音：写一句描述，火山给你造一个声音。",
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                )
                if (volcano.apiKey.isBlank()) {
                    Text(
                        "还没有填豆包 3.0 的密钥；去「模型与接口 → 语音」里选「豆包 3.0」并填上密钥。",
                        color = palette.danger,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                    )
                }
                LilyTextField(
                    value = speakerId,
                    onValueChange = { speakerId = it },
                    // 原始 id 是工程术语，用户只需要「编号」这一个说法。
                    label = { Text("预付费音色编号") },
                    placeholder = { Text("S_xxxxx") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LilyTextField(
                    value = prompt,
                    onValueChange = { prompt = it },
                    label = { Text("想要的音色") },
                    placeholder = { Text("女性，语速中等偏快，语调低沉有力") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LilyTextField(
                    value = designText,
                    onValueChange = { designText = it },
                    label = { Text("试听文本") },
                    placeholder = { Text("用这段话试一下声音") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    OutlinedButton(
                        enabled = !working && volcano.apiKey.isNotBlank() &&
                            speakerId.trim().startsWith("S_") && prompt.isNotBlank(),
                        onClick = {
                            working = true
                            message = null
                            scope.launch {
                                val result = runCatching {
                                    withContext(Dispatchers.IO) {
                                        DoubaoTts3.designVoice(
                                            config = volcano,
                                            speakerId = speakerId.trim(),
                                            textPrompt = prompt.trim(),
                                            demoText = designText.trim(),
                                        )
                                    }
                                }
                                working = false
                                result.fold(
                                    onSuccess = { r ->
                                        if (r.ready) {
                                            val saved = graph.clones.add(
                                                r.speakerId,
                                                prompt.trim().take(12),
                                                vendor = VoiceVendor.DOUBAO3,
                                            )
                                            created = saved
                                            message = "音色设计好了，已加进上面的列表。"
                                        } else {
                                            message = "还在设计${if (r.message.isNotBlank()) "：${r.message}" else ""}"
                                        }
                                    },
                                    onFailure = { message = it.message ?: "设计音色失败" },
                                )
                            }
                        },
                    ) {
                        // 瞬时状态用动效，不用句子。
                        if (working) {
                            SpinningArc(
                                size = IconSize.md,
                                color = palette.accent,
                                description = "正在设计音色",
                            )
                        } else {
                            Text("设计音色")
                        }
                    }
                }
                message?.let { text ->
                    Text(
                        text,
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                    )
                }
                created?.let { voice ->
                    LilyTextButton(
                        text = stringResource(R.string.voice_clone_set_default),
                        onClick = { onSetDefault(voice.uri) },
                    )
                }
            }
        }
    }
}
