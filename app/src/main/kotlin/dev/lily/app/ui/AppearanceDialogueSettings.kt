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
internal fun AppearanceScreen(graph: AppGraph, onBack: () -> Unit) {
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    SettingsSubpage("主题", onBack) {
        SettingsGroup("主题") {
            SegmentPicker(ThemeMode.entries, stored.appearance.mode, { it.label }) { mode ->
                store.save(store.current.copy(appearance = store.current.appearance.copy(mode = mode)))
            }
            SettingsNote(stringResource(R.string.appearance_mode_hint))        }
        // 明暗与背景都是「外观」，拆成两个栏目割裂了。
        // 这里就是全局的默认——每个角色可以在自己的聊天信息里单独换一张。
        SettingsGroup("聊天背景") {
            SettingsNote(stringResource(R.string.appearance_background_hint))
            ChatBackgroundSection(stored.appearance) { appearance ->
                store.save(store.current.copy(appearance = appearance))
            }
        }
    }
}

/** 一段式选择器：选中档实心主色，其余留表面色。 */
@Composable
private fun <T> SegmentPicker(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(Radius.pill))
            .background(palette.surface2)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { option ->
            val on = option == selected
            Box(
                Modifier.weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(RoundedCornerShape(Radius.pill))
                    .background(if (on) palette.accent else androidx.compose.ui.graphics.Color.Transparent)
                    .selectable(selected = on, role = Role.RadioButton) { onSelect(option) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    label(option),
                    color = if (on) palette.accentInk else palette.ink2,
                    fontSize = TypeScale.caption.size,
                    modifier = Modifier.padding(horizontal = Space.xs),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun DialogueScreen(graph: AppGraph, onBack: () -> Unit) {
    val store = graph.settings
    val stored by store.settings.collectAsStateWithLifecycle()
    var form by remember { mutableStateOf(SettingsForm.of(stored)) }
    // 和设置首页一致：改完即时落盘，数字不合法时只提示不保存。
    fun persist(next: SettingsForm) {
        form = next
        next.toSettings()?.let { p ->
            store.save(
                store.current.copy(
                    replyMode = next.base.replyMode,
                    replyModeChosen = next.base.replyModeChosen,
                    replyModeNotice = next.base.replyModeNotice,
                ),
            )
        }
    }
    SettingsSubpage(stringResource(R.string.settings_group_dialog), onBack) {
        if (form.base.replyModeNotice) {
            LilyInlineNotice(
                text = "以前固定选的文字或语音，已经改成「看情况」；想固定的话重新选一次就好。",
                actionLabel = "知道了",
                onAction = { persist(form.copy(base = form.base.copy(replyModeNotice = false))) },
            )
        }
        SettingsGroup("对话方式") {
            SegmentPicker(
                options = ReplyMode.entries,
                selected = form.base.replyMode,
                label = { stringResource(it.label()) },
            ) {
                persist(
                    form.copy(
                        base = form.base.copy(replyMode = it, replyModeChosen = true, replyModeNotice = false),
                    ),
                )
            }
            SettingsNote(stringResource(form.base.replyMode.description()))
        }
        // 分组标题和行标题原来都叫「通话悬浮窗」，读起来像同一句话说两遍，分组这里不再挂标题。
        SettingsGroup {
            CallOverlayPermissionRow()
        }
    }
}

@Composable
private fun ReplyModeSection(value: ReplyMode, onChange: (ReplyMode) -> Unit) {
    ReplyMode.entries.forEach { mode ->
        SettingsChoice(
            title = stringResource(mode.label()),
            description = stringResource(mode.description()),
            selected = value == mode,
            onSelect = { onChange(mode) },
        )
    }
}

@Composable
private fun SettingsChoice(title: String, selected: Boolean, description: String? = null, onSelect: () -> Unit) {
    val palette = LocalLilyPalette.current
    // §5/§6：卡片不描边分层。选中态用 accentSoft 底 + accentOnSoft 字，
    // RadioButton 已经表达了选中，不需要再描一次边。
    Surface(
        shape = RoundedCornerShape(Radius.lg),
        color = if (selected) palette.accentSoft else palette.surface2,
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected = selected, onClick = onSelect, role = Role.RadioButton)
                // §4：带说明是双行行，最小高 64dp。
                .heightIn(min = if (description != null) SizeTokens.rowDouble else SizeTokens.rowSingle)
                .padding(horizontal = Space.lg, vertical = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (selected) palette.accentOnSoft else palette.ink,
                )
                if (description != null) {
                    Text(
                        description,
                        // §3 设置页放大规则：说明性文字按 body（15/24）渲染。
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2,
                        modifier = Modifier.padding(top = Space.xs),
                    )
                }
            }
            RadioButton(selected = selected, onClick = null)
        }
    }
}

internal fun ReplyMode.label() = when (this) {
    ReplyMode.AUTO -> R.string.settings_reply_auto
    ReplyMode.TEXT -> R.string.settings_reply_text
    ReplyMode.VOICE -> R.string.settings_reply_voice
    ReplyMode.CALL -> R.string.settings_reply_call
}

private fun ReplyMode.description() = when (this) {
    ReplyMode.AUTO -> R.string.settings_reply_auto_desc
    ReplyMode.TEXT -> R.string.settings_reply_text_desc
    ReplyMode.VOICE -> R.string.settings_reply_voice_desc
    ReplyMode.CALL -> R.string.settings_reply_call_desc
}

