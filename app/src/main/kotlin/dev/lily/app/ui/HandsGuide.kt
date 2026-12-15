package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.lily.api.AgentEvent
import dev.lily.app.AppGraph
import dev.lily.hands.LilyAccessibilityService
import kotlinx.coroutines.flow.first

/**
 * 第一次真要角色操作手机时的引导：把「角色能看到屏幕内容」讲明白，并给两个系统开关的入口——
 * 无障碍服务，以及显示在其他应用上层（切到别的 App 时也能看到悬浮窗）。
 *
 * 只在一个安装里提示一次；两个开关都已经打开时不打扰。
 */
@Composable
fun HandsGuide(graph: AppGraph) {
    val context = LocalContext.current
    var visible by remember { mutableStateOf(false) }
    var accessibility by remember { mutableStateOf(accessibilityOn(context)) }
    var overlay by remember { mutableStateOf(AndroidSettings.canDrawOverlays(context)) }

    val prefs = remember { context.getSharedPreferences("hands-guide", Context.MODE_PRIVATE) }

    // 回到 App 时重新读一次系统开关，用户刚去设置里打开也立刻能看到。
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                accessibility = accessibilityOn(context)
                overlay = AndroidSettings.canDrawOverlays(context)
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(prefs) {
        if (prefs.getBoolean(KEY_SHOWN, false)) return@LaunchedEffect
        // 按手机任务真正开始的那一刻触发；聊天、通话里的普通回合不弹。
        graph.session.events.first { it is AgentEvent.PhoneTaskStarted }
        accessibility = accessibilityOn(context)
        overlay = AndroidSettings.canDrawOverlays(context)
        if (accessibility && overlay) {
            prefs.edit().putBoolean(KEY_SHOWN, true).apply()
        } else {
            visible = true
        }
    }

    if (!visible) return

    fun close() {
        visible = false
        prefs.edit().putBoolean(KEY_SHOWN, true).apply()
    }

    Dialog(onDismissRequest = { close() }) {
        Surface(
            shape = RoundedCornerShape(Radius.sheet),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.padding(22.dp)) {
                Text(stringResource(R.string.ui_auto_e8d14d1808), style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(Space.lg))
                Text(
                    "打开 Lily 的无障碍服务，才能看到当前屏幕，替你点按、上下滑动和输入。" +
                        "看到的内容只发给你在设置里填的那个模型。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(Space.sm))
                Text(
                    "再允许「显示在其他应用上层」，你切到别的 App 时也能看到正在做什么。" +
                        "操作期间屏幕上会一直挂着一个小胶囊，点开就能暂停或停止。",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Spacer(Modifier.height(Space.xl))
                PermissionRow(
                    label = "无障碍服务",
                    granted = accessibility,
                    action = if (accessibility) null else "去打开",
                ) {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                PermissionRow(
                    label = "显示在其他应用上层",
                    granted = overlay,
                    action = if (overlay) null else "去允许",
                ) {
                    context.startActivity(
                        Intent(AndroidSettings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
                Spacer(Modifier.height(6.dp))
                TextButton(onClick = { close() }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.ui_auto_cb63c62e50))
                }
            }
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, action: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(SizeTokens.touchTarget),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        if (action == null && granted) {
            Text(stringResource(R.string.ui_auto_d78cde076b), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            TextButton(onClick = onClick) { Text(action ?: "去打开") }
        }
    }
}

/** 系统里是否已经勾上角色的无障碍服务。 */
private fun accessibilityOn(context: Context): Boolean {
    if (LilyAccessibilityService.instance.value != null) return true
    val enabled = AndroidSettings.Secure.getString(
        context.contentResolver,
        AndroidSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
    ).orEmpty()
    return enabled.split(':').any { it.contains("LilyAccessibilityService") }
}

private const val KEY_SHOWN = "guide_shown"
