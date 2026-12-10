package dev.lily.app.voice

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 通话方式是用户选择；实时模式缺配置或缺回声消除时必须回落轮次，并给出能看懂的原因，
 * 不能开着半双工让用户以为可以插话。
 */
class CallModePolicyTest {

    @Test
    fun `turn mode stays turn`() {
        val plan = CallModePolicy.resolve(CallMode.TURN, realtimeConfigured = false, echoCancellationAvailable = false)
        assertEquals(CallMode.TURN, plan.mode)
        assertFalse(plan.isFallback)
    }

    @Test
    fun `realtime is used only when configured and echo cancellation works`() {
        val plan = CallModePolicy.resolve(CallMode.REALTIME, realtimeConfigured = true, echoCancellationAvailable = true)
        assertEquals(CallMode.REALTIME, plan.mode)
        assertFalse(plan.isFallback)
    }

    @Test
    fun `unconfigured realtime falls back to turn and explains why`() {
        val plan = CallModePolicy.resolve(CallMode.REALTIME, realtimeConfigured = false, echoCancellationAvailable = true)
        assertEquals(CallMode.TURN, plan.mode)
        assertTrue(plan.isFallback)
        val reason = assertNotNull(plan.fallback)
        assertTrue("实时" in reason, "要说明是实时模式没配好")
        assertTrue("密钥" in reason, "要说明缺什么")
    }

    @Test
    fun `missing echo cancellation falls back and says why`() {
        val plan = CallModePolicy.resolve(CallMode.REALTIME, realtimeConfigured = true, echoCancellationAvailable = false)
        assertEquals(CallMode.TURN, plan.mode)
        val reason = assertNotNull(plan.fallback)
        assertTrue("回声消除" in reason, "要说清是设备原因，不是配置问题")
        assertTrue("轮次" in reason, "要告诉用户这次实际走哪条链路")
    }

    @Test
    fun `unsupported voice falls back and promises the selected voice`() {
        val plan = CallModePolicy.resolve(
            CallMode.REALTIME,
            realtimeConfigured = true,
            echoCancellationAvailable = true,
            voiceSupported = false,
        )
        assertEquals(CallMode.TURN, plan.mode)
        assertEquals(CallModePolicy.VOICE_UNSUPPORTED_REASON, plan.fallback)
        assertTrue(plan.fallback?.contains("你选的音色") == true)
    }

    @Test
    fun `fallback reasons differ by cause`() {
        val unconfigured = CallModePolicy.resolve(CallMode.REALTIME, false, true).fallback
        val noAec = CallModePolicy.resolve(CallMode.REALTIME, true, false).fallback
        assertTrue(unconfigured != null && noAec != null && unconfigured != noAec)
    }
}
