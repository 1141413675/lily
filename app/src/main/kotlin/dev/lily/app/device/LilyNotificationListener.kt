package dev.lily.app.device

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * 通知监听：拿「通知使用权」之后，系统会把这条服务接上。
 *
 * 它的作用是让 [MediaControl] 能用 `getActiveSessions(自己的组件)` 拿到
 * 正在放音的应用——有了这个才能读出**歌名和歌手**，而不只是「按下播放键」。
 *
 * 权限是用户在系统设置里手动给的（通知使用权），装 App 时拿不到，
 * 所以每次用之前都要问一下系统允不允许。
 */
class LilyNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        MediaControl.onListenerConnected()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        MediaControl.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // 媒体通知变了就让它下次读的时候重新取，不用在这里做重活。
        MediaControl.invalidate()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        MediaControl.invalidate()
    }
}
