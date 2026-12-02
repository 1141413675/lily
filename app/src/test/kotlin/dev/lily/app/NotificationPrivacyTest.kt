package dev.lily.app

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import dev.lily.api.Action
import dev.lily.api.ApprovalRequest
import dev.lily.app.privacy.Privacy
import dev.lily.app.session.PendingApproval
import dev.lily.app.session.PendingQuestion
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 通知脱敏必须落在唯一出口上。
 *
 * 这一组测试不看某条通知「有没有加开关」，而是把每个渠道都走一遍，检查锁屏上
 * 拿到的标题、正文、展开正文里都找不到聊天内容或角色名——只要有一个渠道漏了，
 * 就说明脱敏又回到了「一条条加」的老路。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NotificationPrivacyTest {

    private val context: Context = RuntimeEnvironment.getApplication()

    private fun notifier(): Notifier = Notifier(context) { "阿梨" }

    private fun enableHide(hidden: Boolean) {
        Privacy.install(context)
        Privacy.setHideNotificationContent(hidden)
    }

    /**
     * [Privacy] 是进程级单例，Robolectric 的沙箱又会在测试类之间复用，
     * 这里改完必须还原，否则会把「隐藏通知内容」带到别的用例里。
     */
    @org.junit.After
    fun restorePrivacySwitch() {
        Privacy.setHideNotificationContent(false)
    }

    private fun allowNotifications() {
        shadowOf(context as android.app.Application)
            .grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun posted(id: Int): Notification =
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(id)

    /** 标题、正文、展开正文、副标题都不许出现这些片段。 */
    private fun assertRedacted(notification: Notification, vararg leaks: String) {
        assertEquals(
            Notification.VISIBILITY_SECRET,
            notification.visibility,
            "隐藏通知内容时锁屏可见性必须是 SECRET",
        )
        val visibleText = listOf(
            notification.extras.getCharSequence(Notification.EXTRA_TITLE),
            notification.extras.getCharSequence(Notification.EXTRA_TEXT),
            notification.extras.getCharSequence(Notification.EXTRA_BIG_TEXT),
            notification.extras.getCharSequence(Notification.EXTRA_SUB_TEXT),
        ).filterNotNull().joinToString("\n")
        leaks.forEach { leak ->
            assertFalse(visibleText.contains(leak), "锁屏上不该出现「$leak」：$visibleText")
        }
    }

    @Test
    fun `foreground service status hides the task being run`() {
        allowNotifications()
        enableHide(true)
        val name = "阿梨"
        val notification = notifier().status("正在搜索：$name 的前任")
        assertRedacted(notification, name, "搜索", "前任")
        assertEquals("正在处理", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `every posted channel is redacted at the same exit`() {
        allowNotifications()
        enableHide(true)
        val n = notifier()
        val roleName = "阿梨"

        n.showApproval(
            PendingApproval(
                1,
                ApprovalRequest("t", Action.Tap(nodeId = 1, target = "支付"), "确认点开和 $roleName 的聊天？", "确认词"),
            ),
        )
        assertRedacted(posted(Notifier.ID_APPROVAL), roleName, "点开", "聊天")

        n.showQuestion(PendingQuestion(2, "t", "$roleName 问你：昨晚几点睡的？", takeover = false))
        assertRedacted(posted(Notifier.ID_QUESTION), roleName, "昨晚", "几点睡")

        n.showProactive("今晚还睡不睡", agentId = "a1", agentName = roleName)
        assertRedacted(posted(Notifier.ID_PROACTIVE), roleName, "今晚还睡不睡")

        n.showFeedActivity("$roleName 赞了你的动态：凌晨三点的照片", agentName = roleName)
        assertRedacted(posted(Notifier.ID_FEED), roleName, "凌晨三点", "照片")

        n.showReminder(9, "记得吃药")
        assertRedacted(posted(9), "吃药")
    }

    @Test
    fun `call notification hides who is calling`() {
        allowNotifications()
        enableHide(true)
        val notification = notifier().call(startedAt = 1_700_000_000_000L)
        assertRedacted(notification, "阿梨")
        assertEquals(
            context.getString(R.string.app_name),
            notification.extras.getString(Notifier.EXTRA_SHORT_CRITICAL_TEXT),
            "状态栏胶囊也不该露出角色名",
        )
    }

    @Test
    fun `turning the switch off keeps the normal content`() {
        allowNotifications()
        enableHide(false)
        val notification = notifier().status("正在整理照片")
        assertEquals("正在整理照片", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(notification.visibility != Notification.VISIBILITY_SECRET)
    }
}
