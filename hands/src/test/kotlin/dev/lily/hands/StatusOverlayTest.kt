package dev.lily.hands

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowWindowManagerImpl
import org.robolectric.shadow.api.Shadow
import kotlin.test.assertEquals

/**
 * 悬浮窗的三种样子：收起的胶囊、展开的完整步骤、待确认的「确认 / 算了」。
 * 还有拖动后贴边，以及暂停 / 停止按钮真的接到回调上。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class StatusOverlayTest {

    @Test
    fun collapsedPillShowsOperatorAndCurrentStep() {
        val controller = Robolectric.buildService(LilyAccessibilityService::class.java).create()
        val overlay = StatusOverlay(controller.get())
        try {
            overlay.render(
                OverlayState(
                    operator = "小满",
                    status = "第 2 步：点击 搜索",
                    steps = listOf("开始：找一首歌", "点击 搜索"),
                ),
            )
            overlay.show()
            val root = rootView(controller.get())
            val header = root.getChildAt(0) as LinearLayout
            assertEquals("小满 正在操作", (header.getChildAt(1) as TextView).text.toString())
            assertEquals("第 2 步：点击 搜索", (header.getChildAt(2) as TextView).text.toString())
            assertEquals(View.GONE, root.getChildAt(1).visibility)
        } finally {
            overlay.hide()
            controller.destroy()
        }
    }

    @Test
    fun tappingThePillShowsStepsAndButtons() {
        val controller = Robolectric.buildService(LilyAccessibilityService::class.java).create()
        val overlay = StatusOverlay(controller.get())
        try {
            var paused = 0
            var stopped = 0
            overlay.onPause = { paused++ }
            overlay.onStop = { stopped++ }
            overlay.render(
                OverlayState(
                    operator = "小满",
                    status = "点击 搜索",
                    steps = listOf("开始：找一首歌", "点击 搜索"),
                ),
            )
            overlay.show()
            val root = rootView(controller.get())
            val header = root.getChildAt(0)
            val body = root.getChildAt(1) as LinearLayout

            header.performClick()
            assertEquals(View.VISIBLE, body.visibility)
            val actions = body.getChildAt(2) as LinearLayout
            val pauseButton = actions.getChildAt(0) as TextView
            val stopButton = actions.getChildAt(1) as TextView
            assertEquals("暂停", pauseButton.text.toString())

            pauseButton.performClick()
            stopButton.performClick()
            assertEquals(1, paused)
            assertEquals(1, stopped)

            // 暂停后再点同一个按钮就是继续。
            overlay.render(OverlayState(operator = "小满", paused = true))
            var resumed = 0
            overlay.onResume = { resumed++ }
            pauseButton.performClick()
            assertEquals("继续", pauseButton.text.toString())
            assertEquals(1, resumed)
        } finally {
            overlay.hide()
            controller.destroy()
        }
    }

    @Test
    fun pendingApprovalShowsConfirmAndDeny() {
        val controller = Robolectric.buildService(LilyAccessibilityService::class.java).create()
        val overlay = StatusOverlay(controller.get())
        try {
            var approved = 0
            var denied = 0
            overlay.onApprove = { approved++ }
            overlay.onDeny = { denied++ }
            overlay.render(OverlayState(operator = "小满", approval = "即将点击「发送」，是否继续？"))
            overlay.show()
            val root = rootView(controller.get())
            (root.getChildAt(0)).performClick()
            val approvalBox = (root.getChildAt(1) as LinearLayout).getChildAt(1) as LinearLayout
            assertEquals(View.VISIBLE, approvalBox.visibility)
            assertEquals("即将点击「发送」，是否继续？", (approvalBox.getChildAt(0) as TextView).text.toString())
            val buttons = approvalBox.getChildAt(1) as LinearLayout
            (buttons.getChildAt(1) as TextView).performClick() // 确认
            (buttons.getChildAt(0) as TextView).performClick() // 算了
            assertEquals(1, approved)
            assertEquals(1, denied)
        } finally {
            overlay.hide()
            controller.destroy()
        }
    }

    @Test
    fun draggingThePillSnapsToTheNearestEdge() {
        val controller = Robolectric.buildService(LilyAccessibilityService::class.java).create()
        val overlay = StatusOverlay(controller.get())
        try {
            overlay.render(OverlayState(operator = "小满", status = "点击 搜索"))
            overlay.show()
            val root = rootView(controller.get())
            // 给窗口一个真实尺寸，贴边时才有一边可算。
            root.measure(
                View.MeasureSpec.makeMeasureSpec(420, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY),
            )
            root.layout(0, 0, 420, 120)
            val header = root.getChildAt(0)
            val screen = root.resources.displayMetrics.widthPixels

            val now = SystemClock.uptimeMillis()
            fun event(action: Int, x: Float, y: Float) =
                MotionEvent.obtain(now, now, action, x, y, 0).also { header.dispatchTouchEvent(it); it.recycle() }
            event(MotionEvent.ACTION_DOWN, 10f, 10f)
            event(MotionEvent.ACTION_MOVE, screen - 10f, 30f)
            event(MotionEvent.ACTION_UP, screen - 10f, 30f)

            val params = root.layoutParams as WindowManager.LayoutParams
            assertEquals(screen - 420, params.x, "松手后应该贴到右边")
        } finally {
            overlay.hide()
            controller.destroy()
        }
    }

    private fun rootView(service: LilyAccessibilityService): LinearLayout =
        Shadow.extract<ShadowWindowManagerImpl>(service.getSystemService(WindowManager::class.java)).views.single() as LinearLayout
}
