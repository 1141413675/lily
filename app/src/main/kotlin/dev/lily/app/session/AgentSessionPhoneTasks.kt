package dev.lily.app.session

import dev.lily.agent.PaymentSafety
import dev.lily.api.AgentEvent
import dev.lily.api.SafetyBlock
import dev.lily.app.RunIds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** 手机任务的发起、等待与失败事件。 */
private const val PHONE_TASK_WAIT_MS = 5 * 60 * 1000L

fun AgentSession.runPhoneTask(goal: String, skill: String?, runId: String?): Boolean {
    val id = runId?.takeIf(RunIds::isValid) ?: runIds.generate()
    // 先登记成手机任务：即使还没开始就被拦下，Failed 也不会被误记成聊天失败。
    synchronized(openRuns) {
        phoneTaskIds += id
        taskGoals[id] = goal
        taskSkills[id] = skill
        taskFailures.remove(id)
    }
    // Same hard refusal as the agent, so a debug/skill entry cannot bypass it even unconfigured.
    PaymentSafety.instruction(goal)?.let { hit ->
        safetyAudit.blocked(SafetyBlock("task", goal, hit.rule, hit.matched))
        fail(id, PaymentSafety.REFUSAL)
        return false
    }
    val agent = agent()
    if (agent == null) {
        fail(id, texts.notConfigured)
        return false
    }
    val started = launch(id) {
        runIds.prime(id)
        agent.runPhoneTask(goal, skill, listener, stopSignal)
    }
    if (!started) fail(id, texts.busy)
    return started
}

/**
 * 跑一个手机任务并等它结束。
 *
 * 给主动开口用：回音要先知道成没成，才能决定怎么跟用户说。软占用与用户会话共享，
 * 正在跑别的任务时直接返回 null，不排队、不打断用户。
 */
suspend fun AgentSession.runPhoneTaskAndAwait(
    goal: String,
    skill: String?,
    timeoutMs: Long = PHONE_TASK_WAIT_MS,
): AgentEvent.PhoneTaskFinished? {
    val id = runIds.generate()
    val waiter = kotlinx.coroutines.CompletableDeferred<AgentEvent.PhoneTaskFinished>()
    synchronized(openRuns) { runWaiters[id] = waiter }
    if (!runPhoneTask(goal, skill, id)) {
        synchronized(openRuns) { runWaiters.remove(id) }
        return null
    }
    return try {
        kotlinx.coroutines.withTimeoutOrNull(timeoutMs) { waiter.await() }
    } finally {
        synchronized(openRuns) { runWaiters.remove(id) }
    }
}

/** Emits Failed + PhoneTaskFinished for a run that cannot (or could not) complete. */
fun AgentSession.fail(runId: String, message: String) {
    listener.onEvent(AgentEvent.Failed(runId, message))
    listener.onEvent(AgentEvent.PhoneTaskFinished(runId, false, message, 0))
}
