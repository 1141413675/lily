package dev.lily.hands

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 用户按下悬浮窗的「暂停」之后，设备动作在这里停住：每次观察屏幕、执行动作之前都要先过这道门。
 *
 * 停止不是暂停：用户按「停止」时任务循环要能继续跑到收尾，所以门里也要读 [stopped]，
 * 一旦停止就立刻放行，让循环读到停止信号后干净结束，而不是卡在门上。
 *
 * 暂停只挡住「下一步」，已经点出去的手势收不回来；除此之外不再做任何事。
 */
class PauseGate {

    private val _paused = MutableStateFlow(false)

    /** 当前是否暂停；悬浮窗跟着它切换「暂停 / 继续」。 */
    val paused: StateFlow<Boolean> = _paused.asStateFlow()

    /** 任务是否已经被停止；由持有停止信号的一方设置。 */
    @Volatile
    var stopped: () -> Boolean = { false }

    fun pause() {
        _paused.value = true
    }

    fun resume() {
        _paused.value = false
    }

    /** 暂停期间挂起，继续或停止后返回。继续是即时的，停止最多一个心跳就到。 */
    suspend fun awaitPass() {
        if (!_paused.value) return
        while (_paused.value) {
            if (stopped()) return
            withTimeoutOrNull(POLL_MS) { _paused.first { !it } }
        }
    }

    private companion object {
        /** 停止从别处按下来时，最多这么久就能接着收尾。 */
        const val POLL_MS = 100L
    }
}
