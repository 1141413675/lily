package dev.lily.app.ui

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.device.AndroidDevicePermissionGateway
import dev.lily.app.device.DeviceSettingsActions
import dev.lily.app.device.DeviceSettingsCoordinator

/**
 * 设备页的 Android 适配入口。
 *
 * Graph 只用于构造本页需要的窄权限网关；页面状态、异常处理和权限回填在协调器中，
 * 具体权限弹窗与系统 Intent 留在 Route。
 */
@Composable
internal fun DeviceSettingsScreen(graph: AppGraph, onBack: () -> Unit) {
    val context = LocalContext.current
    val coordinator = remember(graph) {
        DeviceSettingsCoordinator(
            permissions = AndroidDevicePermissionGateway(
                context = context.applicationContext,
                calendarSource = graph.calendar,
                mediaControl = graph.media,
            ),
            deviceModel = Build.MODEL,
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
        )
    }
    val state by coordinator.state.collectAsStateWithLifecycle()

    val requestCalendar = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> coordinator.setCalendarGranted(granted) }

    val requestMicrophone = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> coordinator.setMicrophoneGranted(granted) }

    LaunchedEffect(coordinator) { coordinator.refresh() }

    val actions = remember(coordinator, context, onBack) {
        object : DeviceSettingsActions {
            override fun requestCalendar() {
                requestCalendar.launch(Manifest.permission.READ_CALENDAR)
            }

            override fun openNotificationAccess() {
                context.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }

            override fun requestMicrophone() {
                requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            }

            override fun onBack() = onBack()
        }
    }

    DeviceSettingsContent(state = state, actions = actions)
}
