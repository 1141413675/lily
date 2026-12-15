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
internal fun VoiceSection(voice: SettingsForm.VoiceForm, onChange: (SettingsForm.VoiceForm) -> Unit) {
    var showKey by remember { mutableStateOf(false) }
    val context = LocalContext.current
    LilyTextField(
        value = voice.baseUrl,
        onValueChange = { onChange(voice.copy(baseUrl = it)) },
        label = { Text(stringResource(R.string.settings_base_url)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        singleLine = true,
        trailingIcon = { CopyUrlButton(voice.baseUrl, context) },
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = voice.model,
        onValueChange = { onChange(voice.copy(model = it)) },
        label = { Text(stringResource(R.string.settings_model)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    LilyTextField(
        value = voice.apiKey,
        onValueChange = { onChange(voice.copy(apiKey = it)) },
        label = { Text(stringResource(R.string.settings_api_key)) },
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

/**
 * 语音识别：挑一家，编辑这一家的配置。
 *
 * 各家配置都留着，切回来不用重填。
 */
@Composable
internal fun AsrSection(form: SettingsForm.AsrForm, onChange: (SettingsForm.AsrForm) -> Unit) {
    VoiceVendorChips(
        vendors = VoiceVendor.entries.filter { it.supportsAsr },
        current = form.vendor,
        onPick = { onChange(form.copy(vendor = it)) },
    )
    val current = form.active
    VoiceSection(current) { onChange(form.withVendor(form.vendor, it)) }
    SettingsNote(form.vendor.keyHint)
    val missing = form.toSettings().missing
    if (missing.isNotEmpty()) {
        SettingsNote(stringResource(R.string.models_asr_incomplete, missing.joinToString("、")))
    }
}

/**
 * 语音厂商：做成一行入口 + 底部抽屉。
 *
 * 原来七家横排一行放不下（要 943dp，屏宽 350dp），
 * 后三家会被挤出屏幕，根本点不到。抽屉 + 搜索后随便加。
 */
@Composable
internal fun VoiceVendorChips(
    vendors: List<VoiceVendor>,
    current: VoiceVendor,
    onPick: (VoiceVendor) -> Unit,
) {
    var sheet by remember { mutableStateOf(false) }
    val known = vendors.firstOrNull { it == current } ?: current
    VoiceVendorEntry(known) { sheet = true }
    if (sheet) {
        VoiceVendorPickerSheet(
            current = current,
            onPick = onPick,
            onDismiss = { sheet = false },
        )
    }
}
/** 模型页字段：标签单独一行放在输入框上方并留出间距，和输入框边框脱开。 */

@Composable
internal fun TtsSection(form: SettingsForm.TtsForm, onChange: (SettingsForm.TtsForm) -> Unit) {
    VoiceVendorChips(
        vendors = VoiceVendor.entries.filter { it.supportsTts },
        current = form.vendor,
        onPick = { onChange(form.copy(vendor = it)) },
    )
    val current = form.active
    VoiceSection(current) { onChange(form.withVendor(form.vendor, it)) }
    SettingsNote(form.vendor.keyHint)
    SettingsNote(stringResource(R.string.models_voice_hint))
    // 方舟的密钥调不了豆包语音——填错了这里就直接说，别等认证失败。
    if (current.apiKey.trim().startsWith("ark-", ignoreCase = true)) {
        SettingsNote(stringResource(R.string.models_unified_voice_key_ark_only))
    }
    VoiceTestButton(current)
}

/**
 * 「测试语音」：填完立刻知道对不对，不用等下次说话才发现认证失败。
 *
 * 走的是真实朗读链路，所以报出来的原因跟实际通话会遇到的完全一样。
 */
@Composable
internal fun VoiceTestButton(config: SettingsForm.VoiceForm, enabled: Boolean = true) {
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    TextButton(
        modifier = Modifier.tapTarget(),
        enabled = !testing && enabled,
        onClick = {
            testing = true
            result = null
            scope.launch {
                val outcome = runCatching {
                    val bytes = dev.lily.app.voice.VoiceApi().speak(
                        config.toSettings(),
                        "测试",
                    )
                    context.getString(R.string.models_unified_voice_test_ok, bytes.size)
                }
                testing = false
                result = outcome.fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: it.javaClass.simpleName },
                )
            }
        },
    ) {
        if (testing) {
            // §8：状态用动效，不用句子。读屏仍靠 contentDescription 说明。
            PulsingDots(description = stringResource(R.string.models_unified_voice_testing))
        } else {
            Text(stringResource(R.string.models_unified_voice_test))
        }
    }
    result?.let { VoiceTestResult(it) }
}

/**
 * 「体检」：把火山引擎的各项能力挨个试一遍。
 *
 * 火山按资源授权，同一把 Key 可能这个能用那个不能用；
 * 与其让用户一次次撞报错，不如一次列清楚。
 */
@Composable
internal fun VolcCapabilityCheck(
    voiceKey: String,
    checking: Boolean,
    onCheck: () -> Unit,
) {
    TextButton(
        modifier = Modifier.tapTarget(),
        enabled = !checking && voiceKey.isNotBlank(),
        onClick = onCheck,
    ) {
        if (checking) {
            PulsingDots(description = stringResource(R.string.models_unified_voice_testing))
        } else {
            Text(stringResource(R.string.models_unified_capability_check))
        }
    }
}

/** 测试结果：失败要看得见，别和成功一样都是灰字。 */
@Composable
private fun VoiceTestResult(text: String) {
    val failed = text.contains("失败") || text.contains("错误") || text.contains("异常")
    if (failed) LilyErrorNotice(text) else SettingsNote(text)
}

/** 体检结果卡：在触发它的按钮下面展开，不用滚到别处找。 */
@Composable
internal fun CapabilityResultCard(results: List<dev.lily.app.voice.VolcCapability.Result>) {
    CapabilityResultList(results)
}

/**
 * 「测试识别」：拿最近一次通话录下的用户语音去跑一遍识别。
 *
 * 用已有录音而不是现录，不用麦克风权限、不打扰用户；
 * 识别走的是跟「按住说话」完全一样的链路，报错原因也就完全一致。
 */
@Composable
internal fun AsrTestButton(asr: SettingsForm.AsrForm, enabled: Boolean = true) {
    var testing by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    TextButton(
        modifier = Modifier.tapTarget(),
        enabled = !testing && enabled,
        onClick = {
            testing = true
            result = null
            scope.launch {
                val outcome = runCatching {
                    val sample = latestUserRecording(context)
                        ?: error("没有可用的录音：先打一次语音通话，或在聊天页按住说一次话。")
                    val text = dev.lily.app.voice.VoiceApi().transcribe(
                        asr.toSettings(),
                        sample,
                    )
                    if (text.isBlank()) "识别失败：没有识别出内容。" else "识别成功：$text"
                }
                testing = false
                result = outcome.fold(
                    onSuccess = { it },
                    onFailure = { it.message ?: it.javaClass.simpleName },
                )
                // 真机日志常常读不到，把结果落盘，方便排查。
                runCatching {
                    context.filesDir.resolve("asr-test.txt").writeText(
                        "${result.orEmpty()}\n",
                    )
                }
            }
        },
    ) {
        if (testing) {
            PulsingDots(description = stringResource(R.string.models_unified_voice_testing))
        } else {
            Text(stringResource(R.string.models_unified_asr_test))
        }
    }
    result?.let { VoiceTestResult(it) }
}

/** 最近一次通话录下的用户语音（u-*.wav）；没有就返回 null。 */
private fun latestUserRecording(context: android.content.Context): java.io.File? {
    val calls = context.filesDir.resolve("calls")
    val newest = calls.listFiles()?.filter { it.isDirectory }?.maxByOrNull { it.name } ?: return null
    return newest.listFiles()
        ?.filter { it.isFile && it.name.startsWith("u-") && it.name.endsWith(".wav") }
        ?.maxByOrNull { it.name }
}

/** 单行 URL 显示不下时，提供一个复制完整地址的入口。 */
