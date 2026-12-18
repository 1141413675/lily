package dev.lily.app.wellbeing

import androidx.activity.compose.BackHandler
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.ui.LilyConfirmDialog
import dev.lily.app.ui.LilyInputDialog
import dev.lily.app.ui.LocalLilyPalette
import dev.lily.app.ui.SettingsGroup
import dev.lily.app.ui.SettingsNote
import dev.lily.app.ui.SettingsRow
import dev.lily.app.ui.SettingsSubpage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 导入 / 恢复数据：选文件 → 预览 → 选合并或整体替换 → 二次确认 → 写入并重建内存态。
 *
 * 真正做事的在 [DataImporter]；这一页只负责让用户看清「将恢复什么、会不会覆盖」。
 */
@Composable
internal fun DataImportScreen(graph: AppGraph, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val palette = LocalLilyPalette.current
    var stage by remember { mutableStateOf<Stage>(Stage.Idle) }
    var mode by remember { mutableStateOf(DataImporter.Mode.MERGE) }
    var confirm by remember { mutableStateOf(false) }
    var passwordRequest by remember { mutableStateOf<PasswordRequest?>(null) }
    val busy by graph.session.busy.collectAsStateWithLifecycle()
    val blocked = busy || graph.activeCallAgentId() != null

    fun leave() {
        (stage as? Stage.Ready)?.let { DataImporter.cleanup(it.preview) }
        onBack()
    }

    fun load(uri: Uri, password: CharArray?) {
        (stage as? Stage.Ready)?.let { DataImporter.cleanup(it.preview) }
        val label = uri.lastPathSegment?.substringAfterLast('/') ?: "所选文件"
        stage = Stage.Loading
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { DataImporter.inspect(context, uri, password) }
            }
            result.fold(
                onSuccess = { stage = Stage.Ready(it) },
                onFailure = { error ->
                    if (error is ImportException && error.needsPassword) {
                        stage = Stage.Idle
                        passwordRequest = PasswordRequest(uri, error.message)
                    } else {
                        stage = Stage.Failed(label, error.message ?: error.javaClass.simpleName)
                    }
                },
            )
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        load(uri, null)
    }

    fun startRestore(preview: DataImporter.Preview) {
        confirm = false
        stage = Stage.Working
        graph.quiesceForRestore()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { DataImporter.restore(context, preview, mode) }
            }
            withContext(Dispatchers.Main) {
                graph.refreshAfterRestore()
                runCatching { WellbeingRuntime.store?.reload() }
            }
            stage = result.fold(
                onSuccess = { Stage.Done(it) },
                onFailure = { Stage.Failed(preview.displayName, it.message ?: it.javaClass.simpleName) },
            )
        }
    }

    passwordRequest?.let { request ->
        LilyInputDialog(
            title = "输入备份密码",
            initial = "",
            hint = "这份备份设置了密码",
            note = "密码只用于本机解密，不会上传。",
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
            confirmLabel = "解密",
            externalError = request.error,
            onDismiss = { passwordRequest = null },
            onConfirm = { password ->
                passwordRequest = null
                load(request.uri, password.toCharArray())
            },
        )
    }

    // 写到一半不能退出去：页面作用域被销毁会取消收尾的 refresh。
    SettingsSubpage("导入 / 恢复数据", { if (stage !is Stage.Working) leave() }) {
        SettingsGroup("来源") {
            val picking = stage is Stage.Loading || stage is Stage.Working
            SettingsRow(
                title = "选择备份文件",
                description = "支持应用内导出的 JSON，或备份出来的 tar / tar.gz / 加密备份。加密备份会询问密码；选完先预览，不会立刻写入。",
                onClick = if (picking) null else ({ picker.launch(arrayOf("*/*")) }),
            )
            when (val current = stage) {
                is Stage.Idle -> SettingsNote("还没有选择文件。")
                is Stage.Loading -> SettingsNote("正在读取并校验，稍等…")
                is Stage.Failed -> {
                    SettingsNote("读取失败：${current.message}")
                    SettingsNote("没有改动任何现有数据。可以换一个文件再试。")
                }
                is Stage.Ready -> Unit
                is Stage.Working -> SettingsNote("正在恢复：先备份当前数据，再写入。请不要退出 App。")
                is Stage.Done -> Unit
            }
        }

        when (val current = stage) {
            is Stage.Ready -> {
                PreviewGroup(current.preview)
                SettingsGroup("恢复方式") {
                    ModeRow(
                        title = "合并（推荐）",
                        description = "保留现有数据，只覆盖归档里出现的同名文件。预览显示有 ${current.preview.conflicts} 处会覆盖。",
                        selected = mode == DataImporter.Mode.MERGE,
                        onClick = { mode = DataImporter.Mode.MERGE },
                    )
                    ModeRow(
                        title = "整体替换",
                        description = "先清空聊天、记忆、角色和媒体，再按归档重建；技能与模型配置保留。JSON 不含图片/语音，替换后它们不会回来。",
                        selected = mode == DataImporter.Mode.REPLACE,
                        onClick = { mode = DataImporter.Mode.REPLACE },
                    )
                }
                if (blocked) {
                    SettingsNote("回音还在回复或通话中，等结束后再恢复。")
                }
                SettingsRow(
                    title = "开始恢复",
                    description = if (mode == DataImporter.Mode.REPLACE) {
                        "会先删除当前交互数据（导入前会自动备份）。"
                    } else {
                        "导入前会自动备份当前数据；中途失败会回滚。"
                    },
                    onClick = if (blocked) null else ({ confirm = true }),
                    trailing = {
                        Text(
                            "恢复",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (blocked) palette.ink2 else palette.accent,
                        )
                    },
                )
            }

            is Stage.Done -> ResultGroup(current.result, onDone = ::leave)
            else -> Unit
        }
    }

    val preview = (stage as? Stage.Ready)?.preview
    if (confirm && preview != null) {
        LilyConfirmDialog(
            title = "开始恢复",
            text = buildString {
                append("将从「${preview.displayName}」恢复 ")
                append("${preview.filesToWrite} 个文件、${preview.prefNames.size} 项设置。")
                append(if (mode == DataImporter.Mode.REPLACE) "方式是整体替换。" else "方式是合并，${preview.conflicts} 处同名文件会被覆盖。")
                append("开始前会先把当前数据备份到本机。")
            },
            confirmLabel = "开始恢复",
            danger = mode == DataImporter.Mode.REPLACE,
            onConfirm = { startRestore(preview) },
            onDismiss = { confirm = false },
        )
    }
}

@Composable
private fun PreviewGroup(preview: DataImporter.Preview) {
    val palette = LocalLilyPalette.current
    SettingsGroup("将恢复的内容") {
        SettingsRow(
            title = "来源",
            description = "${if (preview.source == DataImporter.Source.JSON) "应用内导出的 JSON" else "tar 原始备份"} · ${bytesLabel(preview.bytes)}",
        )
        SettingsRow(
            title = "聊天记录",
            description = "${preview.chatFiles} 个聊天文件 · ${preview.chatMessages} 条消息",
        )
        SettingsRow(title = "角色", description = "${preview.roleCount} 个角色（含主角色）")
        SettingsRow(
            title = "记忆文件",
            description = if (preview.memoryCount == 0) "没有 Markdown 记忆" else "${preview.memoryCount} 个 Markdown 记忆",
        )
        if (preview.memoryFiles.isNotEmpty()) {
            SettingsNote(
                preview.memoryFiles.joinToString("\n") { "· $it" } +
                    if (preview.memoryCount > preview.memoryFiles.size) {
                        "\n… 还有 ${preview.memoryCount - preview.memoryFiles.size} 个"
                    } else {
                        ""
                    },
            )
        }
        SettingsRow(
            title = "图片 / 语音",
            description = if (preview.binaryFiles == 0) {
                "这份来源里没有可恢复的图片或语音"
            } else {
                "${preview.binaryFiles} 个二进制文件会真正写入本机"
            },
        )
        SettingsRow(
            title = "设置项",
            description = if (preview.prefNames.isEmpty()) "没有可恢复的偏好设置" else preview.prefNames.joinToString("、"),
        )
        if (preview.conflicts > 0) {
            Text(
                "目标里已有 ${preview.conflicts} 处同名数据：合并会覆盖它们，整体替换会先清空。",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
        }
        preview.warnings.forEach { SettingsNote(it) }
    }
}

@Composable
private fun ResultGroup(result: DataImporter.Result, onDone: () -> Unit) {
    val palette = LocalLilyPalette.current
    SettingsGroup("恢复结果") {
        if (result.ok) {
            val summary = buildString {
                append("写入 ${result.written} 个文件")
                if (result.overwritten > 0) append("，覆盖 ${result.overwritten} 个")
                if (result.prefsApplied > 0) append("；恢复 ${result.prefsApplied} 项设置")
            }
            SettingsRow(title = "已恢复", description = summary)
            SettingsNote("会话上下文已经重建，角色回来就能接着聊。")
        } else {
            Text(
                "恢复失败：${result.error.orEmpty()}",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.danger,
            )
            SettingsNote(
                when {
                    result.rolledBack -> "已经回滚到导入前的数据，没有留下半截状态。"
                    result.backup == null -> "还没有开始写入任何数据，现有内容没有变化。"
                    else -> "回滚没有完成，请尽快用导入前备份检查数据。"
                },
            )
        }
        result.backup?.let { SettingsNote("导入前的备份：${it.name}（在 cache/import-backups）") }
        result.warnings.forEach { SettingsNote(it) }
        SettingsRow(title = "完成", onClick = onDone)
    }
}

@Composable
private fun ModeRow(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    SettingsRow(
        title = title,
        description = description,
        onClick = onClick,
        trailing = {
            Text(
                if (selected) "已选择" else "选择",
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) palette.accent else palette.ink2,
            )
        },
    )
}

private fun bytesLabel(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private data class PasswordRequest(val uri: Uri, val error: String?)

private sealed interface Stage {
    data object Idle : Stage
    data object Loading : Stage
    data class Ready(val preview: DataImporter.Preview) : Stage
    data object Working : Stage
    data class Done(val result: DataImporter.Result) : Stage
    data class Failed(val name: String, val message: String) : Stage
}
