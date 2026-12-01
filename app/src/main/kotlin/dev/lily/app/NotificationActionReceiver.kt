package dev.lily.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.lily.api.ApprovalAnswer
import dev.lily.api.ApprovalScope

/** Not exported: receives only the PendingIntents of Lily's own notifications. */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as LilyApp).graph
        val session = graph.session
        val id = intent.getLongExtra(EXTRA_APPROVAL_ID, -1).takeIf { it >= 0 }
        when (intent.action) {
            ACTION_STOP -> session.stop()
            ACTION_END_CALL -> graph.activeCallAgentId()?.let { agentId ->
                graph.conversation(agentId)?.call?.endCall()
            }
            ACTION_APPROVE_ONCE -> session.answerApproval(ApprovalAnswer(true, ApprovalScope.ONCE), id)
            ACTION_APPROVE_TASK -> session.answerApproval(ApprovalAnswer(true, ApprovalScope.TASK), id)
            ACTION_DENY -> session.answerApproval(ApprovalAnswer(false), id)
            ACTION_DISMISS_PROACTIVE -> graph.notifier.clearProactiveCache()
        }
    }

    companion object {
        const val ACTION_STOP = "dev.lily.app.action.STOP"
        const val ACTION_END_CALL = "dev.lily.app.action.END_CALL"
        const val ACTION_APPROVE_ONCE = "dev.lily.app.action.APPROVE_ONCE"
        const val ACTION_APPROVE_TASK = "dev.lily.app.action.APPROVE_TASK"
        const val ACTION_DENY = "dev.lily.app.action.DENY"
        const val ACTION_DISMISS_PROACTIVE = "dev.lily.app.action.DISMISS_PROACTIVE"
        const val EXTRA_APPROVAL_ID = "approval_id"
    }
}
