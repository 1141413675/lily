package dev.lily.app.device

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat

/** 只负责读取设备页需要的权限状态，不发起权限弹窗，也不持有 Activity。 */
class AndroidDevicePermissionGateway(
    private val context: Context,
    private val calendarSource: SystemCalendarSource,
    private val mediaControl: MediaControl,
) : DevicePermissionGateway {

    override suspend fun calendarGranted(): Boolean = calendarSource.available()

    override suspend fun notificationAccessGranted(): Boolean = mediaControl.hasNotificationAccess()

    override fun microphoneGranted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
}
