package dev.lily.app.relationship

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 定时检查的闹钟：响一次，重排下一次。
 *
 * 用 setAndAllowWhileIdle 避免精确闹钟权限；不该响的时候（[nextAt] 为 null）就取消。
 *
 * 主动开口与钩子兑现各用一只：钩子答应了就得问，不能等到下一轮主动开口那么久。
 */
class ProactiveScheduler(
    private val context: Context,
    /** 下一次该响是什么时候；null = 没得响了，取消闹钟。 */
    private val nextAt: () -> Long?,
    private val action: String = ProactiveReceiver.ACTION_CHECK,
    private val receiver: Class<out BroadcastReceiver> = ProactiveReceiver::class.java,
    private val intervalMs: Long = INTERVAL_MS,
) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun schedule() {
        val at = nextAt()
        if (at == null) {
            cancel()
            return
        }
        val pending = pendingIntent()
        alarms.cancel(pending)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
    }

    fun cancel() = alarms.cancel(pendingIntent())

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        if (receiver == ProactiveReceiver::class.java) PROACTIVE_REQUEST_CODE else HOOK_REQUEST_CODE,
        Intent(context, receiver).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val INTERVAL_MS = 90 * 60 * 1000L

        /** 主动开口的看门狗：九十分钟一趟。 */
        const val PROACTIVE_INTERVAL_MS = INTERVAL_MS

        /** 钩子的看门狗：到点就响，不多等。 */
        const val HOOK_INTERVAL_MS = 30 * 60 * 1000L

        private const val PROACTIVE_REQUEST_CODE = 0x0AC7
        private const val HOOK_REQUEST_CODE = 0x0AC8
    }
}
