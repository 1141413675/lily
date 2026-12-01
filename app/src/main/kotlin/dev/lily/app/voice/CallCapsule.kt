package dev.lily.app.voice

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Outline
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import dev.lily.app.MainActivity
import dev.lily.app.R
import dev.lily.app.ui.DesignTokens
import dev.lily.app.ui.LilyPalette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.io.File

/** 胶囊要知道的那一点事：谁在通话、从什么时候算、头像在哪。 */
data class OngoingCall(
    val agentId: String,
    val name: String,
    val avatar: File?,
    /** 接通的时刻；没接通就是拨号的时刻。 */
    val since: Long,
    val muted: Boolean,
)

/**
 * 退出 App 后的通话胶囊：屏幕顶部居中一条「头像 · 名字 · 计时 · 挂断」。
 *
 * 用的是系统悬浮窗（TYPE_APPLICATION_OVERLAY），要「显示在其他应用上层」；
 * 没授权就不显示——退回系统的通话通知，不另要权限。
 * 窗口不可聚焦、不拦截外面的触摸，所以不影响用户操作手机。
 */
class CallCapsuleController(
    private val context: Context,
    private val call: StateFlow<OngoingCall?>,
    /** App 在前台时气泡接手，胶囊不出现。 */
    private val appVisible: StateFlow<Boolean>,
    private val hangUp: (String) -> Unit,
    private val openCall: (String) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var capsule: CallCapsule? = null

    fun start(scope: CoroutineScope) = scope.launch {
        combine(call, appVisible) { ongoing, visible -> ongoing.takeIf { !visible } }
            .collect { ongoing -> main.post { render(ongoing) } }
    }

    private fun render(ongoing: OngoingCall?) {
        if (ongoing == null || !Settings.canDrawOverlays(context)) {
            capsule?.hide()
            capsule = null
            return
        }
        val current = capsule ?: CallCapsule(context).also { created ->
            created.onOpen = { openCall(ongoing.agentId) }
            created.onHangUp = { hangUp(ongoing.agentId) }
            if (!created.show(ongoing)) return
            capsule = created
        }
        current.update(ongoing)
    }
}

/** 窗口本身。所有方法都在主线程调。 */
class CallCapsule(private val context: Context) {
    var onOpen: () -> Unit = {}
    var onHangUp: () -> Unit = {}

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var root: LinearLayout? = null
    private var title: TextView? = null
    private var timer: Chronometer? = null
    private var avatar: ImageView? = null
    private var avatarPath: String? = null

    val isShowing: Boolean get() = root?.isAttachedToWindow == true

    private val density get() = context.resources.displayMetrics.density
    private fun dp(value: Int): Int = (value * density).toInt()

    /** 显示失败（权限没了、窗口被拒）就返回 false，调用方当它不存在。 */
    fun show(call: OngoingCall): Boolean {
        if (root != null) return true
        val view = build()
        return try {
            windowManager.addView(view, layoutParams())
            root = view
            update(call)
            true
        } catch (e: RuntimeException) {
            Log.w(TAG, "cannot show call capsule: ${e.message}")
            root = null
            false
        }
    }

    fun update(call: OngoingCall) {
        val view = root ?: return
        title?.text = if (call.muted) "已静音 · ${call.name}" else call.name
        timer?.let {
            it.base = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - call.since)
            it.start()
        }
        if (avatarPath != call.avatar?.absolutePath) {
            avatarPath = call.avatar?.absolutePath
            avatar?.setImageBitmap(decodeAvatar(call.avatar))
        }
        view.contentDescription = "和${call.name}通话中，点一下回到通话"
    }

    fun hide() {
        val view = root ?: return
        timer?.stop()
        runCatching { windowManager.removeView(view) }
        root = null
        avatarPath = null
    }

    private fun build(): LinearLayout {
        val dark = palette()
        val view = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(dark.surface.toArgb())
                setStroke(dp(1), dark.line.toArgb())
            }
            isClickable = true
            isFocusable = false
            setOnClickListener { onOpen() }
        }
        val size = LinearLayout.LayoutParams(dp(32), dp(32))
        avatar = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: android.view.View?, outline: Outline) {
                    outline?.setOval(0, 0, dp(32), dp(32))
                }
            }
            clipToOutline = true
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dark.accentSoft.toArgb()) }
        }.also { view.addView(it, size) }
        val text = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(12), 0)
        }
        title = TextView(context).apply {
            setTextColor(dark.ink.toArgb())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }.also { text.addView(it) }
        timer = Chronometer(context).apply {
            setTextColor(dark.ink2.toArgb())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }.also { text.addView(it) }
        view.addView(text)
        val hangUpButton = FrameLayout(context).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dark.callHangup.toArgb()) }
            contentDescription = "挂断"
            setOnClickListener { onHangUp() }
            addView(
                ImageView(context).apply {
                    setImageResource(R.drawable.ic_call_end)
                    imageTintList = ColorStateList.valueOf(dark.callHangupInk.toArgb())
                },
                FrameLayout.LayoutParams(dp(18), dp(18)).apply { gravity = Gravity.CENTER },
            )
        }
        view.addView(hangUpButton, LinearLayout.LayoutParams(dp(32), dp(32)).apply { marginStart = dp(6) })
        return view
    }

    private fun layoutParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        y = statusBarHeight() + dp(8)
        setTitle("LilyCallCapsule")
    }

    private fun statusBarHeight(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else 0
    }

    /** 胶囊盖在别人的 App 上，所以跟着系统明暗走，不跟 App 内的主题。 */
    private fun palette(): LilyPalette =
        if (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES) {
            DesignTokens.dark
        } else {
            DesignTokens.light
        }

    private fun decodeAvatar(file: File?): android.graphics.Bitmap? {
        if (file == null || !file.isFile) return null
        return runCatching {
            // 头像只有 32dp，不必把整张原图读进内存。
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            var sample = 1
            while (bounds.outWidth / sample > 128) sample *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        }.getOrNull()
    }

    private companion object {
        const val TAG = "LilyCallCapsule"
    }
}

/** 从 [MainActivity] 把通话叫回来：通知和胶囊都走这一个入口。 */
fun openCallIntent(context: Context): Intent =
    Intent(context, MainActivity::class.java)
        .putExtra(CallService.EXTRA_OPEN_CALL, true)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
