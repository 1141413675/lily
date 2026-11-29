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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import dev.lily.app.R
import dev.lily.app.settings.ArkCatalog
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
            .background(palette.surfaceLow, RoundedCornerShape(Radius.md))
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
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.bg,
    ) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.page)) {
            Text(
                stringResource(R.string.models_provisioning_sheet_title),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.padding(bottom = Space.md),
            )
            ProvisioningMode.entries.forEach { mode ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(mode) }
                        .padding(vertical = Space.md),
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
    onChange: (SettingsForm.UnifiedForm) -> Unit,
) {
    var vendorMenu by remember { mutableStateOf(false) }
    var showKey by remember { mutableStateOf(false) }
    val provider = form.toSettings()
    val context = LocalContext.current

    FieldLabel(stringResource(R.string.models_unified_vendor)) {
        OutlinedButton(onClick = { vendorMenu = true }, modifier = Modifier.fillMaxWidth()) {
            Text(form.vendor.displayName, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_vendor))
        }
    }
    if (vendorMenu) {
        VendorPickerSheet(
            current = form.vendor,
            onPick = { onChange(form.copy(vendor = it)) },
            onDismiss = { vendorMenu = false },
        )
    }

    OutlinedTextField(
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
    SettingsNote(stringResource(R.string.models_unified_key_hint))

    if (provider.isVolcano) {
        SettingsNote(stringResource(R.string.models_ark_key_hint))
        if (provider.looksLikeArkOnlyKey) {
            SettingsNote(stringResource(R.string.models_ark_key_ark_only))
        }
        // 语音用另一把密钥：方舟的 `ark-` Key 调不了豆包语音。
        var showVoiceKey by remember { mutableStateOf(false) }
        OutlinedTextField(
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
        SettingsNote(stringResource(R.string.models_unified_voice_key_hint))
        if (provider.voiceKeyLooksArkOnly) {
            SettingsNote(stringResource(R.string.models_unified_voice_key_ark_only))
        }
        // 能力体检：一次问清服务端「哪些开通了、哪些没开通」，
        // 免得一项一项撞报错。
        VolcCapabilityCheck(
            voiceKey = form.voiceApiKey.ifBlank { form.apiKey },
            arkKey = form.apiKey,
        )
        // 一键直达语音控制台的 API Key 管理页，别让人去方舟控制台白找。
        TextButton(onClick = {
            val intent = android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse(VOLC_SPEECH_KEYS_URL),
            )
            runCatching { context.startActivity(intent) }
        }) {
            Text(stringResource(R.string.models_unified_voice_key_where))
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
        if (effectiveVoiceKey == null) {
            SettingsNote(stringResource(R.string.models_unified_voice_key_need_one))
        } else {
            val preset = form.ttsVendor.ttsPreset()
            VoiceTestButton(
                SettingsForm.VoiceForm(
                    baseUrl = form.ttsVendor.ttsBaseUrl,
                    model = provider.ttsModelForVendor,
                    apiKey = effectiveVoiceKey,
                    voice = preset.voice,
                    // 豆包 2.0 把模型版本放在 X-Api-Resource-Id 头里；3.0 不需要。
                    resourceId = if (form.ttsVendor == VoiceVendor.DOUBAO) provider.ttsModelForVendor else "",
                ),
            )
            // 识别是另一条接口、另一个资源，密钥通不通要单独验。
            AsrTestButton(
                SettingsForm.AsrForm(
                    vendor = VoiceVendor.DOUBAO,
                    byVendor = mapOf(
                        VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                            baseUrl = dev.lily.app.settings.VoiceSettings.DOUBAO_ASR_BASE_URL,
                            model = provider.asrModel.ifBlank {
                                dev.lily.app.settings.VoiceSettings.DOUBAO_ASR_RESOURCE_ID
                            },
                            apiKey = effectiveVoiceKey,
                            resourceId = provider.asrModel.ifBlank {
                                dev.lily.app.settings.VoiceSettings.DOUBAO_ASR_RESOURCE_ID
                            },
                        ),
                    ),
                ),
            )
        }
    }

    UnifiedModelField(
        label = stringResource(R.string.models_ark_model_chat),
        hint = stringResource(R.string.models_ark_model_chat_hint),
        value = form.chatModel,
        vendor = form.vendor,
        purpose = dev.lily.app.settings.ModelPurpose.CHAT,
        onChange = { onChange(form.copy(chatModel = it)) },
    )
    UnifiedModelField(
        label = stringResource(R.string.models_ark_model_operator),
        hint = stringResource(R.string.models_ark_model_operator_hint),
        value = form.operatorModel,
        vendor = form.vendor,
        purpose = dev.lily.app.settings.ModelPurpose.OPERATOR,
        onChange = { onChange(form.copy(operatorModel = it)) },
    )
    // 发图：只有服务方真有这个接口才在这里挑。
    if (provider.supportsImage) {
        UnifiedModelField(
            label = stringResource(R.string.models_ark_model_image),
            value = form.imageModel.ifBlank { provider.effectiveImageModel },
            vendor = form.vendor,
            purpose = dev.lily.app.settings.ModelPurpose.IMAGE,
            onChange = { onChange(form.copy(imageModel = it)) },
        )
        SettingsNote(stringResource(R.string.models_purpose_image))
    } else {
        SettingsNote(stringResource(R.string.models_unified_no_image_hint))
    }

    // 朗读与识别只有火山方舟带豆包语音；挑别家时语音仍归「语音朗读」那边管。
    if (form.vendor == ModelVendor.ARK) {
        // 先选第几代豆包语音，再选模型。
        // 2.0 是 WebSocket 双向流；3.0 支持复刻与设计音色。
        SettingsNote(stringResource(R.string.models_purpose_tts))
        UnifiedVoiceModelField(
            label = stringResource(R.string.models_ark_model_tts),
            value = form.ttsVendor.displayName,
            choices = listOf(
                dev.lily.app.settings.VoiceVendor.DOUBAO.displayName,
                dev.lily.app.settings.VoiceVendor.DOUBAO3.displayName,
            ),
            onChange = { picked ->
                val vendor = dev.lily.app.settings.VoiceVendor.entries
                    .firstOrNull { it.displayName == picked } ?: form.ttsVendor
                onChange(form.copy(ttsVendor = vendor, ttsModel = vendor.ttsModels.firstOrNull().orEmpty()))
            },
        )
        SettingsNote(stringResource(R.string.models_purpose_asr))
        UnifiedVoiceModelField(
            label = stringResource(R.string.models_ark_model_asr),
            value = form.asrModel,
            choices = dev.lily.app.settings.VoiceVendor.DOUBAO.asrModels,
            onChange = { onChange(form.copy(asrModel = it)) },
        )
    }

    if (form.vendor == ModelVendor.ARK) {
        ArkAccountSection(form, onChange)
    }
}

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
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    SettingsNote(stringResource(R.string.models_ark_account_hint))

    OutlinedTextField(
        value = form.accessKeyId,
        onValueChange = { onChange(form.copy(accessKeyId = it)) },
        label = { Text(stringResource(R.string.models_ark_access_key_id)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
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
            scope.launch {
                val result = runCatching { refreshOfficialPrices(form, priceFile) }
                refreshing = false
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
    if (message != null) SettingsNote(message!!)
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

private fun voiceModelLabel(id: String): String = when {
    id.contains("seed-tts-3") -> "豆包 3.0（新一代）"
    id.contains("seed-tts-2") -> "豆包 2.0（稳定版）"
    id.contains("seedasr") -> "语音识别"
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
    choices: List<String>,
    onChange: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    FieldLabel(label) {
        Box {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { menu = true }, enabled = choices.isNotEmpty()) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_model))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                choices.forEach { id ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(voiceModelLabel(id))
                                Text(id, style = MaterialTheme.typography.bodySmall)
                            }
                        },
                        onClick = {
                            menu = false
                            onChange(id)
                        },
                    )
                }
            }
        }
    }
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
) {
    var menu by remember { mutableStateOf(false) }
    // 候选按用途分流：聊天列聊天的，发图列生图的，操作只列能看图的。
    val choices = remember(vendor, purpose) {
        if (vendor == ModelVendor.ARK) {
            ArkCatalog.modelsFor(purpose).map { it.id }
        } else {
            vendor.modelsFor(purpose)
        }
    }
    val selected = ArkCatalog.byId(value)

    FieldLabel(label) {
        Box {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { menu = true }, enabled = choices.isNotEmpty()) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_model))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                choices.forEach { id ->
                    val model = ArkCatalog.byId(id)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(model?.displayName ?: id)
                                if (model != null) {
                                    Text(model.priceText, style = MaterialTheme.typography.bodySmall)
                                }
                                // 这一项能不能干这个用途，说清楚，别让用户自己猜。
                                if (purpose == dev.lily.app.settings.ModelPurpose.OPERATOR &&
                                    model != null && !model.vision
                                ) {
                                    Text(
                                        stringResource(R.string.models_ark_text_only),
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        },
                        onClick = {
                            menu = false
                            onChange(id)
                        },
                    )
                }
            }
        }
    }
    if (hint.isNotBlank()) SettingsNote(hint)

    if (selected != null) {
        ModelPriceBlock(selected)
        // 操作模型必须能看图，否则它看不清屏幕，操作会一直失败。
        if (purpose == dev.lily.app.settings.ModelPurpose.OPERATOR && !selected.vision) {
            SettingsNote(stringResource(R.string.models_ark_needs_vision))
        }
    } else if (value.isNotBlank()) {
        SettingsNote(stringResource(R.string.models_ark_price_unknown))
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
            .padding(horizontal = Space.lg, vertical = Space.md),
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
            color = palette.accentOnSoft.copy(alpha = 0.72f),
        )
    }
    if (model.note.isNotBlank()) {
        SettingsNote(model.note, Modifier.padding(top = Space.sm))
    }
}
