package dev.lily.app.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 通话状态只有一份：来电、呼出、接通、挂断、未接、失败都由 [CallLifecycle] 迁移，
 * 界面看到的全部从 [CallState.status] 派生。
 */
class CallLifecycleTest {

    @Test
    fun `incoming ring offers answer and reject only`() {
        val state = CallLifecycle.ringing(incoming = true, mode = CallState.Mode.HANDSFREE, now = 100L)
        assertEquals(CallState.Status.INCOMING, state.status)
        assertTrue(state.active, "振铃也算在场")
        assertTrue(state.ringing)
        assertTrue(state.incomingRinging, "只有来电才出现接听")
        assertFalse(state.connected)
        assertFalse(state.missed)
        assertEquals(100L, state.startedAt)
        assertEquals(100L, state.since, "没接通前计时从拨号算")
    }

    @Test
    fun `outgoing ring has no answer key`() {
        val state = CallLifecycle.ringing(incoming = false, mode = CallState.Mode.HANDSFREE, now = 5L)
        assertEquals(CallState.Status.OUTGOING, state.status)
        assertTrue(state.ringing)
        assertFalse(state.incomingRinging, "呼出不该出现接听")
        assertFalse(state.connected)
    }

    @Test
    fun `connecting records the moment and clears the stale message`() {
        val ringing = CallLifecycle.ringing(incoming = true, mode = CallState.Mode.HANDSFREE, now = 10L)
            .copy(message = "旧提示")
        val connected = CallLifecycle.connecting(ringing, at = 42L)
        assertEquals(CallState.Status.CONNECTING, connected.status)
        assertFalse(connected.ringing)
        assertTrue(connected.connected)
        assertTrue(connected.active)
        assertEquals(42L, connected.connectedAt)
        assertEquals(42L, connected.since, "接通后计时按接通时刻")
        assertEquals(null, connected.message)
    }

    @Test
    fun `active only moves forward from connecting`() {
        val connecting = CallLifecycle.connecting(
            CallLifecycle.ringing(incoming = false, mode = CallState.Mode.REALTIME, now = 1L),
            at = 2L,
        )
        assertEquals(CallState.Status.ACTIVE, CallLifecycle.active(connecting).status)
        assertEquals(CallState.Status.ACTIVE, CallLifecycle.active(CallState(status = CallState.Status.ACTIVE)).status)
    }

    @Test
    fun `late channel events never resurrect a hung-up call`() {
        val hungUp = CallLifecycle.ended(
            CallLifecycle.connecting(
                CallLifecycle.ringing(incoming = false, mode = CallState.Mode.REALTIME, now = 1L),
                at = 2L,
            ).copy(muted = true, watching = true),
        )
        assertEquals(CallState.Status.ENDED, hungUp.status)
        assertFalse(hungUp.active)
        assertFalse(hungUp.connected)
        assertFalse(hungUp.muted)
        assertFalse(hungUp.watching)
        assertEquals(CallState.Status.ENDED, CallLifecycle.active(hungUp).status, "挂断后不能被迟到的通道事件拉回接通态")
    }

    @Test
    fun `missed keeps the reason and leaves the call`() {
        val missed = CallLifecycle.missed(
            CallLifecycle.ringing(incoming = true, mode = CallState.Mode.HANDSFREE, now = 3L),
            reason = "这通来电未接听，可以回拨或继续聊天。",
        )
        assertEquals(CallState.Status.MISSED, missed.status)
        assertFalse(missed.active)
        assertTrue(missed.missed)
        assertEquals("这通来电未接听，可以回拨或继续聊天。", missed.message)
    }

    @Test
    fun `failed keeps the reason for retry`() {
        val failed = CallLifecycle.failed(CallState(), "免提通话需要先在设置里填写语音识别和语音朗读。")
        assertEquals(CallState.Status.FAILED, failed.status)
        assertFalse(failed.active)
        assertFalse(failed.missed)
        assertEquals("免提通话需要先在设置里填写语音识别和语音朗读。", failed.message)
    }

    @Test
    fun `idle state is inactive and has no derived flags`() {
        val idle = CallState()
        assertEquals(CallState.Status.IDLE, idle.status)
        assertFalse(idle.active)
        assertFalse(idle.ringing)
        assertFalse(idle.connected)
        assertFalse(idle.missed)
    }
}
