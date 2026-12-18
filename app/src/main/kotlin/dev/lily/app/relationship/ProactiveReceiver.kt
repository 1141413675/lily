package dev.lily.app.relationship

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.lily.app.LilyApp
import dev.lily.app.checkProactiveAgents

/** 情境复查：醒来先看回音有没有由头，再按新的处境排下一次。 */
class ProactiveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_CHECK) return
        val graph = (context.applicationContext as LilyApp).graph
        // 等所有人都看完再重排：重排要读到「考虑完之后」的处境与今天已经说过几条。
        graph.checkProactiveAgents {
            graph.proactiveScheduler.schedule()
            // 钩子的闹钟也得留着：它跟主动开口是两只。
            graph.hookScheduler.schedule()
        }
    }

    companion object {
        const val ACTION_CHECK = "dev.lily.app.action.PROACTIVE"
    }
}
