package dev.lily.app.session

import dev.lily.agent.PaymentSafety
import dev.lily.agent.Prompts
import dev.lily.hands.AccessibilityDevice

/** 手机任务失败的分类与用户文案；纯函数，不依赖会话状态。 */
internal object PhoneTaskOutcome {

    fun classify(reason: String, texts: SessionTexts): PhoneTaskFailure {
        val text = reason.trim()
        return when {
            text == texts.stopped || text == Prompts.STOPPED ||
                text == Prompts.CONFIRM_DECLINED || text.contains("用户已停止") ||
                text.contains("用户拒绝") || text.contains("没有确认") -> PhoneTaskFailure.ABORTED

            text == PaymentSafety.REFUSAL || text.startsWith("操作被拦截") ||
                text.contains("安全策略") || text.contains("支付密码") ||
                text.contains("系统保护") -> PhoneTaskFailure.BLOCKED

            text == AccessibilityDevice.NOT_CONNECTED || text.contains("无障碍") ||
                text.contains("未找到应用") || text.contains("没有安装") ||
                text.contains("未安装") -> PhoneTaskFailure.PRECONDITION

            text == texts.busy || text.contains("已有任务") ||
                text.contains("正在执行") -> PhoneTaskFailure.PRECONDITION

            text == texts.notConfigured || text.contains("还没有配置") ||
                text.contains(Prompts.SKILL_NOT_FOUND) ||
                text.contains(Prompts.CHAT_SKILL_PHONE_REFUSED) -> PhoneTaskFailure.CAPABILITY

            else -> PhoneTaskFailure.EXECUTION
        }
    }

    fun text(kind: PhoneTaskFailure, steps: Int, reason: String): String {
        val why = reason.takeIf { it.isNotBlank() }
        return when (kind) {
            PhoneTaskFailure.CAPABILITY ->
                "手机任务没做成：没有这个能力${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.PRECONDITION ->
                "手机任务没做成：前置条件不满足${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.BLOCKED ->
                "手机任务被安全策略拦下${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.ABORTED ->
                "手机任务已由你中止${why?.let { "（$it）" }.orEmpty()}"
            PhoneTaskFailure.EXECUTION ->
                "手机任务执行失败（${if (steps > 0) "$steps 步" else "中途"}）${why?.let { "：$it" }.orEmpty()}"
        }
    }

}
