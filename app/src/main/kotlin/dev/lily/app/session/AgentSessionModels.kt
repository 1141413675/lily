package dev.lily.app.session

import dev.lily.api.ApprovalAnswer
import dev.lily.api.ApprovalRequest
import kotlinx.coroutines.CompletableDeferred

/** Texts the session adds to the chat itself; resolved from resources by the app. */
data class SessionTexts(
    val notConfigured: String = "还没有配置模型。",
    val busy: String = "已有任务在运行。",
    val stopped: String = "已停止",
    val approvedOnce: (String) -> String = { "已允许：$it" },
    val approvedTask: (String) -> String = { "本次任务都允许：$it" },
    val denied: (String) -> String = { "已拒绝：$it" },
    /** 进程在回复中途被杀：文本消息会给重试入口，语音/图片这类没有重试的退回一句提示。 */
    val interrupted: String = "上次的回复中断了，请再发一次。",
)

/** 用户从表情库发出的一个表情：名字与标签会写成模型能接住的一句话。 */
data class UserStickerInfo(
    val id: String?,
    val file: String,
    val name: String,
    val tags: List<String> = emptyList(),
)

/**
 * 手机任务结束时的失败类型。
 *
 * 原来只有「成功 / 失败 + 一段中文」，界面分不清是没这个能力、条件不满足、被安全策略拦下、
 * 用户自己停下，还是执行中出了错。类型先在这里定出来，界面照它给不同的话。
 */
enum class PhoneTaskFailure {
    /** 没有这个能力：模型没配、技能不存在、聊天技能不能当手机任务跑。 */
    CAPABILITY,

    /** 前置条件不满足：无障碍服务没开、要打开的应用没装。 */
    PRECONDITION,

    /** 被安全策略或系统拦截。 */
    BLOCKED,

    /** 用户主动停止或拒绝确认。 */
    ABORTED,

    /** 能力与条件都在，执行过程中失败（模型报错、卡住、超步数等）。 */
    EXECUTION,
}

class PendingQuestion(val id: Long, val taskId: String, val question: String, val takeover: Boolean) {
    internal val answer = CompletableDeferred<String>()
}

class PendingApproval(val id: Long, val request: ApprovalRequest) {
    internal val answer = CompletableDeferred<ApprovalAnswer>()
}

