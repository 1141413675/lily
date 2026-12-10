package dev.lily.app.device

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

/** 设备页需要展示的全部信息；不含 Context、文件、Store 或系统服务。 */
data class DeviceSettingsUiState(
    val calendarGranted: Boolean = false,
    val notificationGranted: Boolean = false,
    val microphoneGranted: Boolean = false,
    val photoPickerAvailable: Boolean = true,
    val deviceModel: String = "",
    val androidRelease: String = "",
)

/** 页面可以发起的系统交互。启动权限请求和 Intent 的具体实现留在 Route。 */
interface DeviceSettingsActions {
    fun requestCalendar()
    fun openNotificationAccess()
    fun requestMicrophone()
    fun onBack()
}

/** 设备页需要的最小权限读取能力。 */
interface DevicePermissionGateway {
    suspend fun calendarGranted(): Boolean
    suspend fun notificationAccessGranted(): Boolean
    fun microphoneGranted(): Boolean
}

/** 协调权限状态与页面交互；Android 权限弹窗由 [DeviceSettingsActions] 的 Route 实现发起。 */
class DeviceSettingsCoordinator(
    private val permissions: DevicePermissionGateway,
    private val deviceModel: String,
    private val androidRelease: String,
) {
    private val _state = kotlinx.coroutines.flow.MutableStateFlow(
        DeviceSettingsUiState(deviceModel = deviceModel, androidRelease = androidRelease),
    )
    val state: StateFlow<DeviceSettingsUiState> = _state

    /** 首次进入时读取；单项失败只让该项保持未授权，不影响其他权限。 */
    suspend fun refresh() {
        val calendar = readGranted { permissions.calendarGranted() }
        val notification = readGranted { permissions.notificationAccessGranted() }
        val microphone = readGranted { permissions.microphoneGranted() }
        _state.value = _state.value.copy(
            calendarGranted = calendar,
            notificationGranted = notification,
            microphoneGranted = microphone,
            photoPickerAvailable = true,
        )
    }

    /** 只重读通知监听状态；调用时机由 Route 决定，不自动增加 ON_RESUME 行为。 */
    suspend fun refreshNotificationAccess() {
        val granted = readGranted { permissions.notificationAccessGranted() }
        _state.value = _state.value.copy(notificationGranted = granted)
    }

    private suspend fun readGranted(read: suspend () -> Boolean): Boolean = try {
        read()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    fun setCalendarGranted(granted: Boolean) {
        _state.value = _state.value.copy(calendarGranted = granted)
    }

    fun setMicrophoneGranted(granted: Boolean) {
        _state.value = _state.value.copy(microphoneGranted = granted)
    }
}
