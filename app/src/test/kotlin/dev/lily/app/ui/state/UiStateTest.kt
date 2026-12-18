package dev.lily.app.ui.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 状态契约（state-contract.md）的类型与文案映射。
 *
 * 这里只测纯逻辑：四种读状态、三种写状态、四种权限状态，以及
 * 五类失败原因 → 标题 / 说明 / 动作 的映射。组件怎么画不在这里验证。
 */
class UiStateTest {

    @Test
    fun `只有 Ready 取出数据`() {
        assertEquals("ok", LoadState.Ready("ok").dataOrNull)
        assertNull(LoadState.Loading.dataOrNull)
        assertNull(LoadState.Empty(EmptySpec(text = "还没有")).dataOrNull)
        assertNull(
            LoadState.Failed(FailureSpec(reason = FailureReason.Unknown)).dataOrNull,
        )
    }

    @Test
    fun `Loading 才算加载中普通空态不算`() {
        assertTrue(LoadState.Loading.isLoading)
        assertFalse(LoadState.Ready(listOf("x")).isLoading)
        assertFalse(LoadState.Empty(EmptySpec(text = "还没有")).isLoading)
        assertFalse(LoadState.Failed(FailureSpec(FailureReason.Storage)).isLoading)
    }

    @Test
    fun `写入只有 Running 是忙态`() {
        assertFalse(WriteState.Idle.isBusy())
        assertTrue(WriteState.Running().isBusy())
        assertFalse(WriteState.Failed("没保存上").isBusy())
    }

    @Test
    fun `Running 的读屏文案默认跟随可见文案`() {
        val running = WriteState.Running(label = "正在保存")
        assertEquals("正在保存", running.label)
        assertEquals(running.label, running.description)
        assertEquals("正在删除", WriteState.Running(label = "正在删除").description)
    }

    @Test
    fun `未知计数显示破折号而不是零`() {
        assertEquals("—", metric(null))
        assertEquals("—", metric(null, "条"))
        assertEquals("0 条", metric(0, "条"))
        assertEquals("12 次", metric(12, "次"))
    }

    @Test
    fun `权限四态各有自己的值文案`() {
        assertEquals("检查中", PermissionState.Unknown.valueLabel)
        assertEquals("已开启", PermissionState.Granted.valueLabel)
        assertEquals("未开启", PermissionState.DeniedCanAsk.valueLabel)
        assertEquals("已被系统拒绝", PermissionState.DeniedPermanent.valueLabel)
    }

    @Test
    fun `五类失败原因都有完整的标题与说明`() {
        FailureReason.entries.forEach { reason ->
            val copy = failureCopy(reason)
            assertTrue("$reason 缺标题", copy.title.isNotBlank())
            assertTrue("$reason 缺说明", copy.detail.isNotBlank())
            assertTrue("$reason 缺动作文案", copy.actionLabel.isNotBlank())
        }
    }

    @Test
    fun `失败原因对应契约里的默认文案`() {
        assertEquals("没连上", failureCopy(FailureReason.Offline).title)
        assertEquals("重试", failureCopy(FailureReason.Offline).actionLabel)

        assertEquals("还没配置", failureCopy(FailureReason.NotConfigured).title)
        assertEquals("去配置", failureCopy(FailureReason.NotConfigured).actionLabel)

        assertEquals("没读出来", failureCopy(FailureReason.Storage).title)
        assertEquals("重试", failureCopy(FailureReason.Storage).actionLabel)

        assertEquals("没有权限", failureCopy(FailureReason.Permission).title)
        assertEquals("去设置", failureCopy(FailureReason.Permission).actionLabel)

        assertEquals("出了点问题", failureCopy(FailureReason.Unknown).title)
        assertEquals("重试", failureCopy(FailureReason.Unknown).actionLabel)
    }

    @Test
    fun `页面覆盖标题时原因与后果不动`() {
        val spec = FailureSpec(reason = FailureReason.Storage, title = "日程没读出来")
        val copy = spec.resolvedCopy()
        assertEquals("日程没读出来", copy.title)
        assertEquals(failureCopy(FailureReason.Storage).detail, copy.detail)
        assertEquals(failureCopy(FailureReason.Storage).actionLabel, copy.actionLabel)
    }

    @Test
    fun `页面自己给的说明优先`() {
        val spec = FailureSpec(reason = FailureReason.Offline, detail = "地铁里没信号。")
        assertEquals("地铁里没信号。", spec.resolvedCopy().detail)
    }

    @Test
    fun `错误主动作按替代路径 页面重试 host 重试 的顺序取`() {
        val fallback = UiAction("去配置") {}
        val retry = UiAction("重试") {}
        var hostRetried = false

        assertEquals(
            "去配置",
            FailureSpec(FailureReason.NotConfigured, fallback = fallback, retry = retry)
                .primaryAction { hostRetried = true }?.label,
        )
        assertEquals(
            "重试",
            FailureSpec(FailureReason.Offline, retry = retry)
                .primaryAction { hostRetried = true }?.label,
        )
        assertEquals(
            "重试",
            FailureSpec(FailureReason.Offline)
                .primaryAction { hostRetried = true }?.label,
        )
        assertNull(FailureSpec(FailureReason.Offline).primaryAction(null))
        assertFalse(hostRetried)
    }

    @Test
    fun `host 重试回调原样透传`() {
        var called = 0
        val action = FailureSpec(FailureReason.Unknown).primaryAction { called++ }
        action?.onRun?.invoke()
        assertEquals(1, called)
    }

    @Test
    fun `骨架延迟到阈值才出现`() {
        assertFalse(skeletonVisible(elapsedMillis = 0, appearAfterMillis = 200))
        assertFalse(skeletonVisible(elapsedMillis = 199, appearAfterMillis = 200))
        assertTrue(skeletonVisible(elapsedMillis = 200, appearAfterMillis = 200))
        assertTrue(skeletonVisible(elapsedMillis = 900, appearAfterMillis = 200))
    }
}
