package dev.lily.app.privacy

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AppLockPolicyTest {

    @Test
    fun disabledNeverLocks() {
        assertFalse(AppLockPolicy.shouldRequireUnlock(false, true, 0, 0, 0))
    }

    @Test
    fun noDeviceCredentialNeverLocks() {
        assertFalse(AppLockPolicy.shouldRequireUnlock(true, false, 0, 0, 0))
    }

    @Test
    fun coldStartLocksEvenWithoutBackgroundRecord() {
        assertTrue(AppLockPolicy.shouldRequireUnlock(true, true, 0, 0, 1_000))
    }

    @Test
    fun returningWithinGraceDoesNotLock() {
        val unlocked = 10_000L
        val backgrounded = 20_000L
        val now = backgrounded + AppLockPolicy.BACKGROUND_GRACE_MS - 1
        assertFalse(AppLockPolicy.shouldRequireUnlock(true, true, unlocked, backgrounded, now))
    }

    @Test
    fun returningAfterGraceLocks() {
        val unlocked = 10_000L
        val backgrounded = 20_000L
        val now = backgrounded + AppLockPolicy.BACKGROUND_GRACE_MS
        assertTrue(AppLockPolicy.shouldRequireUnlock(true, true, unlocked, backgrounded, now))
    }

    @Test
    fun backgroundBeforeLastUnlockDoesNotLock() {
        // 解锁发生在离开之后（比如刚验证完又点了一下别的页面），不该重复拦。
        assertFalse(AppLockPolicy.shouldRequireUnlock(true, true, 30_000, 20_000, 100_000))
    }
}
