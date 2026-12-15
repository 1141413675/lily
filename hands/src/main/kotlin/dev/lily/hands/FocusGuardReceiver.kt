package dev.lily.hands

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 通知上的「结束专注」：不打开 App 也能一把解开，锁不能只有软件内部能解。 */
class FocusGuardReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == FocusGuard.ACTION_DISARM) FocusGuard.disarm(context.applicationContext)
    }
}