package dev.lily.app.ui

import androidx.compose.foundation.shape.CircleShape
import androidx.activity.compose.BackHandler
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Api
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.api.ApiProtocol
import dev.lily.api.ImageDetail
import dev.lily.api.ModelConfig
import dev.lily.api.ModelDirectory
import dev.lily.api.ModelRole
import dev.lily.api.ThinkingEffort
import dev.lily.app.AppGraph
import dev.lily.app.BuildConfig
import dev.lily.app.R
import dev.lily.app.appearance.ThemeMode
import dev.lily.app.settings.ImageSettings
import dev.lily.app.settings.ModelPurpose
import dev.lily.app.settings.ModelRequestSettings
import dev.lily.app.settings.ModelVendor
import dev.lily.app.settings.ReplyMode
import dev.lily.app.settings.SettingsForm
import dev.lily.app.settings.SettingsSubpage
import dev.lily.app.settings.SettingsRouter
import dev.lily.app.settings.VoiceVendor
import dev.lily.app.privacy.PrivacyScreen
import dev.lily.app.wellbeing.WellbeingScreen
import dev.lily.llm.LlmCapabilities
import dev.lily.llm.LlmFeature
import dev.lily.llm.ModelCatalog
import dev.lily.llm.TemperatureRule
import kotlinx.coroutines.launch
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.content.pm.PackageManager
import androidx.compose.material.icons.outlined.Accessibility
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner

@Composable
internal fun ModelSection(
    model: SettingsForm.ModelForm,
    purpose: ModelPurpose,
    onChange: (SettingsForm.ModelForm) -> Unit,
    onVendor: (ModelVendor) -> Unit,
    /** 请求层的用户选择：思考强度 / 图片精细度；由上层整份传入并回写。 */
    modelRequest: ModelRequestSettings = ModelRequestSettings(),
    onModelRequest: (ModelRequestSettings) -> Unit = {},
    /** 模型目录：只读「是否即将下线」，手动刷新入口也走它。 */
    directory: ModelDirectory? = null,
    refreshDirectory: (suspend (String, String) -> Boolean)? = null,
) {
    var showKey by remember { mutableStateOf(false) }
    var vendorMenu by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    // 接口拉到的模型按厂商缓存；拉不到就退回内置默认，保存不依赖它。
    var fetched by remember { mutableStateOf<Map<ModelVendor, List<String>>>(emptyMap()) }
    var failed by remember { mutableStateOf<Set<ModelVendor>>(emptySet()) }
    var fetching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val custom = model.vendor == ModelVendor.CUSTOM
    // 能力表是唯一事实源：界面不自己判断「这家能不能思考、温度怎么发」。
    val capabilityConfig = remember(model.baseUrl, model.model, model.apiKey, model.protocol, model.vendor) {
        ModelConfig(
            role = if (purpose == ModelPurpose.OPERATOR) ModelRole.OPERATOR else ModelRole.CHAT,
            baseUrl = model.baseUrl,
            model = model.model,
            apiKey = model.apiKey,
            protocol = model.protocol,
            // 自定义端点没有固定方言：交给能力表按协议 / 地址推断。
            family = model.vendor.takeIf { it != ModelVendor.CUSTOM }?.family,
        )
    }
    val temperatureRule = remember(capabilityConfig) { LlmCapabilities.temperatureRule(capabilityConfig) }
    val temperatureEnabled =
        temperatureRule is TemperatureRule.Free || temperatureRule is TemperatureRule.Clamped
    val temperatureNote = when (val rule = temperatureRule) {
        TemperatureRule.Free -> null
        is TemperatureRule.Clamped -> "可填 ${rule.range.start} 到 ${rule.range.endInclusive}，超出会夹到范围内再发。"
        is TemperatureRule.Fixed -> rule.note
        is TemperatureRule.Unsupported -> rule.note
    }
    // 候选按用途分流：聊天列聊天的，操作只列能看图的（方舟那边标得准）。
    val choices = remember(model.vendor, purpose, fetched) {
        val base = if (model.vendor == ModelVendor.ARK) {
            dev.lily.app.settings.ArkCatalog.modelsFor(purpose).map { it.id }
        } else {
            model.vendor.modelsFor(purpose)
        }
        (base + fetched[model.vendor].orEmpty()).distinct()
    }

    FieldLabel("厂商") {
        OutlinedButton(onClick = { vendorMenu = true }, modifier = Modifier.fillMaxWidth()) {
            Text(model.vendor.displayName, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_vendor))
        }
    }
    if (vendorMenu) {
        VendorPickerSheet(
            current = model.vendor,
            onPick = onVendor,
            onDismiss = { vendorMenu = false },
        )
    }
    FieldLabel(stringResource(R.string.settings_base_url)) {
        LilyTextField(
            value = model.baseUrl,
            onValueChange = { if (custom) onChange(model.copy(baseUrl = it)) },
            readOnly = !custom,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            singleLine = true,
            trailingIcon = { CopyUrlButton(model.baseUrl, context) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
    FieldLabel(stringResource(R.string.settings_model)) {
        Box {
            LilyTextField(
                value = model.model,
                onValueChange = { onChange(model.copy(model = it)) },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = { modelMenu = true }, enabled = choices.isNotEmpty()) {
                        Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.models_pick_model))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                choices.forEach { name ->
                    val known = dev.lily.app.settings.ArkCatalog.byId(name)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(known?.displayName ?: name)
                                if (known != null) {
                                    Text(
                                        known.priceText,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        },
                        onClick = {
                            modelMenu = false
                            onChange(model.copy(model = name))
                        },
                    )
                }
            }
        }
    }
    // 目录按需刷新：只认方舟的接口，别家的地址发过去也拿不到东西。
    ModelDirectoryNotice(
        directory = directory,
        modelId = model.model,
        baseUrl = model.baseUrl,
        apiKey = model.apiKey,
        allowRefresh = purpose == ModelPurpose.CHAT && model.vendor == ModelVendor.ARK,
        refresh = refreshDirectory,
    )
    if (custom) {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            FilterChip(
                selected = model.protocol == ApiProtocol.OPENAI,
                onClick = { onChange(model.copy(protocol = ApiProtocol.OPENAI)) },
                label = { Text(stringResource(R.string.models_protocol_openai)) },
            )
            FilterChip(
                selected = model.protocol == ApiProtocol.ANTHROPIC,
                onClick = { onChange(model.copy(protocol = ApiProtocol.ANTHROPIC)) },
                label = { Text(stringResource(R.string.models_protocol_anthropic)) },
            )
        }
        SettingsNote(stringResource(R.string.models_protocol_hint))
    }
    FieldLabel(
        if (model.vendor.keyOptional) {
            stringResource(R.string.settings_api_key) + "（可选）"
        } else {
            stringResource(R.string.settings_api_key)
        },
    ) {
        LilyTextField(
            value = model.apiKey,
            onValueChange = { onChange(model.copy(apiKey = it)) },
            singleLine = true,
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
            modifier = Modifier.fillMaxWidth(),
        )
    }
    if (model.vendor.keyOptional) SettingsNote(stringResource(R.string.models_key_optional))
    FieldLabel(stringResource(R.string.settings_temperature)) {
        LilyTextField(
            value = model.temperature,
            onValueChange = { onChange(model.copy(temperature = it)) },
            // 固定值 / 忽略温度的模型，输入框灰置，原因写在下面。
            enabled = temperatureEnabled,
            isError = temperatureEnabled && !model.temperatureValid,
            supportingText = if (temperatureEnabled && !model.temperatureValid) {
                ({ Text(stringResource(R.string.settings_invalid_number)) })
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        temperatureNote?.let { SettingsNote(it) }
    }
    // 两项请求能力都按能力表灰置：不支持的厂商 / 模型点不动，并写明原因。
    ModelRequestChips(
        config = capabilityConfig,
        purpose = purpose,
        request = modelRequest,
        onChange = onModelRequest,
    )
    if (!custom) {
        OutlinedButton(
            enabled = !fetching && (model.apiKey.isNotBlank() || model.vendor.keyOptional),
            onClick = {
                val vendor = model.vendor
                fetching = true
                scope.launch {
                    val names = ModelCatalog.list(
                        ModelConfig(
                            role = ModelRole.CHAT,
                            baseUrl = model.baseUrl,
                            model = model.model,
                            apiKey = model.apiKey,
                            protocol = model.protocol,
                        ),
                    )
                    fetched = fetched + (vendor to names)
                    failed = if (names.isEmpty()) failed + vendor else failed - vendor
                    fetching = false
                }
            },
        ) {
            if (fetching) {
                // §8：瞬时状态用动效，屏幕上不出现「正在拉取…」这样的一句话。
                SpinningArc(description = stringResource(R.string.models_fetching))
            } else {
                Text(stringResource(R.string.models_fetch_models))
            }
        }
    }
    if (model.vendor in failed) LilyErrorNotice(stringResource(R.string.models_fetch_failed))
    SettingsNote(stringResource(R.string.models_key_hint, model.vendor.keyHintText))
}

/**
 * 请求层两项：思考强度与图片精细度。
 *
 * 支持与否只看 [LlmCapabilities.report]：不支持就把胶囊灰置，并在下面写明原因。
 * 自定义接法与一体化接法共用这一份，不各写一套。
 */
