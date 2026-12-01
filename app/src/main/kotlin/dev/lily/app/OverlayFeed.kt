package dev.lily.app

import dev.lily.api.AgentEvent
import dev.lily.app.session.StepText

/**
 * 悬浮窗里那几行步骤文字：只保留「做过什么、成没成」，不写坐标、不带英文状态。
 * 纯函数，方便单测；悬浮窗自己负责编号和截断。
 */
object OverlayFeed {

    /** 这条事件要不要出现在步骤里；null 表示这一步只在聊天里说。 */
    fun line(event: AgentEvent): String? = when (event) {
        is AgentEvent.PhoneTaskStarted -> "开始：${event.goal}"
        is AgentEvent.StepExecuted ->
            StepText.action(event.action) + if (event.result.ok) "" else "（${event.result.message ?: "没成功"}）"
        is AgentEvent.StepBlocked -> "${StepText.action(event.action)}：没做"
        is AgentEvent.NeedsUser -> if (event.takeover) "等你接管手机" else "等你回答：${event.question}"
        is AgentEvent.PhoneTaskFinished -> if (event.success) "完成：${event.summary}" else "没完成：${event.summary}"
        else -> null
    }
}
