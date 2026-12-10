package dev.lily.app.ui

import androidx.compose.ui.Alignment
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material.icons.outlined.Check
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.lily.api.ModelConfig
import dev.lily.api.ModelDirectory
import dev.lily.api.ModelRole
import dev.lily.llm.LlmCapabilities
import dev.lily.llm.TemperatureRule
import dev.lily.app.R
import dev.lily.app.settings.ArkCatalog
import dev.lily.app.settings.ModelRequestSettings
import dev.lily.app.settings.ModelVendor
import dev.lily.app.settings.ProvisioningMode
import dev.lily.app.settings.SettingsForm
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.volc.ArkControlPlane
import dev.lily.app.volc.PriceBook
import dev.lily.app.volc.VolcCredential
import kotlinx.coroutines.launch
import java.io.File

/**
 * 「模型接法」：一体化还是自定义。
 *
 * - **一体化**：挑一个服务方，一个 Key 打通它的全部模型。适合火山方舟这种
 *   「一个账号什么都有」的服务。
 * - **自定义**：语言、语音、通话各挑各的厂家。适合各家各有优势的情况。
 */
@Composable
internal fun ProvisioningSection(
    mode: ProvisioningMode,
    onMode: (ProvisioningMode) -> Unit,
) {
    var sheet by remember { mutableStateOf(false) }
    val palette = LocalLilyPalette.current
    SettingsNote(stringResource(R.string.models_provisioning_hint))
    // 和其它服务方选择一样：一行入口 + 底部抽屉，形态统一。
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surface2, RoundedCornerShape(Radius.md))
            .clickable { sheet = true }
            .padding(horizontal = Space.xl, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(
                    if (mode == ProvisioningMode.UNIFIED) {
                        R.string.models_provisioning_unified
                    } else {
                        R.string.models_provisioning_custom
                    },
                ),
                style = MaterialTheme.typography.headlineMedium,
                color = palette.ink,
            )
            Text(
                stringResource(
                    if (mode == ProvisioningMode.UNIFIED) {
                        R.string.models_provisioning_unified_hint
                    } else {
                        R.string.models_provisioning_custom_hint
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
        }
        Text("›", style = MaterialTheme.typography.headlineMedium, color = palette.ink2)
    }
    if (sheet) {
        ProvisioningPickerSheet(
            current = mode,
            onPick = {
                onMode(it)
                sheet = false
            },
            onDismiss = { sheet = false },
        )
    }
}

/** 选接法的抽屉：两种，各带一句说明。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProvisioningPickerSheet(
    current: ProvisioningMode,
    onPick: (ProvisioningMode) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_provisioning_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.lg),
            )
            ProvisioningMode.entries.forEach { mode ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(mode) }
                        .padding(vertical = Space.lg),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(
                                if (mode == ProvisioningMode.UNIFIED) {
                                    R.string.models_provisioning_unified
                                } else {
                                    R.string.models_provisioning_custom
                                },
                            ),
                            style = MaterialTheme.typography.bodyLarge,
                            color = palette.ink,
                        )
                        Text(
                            stringResource(
                                if (mode == ProvisioningMode.UNIFIED) {
                                    R.string.models_provisioning_unified_hint
                                } else {
                                    R.string.models_provisioning_custom_hint
                                },
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                        )
                    }
                    if (mode == current) {
                        Icon(
                            Icons.Outlined.Check,
                            contentDescription = stringResource(R.string.models_vendor_selected),
                            tint = palette.accent,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                }
            }
        }
    }
}

/**
 * 一体化面板：一个服务方、一个 Key、几个模型。
 *
 * 结构是：先选服务方，填它的 Key，再挑模型——模型下面直接写着价格，
 * 选之前就知道大概要花多少钱。
 */
@Composable
internal fun UnifiedSection(
    form: SettingsForm.UnifiedForm,
    image: dev.lily.app.settings.ImageSettings,
    onChange: (SettingsForm.UnifiedForm) -> Unit,
    onImageChange: (dev.lily.app.settings.ImageSettings) -> Unit,
    /** 温度属于聊天模型配置；一体化模式继续复用同一份持久化字段。 */
    chatTemperature: String = "",
    onChatTemperatureChange: (String) -> Unit = {},
    chatBaseUrl: String = "",
    onChatBaseUrlChange: (String) -> Unit = {},
    chatProtocol: dev.lily.api.ApiProtocol = dev.lily.api.ApiProtocol.OPENAI,
    onChatProtocolChange: (dev.lily.api.ApiProtocol) -> Unit = {},
    /** 低频诊断与高级模型项默认折叠，主页面只保留设计稿里的四组。 */
    advanced: Boolean = false,
    onAdvancedChange: (Boolean) -> Unit = {},
    /** 请求层的用户选择：思考强度 / 图片精细度。 */
    modelRequest: ModelRequestSettings = ModelRequestSettings(),
    onModelRequest: (ModelRequestSettings) -> Unit = {},
    /** 模型目录：只读「是否即将下线」，手动刷新入口也走它。 */
    directory: ModelDirectory? = null,
    refreshDirectory: (suspend (String, String) -> Boolean)? = null,
) {
    var vendorMenu by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    var showConnection by remember { mutableStateOf(false) }
    // 模型选择走底部抽屉（DESIGN.md §7）：模型有二十来个，
    // 下拉菜单既长又难找，还会被窗口高度裁掉一半。
    var picking by remember { mutableStateOf<dev.lily.app.settings.ModelPurpose?>(null) }
    var pickingVoice by remember { mutableStateOf(false) }
    var pickingAsr by remember { mutableStateOf(false) }
    var capabilityChecking by remember { mutableStateOf(false) }
    var capabilityResults by remember { mutableStateOf<List<dev.lily.app.voice.VolcCapability.Result>?>(null) }
    val provider = form.toSettings()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // 体检：一次问清服务端「哪些开通了、哪些没开通」，免得一项一项撞报错。
    fun runCapabilityCheck() {
        capabilityChecking = true
        capabilityResults = null
        scope.launch {
            val list = runCatching {
                dev.lily.app.voice.VolcCapability(context).probe(
                    key = form.voiceApiKey.ifBlank { form.apiKey },
                    arkKey = form.apiKey,
                    arkModel = form.chatModel,
                )
            }.getOrElse { e ->
                listOf(
                    dev.lily.app.voice.VolcCapability.Result(
                        "error", "体检", false, e.message ?: e.javaClass.simpleName,
                    ),
                )
            }
            capabilityChecking = false
            capabilityResults = list
        }
    }

    ModelPageGroup(stringResource(R.string.models_vendor_title)) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
            val vendors = ModelVendor.unifiedFeatured +
                if (form.vendor in ModelVendor.unifiedFeatured) emptyList() else listOf(form.vendor)
            vendors.forEach { vendor ->
                VendorDesignRow(
                    vendor = vendor,
                    selected = form.vendor == vendor,
                    onClick = { onChange(form.switchVendor(vendor)) },
                )
                HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
            }
            // 26 家厂商全部保留；主界面只摊开设计稿示例的三家，其余从这里搜索选择。
            SettingsRow(
                title = stringResource(R.string.models_vendor_all),
                onClick = { vendorMenu = true },
                value = "",
            )
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
        }
    }
    if (vendorMenu) {
        VendorPickerSheet(
            current = form.vendor,
            unified = true,
            onPick = { onChange(form.switchVendor(it)) },
            onDismiss = { vendorMenu = false },
        )
    }

    ModelPageGroup(stringResource(R.string.models_section_models)) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
            SettingsRow(
                title = stringResource(R.string.models_chat_model),
                value = ArkCatalog.byId(form.chatModel)?.displayName ?: form.chatModel,
                onClick = { picking = dev.lily.app.settings.ModelPurpose.CHAT },
                modifier = Modifier,
            )
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
            if (provider.isVolcano || provider.isDeepSeek) {
                SettingsRow(
                    title = stringResource(R.string.models_voice_asr),
                    value = when {
                        provider.isDeepSeek -> stringResource(R.string.models_voice_native_deepseek)
                        else -> voiceModelLabel(form.asrModel)
                    },
                    onClick = if (provider.isVolcano) ({ pickingAsr = true }) else null,
                    modifier = Modifier,
                )
                HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
                SettingsRow(
                    title = stringResource(R.string.models_voice_tts),
                    value = when {
                        provider.isDeepSeek -> stringResource(R.string.models_voice_native_deepseek)
                        else -> form.ttsVendor.displayName
                    },
                    onClick = if (provider.isVolcano) ({ pickingVoice = true }) else null,
                    modifier = Modifier,
                )
            } else {
                SettingsRow(
                    title = stringResource(R.string.models_voice_asr),
                    value = stringResource(R.string.models_capability_shared),
                    modifier = Modifier,
                )
                HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
                SettingsRow(
                    title = stringResource(R.string.models_voice_tts),
                    value = stringResource(R.string.models_capability_shared),
                    modifier = Modifier,
                )
            }
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
        }
    }

    val temperatureProtocol = if (form.apiKey.isNotBlank() && form.vendor != ModelVendor.CUSTOM) {
        form.vendor.protocol
    } else {
        chatProtocol
    }
    val temperatureValid = chatTemperature.isBlank() ||
        dev.lily.app.settings.SettingsForm.parseTemperature(chatTemperature, temperatureProtocol) != null
    val chatConfig = remember(form.vendor, form.chatModel, form.apiKey, chatTemperature, temperatureProtocol) {
        ModelConfig(
            role = ModelRole.CHAT,
            baseUrl = form.vendor.baseUrl,
            model = form.chatModel,
            apiKey = form.apiKey,
            temperature = chatTemperature.toDoubleOrNull(),
            protocol = temperatureProtocol,
            family = form.vendor.takeIf { it != ModelVendor.CUSTOM }?.family,
        )
    }
    val temperatureRule = remember(chatConfig) { LlmCapabilities.temperatureRule(chatConfig) }
    val temperatureEnabled = temperatureRule is TemperatureRule.Free || temperatureRule is TemperatureRule.Clamped
    ModelPageGroup(stringResource(R.string.models_section_parameters)) {
        LilyCard {
            Column(Modifier.padding(Space.xl)) {
                Text(
                    stringResource(R.string.settings_temperature),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = LocalLilyPalette.current.ink,
                )
                if (temperatureEnabled) {
                    val range = (temperatureRule as? TemperatureRule.Clamped)?.range
                        ?: SettingsForm.temperatureRange(temperatureProtocol)
                    val current = chatTemperature.trim().toDoubleOrNull()
                        ?.coerceIn(range.start, range.endInclusive)
                        ?: 0.6.coerceIn(range.start, range.endInclusive)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.lg),
                    ) {
                        SettingsValue(stringResource(R.string.models_temperature_stable))
                        TemperatureSlider(
                            value = current.toFloat(),
                            range = range.start.toFloat()..range.endInclusive.toFloat(),
                            onValueChange = { onChatTemperatureChange(formatTemperature(it.toDouble())) },
                            modifier = Modifier.weight(1f),
                        )
                        SettingsValue(stringResource(R.string.models_temperature_lively))
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SettingsValue(
                            chatTemperature.trim().toDoubleOrNull()?.let { formatTemperature(it) }
                                ?: stringResource(R.string.models_temperature_default),
                            Modifier.weight(1f),
                        )
                        if (chatTemperature.isNotBlank()) {
                            TextButton(onClick = { onChatTemperatureChange("") }) {
                                Text(stringResource(R.string.models_temperature_reset))
                            }
                        }
                    }
                }
                if (temperatureEnabled && !temperatureValid) {
                    SettingsNote(
                        stringResource(R.string.settings_invalid_number),
                        Modifier.padding(top = Space.sm),
                    )
                }
                val note = when (val rule = temperatureRule) {
                    TemperatureRule.Free -> null
                    is TemperatureRule.Clamped -> "可调范围 ${formatTemperature(rule.range.start)}–${formatTemperature(rule.range.endInclusive)}，超出会夹到范围内再发。"
                    is TemperatureRule.Fixed -> rule.note
                    is TemperatureRule.Unsupported -> rule.note
                }
                note?.let { SettingsNote(it, Modifier.padding(top = Space.sm)) }
            }
        }
    }

    ModelPageGroup(null) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
            SettingsRow(
                title = stringResource(R.string.settings_base_url),
                value = if (form.vendor == ModelVendor.CUSTOM) {
                    "自定义"
                } else {
                    runCatching { java.net.URI(form.vendor.baseUrl).host }
                        .getOrNull() ?: form.vendor.baseUrl
                },
                onClick = { showConnection = !showConnection },
                modifier = Modifier,
            )
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
            SettingsRow(
                title = stringResource(R.string.models_unified_api_key),
                value = stringResource(
                    if (form.apiKey.isBlank()) R.string.models_key_not_saved else R.string.models_key_saved,
                ),
                onClick = { showConnection = !showConnection },
                modifier = Modifier,
            )
            HorizontalDivider(thickness = SizeTokens.hairline, color = LocalLilyPalette.current.line)
        }
    }

    if (showConnection) {
        LilyCard {
            Column(Modifier.padding(Space.xl), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
                LilyTextField(
                    value = form.apiKey,
                    onValueChange = { onChange(form.copy(apiKey = it)) },
                    label = { Text(stringResource(R.string.models_unified_api_key)) },
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = {
                        IconButton(onClick = { showKey = !showKey }) {
                            Icon(
                                if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = stringResource(
                                    if (showKey) R.string.settings_hide_key else R.string.settings_show_key,
                                ),
                            )
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SettingsNote(form.vendor.keyHintText)
                SettingsNote(
                    stringResource(
                        when {
                            provider.isDeepSeek -> R.string.models_unified_key_hint_deepseek
                            provider.looksLikeArkOnlyKey -> R.string.models_unified_key_hint_ark
                            else -> R.string.models_unified_key_hint
                        },
                    ),
                )
                if (form.vendor == ModelVendor.CUSTOM) {
                    LilyTextField(
                        value = chatBaseUrl,
                        onValueChange = onChatBaseUrlChange,
                        label = { Text(stringResource(R.string.settings_base_url)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LilyTextField(
                        value = form.chatModel,
                        onValueChange = { onChange(form.copy(chatModel = it)) },
                        label = { Text(stringResource(R.string.settings_model)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        FilterChip(
                            selected = chatProtocol == dev.lily.api.ApiProtocol.OPENAI,
                            onClick = {
                                onChatProtocolChange(dev.lily.api.ApiProtocol.OPENAI)
                            },
                            label = { Text(stringResource(R.string.models_protocol_openai)) },
                        )
                        FilterChip(
                            selected = chatProtocol == dev.lily.api.ApiProtocol.ANTHROPIC,
                            onClick = {
                                onChatProtocolChange(dev.lily.api.ApiProtocol.ANTHROPIC)
                            },
                            label = { Text(stringResource(R.string.models_protocol_anthropic)) },
                        )
                    }
                    SettingsNote(stringResource(R.string.models_protocol_hint))
                }
            }
        }
    }

    SettingsRow(
        title = stringResource(R.string.models_advanced_settings),
        description = stringResource(R.string.models_advanced_hint),
        onClick = { onAdvancedChange(!advanced) },
    )
    if (advanced) {
    if (provider.isVolcano) {
        SettingsNote(
            "建议给 Lily 单独建一把 Key（命名如 lily-android），资源范围只勾选 Lily 用到的模型。\n" +
                "三条硬约束：Key 绑定创建时的项目；接入点跨项目迁移后原 Key 立即失效；" +
                "Key 泄露会被别人花掉你的额度。",
        )
        InlineActions {
            TextButton(onClick = { openUrl(context, ARK_KEYS_URL) }) {
                Text("管理 API Key")
            }
            TextButton(onClick = { openUrl(context, ARK_USAGE_URL) }) {
                Text("看官方用量")
            }
        }
    }

    if (provider.isVolcano) {
        // 语音用另一把密钥：方舟的 `ark-` Key 调不了豆包语音。
        var showVoiceKey by remember { mutableStateOf(false) }
        LilyTextField(
            value = form.voiceApiKey,
            onValueChange = { onChange(form.copy(voiceApiKey = it)) },
            label = { Text(stringResource(R.string.models_unified_voice_key)) },
            visualTransformation = if (showVoiceKey) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false),
            trailingIcon = {
                IconButton(onClick = { showVoiceKey = !showVoiceKey }) {
                    Icon(
                        if (showVoiceKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                        contentDescription = stringResource(
                            if (showVoiceKey) R.string.settings_hide_key else R.string.settings_show_key,
                        ),
                    )
                }
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        SettingsNote(
            stringResource(
                if (provider.voiceKeyLooksArkOnly) R.string.models_unified_voice_key_hint_ark
                else R.string.models_unified_voice_key_hint_short,
            ),
        )
        // 一键直达语音控制台的 API Key 管理页，别让人去方舟控制台白找。
        InlineActions {
            TextButton(onClick = {
                val intent = android.content.Intent(
                    android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse(VOLC_SPEECH_KEYS_URL),
                )
                runCatching { context.startActivity(intent) }
            }) {
                Text(stringResource(R.string.models_unified_voice_key_where))
            }
        }
        // 填完当场验证，别等下次说话才发现认证失败。
        // 这里测的就是「记住」之后真正生效的那套配置。
        val effectiveVoiceKey = when {
            form.voiceApiKey.isNotBlank() -> form.voiceApiKey
            // 上面那把是 IAM 类型的话，一把就通吃。
            !form.apiKey.trim().startsWith("ark-", ignoreCase = true) -> form.apiKey
            // ark- 密钥调不了语音，得单独填语音密钥。
            else -> null
        }
        // 按钮位置固定：不因为「还没填密钥」就消失，用户才知道有这么个功能。
        // 填了就能点，没填就点不动并说明原因。
        val preset = form.ttsVendor.ttsPreset()
        InlineActions {
            VolcCapabilityCheck(
                voiceKey = form.voiceApiKey.ifBlank { form.apiKey },
                checking = capabilityChecking,
                onCheck = { runCapabilityCheck() },
            )
            VoiceTestButton(
                enabled = effectiveVoiceKey != null,
                config = SettingsForm.VoiceForm(
                    baseUrl = form.ttsVendor.ttsBaseUrl,
                    model = provider.ttsModelForVendor,
                    apiKey = effectiveVoiceKey.orEmpty(),
                    voice = preset.voice,
                    // 豆包 2.0 把模型版本放在 X-Api-Resource-Id 头里；3.0 不需要。
                    resourceId = if (form.ttsVendor == VoiceVendor.DOUBAO) provider.ttsModelForVendor else "",
                ),
            )
            // 识别是另一条接口、另一个资源，密钥通不通要单独验。
            AsrTestButton(
                enabled = effectiveVoiceKey != null,
                asr = SettingsForm.AsrForm(
                    vendor = VoiceVendor.DOUBAO,
                    byVendor = mapOf(
                        VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                            baseUrl = dev.lily.app.settings.VoiceSettings.DOUBAO_ASR_BASE_URL,
                            model = provider.asrModel.ifBlank {
                                dev.lily.app.settings.VoiceSettings.DOUBAO_ASR_RESOURCE_ID
                            },
                            apiKey = effectiveVoiceKey.orEmpty(),
                            resourceId = provider.asrModel.ifBlank {
                                dev.lily.app.settings.VoiceSettings.DOUBAO_ASR_RESOURCE_ID
                            },
                        ),
                    ),
                ),
            )
        }
        if (effectiveVoiceKey == null) {
            SettingsNote(stringResource(R.string.models_unified_voice_key_need_one))
        }
        // 结果就贴在诊断按钮下面。
        capabilityResults?.let { CapabilityResultCard(it) }
    }
    if (provider.isDeepSeek) {
        SettingsNote(stringResource(R.string.models_unified_deepseek_voice_hint))
    }

    UnifiedModelField(
        label = stringResource(R.string.models_ark_model_chat),
        hint = stringResource(R.string.models_ark_model_chat_hint),
        value = form.chatModel,
        vendor = form.vendor,
        purpose = dev.lily.app.settings.ModelPurpose.CHAT,
        onChange = { onChange(form.copy(chatModel = it)) },
        onPick = { picking = dev.lily.app.settings.ModelPurpose.CHAT },
    )
    ModelDirectoryNotice(
        directory = directory,
        modelId = form.chatModel,
        baseUrl = form.vendor.baseUrl,
        apiKey = form.apiKey,
        allowRefresh = form.vendor == ModelVendor.ARK,
        refresh = refreshDirectory,
    )
    ModelRequestChips(
        config = chatConfig,
        purpose = dev.lily.app.settings.ModelPurpose.CHAT,
        request = modelRequest,
        onChange = onModelRequest,
    )
    UnifiedModelField(
        label = stringResource(R.string.models_ark_model_operator),
        hint = stringResource(R.string.models_ark_model_operator_hint),
        value = form.operatorModel,
        vendor = form.vendor,
        purpose = dev.lily.app.settings.ModelPurpose.OPERATOR,
        onChange = { onChange(form.copy(operatorModel = it)) },
        onPick = { picking = dev.lily.app.settings.ModelPurpose.OPERATOR },
    )
    val operatorConfig = remember(form.vendor, form.operatorModel, form.apiKey) {
        ModelConfig(
            role = ModelRole.OPERATOR,
            baseUrl = form.vendor.baseUrl,
            model = form.operatorModel,
            apiKey = form.apiKey,
            family = form.vendor.takeIf { it != ModelVendor.CUSTOM }?.family,
        )
    }
    ModelDirectoryNotice(
        directory = directory,
        modelId = form.operatorModel,
        baseUrl = form.vendor.baseUrl,
        apiKey = form.apiKey,
        allowRefresh = false,
        refresh = refreshDirectory,
    )
    ModelRequestChips(
        config = operatorConfig,
        purpose = dev.lily.app.settings.ModelPurpose.OPERATOR,
        request = modelRequest,
        onChange = onModelRequest,
    )
    }

    // 选择抽屉不属于高级设置正文：首屏的模型行也要能打开。
    // 识别版本抽屉：1.0 / 2.0 两套资源，分别开通。
    if (pickingAsr) {
        VoiceVersionSheet(
            current = form.asrModel,
            choices = dev.lily.app.settings.VoiceVendor.DOUBAO.asrModels,
            labelOf = { voiceModelLabel(it) },
            onPick = { onChange(form.copy(asrModel = it)) },
            onDismiss = { pickingAsr = false },
        )
    }

    // 朗读版本抽屉：2.0 / 3.0 两代，音色体系不同，切换时自动换音色。
    if (pickingVoice) {
        val choices = listOf(
            dev.lily.app.settings.VoiceVendor.DOUBAO.displayName,
            dev.lily.app.settings.VoiceVendor.DOUBAO3.displayName,
        )
        VoiceVersionSheet(
            current = form.ttsVendor.displayName,
            choices = choices,
            labelOf = { it },
            onPick = { picked ->
                val vendor = dev.lily.app.settings.VoiceVendor.entries
                    .firstOrNull { it.displayName == picked } ?: form.ttsVendor
                onChange(form.copy(ttsVendor = vendor, ttsModel = vendor.ttsModels.firstOrNull().orEmpty()))
            },
            onDismiss = { pickingVoice = false },
        )
    }

    // 模型选择抽屉：按用途列出对应候选，带搜索框。
    picking?.let { purpose ->
        val models = remember(purpose, form.vendor) {
            if (form.vendor == ModelVendor.ARK) {
                ArkCatalog.modelsFor(purpose)
            } else {
                // 非方舟的模型不在方舟目录里；用 ID 造一条，价格留空。
                form.vendor.modelsFor(purpose).map { id ->
                    ArkCatalog.byId(id) ?: dev.lily.app.settings.ArkModel(
                        id = id,
                        displayName = id,
                        modality = if (purpose == dev.lily.app.settings.ModelPurpose.IMAGE) {
                            dev.lily.app.settings.ArkModality.IMAGE
                        } else {
                            dev.lily.app.settings.ArkModality.CHAT
                        },
                    )
                }
            }
        }
        val current = when (purpose) {
            dev.lily.app.settings.ModelPurpose.CHAT -> form.chatModel
            dev.lily.app.settings.ModelPurpose.OPERATOR -> form.operatorModel
            dev.lily.app.settings.ModelPurpose.IMAGE -> form.imageModel
            else -> ""
        }
        ModelPickerSheet(
            purpose = purpose,
            current = current,
            models = models,
            onPick = { id ->
                when (purpose) {
                    dev.lily.app.settings.ModelPurpose.CHAT -> onChange(form.copy(chatModel = id))
                    dev.lily.app.settings.ModelPurpose.OPERATOR -> onChange(form.copy(operatorModel = id))
                    dev.lily.app.settings.ModelPurpose.IMAGE -> onChange(form.copy(imageModel = id))
                    else -> Unit
                }
            },
            onDismiss = { picking = null },
        )
    }

    if (advanced) {
    if (provider.supportsImage) {
        UnifiedModelField(
            label = stringResource(R.string.models_ark_model_image),
            // 这里就显示真正会发出去的模型；没选就留空，不能拿包里的默认伪装成已选。
            value = form.imageModel,
            vendor = form.vendor,
            purpose = dev.lily.app.settings.ModelPurpose.IMAGE,
            hint = stringResource(R.string.models_purpose_image),
            onChange = { onChange(form.copy(imageModel = it)) },
        )
        if (form.imageModel.isBlank()) {
            SettingsNote("还没有选择生图模型；不选的话发图不可用，请先选一个。")
        }
    } else {
        SettingsNote(stringResource(R.string.models_unified_no_image_hint))
    }

    // 朗读与识别只有火山方舟带豆包语音；挑别家时语音仍归「语音朗读」那边管。
    if (form.vendor == ModelVendor.ARK) {
        // 先选第几代豆包语音，再选模型。
        // 2.0 是 WebSocket 双向流；3.0 支持复刻与设计音色。
        UnifiedVoiceModelField(
            label = stringResource(R.string.models_ark_model_tts),
            value = form.ttsVendor.displayName,
            hint = stringResource(R.string.models_purpose_tts),
            choices = listOf(
                dev.lily.app.settings.VoiceVendor.DOUBAO.displayName,
                dev.lily.app.settings.VoiceVendor.DOUBAO3.displayName,
            ),
            onChange = { picked ->
                val vendor = dev.lily.app.settings.VoiceVendor.entries
                    .firstOrNull { it.displayName == picked } ?: form.ttsVendor
                onChange(form.copy(ttsVendor = vendor, ttsModel = vendor.ttsModels.firstOrNull().orEmpty()))
            },
            onPick = { pickingVoice = true },
        )
        UnifiedVoiceModelField(
            label = stringResource(R.string.models_ark_model_asr),
            value = form.asrModel,
            hint = stringResource(R.string.models_purpose_asr),
            choices = dev.lily.app.settings.VoiceVendor.DOUBAO.asrModels,
            onChange = { onChange(form.copy(asrModel = it)) },
            onPick = { pickingAsr = true },
        )
    }

    if (form.vendor == ModelVendor.ARK) {
        ArkAccountSection(form, onChange)
    }

    VendorCapabilitySummary(form, image, onImageChange)
    }
}

/** 模型页专用分组：标题下只留 8dp，列表行之间不再额外插入 12dp。 */
@Composable
private fun ModelPageGroup(
    title: String?,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    SettingsGroup(title = title, contentSpacing = 0.dp, content = content)
}

/** 温度数值按一位小数显示；拖动时不会产生一长串浮点尾数。 */
private fun formatTemperature(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format(java.util.Locale.US, "%.1f", value)

/** 设计稿的 2dp 细轨道；保留 Material Slider 的手势、语义与热区。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemperatureSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    androidx.compose.material3.Slider(
        value = value,
        onValueChange = { onValueChange((Math.round(it * 10) / 10f)) },
        valueRange = range,
        modifier = modifier.heightIn(min = 32.dp),
        colors = androidx.compose.material3.SliderDefaults.colors(
            thumbColor = palette.ink,
            activeTrackColor = palette.ink,
            inactiveTrackColor = palette.surface3,
            activeTickColor = androidx.compose.ui.graphics.Color.Transparent,
            inactiveTickColor = androidx.compose.ui.graphics.Color.Transparent,
            disabledThumbColor = palette.line2,
            disabledActiveTrackColor = palette.line2,
            disabledInactiveTrackColor = palette.surface3,
        ),
        thumb = {
            Box(
                Modifier.size(12.dp)
                    .background(palette.ink, RoundedCornerShape(Radius.pill)),
            )
        },
        track = {
            val fraction = ((value - range.start) / (range.endInclusive - range.start))
                .coerceIn(0f, 1f)
            Box(
                Modifier.fillMaxWidth().height(2.dp)
                    .background(palette.surface3, RoundedCornerShape(Radius.pill)),
            ) {
                Box(
                    Modifier.fillMaxWidth(fraction).height(2.dp)
                        .background(palette.ink, RoundedCornerShape(Radius.pill)),
                )
            }
        },
    )
}

@Composable
private fun VendorDesignRow(
    vendor: ModelVendor,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = SizeTokens.rowSingle)
            .padding(vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                vendor.displayName,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
            )
            Text(
                vendor.unifiedCapabilityLabels(
                    chat = stringResource(R.string.models_vendor_capability_chat),
                    voice = stringResource(R.string.models_vendor_capability_voice),
                    image = stringResource(R.string.models_vendor_capability_image),
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink3,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        DesignCheck(selected)
    }
}

/** 设计稿里的 22dp 圆形勾选：选中黑底白勾，未选中只有发丝圆圈。 */
@Composable
private fun DesignCheck(selected: Boolean) {
    val palette = LocalLilyPalette.current
    Box(
        Modifier.size(22.dp)
            .background(
                if (selected) palette.ink else androidx.compose.ui.graphics.Color.Transparent,
                RoundedCornerShape(Radius.pill),
            )
            .border(
                SizeTokens.hairline,
                if (selected) palette.ink else palette.line2,
                RoundedCornerShape(Radius.pill),
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                Icons.Outlined.Check,
                contentDescription = stringResource(R.string.models_vendor_selected),
                tint = palette.surface,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

/** 设计稿模型/接口行：标题在左，当前值在右，箭头只在可点击时出现。 */
@Composable
internal fun SettingsRow(
    title: String,
    value: String,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    SettingsRow(
        title = title,
        onClick = onClick,
        trailing = {
            SettingsValue(value, Modifier.weight(1f, fill = false))
            if (onClick != null) {
                Icon(
                    Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                    contentDescription = null,
                    tint = LocalLilyPalette.current.ink3,
                    modifier = Modifier.size(IconSize.sm),
                )
            }
        },
        modifier = modifier,
    )
}

/** 这套包到底覆盖了哪六项、每项归谁；切换服务方时它们一起换。 */
@Composable
private fun VendorCapabilitySummary(
    form: SettingsForm.UnifiedForm,
    image: dev.lily.app.settings.ImageSettings,
    onImageChange: (dev.lily.app.settings.ImageSettings) -> Unit,
) {
    val pack = remember(form.vendor, form.chatModel) {
        dev.lily.app.settings.VendorCapabilityPack.of(form.vendor, form.chatModel)
    }
    SettingsNote(stringResource(R.string.models_capability_hint))
    pack.capabilities.forEach { binding ->
        // 生图真正发出去的是统一面板里选的那个模型；没选就留空，不显示包里的默认。
        val model = if (binding.capability == dev.lily.app.settings.VendorCapability.IMAGE) {
            form.imageModel.trim()
        } else {
            binding.model
        }
        SettingsRow(
            title = binding.capability.displayName,
            description = listOfNotNull(
                binding.provider.takeIf { it.isNotBlank() },
                model.takeIf { it.isNotBlank() },
                binding.note.takeIf { it.isNotBlank() },
            ).joinToString(" · ").ifBlank { null },
            trailing = { SettingsValue(capabilityStatus(binding)) },
        )
    }
    // 生图是唯一可单独指定的一项：整包没有原生生图时，就在这儿填一家，
    // 默认火山 Seedream；地址、模型、Key 任意填了别的就按填的走。
    val imageBinding = pack.of(dev.lily.app.settings.VendorCapability.IMAGE)
    if (imageBinding.source != dev.lily.app.settings.CapabilitySource.NATIVE) {
        ImageOverrideFields(image, onImageChange)
    }
}

/** DeepSeek 等没有生图接口时的单独配置；不灰、不藏，填了就能发图。 */
@Composable
private fun ImageOverrideFields(
    image: dev.lily.app.settings.ImageSettings,
    onChange: (dev.lily.app.settings.ImageSettings) -> Unit,
) {
    var showKey by remember { mutableStateOf(false) }
    SettingsNote(stringResource(R.string.models_image_override_hint))
    LilyTextField(
        value = image.baseUrl,
        onValueChange = { onChange(image.copy(baseUrl = it)) },
        label = { Text(stringResource(R.string.models_image_address)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    SettingsNote(
        stringResource(
            R.string.models_image_address_default,
            image.vendor.baseUrl.ifBlank { dev.lily.app.settings.ModelVendor.ARK.baseUrl },
        ),
    )
    LilyTextField(
        value = image.model,
        onValueChange = { onChange(image.copy(model = it)) },
        label = { Text(stringResource(R.string.models_image_model)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        modifier = Modifier.fillMaxWidth(),
    )
    SettingsNote(
        stringResource(
            R.string.models_image_model_default,
            dev.lily.app.settings.ImageSettings.DEFAULT_MODEL,
        ),
    )
    LilyTextField(
        value = image.apiKey,
        onValueChange = { onChange(image.copy(apiKey = it)) },
        label = { Text(stringResource(R.string.models_image_key)) },
        visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { showKey = !showKey }) {
                Icon(
                    if (showKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(
                        if (showKey) R.string.settings_hide_key else R.string.settings_show_key,
                    ),
                )
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    SettingsNote(stringResource(R.string.models_image_key_hint))
}

@Composable
private fun capabilityStatus(binding: dev.lily.app.settings.CapabilityBinding): String =
    stringResource(
        when (binding.source) {
            dev.lily.app.settings.CapabilitySource.NATIVE -> R.string.models_capability_native
            dev.lily.app.settings.CapabilitySource.COMPATIBLE -> R.string.models_capability_compatible
            dev.lily.app.settings.CapabilitySource.SHARED -> R.string.models_capability_shared
            dev.lily.app.settings.CapabilitySource.NONE -> R.string.models_capability_none
        },
    )

/**
 * 火山引擎账号：填了 AK/SK 才能查官方价格与官方用量。
 *
 * 数据面（模型调用）用 API Key 就够；管控面（查价格、查用量）只认 Access Key，
 * 所以这里是另一份凭证。Secret 只在本机加密保存。
 */
@Composable
private fun ArkAccountSection(
    form: SettingsForm.UnifiedForm,
    onChange: (SettingsForm.UnifiedForm) -> Unit,
) {
    var showSecret by remember { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    // 管控面凭证是可选项（只用来查官方实时价格与官方用量），
    // 不该在主流程里占两块输入框。默认折叠，需要时再展开。
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(
            stringResource(
                if (expanded) R.string.models_ark_account_collapse
                else R.string.models_ark_account_expand,
            ),
        )
    }
    if (!expanded) return

    SettingsNote(stringResource(R.string.models_ark_account_hint))

    LilyTextField(
        value = form.accessKeyId,
        onValueChange = { onChange(form.copy(accessKeyId = it)) },
        label = { Text(stringResource(R.string.models_ark_access_key_id)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = form.secretAccessKey,
        onValueChange = { onChange(form.copy(secretAccessKey = it)) },
        label = { Text(stringResource(R.string.models_ark_secret_access_key)) },
        visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        trailingIcon = {
            IconButton(onClick = { showSecret = !showSecret }) {
                Icon(
                    if (showSecret) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                    contentDescription = stringResource(
                        if (showSecret) R.string.settings_hide_key else R.string.settings_show_key,
                    ),
                )
            }
        },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    val canRefresh = form.accessKeyId.isNotBlank() && form.secretAccessKey.isNotBlank()
    // 在线价格存在本机：重启后还用它，比退回内置快照更准。
    val priceFile = remember { File(context.filesDir, "ark-prices.json") }
    LaunchedEffect(Unit) { PriceBook.loadOfficial(priceFile) }
    OutlinedButton(
        enabled = canRefresh && !refreshing,
        onClick = {
            refreshing = true
            message = null
            messageFailed = false
            scope.launch {
                val result = runCatching { refreshOfficialPrices(form, priceFile) }
                refreshing = false
                messageFailed = result.isFailure
                message = result.fold(
                    onSuccess = { context.getString(R.string.models_ark_price_refreshed, it) },
                    onFailure = { it.message ?: context.getString(R.string.models_ark_price_failed) },
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (refreshing) stringResource(R.string.models_ark_refreshing)
            else stringResource(R.string.models_ark_refresh_price),
        )
    }
    if (message != null) {
        if (messageFailed) LilyErrorNotice(message!!) else SettingsNote(message!!)
    }
    if (PriceBook.usingOfficial) {
        SettingsNote(stringResource(R.string.models_ark_price_official, PriceBook.officialCount))
    }
}

/**
 * 语音模型 id 翻成人话。
 *
 * 用户看到 `volc.seedasr.sauc.duration` 不知道是什么，只知道"那得是识别用的"。
 */
/** 火山引擎「语音技术」控制台的 API Key 管理页。 */
private const val VOLC_SPEECH_KEYS_URL =
    "https://console.volcengine.com/speech/new/setting/apikeys?projectName=default"

/** 方舟控制台的 API Key 管理页与用量统计页。 */
private const val ARK_KEYS_URL =
    "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"
private const val ARK_USAGE_URL =
    "https://console.volcengine.com/ark/region:ark+cn-beijing/usage"

private fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)),
        )
    }
}

private fun voiceModelLabel(id: String): String = when {
    id.contains("seed-tts-3") -> "豆包 3.0（新一代）"
    id.contains("seed-tts-2") -> "豆包 2.0（稳定版）"
    // 流式识别分两代，资源 ID 不同、分别开通，别把内部代号甩给用户看。
    id.contains("bigasr") -> "豆包流式识别 1.0（推荐）"
    id.contains("seedasr") -> "豆包流式识别 2.0"
    id.contains("cosyvoice") -> "CosyVoice"
    else -> id
}

/**
 * 语音模型的选择。
 *
 * 豆包语音的模型不多，直接列出即可；没选就用那家的默认。
 */
@Composable
private fun UnifiedVoiceModelField(
    label: String,
    value: String,
    hint: String = "",
    choices: List<String>,
    onChange: (String) -> Unit,
    onPick: () -> Unit = {},
) {
    CompactPickerRow(
        label = label,
        value = voiceModelLabel(value),
        hint = hint,
        hasChoices = choices.isNotEmpty(),
        onClick = onPick,
    )
}

/**
 * 拉官方价格并覆盖价格表。
 *
 * 拉不到就保持内置快照——界面永远有价格，不会空着。
 */
private suspend fun refreshOfficialPrices(form: SettingsForm.UnifiedForm, file: File): Int {
    val credential = VolcCredential(form.accessKeyId.trim(), form.secretAccessKey.trim())
    val client = ArkControlPlane()
    // 接口按不带版本号的基础名查；把清单里的模型都算上。
    val names = (ArkCatalog.chatModels + ArkCatalog.imageModels)
        .map { it.id.substringBeforeLast('-') }
        .distinct()
    val prices = client.listModelPrices(credential, names)
    if (prices.isEmpty()) throw IllegalStateException("没有查到价格")
    PriceBook.applyOfficial(prices, file)
    return prices.size
}

/**
 * 模型选择：清单下拉 + 可以直接改字。
 *
 * 下拉里每条都带价格（只有方舟的模型有价格）；选完以后下面再写一遍价格与
 * 一轮对话的估算，让「换模型要多花多少钱」在点保存之前就看得见。
 */
@Composable
private fun UnifiedModelField(
    label: String,
    value: String,
    vendor: ModelVendor,
    purpose: dev.lily.app.settings.ModelPurpose,
    hint: String = "",
    onChange: (String) -> Unit,
    onPick: () -> Unit = {},
) {
    val context = LocalContext.current
    // 候选按用途分流：聊天列聊天的，发图列生图的，操作只列能看图的。
    val choices = remember(vendor, purpose) {
        if (vendor == ModelVendor.ARK) {
            ArkCatalog.modelsFor(purpose).map { it.id }
        } else {
            vendor.modelsFor(purpose)
        }
    }
    val selected = ArkCatalog.byId(value)
    val needsVision = purpose == dev.lily.app.settings.ModelPurpose.OPERATOR &&
        selected != null && !selected.vision

    CompactPickerRow(
        label = label,
        value = selected?.displayName ?: value,
        price = selected?.priceShortText.orEmpty(),
        hint = hint,
        hasChoices = choices.isNotEmpty(),
        onClick = onPick,
    )
    // 操作模型必须能看图，否则它看不清屏幕，操作会一直失败。
    if (needsVision) {
        SettingsNote(stringResource(R.string.models_ark_needs_vision))
    }
}

/**
 * 一个模型的价格。
 *
 * 价格是这一屏唯一值得强调的数字，所以给它一块 `accentSoft` 底；
 * 模型说明与单轮估算归到弱化层，跟价格分开，别挤成一坨。
 */
@Composable
private fun ModelPriceBlock(model: dev.lily.app.settings.ArkModel) {
    val palette = LocalLilyPalette.current
    val cost = model.estimate(
        dev.lily.app.settings.ArkModel.TYPICAL_INPUT_TOKENS,
        dev.lily.app.settings.ArkModel.TYPICAL_OUTPUT_TOKENS,
    )
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = Space.sm)
            .background(palette.accentSoft, RoundedCornerShape(Radius.sm))
            .padding(horizontal = Space.lg, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(
            model.priceText,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = palette.accentOnSoft,
        )
        Text(
            stringResource(R.string.models_ark_estimate, cost),
            style = MaterialTheme.typography.bodySmall,
            color = palette.ink2,
        )
    }
    if (model.note.isNotBlank()) {
        SettingsNote(model.note, Modifier.padding(top = Space.sm))
    }
}
