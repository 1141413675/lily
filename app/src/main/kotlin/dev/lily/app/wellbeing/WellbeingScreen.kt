package dev.lily.app.wellbeing

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.ui.ConfirmDangerDialog
import dev.lily.app.ui.LilyInputDialog
import dev.lily.app.ui.LilySwitch
import dev.lily.app.ui.LocalLilyPalette
import dev.lily.app.ui.Radius
import dev.lily.app.ui.SettingsGroup
import dev.lily.app.ui.SettingsNote
import dev.lily.app.ui.SettingsRow
import dev.lily.app.ui.SettingsSubpage
import dev.lily.app.ui.SizeTokens
import dev.lily.app.ui.Space
import dev.lily.app.ui.SubpageEnter
import dev.lily.app.ui.pressClick
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope

/**
 * 使用与陪伴：时长概览、两条提醒开关、未成年人模式、数据导出与彻底删除。
 *
 * 这一页先独立存在，入口由设置页那边统一协调后再加——现在只保证自己完整、能编译。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WellbeingScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val store = WellbeingRuntime.store
    if (store == null) {
        SettingsSubpage("使用与陪伴", onBack) {
            // 用户只需要知道「现在用不了」，不需要看到安装入口和类名。
            SettingsNote("时长统计暂时不可用，稍后再试。")
        }
        return
    }

    val state by store.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    var message by remember { mutableStateOf<String?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }
    var importPage by remember { mutableStateOf(false) }
    var backupPassword by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (importPage) {
        SubpageEnter { DataImportScreen(graph = graph, onBack = { importPage = false }) }
        return
    }

    val totalMinutes = (state.day.totalMs / 60_000L).toInt()
    val sessionMinutes = (state.sessionMs / 60_000L).toInt()

    fun startBackup(password: String?) {
        backupPassword = false
        val chars = password?.takeIf { it.isNotEmpty() }?.toCharArray()
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { DataExporter.exportBackup(context, chars) }
            }
            result.onSuccess { backup ->
                message = "已备份 ${backup.entries} 个文件（${backup.file.name}）"
                runCatching {
                    context.startActivity(
                        Intent.createChooser(
                            DataExporter.backupShareIntent(context, backup.file),
                            "完整备份",
                        ),
                    )
                }.onFailure {
                    message = "已备份到 ${backup.file.name}，但没有可用的分享应用"
                }
            }.onFailure { error ->
                message = "备份失败：${error.message ?: "未知原因"}"
            }
        }
    }

    SettingsSubpage("使用与陪伴", onBack) {
        SettingsGroup("今天") {
            SettingsRow(
                title = "已陪你 $totalMinutes 分钟",
                description = if (sessionMinutes > 0) {
                    "这一轮连续 $sessionMinutes 分钟"
                } else {
                    "现在没在使用"
                },
            )
            if (state.settings.minorMode) {
                val limit = state.settings.minorDailyLimitMinutes
                val left = (limit - totalMinutes).coerceAtLeast(0)
                SettingsNote("未成年人模式：每天 $limit 分钟，今天还剩 $left 分钟。")
            } else {
                SettingsNote("只在本机统计，不上传。跨天自动清零。")
            }
        }

        SettingsGroup("提醒") {
            SettingsRow(
                title = "过度依赖提醒",
                description = "当天累计用满 2 小时，提醒一次出去走走；一天只提一次。",
                trailing = {
                    LilySwitch(
                        checked = state.settings.dependenceReminder,
                        onCheckedChange = { on ->
                            store.setSettings(state.settings.copy(dependenceReminder = on))
                        },
                    )
                },
            )
            SettingsRow(
                title = "连续使用提醒",
                description = "连续用满 2 小时提醒一次；离开超过 15 分钟才重新计时。",
                trailing = {
                    LilySwitch(
                        checked = state.settings.continuousReminder,
                        onCheckedChange = { on ->
                            store.setSettings(state.settings.copy(continuousReminder = on))
                        },
                    )
                },
            )
        }

        SettingsGroup("未成年人模式") {
            SettingsRow(
                title = "开启未成年人模式",
                description = "到每日上限后只显示一个遮罩，只能退出 App；第二天自动恢复。",
                trailing = {
                    LilySwitch(
                        checked = state.settings.minorMode,
                        onCheckedChange = { on ->
                            store.setSettings(state.settings.copy(minorMode = on))
                        },
                    )
                },
            )
            if (state.settings.minorMode) {
                Text(
                    "每日上限",
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink,
                    modifier = Modifier.padding(top = Space.sm),
                )
                // 5 个选项在 320/390 屏上一行放不下，换行而不是被裁掉。
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Space.sm),
                    verticalArrangement = Arrangement.spacedBy(Space.sm),
                ) {
                    listOf(20, 30, 40, 60, 90).forEach { option ->
                        LimitChip(
                            minutes = option,
                            selected = state.settings.minorDailyLimitMinutes == option,
                            onClick = {
                                store.setSettings(state.settings.copy(minorDailyLimitMinutes = option))
                            },
                        )
                    }
                }
            }
        }

        SettingsGroup("数据") {
            SettingsRow(
                title = "导入 / 恢复数据",
                description = "从完整备份（.tar.gz）或 JSON 恢复聊天、记忆、角色和图片语音。",
                onClick = { importPage = true },
            )
            SettingsRow(
                title = "完整备份（含图片语音）",
                description = "聊天、记忆、照片、语音和设置打成一个包；可设密码加密。API Key 不导出，换机后重新填写。",
                onClick = { backupPassword = true },
            )
            SettingsRow(
                title = "导出交互数据",
                description = "聊天记录、记忆、动态、资料和用量打成一份 JSON，用系统分享保存。",
                onClick = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching { DataExporter.export(context) }
                        }
                        result.onSuccess { exported ->
                            message = "已导出 ${exported.entries} 个文件（${exported.file.name}）"
                            runCatching {
                                context.startActivity(
                                    Intent.createChooser(
                                        DataExporter.shareIntent(context, exported.file),
                                        "导出交互数据",
                                    ),
                                )
                            }.onFailure {
                                message = "已导出到 ${exported.file.name}，但没有可用的分享应用"
                            }
                        }.onFailure { error ->
                            message = "导出失败：${error.message ?: "未知原因"}"
                        }
                    }
                },
            )
            if (message != null) SettingsNote(message.orEmpty())
            SettingsRow(
                title = "彻底删除所有交互数据",
                description = "聊天、记忆、照片、语音、动态、资料和使用统计都从本机删除，无法恢复。",
                onClick = { confirmWipe = true },
                trailing = {
                    Text(
                        "删除",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.danger,
                    )
                },
            )
        }
    }

    if (backupPassword) {
        LilyInputDialog(
            title = "设置备份密码",
            initial = "",
            hint = "至少 6 位；留空则不加密",
            note = "密码不会保存在 App 里，忘记后这份备份将无法恢复。",
            keyboardType = KeyboardType.Password,
            visualTransformation = PasswordVisualTransformation(),
            confirmLabel = "开始备份",
            onDismiss = { backupPassword = false },
            validate = { if (it.isNotEmpty() && it.length < 6) "至少 6 位" else null },
            onConfirm = { startBackup(it) },
        )
    }

    if (confirmWipe) {
        ConfirmDangerDialog(
            title = "彻底删除所有交互数据",
            text = "聊天记录、记忆、照片、语音、动态、资料和使用统计都会从本机删除，无法恢复。",
            confirmLabel = "彻底删除",
            onConfirm = {
                val result = DataWiper.wipe(context)
                store.resetToday()
                WellbeingNotifier(context).cancelAll()
                message = if (result.ok) {
                    "已删除 ${result.removed} 项数据"
                } else {
                    "已删除 ${result.removed} 项，还有 ${result.remaining.size} 项没删掉（${result.remaining.joinToString("、")}）"
                }
            },
            onDismiss = { confirmWipe = false },
        )
    }
}

@Composable
private fun LimitChip(minutes: Int, selected: Boolean, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    Text(
        "$minutes 分钟",
        style = MaterialTheme.typography.bodyMedium,
        color = if (selected) palette.accentOnSoft else palette.ink2,
        modifier = Modifier
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (selected) palette.accentSoft else palette.surface2)
            .heightIn(min = SizeTokens.touchTarget)
            .pressClick(pressedScale = 0.96f, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.sm),
    )
}

/**
 * 未成年人模式到上限后的遮罩：不能被滑掉，只能退出。
 *
 * 由调用方套在整个界面外面；这里只管长什么样和「退出」这颗键。
 */
@Composable
internal fun MinorModeLock(onExit: () -> Unit) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.fillMaxSize().background(palette.surface2).padding(Space.page),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            "今天的时间用完了",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Spacer(Modifier.height(Space.lg))
        Text(
            "未成年人模式下每天的使用时间是有限的。明天再来吧。",
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
        )
        Spacer(Modifier.height(Space.xxl))
        Text(
            "退出",
            style = MaterialTheme.typography.bodyLarge,
            color = palette.accentOnSoft,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(Radius.lg))
                .background(palette.accentSoft)
                .heightIn(min = SizeTokens.touchTarget)
                .pressClick(pressedScale = 0.98f, onClick = onExit)
                .padding(vertical = Space.lg),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}
