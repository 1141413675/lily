package dev.lily.app

import dev.lily.api.AgentEvent
import dev.lily.api.ApprovalAnswer
import dev.lily.app.session.AgentSession
import dev.lily.hands.AccessibilityDevice
import dev.lily.hands.LilyAccessibilityService
import dev.lily.hands.OverlayState
import dev.lily.hands.StatusOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 「角色正在替你操作手机」的悬浮状态窗的生命周期：
 * 任务在跑、无障碍服务连着，就一直显示——App 在前台、在后台、切到别的 App 都看得到；
 * 任务结束就收起来。暂停、停止、待确认都直接接到会话和 [AccessibilityDevice.pauseGate] 上。
 *
 * 悬浮窗必须用已连接的服务来建窗口，所以服务断开时先收起来，重连后再建。
 */
class OverlayController(
    private val session: AgentSession,
    private val device: AccessibilityDevice,
    /** 「谁在操作」：取当前人设昵称，没有就用应用名兜底。 */
    private val title: () -> String = { "助手" },
    private val services: StateFlow<LilyAccessibilityService?> = LilyAccessibilityService.instance,
    /** 保留给老的调用点：界面可见与否不再影响悬浮窗，前台照样显示。 */
    @Suppress("UNUSED_PARAMETER") uiVisible: StateFlow<Boolean> = MutableStateFlow(false),
) {
    private var overlay: StatusOverlay? = null
    private var owner: LilyAccessibilityService? = null

    /** 发生过哪几步；任务的最后 [MAX_STEPS] 步留在展开态里。 */
    private val steps = ArrayDeque<String>()

    /** 只有「真的在动手机」才显示；普通聊天回合不打扰。 */
    private val phoneTask = MutableStateFlow(false)

    fun start(scope: CoroutineScope): Job = scope.launch(Dispatchers.Main.immediate) {
        // 门要知道停止信号：暂停中按停止，也得立刻放行去收尾。
        device.pauseGate.stopped = { session.stopSignal.stopped }

        launch {
            session.events.collect { event ->
                when (event) {
                    is AgentEvent.PhoneTaskStarted -> {
                        // 新任务从第一步重新数。
                        steps.clear()
                        phoneTask.value = true
                    }
                    is AgentEvent.PhoneTaskFinished -> phoneTask.value = false
                    else -> Unit
                }
                val line = OverlayFeed.line(event) ?: return@collect
                steps.addLast(line)
                while (steps.size > MAX_STEPS) steps.removeFirst()
                overlay?.render(state())
            }
        }

        val active = combine(session.busy, phoneTask) { busy, task -> busy && task }
        combine(
            services,
            active,
            session.status,
            session.approval,
            device.pauseGate.paused,
        ) { service, running, status, approval, paused ->
            Snapshot(service, running, status, paused, approval?.request?.prompt)
        }.collect { snapshot ->
            if (!snapshot.running || snapshot.service == null) {
                remove()
                return@collect
            }
            if (owner !== snapshot.service) {
                remove()
                val created = StatusOverlay(snapshot.service)
                created.onStop = {
                    device.pauseGate.resume()
                    session.stop()
                }
                created.onPause = { device.pauseGate.pause() }
                created.onResume = { device.pauseGate.resume() }
                created.onApprove = { answer(approved = true) }
                created.onDeny = { answer(approved = false) }
                device.overlay = created
                overlay = created
                owner = snapshot.service
                created.show()
            }
            overlay?.render(state(snapshot))
        }
    }

    private fun state() = state(snapshot = null)

    private fun state(snapshot: Snapshot?): OverlayState {
        val live = snapshot ?: Snapshot(
            service = owner,
            running = session.busy.value && phoneTask.value,
            status = session.status.value,
            paused = device.pauseGate.paused.value,
            approval = session.approval.value?.request?.prompt,
        )
        return OverlayState(
            operator = title(),
            status = live.status,
            steps = steps.toList(),
            paused = live.paused,
            approval = live.approval,
        )
    }

    /** 点「确认 / 算了」时按当下挂起的那一条回答，不按建窗口时的旧快照。 */
    private fun answer(approved: Boolean) {
        val pending = session.approval.value ?: return
        session.answerApproval(ApprovalAnswer(approved), pending.id)
    }

    private fun remove() {
        overlay?.hide()
        overlay = null
        owner = null
        device.overlay = null
        steps.clear()
        // 任务结束不该把「暂停」留给下一次。
        device.pauseGate.resume()
    }

    private data class Snapshot(
        val service: LilyAccessibilityService?,
        val running: Boolean,
        val status: String?,
        val paused: Boolean,
        val approval: String?,
    )

    private companion object {
        const val MAX_STEPS = 12
    }
}
