package dev.lily.app.privacy

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockPolicyTest {

    @Test
    fun disabledNeverLocks() {
        assertFalse(AppLockPolicy.shouldLock(false, true, 0, 0, 0))
    }

    @Test
    fun noDeviceCredentialNeverLocks() {
        assertFalse(AppLockPolicy.shouldLock(true, false, 0, 0, 0))
    }

    @Test
    fun coldStartLocksEvenWithoutBackgroundRecord() {
        assertTrue(AppLockPolicy.shouldLock(true, true, 0, 0, 1_000))
    }

    @Test
    fun returningWithinGraceDoesNotLock() {
        val unlocked = 10_000L
        val backgrounded = 20_000L
        val now = backgrounded + AppLockPolicy.BACKGROUND_GRACE_MS - 1
        assertFalse(AppLockPolicy.shouldLock(true, true, unlocked, backgrounded, now))
    }

    @Test
    fun returningAfterGraceLocks() {
        val unlocked = 10_000L
        val backgrounded = 20_000L
        val now = backgrounded + AppLockPolicy.BACKGROUND_GRACE_MS
        assertTrue(AppLockPolicy.shouldLock(true, true, unlocked, backgrounded, now))
    }

    @Test
    fun backgroundBeforeLastUnlockDoesNotLock() {
        // 解锁发生在离开之后（比如刚验证完又点了一下别的页面），不该重复拦。
        assertFalse(AppLockPolicy.shouldLock(true, true, 30_000, 20_000, 100_000))
    }

    /**
     * 这一条守的是审查报出来的绕过路径：
     * 锁着的时候点「解锁」会拉起系统验证页，App 因此 onStop；用户取消后 20 秒内回来，
     * 旧实现会把这段时间当成「刚离开一下」，直接把锁放掉。锁闩扣上后不该被时间放过。
     */
    @Test
    fun cancelledVerificationWithinGraceStaysLocked() {
        val lock = AppLockState()

        lock.onForeground(enabled = true, deviceSecure = true, now = 1_000)
        assertTrue(lock.locked.value, "冷启动应当锁上")

        // 拉起系统验证页：App 退到后台。
        lock.onBackground(now = 2_000)
        // 用户取消，宽限期内回到前台。
        lock.onForeground(enabled = true, deviceSecure = true, now = 2_100)

        assertTrue(lock.locked.value, "取消验证后不能因为 20 秒宽限期而解开")

        // 再过很久也不会自己解开——时间窗口不参与「解不解」。
        lock.onForeground(enabled = true, deviceSecure = true, now = 100_000_000)
        assertTrue(lock.locked.value, "锁只能被验证清除，不能被时间清除")
    }

    @Test
    fun onlyVerificationClearsTheLatch() {
        val lock = AppLockState()
        lock.onForeground(enabled = true, deviceSecure = true, now = 1_000)
        assertTrue(lock.locked.value)

        lock.onUnlocked(now = 5_000)
        assertFalse(lock.locked.value)

        // 验证之后正常使用：宽限期内离开再回来不重新锁。
        lock.onBackground(now = 6_000)
        lock.onForeground(enabled = true, deviceSecure = true, now = 6_500)
        assertFalse(lock.locked.value)

        // 离开够久才重新扣上。
        lock.onBackground(now = 10_000)
        lock.onForeground(enabled = true, deviceSecure = true, now = 10_000 + AppLockPolicy.BACKGROUND_GRACE_MS)
        assertTrue(lock.locked.value)
    }

    @Test
    fun turningTheSwitchOffReleasesTheLock() {
        val lock = AppLockState()
        lock.onForeground(enabled = true, deviceSecure = true, now = 1_000)
        assertTrue(lock.locked.value)

        lock.onForeground(enabled = false, deviceSecure = true, now = 2_000)
        assertFalse(lock.locked.value, "关掉应用锁后不能把用户困在锁屏页")
    }
}
