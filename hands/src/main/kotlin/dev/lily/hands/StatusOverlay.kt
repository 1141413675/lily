package dev.lily.hands

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** 悬浮窗要显示的全部内容：谁在操作、这一步是什么、走过哪些步骤、是否暂停、有没有待确认。 */
data class OverlayState(
    val operator: String,
    val status: String? = null,
    val steps: List<String> = emptyList(),
    val paused: Boolean = false,
    /** 待确认的提示；null 表示没有要用户点头的步骤。 */
    val approval: String? = null,
)

/**
 * 「角色正在替你操作手机」的悬浮状态窗。
 *
 * 收起时是一枚可以拖动、会贴边的小胶囊，写着谁在操作和当前这一步；点一下展开成完整步骤，
 * 暂停、停止和待确认的「确认 / 算了」都在展开态里，任何一步都能按下去。
 *
 * [context] 必须是已连接的 [LilyAccessibilityService]：窗口是 TYPE_ACCESSIBILITY_OVERLAY，
 * 只有无障碍服务能添加，不需要「显示在其他应用上层」权限。窗口按内容包裹且不抢焦点，
 * 胶囊之外的触摸照常落到下面的 App 上。
 *
 * 所有方法都可以从任意线程调用。
 */
class StatusOverlay(private val context: Context) {

    /** 展开态里的三个动作；收起态也能通过展开到达。 */
    var onStop: () -> Unit = {}
    var onPause: () -> Unit = {}
    var onResume: () -> Unit = {}
    var onApprove: () -> Unit = {}
    var onDeny: () -> Unit = {}

    private val main = Handler(Looper.getMainLooper())
    private val windowManager = context.getSystemService(WindowManager::class.java)

    private var root: LinearLayout? = null
    private var header: View? = null
    private var titleView: TextView? = null
    private var statusView: TextView? = null
    private var chevron: TextView? = null
    private var body: LinearLayout? = null
    private var stepList: LinearLayout? = null
    private var approvalBox: LinearLayout? = null
    private var approvalView: TextView? = null
    private var pauseButton: TextView? = null

    private var state = OverlayState(operator = "")
    private var expanded = false
    private var renderingSteps: List<String>? = null

    val isShowing: Boolean get() = root?.isAttachedToWindow == true

    fun show() = onMain {
        if (root != null) return@onMain
        val view = buildView()
        try {
            windowManager.addView(view, layoutParams())
            root = view
            render()
        } catch (e: RuntimeException) {
            // BadTokenException / WindowManager errors when the service is not connected.
            android.util.Log.w(TAG, "cannot show overlay: ${e.message}")
            root = null
            resetViews()
        }
    }

    fun hide() = onMain {
        val view = root ?: return@onMain
        root = null
        resetViews()
        runCatching { windowManager.removeViewImmediate(view) }
    }

    /** 更新悬浮窗内容；窗口还没显示时先记住，显示时直接用。 */
    fun render(next: OverlayState) = onMain {
        state = next
        render()
    }

    /**
     * Hides the overlay and disables its window's touch interception while [block] runs,
     * then restores both. View.GONE alone does not remove the WindowManager input surface.
     * Waits [settleMs] after hiding for the frame and input window update to be applied.
     */
    suspend fun <T> hiddenWhile(settleMs: Long = 80, block: suspend () -> T): T {
        val hidden = withContext(Dispatchers.Main.immediate) {
            val view = root
            if (view != null && view.visibility == View.VISIBLE) {
                val params = view.layoutParams as WindowManager.LayoutParams
                val flags = params.flags
                params.flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                windowManager.updateViewLayout(view, params)
                view.visibility = View.GONE
                view to flags
            } else null
        }
        if (hidden == null) return block()
        try {
            delay(settleMs)
            return block()
        } finally {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                val (view, flags) = hidden
                // hide() clears root before removing the window. Identity is sufficient here;
                // attachment may lag while WindowManager is applying the layout update.
                if (root === view) {
                    val params = view.layoutParams as WindowManager.LayoutParams
                    params.flags = flags
                    view.visibility = View.VISIBLE
                    windowManager.updateViewLayout(view, params)
                }
            }
        }
    }

    // ---------------------------------------------------------------- 视图

    private fun buildView(): LinearLayout {
        val pad = dp(PAD_DP)
        val headerView = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(TOUCH_DP)
            isClickable = true
            isFocusable = true
        }
        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFFFFFFFF.toInt())
            }
        }
        headerView.addView(dot, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
        val title = TextView(context).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        headerView.addView(title, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val status = TextView(context).apply {
            setTextColor(0xD9FFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = (context.resources.displayMetrics.widthPixels * 0.5f).toInt()
            setPadding(dp(8), 0, dp(8), 0)
            // 步骤变化要读给 TalkBack，但不要打断正在读的内容。
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        headerView.addView(status, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val chevronView = TextView(context).apply {
            setTextColor(0xCCFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            minimumWidth = dp(TOUCH_DP)
            minimumHeight = dp(TOUCH_DP)
            setText("▾")
        }
        headerView.addView(chevronView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val bodyView = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(2), 0, 0)
        }
        val steps = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        bodyView.addView(steps, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val approval = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, dp(6), 0, 0)
        }
        val approvalText = TextView(context).apply {
            setTextColor(0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        }
        approval.addView(approvalText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        val approvalRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(6), 0, 0)
        }
        approvalRow.addView(
            button(context.getString(R.string.lily_overlay_deny), filled = false) { onDeny() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(TOUCH_DP)).apply { marginEnd = dp(8) },
        )
        approvalRow.addView(
            button(context.getString(R.string.lily_overlay_approve), filled = true) { onApprove() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(TOUCH_DP)),
        )
        approval.addView(approvalRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        bodyView.addView(approval, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(6), 0, 0)
        }
        val pauseView = button(context.getString(R.string.lily_overlay_pause), filled = false) {
            if (state.paused) onResume() else onPause()
        }
        actions.addView(pauseView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(TOUCH_DP)).apply { marginEnd = dp(8) })
        val stopView = button(context.getString(R.string.lily_overlay_stop), filled = true, danger = true) { onStop() }
        stopView.contentDescription = context.getString(R.string.lily_overlay_stop_description)
        actions.addView(stopView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(TOUCH_DP)))
        bodyView.addView(actions, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        header = headerView
        titleView = title
        statusView = status
        chevron = chevronView
        body = bodyView
        stepList = steps
        approvalBox = approval
        approvalView = approvalText
        pauseButton = pauseView
        renderingSteps = null

        // 拖动和点击都挂在头部：身体部分的按钮要能正常点。
        installDrag(headerView)
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(4), pad, dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(RADIUS_DP).toFloat()
                setColor(0xF283608C.toInt())
            }
            addView(headerView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(bodyView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            // 头部点按（不是拖）用来展开 / 收起。
            headerView.setOnClickListener { toggleExpanded() }
        }
    }

    private fun button(label: String, filled: Boolean, danger: Boolean = false, onClick: () -> Unit): TextView =
        TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(if (filled && !danger) 0xFF32233B.toInt() else 0xFFFFFFFF.toInt())
            setPadding(dp(14), 0, dp(14), 0)
            minimumHeight = dp(TOUCH_DP)
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(
                    when {
                        danger -> 0xFFB3423F.toInt()
                        filled -> 0xFFF1E7F5.toInt()
                        else -> 0x33FFFFFF
                    },
                )
            }
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }

    private fun render() {
        val view = root ?: return
        val running = context.getString(R.string.lily_overlay_running, state.operator)
        val paused = context.getString(R.string.lily_overlay_paused, state.operator)
        titleView?.text = if (state.paused) paused else running
        statusView?.text = state.status ?: state.steps.lastOrNull() ?: context.getString(R.string.lily_overlay_status)
        chevron?.text = if (expanded) "▴" else "▾"
        header?.contentDescription = context.getString(
            if (expanded) R.string.lily_overlay_collapse_description else R.string.lily_overlay_expand_description,
        )
        body?.visibility = if (expanded) View.VISIBLE else View.GONE
        pauseButton?.text = context.getString(if (state.paused) R.string.lily_overlay_resume else R.string.lily_overlay_pause)
        pauseButton?.contentDescription = context.getString(
            if (state.paused) R.string.lily_overlay_resume_description else R.string.lily_overlay_pause_description,
        )
        val approval = state.approval
        approvalBox?.visibility = if (approval != null && expanded) View.VISIBLE else View.GONE
        approvalView?.text = approval.orEmpty()
        renderSteps()
        // 暂停时把整枚胶囊调暗一点，和运行中区分开。
        view.alpha = if (state.paused) 0.92f else 1f
    }

    private fun renderSteps() {
        val container = stepList ?: return
        if (renderingSteps == state.steps) return
        renderingSteps = state.steps
        container.removeAllViews()
        val shown = state.steps.takeLast(MAX_STEPS)
        if (shown.isEmpty()) {
            container.visibility = View.GONE
            return
        }
        container.visibility = View.VISIBLE
        for ((index, line) in shown.withIndex()) {
            val textView = TextView(context).apply {
                text = "${state.steps.size - shown.size + index + 1}. $line"
                setTextColor(if (index == shown.lastIndex) 0xF2FFFFFF.toInt() else 0xB3FFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(2), 0, dp(2))
            }
            container.addView(textView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun resetViews() {
        header = null
        titleView = null
        statusView = null
        chevron = null
        body = null
        stepList = null
        approvalBox = null
        approvalView = null
        pauseButton = null
        renderingSteps = null
        expanded = false
    }

    // ---------------------------------------------------------------- 拖动与贴边

    private fun installDrag(view: View) {
        val slop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0
        var startY = 0
        var downX = 0f
        var downY = 0f
        var dragging = false
        view.setOnTouchListener { touched, event ->
            val rootView = root ?: return@setOnTouchListener false
            val params = rootView.layoutParams as? WindowManager.LayoutParams ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (kotlin.math.abs(dx) > slop || kotlin.math.abs(dy) > slop)) dragging = true
                    if (dragging) {
                        params.x = (startX + dx).toInt().coerceIn(0, maxX(rootView))
                        params.y = (startY + dy).toInt().coerceIn(0, maxY(rootView))
                        runCatching { windowManager.updateViewLayout(rootView, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        snapToEdge(rootView, params)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        // 没拖动就是点了一下：展开 / 收起。
                        view.performClick()
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** 松手后停靠到最近的一边；竖直方向留在手指松开的位置。 */
    private fun snapToEdge(view: View, params: WindowManager.LayoutParams) {
        val target = if (params.x + view.width / 2 < screenWidth() / 2) 0 else (screenWidth() - view.width).coerceAtLeast(0)
        params.x = target
        params.y = params.y.coerceIn(0, maxY(view))
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun toggleExpanded() {
        expanded = !expanded
        render()
        // 展开后如果超出屏幕右侧，拉回边界内。
        val view = root ?: return
        view.post {
            val params = view.layoutParams as? WindowManager.LayoutParams ?: return@post
            params.x = params.x.coerceIn(0, maxX(view))
            params.y = params.y.coerceIn(0, maxY(view))
            runCatching { windowManager.updateViewLayout(view, params) }
        }
    }

    /** 第一次显示时放在顶部中间偏左的位置，之后由拖动决定位置。 */
    private fun maxX(view: View): Int = (screenWidth() - view.width).coerceAtLeast(0)

    private fun maxY(view: View): Int = (screenHeight() - view.height).coerceAtLeast(0)

    private fun screenWidth(): Int = context.resources.displayMetrics.widthPixels

    private fun screenHeight(): Int = context.resources.displayMetrics.heightPixels

    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = dp(12)
        y = dp(TOP_DP)
        title = context.getString(R.string.lily_overlay_title)
    }

    private fun dp(v: Int): Int = (v * context.resources.displayMetrics.density).toInt()

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block)
    }

    private companion object {
        const val TAG = "Lily"
        const val PAD_DP = 12
        const val RADIUS_DP = 22
        const val TOUCH_DP = 44
        const val TOP_DP = 64
        const val MAX_STEPS = 6
    }
}
