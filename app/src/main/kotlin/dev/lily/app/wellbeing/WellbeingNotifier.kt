package dev.lily.app.wellbeing

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.lily.app.MainActivity
import dev.lily.app.R

/**
 * 时长提醒的独立通知渠道。
 *
 * 不复用 [dev.lily.app.Notifier] 的渠道：那几条是「角色找你」，属于陪伴内容；
 * 这条是「提醒你歇会儿」，优先级和文案都该分开，用户也能单独关掉。
 */
class WellbeingNotifier(private val context: Context) {

    private val manager = context.getSystemService(NotificationManager::class.java)

    fun ensureChannel() {
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                "使用时长提醒",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "当天用得久了、连续用得太久，或未成年人模式到上限时提醒"
            },
        )
    }

    fun notify(reminder: WellbeingTracker.Reminder, settings: WellbeingStore.Settings) {
        if (!canNotify()) return
        val (title, text) = when (reminder) {
            WellbeingTracker.Reminder.DEPENDENCE ->
                "今天已经聊了两小时" to "去走一走、看看远处。不会因为你离开一会儿而生气。"

            WellbeingTracker.Reminder.CONTINUOUS ->
                "连续用了两小时" to "站起来动一动，让眼睛和肩膀歇一会儿。"

            WellbeingTracker.Reminder.MINOR_LIMIT ->
                "今天的使用时间到了" to "未成年人模式每天 ${settings.minorDailyLimitMinutes} 分钟，明天再见。"
        }
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_lily)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(openApp())
            .build()
        manager.notify(TAG, idOf(reminder), notification)
    }

    fun cancel(reminder: WellbeingTracker.Reminder) {
        manager.cancel(TAG, idOf(reminder))
    }

    fun cancelAll() {
        WellbeingTracker.Reminder.entries.forEach { manager.cancel(TAG, idOf(it)) }
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        return true
    }

    private fun openApp(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return PendingIntent.getActivity(
            context,
            idOf(WellbeingTracker.Reminder.DEPENDENCE),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun idOf(reminder: WellbeingTracker.Reminder): Int = when (reminder) {
        WellbeingTracker.Reminder.DEPENDENCE -> ID_DEPENDENCE
        WellbeingTracker.Reminder.CONTINUOUS -> ID_CONTINUOUS
        WellbeingTracker.Reminder.MINOR_LIMIT -> ID_MINOR
    }

    companion object {
        const val CHANNEL = "wellbeing"
        private const val TAG = "wellbeing"
        private const val ID_DEPENDENCE = 21
        private const val ID_CONTINUOUS = 22
        private const val ID_MINOR = 23
    }
}
