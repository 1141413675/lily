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

@Composable
internal fun ModelPageGroup(
    title: String?,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    SettingsGroup(title = title, contentSpacing = 0.dp, content = content)
}

/** 温度数值按一位小数显示；拖动时不会产生一长串浮点尾数。 */
internal fun formatTemperature(value: Double): String =
    if (value % 1.0 == 0.0) value.toInt().toString() else String.format(java.util.Locale.US, "%.1f", value)

/** 设计稿的 2dp 细轨道；保留 Material Slider 的手势、语义与热区。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TemperatureSlider(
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
internal fun VendorDesignRow(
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
internal fun DesignCheck(selected: Boolean) {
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
internal fun VendorCapabilitySummary(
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
internal fun ImageOverrideFields(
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
internal fun capabilityStatus(binding: dev.lily.app.settings.CapabilityBinding): String =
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
internal fun ArkAccountSection(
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
internal const val VOLC_SPEECH_KEYS_URL =
    "https://console.volcengine.com/speech/new/setting/apikeys?projectName=default"

/** 方舟控制台的 API Key 管理页与用量统计页。 */
internal const val ARK_KEYS_URL =
    "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"
internal const val ARK_USAGE_URL =
    "https://console.volcengine.com/ark/region:ark+cn-beijing/usage"

internal fun openUrl(context: android.content.Context, url: String) {
    runCatching {
        context.startActivity(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)),
        )
    }
}

internal fun voiceModelLabel(id: String): String = when {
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
internal fun UnifiedVoiceModelField(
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
internal fun UnifiedModelField(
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
internal fun ModelPriceBlock(model: dev.lily.app.settings.ArkModel) {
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
