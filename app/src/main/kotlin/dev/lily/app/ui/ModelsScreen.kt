package dev.lily.app.ui

import android.media.audiofx.AcousticEchoCanceler
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.settings.MemoryEmbeddingSettings
import dev.lily.app.settings.SettingsForm
import dev.lily.app.settings.runtime

/**
 * 「模型与接口」汇集聊天、操作、记忆向量化和语音所用的连接设置。
 */
@Composable
fun ModelsScreen(graph: AppGraph, onBack: () -> Unit) {
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // 已保存的基准值：每轮的输入都与它逐字段比较，改了没存就离开一定拦得住。
    val baseline = remember(settings) { SettingsForm.of(settings) }
    var form by remember { mutableStateOf(baseline) }
    var saved by remember { mutableStateOf(false) }
    // 自定义接法暂时沿用完整表单；首次进入自动展开，不能只留一个空页面。
    var showAdvanced by remember { mutableStateOf(baseline.provisioning == dev.lily.app.settings.ProvisioningMode.CUSTOM) }
    var saveError by remember { mutableStateOf<String?>(null) }
    var askSave by remember { mutableStateOf(false) }
    val parsed = form.toSettings()
    val dirty = form != baseline
    val palette = LocalLilyPalette.current

    fun save(): Boolean {
        saveError = null
        val p = parsed ?: return false
        val persisted = graph.settings.save(p)
        if (!persisted) {
            saveError = context.getString(R.string.models_save_failed)
            return false
        }
        // 保存后按规范化结果刷新表单，避免紧接着又被判定为「有未保存改动」。
        form = SettingsForm.of(graph.settings.current)
        saved = true
        return true
    }

    // 返回箭头与系统返回共用同一条离开逻辑：有未保存改动就先问。
    fun leave() {
        if (dirty) askSave = true else onBack()
    }

    BackHandler(onBack = ::leave)

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().height(SizeTokens.topBar)) {
            IconButton(
                onClick = ::leave,
                modifier = Modifier.align(Alignment.CenterStart).padding(start = Space.sm)
                    .size(SizeTokens.touchTarget),
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = stringResource(R.string.back),
                    tint = palette.ink,
                )
            }
            Text(
                stringResource(R.string.models_title),
                style = MaterialTheme.typography.headlineMedium,
                color = palette.ink,
                modifier = Modifier.align(Alignment.Center),
            )
        }
        HorizontalDivider(thickness = SizeTokens.hairline, color = palette.line)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page)
                .padding(top = Space.page, bottom = Space.page),
            verticalArrangement = Arrangement.spacedBy(Space.page),
        ) {
            if (form.provisioning == dev.lily.app.settings.ProvisioningMode.UNIFIED) {
                UnifiedSection(
                    form = form.unified,
                    image = form.image,
                    onChange = {
                        form = form.withUnified(it)
                        saved = false
                    },
                    onImageChange = {
                        form = form.copy(image = it)
                        saved = false
                    },
                    chatTemperature = form.chat.temperature,
                    onChatTemperatureChange = {
                        form = form.copy(chat = form.chat.copy(temperature = it))
                        saved = false
                    },
                    chatBaseUrl = form.chat.baseUrl,
                    onChatBaseUrlChange = {
                        form = form.copy(chat = form.chat.copy(baseUrl = it))
                        saved = false
                    },
                    chatProtocol = form.chat.protocol,
                    onChatProtocolChange = {
                        form = form.copy(chat = form.chat.copy(protocol = it))
                        saved = false
                    },
                    advanced = showAdvanced,
                    onAdvancedChange = { showAdvanced = it },
                    modelRequest = form.modelRequest,
                    onModelRequest = {
                        form = form.copy(modelRequest = it)
                        saved = false
                    },
                    directory = graph.modelDirectory,
                    refreshDirectory = { baseUrl, key ->
                        graph.modelDirectory.refreshIfDue(baseUrl, key, force = true)
                    },
                )
            }
            if (form.provisioning == dev.lily.app.settings.ProvisioningMode.CUSTOM) {
                SettingsRow(
                    title = stringResource(R.string.models_advanced_settings),
                    value = "",
                    onClick = { showAdvanced = !showAdvanced },
                )
            }
            if (showAdvanced) {
            SettingsGroup(stringResource(R.string.models_provisioning_title)) {
                ProvisioningSection(form.provisioning) {
                    form = form.copy(provisioning = it)
                    saved = false
                }
            }
            SettingsGroup(stringResource(R.string.models_usage_title)) {
                UsageSection(graph.usageStore, settings.unified)
            }
            // 「发图」的行为开关原来单独占一个页面，和这里重复；现在归到模型这一页。
            SettingsGroup("发图") {
                SettingsRow(
                    title = stringResource(R.string.settings_image_default_title),
                    description = stringResource(R.string.settings_image_default_desc),
                    trailing = {
                        LilySwitch(checked = form.image.enabled) {
                            form = form.copy(image = form.image.copy(enabled = it))
                            saved = false
                        }
                    },
                )
                SettingsRow(
                    title = "生成自拍",
                    description = "用你设的头像做参考，保持长相一致；没设头像时只发生活场景。",
                    trailing = {
                        LilySwitch(checked = form.image.includeSelfie) {
                            form = form.copy(image = form.image.copy(includeSelfie = it))
                            saved = false
                        }
                    },
                )
                SettingsNote("每个角色能不能发图，在角色的聊天信息里单独设；这里是新建角色时的默认值。")
            }
            if (form.provisioning == dev.lily.app.settings.ProvisioningMode.CUSTOM) {
                SettingsGroup(stringResource(R.string.settings_chat_model)) {
                    KeyHint(stringResource(R.string.models_vendor_key_hint))
                    ModelSection(
                        model = form.chat,
                        purpose = dev.lily.app.settings.ModelPurpose.CHAT,
                        onChange = {
                            form = form.copy(chat = it)
                            saved = false
                        },
                        onVendor = {
                            form = form.withChatVendor(it)
                            saved = false
                        },
                        modelRequest = form.modelRequest,
                        onModelRequest = {
                            form = form.copy(modelRequest = it)
                            saved = false
                        },
                        directory = graph.modelDirectory,
                        refreshDirectory = { baseUrl, key ->
                            graph.modelDirectory.refreshIfDue(baseUrl, key, force = true)
                        },
                    )
                }

                SettingsGroup(stringResource(R.string.settings_operator_model)) {
                    KeyHint(stringResource(R.string.models_vendor_key_hint))
                    ModelSection(
                        model = form.operator,
                        purpose = dev.lily.app.settings.ModelPurpose.OPERATOR,
                        onChange = {
                            form = form.copy(operator = it)
                            saved = false
                        },
                        onVendor = {
                            form = form.withOperatorVendor(it)
                            saved = false
                        },
                        modelRequest = form.modelRequest,
                        onModelRequest = {
                            form = form.copy(modelRequest = it)
                            saved = false
                        },
                        directory = graph.modelDirectory,
                    )
                    TextButton(
                        onClick = {
                            // 操作模型沿用聊天模型的厂商与 Key，只把模型名换成视觉模型。
                            form = form.copy(
                                operator = form.operator.copy(
                                    baseUrl = form.chat.baseUrl,
                                    apiKey = form.chat.apiKey,
                                    vendor = form.chat.vendor,
                                    protocol = form.chat.protocol,
                                ),
                            )
                            saved = false
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.ink2),
                    ) { Text(stringResource(R.string.settings_copy_chat)) }
                }

                SettingsGroup(stringResource(R.string.settings_background_model)) {
                    SettingsNote(stringResource(R.string.models_background_hint))
                    ModelSection(
                        model = form.background,
                        purpose = dev.lily.app.settings.ModelPurpose.CHAT,
                        onChange = {
                            form = form.copy(background = it)
                            saved = false
                        },
                        onVendor = {
                            form = form.withBackgroundVendor(it)
                            saved = false
                        },
                        modelRequest = form.modelRequest,
                        onModelRequest = {
                            form = form.copy(modelRequest = it)
                            saved = false
                        },
                        directory = graph.modelDirectory,
                        refreshDirectory = { baseUrl, key ->
                            graph.modelDirectory.refreshIfDue(baseUrl, key, force = true)
                        },
                    )
                }

                SettingsGroup(stringResource(R.string.models_embedding_title)) {
                    MemoryEmbeddingSection(form.memoryEmbedding) {
                        form = form.copy(memoryEmbedding = it)
                        saved = false
                    }
                }

                SettingsGroup(stringResource(R.string.settings_asr)) {
                    SettingsNote(stringResource(R.string.models_asr_provider_hint))
                    AsrSection(form.asr) {
                        form = form.copy(asr = it)
                        saved = false
                    }
                }

                SettingsGroup(stringResource(R.string.settings_tts)) {
                    SettingsNote(stringResource(R.string.models_tts_provider_hint))
                    TtsSection(form.tts) {
                        form = form.copy(tts = it)
                        saved = false
                    }
                    SettingsNote(stringResource(R.string.models_voice_hint))
                }
            }
            // 通话方式与接法无关：一体化里也用得到，所以放在自定义分支之外。
            SettingsGroup(stringResource(R.string.settings_call_mode)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    LilyChip(
                        selected = !form.realtimeEnabled,
                        onClick = {
                            form = form.copy(realtimeEnabled = false)
                            saved = false
                        },
                        label = stringResource(R.string.models_call_mode_turn),
                    )
                    LilyChip(
                        selected = form.realtimeEnabled,
                        onClick = {
                            form = form.copy(realtimeEnabled = true)
                            saved = false
                        },
                        label = stringResource(R.string.models_call_mode_realtime),
                    )
                }
                SettingsNote(
                    stringResource(
                        if (form.realtimeEnabled) {
                            R.string.models_call_mode_realtime_hint
                        } else {
                            R.string.models_call_mode_turn_hint
                        },
                    ),
                )
                    if (form.realtimeEnabled) {
                        val echoCancellation = remember {
                            runCatching { AcousticEchoCanceler.isAvailable() }.getOrDefault(false)
                        }
                        // 设备能力与配置在选的时候就说清楚，别等接通了才发现插不了话。
                        if (!echoCancellation) {
                            SettingsNote(stringResource(R.string.models_call_mode_no_aec))
                        }
                        // 一体化接法下实时通道沿用统一语音密钥，别拿这一栏的空值误报「还没配置」。
                        val realtimeKey = if (form.provisioning == dev.lily.app.settings.ProvisioningMode.UNIFIED) {
                            settings.runtime.realtime().apiKey
                        } else {
                            form.realtime.apiKey
                        }
                        if (realtimeKey.isBlank()) {
                            SettingsNote(stringResource(R.string.models_call_mode_not_configured))
                        }
                        KeyHint(stringResource(R.string.models_key_doubao_realtime))
                        VoiceSection(form.realtime) {
                            form = form.copy(realtime = it)
                            saved = false
                        }
                        SettingsNote(stringResource(R.string.settings_realtime_hint))
                    }
            }
            }
        }
        Surface(color = palette.surface) {
            Column {
                HorizontalDivider(color = palette.line)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.sm),
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LilyButton(
                        enabled = parsed != null,
                        onClick = { save() },
                        text = stringResource(R.string.settings_save),
                    )
                    if (saved) {
                        SettingsValue(
                            stringResource(R.string.settings_saved),
                            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        )
                    }
                }
                saveError?.let {
                    LilyErrorNotice(it, Modifier.padding(horizontal = Space.page, vertical = Space.sm))
                }
            }
        }
    }

    if (askSave) {
        LilyConfirmDialog(
            title = stringResource(R.string.models_unsaved_title),
            text = stringResource(R.string.models_unsaved_body),
            confirmLabel = stringResource(R.string.models_unsaved_save),
            dismissLabel = stringResource(R.string.models_unsaved_stay),
            extraLabel = stringResource(R.string.models_unsaved_discard),
            confirmEnabled = parsed != null,
            dismissOnConfirm = false,
            error = saveError,
            onConfirm = { if (save()) { askSave = false; onBack() } },
            onExtra = { askSave = false; onBack() },
            onDismiss = { askSave = false },
        )
    }
}

@Composable
private fun MemoryEmbeddingSection(
    value: MemoryEmbeddingSettings,
    onChange: (MemoryEmbeddingSettings) -> Unit,
) {
    // 挑一家就把地址与常用向量模型预填好；也可以自己填地址。
    // 同样做成抽屉 + 搜索：横排一排 chip 放不下，最后几家会被挤出屏幕。
    var sheet by remember { mutableStateOf(false) }
    ModelVendorEntry(value.vendor) { sheet = true }
    if (sheet) {
        EmbeddingVendorPickerSheet(
            current = value.vendor,
            onPick = { vendor ->
                onChange(
                    if (vendor == dev.lily.app.settings.ModelVendor.CUSTOM) {
                        value.copy(vendor = vendor)
                    } else {
                        value.preset(vendor)
                    },
                )
            },
            onDismiss = { sheet = false },
        )
    }
    SettingsRow(
        title = stringResource(R.string.models_embedding_switch),
        trailing = {
            LilySwitch(
                checked = value.enabled,
                onCheckedChange = { onChange(value.copy(enabled = it)) },
            )
        },
    )
    SettingsNote(stringResource(R.string.models_embedding_disclosure))
    if (!value.enabled) return

    var showKey by remember { mutableStateOf(false) }
    val normalized = value.normalized()
    val urlError = value.baseUrl.isNotBlank() && normalized.requestUrl == null
    val modelError = value.model.isNotBlank() && !normalized.modelValid
    val keyError = !normalized.keyValid
    LilyTextField(
        value = value.baseUrl,
        onValueChange = { if (it.length <= MemoryEmbeddingSettings.MAX_BASE_URL) onChange(value.copy(baseUrl = it)) },
        label = { Text(stringResource(R.string.models_embedding_base_url)) },
        placeholder = { Text(stringResource(R.string.ui_auto_e7a2ce195d)) },
        supportingText = { Text(stringResource(R.string.models_embedding_base_hint)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        isError = urlError,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = value.model,
        onValueChange = { if (it.length <= MemoryEmbeddingSettings.MAX_MODEL) onChange(value.copy(model = it)) },
        label = { Text(stringResource(R.string.models_embedding_model)) },
        isError = modelError,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = value.apiKey,
        onValueChange = { if (it.length <= MemoryEmbeddingSettings.MAX_API_KEY) onChange(value.copy(apiKey = it)) },
        label = { Text(stringResource(R.string.models_embedding_api_key)) },
        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { showKey = !showKey }) {
                Icon(
                    if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(if (showKey) R.string.settings_hide_key else R.string.settings_show_key),
                )
            }
        },
        supportingText = if (keyError) ({ Text(stringResource(R.string.models_embedding_key_invalid)) }) else null,
        isError = keyError,
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    if (!normalized.configured) SettingsNote(stringResource(R.string.models_embedding_incomplete))
}

/** 每张模型卡上方的 Key 归属提示：填之前就知道该用哪家的 Key。 */
@Composable
private fun KeyHint(text: String) = SettingsNote(text)
