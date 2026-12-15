package dev.lily.app.relationship
import dev.lily.app.checkHooks

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.lily.app.LilyApp

/**
 * 钩子的看门狗：定期看一眼有没有到期该问的事。
 *
 * 跟主动开口分开走：主动开口是「角色想说话了」，钩子是「角色答应过要问」。
 * 后者不能等太久——答应了的事拖几天，就不算数了。
 */
class HookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CHECK) return
        val graph = (context.applicationContext as LilyApp).graph
        // 闹钟由 checkHooks 在这一趟做完之后重排：这一趟可能把钩子问掉了，
        // 也可能把它挪到了更晚——重排时看到的必须是「问完之后的账」。
        graph.checkHooks()
    }

    companion object {
        const val ACTION_CHECK = "dev.lily.app.action.HOOKS"
    }
}
