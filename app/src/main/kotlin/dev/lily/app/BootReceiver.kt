package dev.lily.app
import dev.lily.app.rearmSchedules

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * 重启或应用更新后，AlarmManager 里排好的闹钟全被系统清掉。
 * 这里按已保存的设置重新排一遍：提醒、做梦、主动开口检查、钩子的看门狗。
 * 不补这一下，用户设的提醒在重启后永远不会响，直到手动打开一次 App。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            -> (context.applicationContext as? LilyApp)?.graph?.rearmSchedules()
        }
    }
}
