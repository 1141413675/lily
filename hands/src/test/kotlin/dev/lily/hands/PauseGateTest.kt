package dev.lily.hands

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 暂停这道门：按下去下一步就停，按继续才走；按停止时不卡在门上，立刻放行去收尾。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PauseGateTest {

    @Test
    fun pausedTaskDoesNotMoveUntilResumed() = runTest {
        val gate = PauseGate()
        var passed = 0
        gate.pause()
        val job = launch {
            gate.awaitPass()
            passed++
        }
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(0, passed, "暂停期间不该放行")
        gate.resume()
        runCurrent()
        assertEquals(1, passed)
        assertEquals(false, gate.paused.value)
        job.join()
    }

    @Test
    fun stopReleasesTheGateWithoutResuming() = runTest {
        val gate = PauseGate()
        var stopped = false
        gate.stopped = { stopped }
        var passed = 0
        gate.pause()
        val job = launch {
            gate.awaitPass()
            passed++
        }
        advanceTimeBy(300)
        runCurrent()
        assertEquals(0, passed)
        // 停止从通知栏或聊天里按下来，暂停按钮没人去点。
        stopped = true
        advanceTimeBy(300)
        runCurrent()
        assertEquals(1, passed, "停止要能穿过暂停，任务才能收尾")
        job.join()
    }

    @Test
    fun notPausedPassesImmediately() = runTest {
        val gate = PauseGate()
        gate.awaitPass()
        assertEquals(false, gate.paused.value)
    }
}
