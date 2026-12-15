package dev.lily.app.dream

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.lily.app.LilyApp
import dev.lily.app.persona.AgentDirectory
import java.time.LocalDate

/** Fires the nightly dream alarm, then arms tomorrow's alarm. */
class DreamReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_DREAM) return
        val graph = (context.applicationContext as LilyApp).graph
        val id = intent.getStringExtra(EXTRA_AGENT_ID) ?: AgentDirectory.PRIMARY_ID
        val dream = graph.conversation(id)?.dream
        if (dream == null) {
            // 冷启动时角色目录可能还没读完。这一下叫醒不能凭空消失：
            // 留一笔，免得回头只看到「一条都没有」，分不清是没叫醒还是叫醒后走空了。
            graph.dreamStoreFor(id).saveRun(
                DreamRun(
                    at = System.currentTimeMillis(),
                    date = LocalDate.now().toString(),
                    outcome = "skipped",
                    reason = "角色还没加载完，这次叫醒跳过了",
                ),
            )
            return
        }
        dream.runIfDue()
        dream.schedule()
    }

    companion object {
        const val ACTION_DREAM = "dev.lily.app.action.DREAM"
        const val EXTRA_AGENT_ID = "dream_agent_id"
    }
}