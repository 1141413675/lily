package dev.lily.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.lily.app.R
import dev.lily.app.device.DeviceSettingsActions
import dev.lily.app.device.DeviceSettingsUiState

/** 设备页的纯渲染内容：不认识 AppGraph、Context 或具体权限实现。 */
@Composable
internal fun DeviceSettingsContent(
    state: DeviceSettingsUiState,
    actions: DeviceSettingsActions,
) {
    SettingsSubpage(stringResource(R.string.settings_device_title), actions::onBack) {
        SettingsGroup("权限") {
            PermissionRow(
                title = "日历",
                granted = state.calendarGranted,
                onClick = if (state.calendarGranted) null else actions::requestCalendar,
            )
            PermissionRow(
                title = "通知",
                granted = state.notificationGranted,
                onClick = if (state.notificationGranted) null else actions::openNotificationAccess,
            )
            PermissionRow(
                title = "麦克风",
                granted = state.microphoneGranted,
                onClick = if (state.microphoneGranted) null else actions::requestMicrophone,
            )
            // 相册走系统照片选择器，无需授权。
            PermissionRow(title = "相册", granted = state.photoPickerAvailable)
        }
        SettingsGroup("本机") {
            SettingsRow("机型", trailing = { SettingsValue(state.deviceModel) })
            SettingsRow("系统", trailing = { SettingsValue("Android ${state.androidRelease}") })
        }
    }
}

@Composable
private fun PermissionRow(title: String, granted: Boolean, onClick: (() -> Unit)? = null) {
    SettingsRow(
        title = title,
        onClick = onClick,
        trailing = {
            SettingsValue(
                stringResource(
                    if (granted) R.string.settings_device_calendar_on else R.string.settings_device_calendar_off,
                ),
            )
        },
    )
}
