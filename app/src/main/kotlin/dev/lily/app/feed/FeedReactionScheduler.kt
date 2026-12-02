package dev.lily.app.feed

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.lily.app.LilyApp

/**
 * 到点提醒角色去看用户刚发的动态。
 *
 * 进程被杀掉时，靠这只闹钟把「过一会儿再回应」这件事接上；没有待回应的动态就取消。
 */
class FeedReactionScheduler(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun schedule(at: Long) {
        alarms.cancel(pendingIntent())
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pendingIntent())
    }

    fun cancel() = alarms.cancel(pendingIntent())

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_CODE,
        Intent(context, FeedReactionReceiver::class.java).setAction(FeedReactionReceiver.ACTION_CHECK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val REQUEST_CODE = 0x0AC9
    }
}

/** 闹钟到了：把该回应的动态补上，再由 AppGraph 一侧重排下一次。 */
class FeedReactionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CHECK) return
        val graph = (context.applicationContext as LilyApp).graph
        graph.checkFeedReactions()
    }

    companion object {
        const val ACTION_CHECK = "dev.lily.app.action.FEED_REACTIONS"
    }
}
