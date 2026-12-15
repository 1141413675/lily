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
internal fun StorageScreen(graph: AppGraph, onBack: () -> Unit) {
    var usage by remember { mutableStateOf(computeStorageUsage(graph)) }

    SettingsSubpage(stringResource(R.string.settings_group_storage), onBack) {
        SettingsGroup("已用 ${formatStorageSize(usage.total)}") {
            UsageBar(usage.chat, usage.images, usage.voice)
            SettingsNote(
                "聊天 ${formatStorageSize(usage.chat)} · 图片 ${formatStorageSize(usage.images)} · 语音 ${formatStorageSize(usage.voice)}",
            )
        }
        SettingsGroup {
            SettingsRow(
                title = "清理图片缓存",
                onClick = {
                    clearStorageKind(graph, setOf("images", "photos"))
                    usage = computeStorageUsage(graph)
                },
                trailing = { SettingsValue(formatStorageSize(usage.images)) },
            )
            SettingsRow(
                title = "清理语音缓存",
                onClick = {
                    clearStorageKind(graph, setOf("audio", "calls"))
                    usage = computeStorageUsage(graph)
                },
                trailing = { SettingsValue(formatStorageSize(usage.voice)) },
            )
        }
    }
}

private data class StorageUsage(val chat: Long = 0, val images: Long = 0, val voice: Long = 0) {
    val total: Long get() = chat + images + voice
}

@Composable
private fun UsageBar(chat: Long, images: Long, voice: Long) {
    val palette = LocalLilyPalette.current
    val total = chat + images + voice
    Row(
        Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (total <= 0) {
            Box(Modifier.weight(1f).fillMaxHeight().background(palette.surface3))
        } else {
            Box(Modifier.weight(chat.toFloat()).fillMaxHeight().background(palette.ink))
            Box(Modifier.weight(images.toFloat()).fillMaxHeight().background(palette.ink2))
            Box(Modifier.weight(voice.toFloat()).fillMaxHeight().background(palette.ink3))
        }
    }
}

private fun computeStorageUsage(graph: AppGraph): StorageUsage {
    var chat = 0L
    var images = 0L
    var voice = 0L

    fun walk(dir: java.io.File) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f == graph.externalRoot || !f.isDirectory) continue
            when (f.name) {
                "chat" -> chat += dirSize(f)
                "images", "photos" -> images += dirSize(f)
                "audio", "calls" -> voice += dirSize(f)
                else -> walk(f)
            }
        }
    }

    walk(graph.app.filesDir)
    walk(graph.externalRoot)
    return StorageUsage(chat, images, voice)
}

private fun dirSize(dir: java.io.File): Long {
    var total = 0L
    dir.walkTopDown().forEach { if (it.isFile) total += it.length() }
    return total
}

private fun clearStorageKind(graph: AppGraph, dirNames: Set<String>) {
    fun clear(dir: java.io.File) {
        val children = dir.listFiles() ?: return
        for (f in children) {
            if (f == graph.externalRoot || !f.isDirectory) continue
            if (f.name in dirNames) f.deleteRecursively() else clear(f)
        }
    }
    clear(graph.app.filesDir)
    clear(graph.externalRoot)
}

private fun formatStorageSize(bytes: Long): String {
    val gb = bytes / (1024.0 * 1024.0 * 1024.0)
    if (gb >= 1.0) {
        val tenth = (gb * 10).toLong()
        return if (tenth % 10 == 0L) "${tenth / 10} GB" else "${tenth / 10}.${tenth % 10} GB"
    }
    val mb = bytes / (1024.0 * 1024.0)
    if (mb >= 1.0) return "${mb.toLong()} MB"
    val kb = bytes / 1024.0
    if (kb >= 1.0) return "${kb.toLong()} KB"
    return "0 B"
}

