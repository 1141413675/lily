package dev.lily.app.privacy

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 两个只在本机生效的隐私开关：应用锁、通知内容隐藏。
 *
 * 单独放在一个 SharedPreferences 里，不并进 AppSettings：
 * 通知在 [dev.lily.app.Notifier] 里要同步读、而且可能在任何界面之前发出，
 * 读一份小文件比等 Flow 更稳。写盘与读盘共用一个文件，进程重启后仍然有效。
 */
object Privacy {

    data class State(
        val appLock: Boolean = false,
        val hideNotificationContent: Boolean = false,
    )

    private const val FILE = "privacy"
    private const val KEY_APP_LOCK = "app_lock"
    private const val KEY_HIDE_CONTENT = "hide_notification_content"

    @Volatile
    private var prefs: SharedPreferences? = null

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** 由 [dev.lily.app.LilyApp] 启动时调一次；重复调用无副作用。 */
    fun install(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs != null) return
            val p = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            prefs = p
            _state.value = State(
                appLock = p.getBoolean(KEY_APP_LOCK, false),
                hideNotificationContent = p.getBoolean(KEY_HIDE_CONTENT, false),
            )
        }
    }

    fun setAppLock(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_APP_LOCK, enabled)?.apply()
        _state.value = _state.value.copy(appLock = enabled)
    }

    fun setHideNotificationContent(enabled: Boolean) {
        prefs?.edit()?.putBoolean(KEY_HIDE_CONTENT, enabled)?.apply()
        _state.value = _state.value.copy(hideNotificationContent = enabled)
    }

    /**
     * 通知里要不要抹掉正文。没有 install 过就退回读一次文件，
     * 保证推送在任何时机发出都按用户的设置走。
     */
    fun isHideNotificationContent(context: Context): Boolean {
        val p = prefs ?: context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        return p.getBoolean(KEY_HIDE_CONTENT, false)
    }
}

/**
 * 什么时候需要重新解锁。
 *
 * 只做纯判断，时间从外面传进来，方便单测：
 * - 开关没开、或手机根本没设锁屏密码 → 永远不拦；
 * - 这一次进程里还没解锁过（冷启动）→ 拦；
 * - 退到后台超过 [BACKGROUND_GRACE_MS] 才回来 → 拦。
 * 相册、相机、系统授权页都会让 App 短暂 onStop，20 秒内回来不打断用户正在做的事。
 */
object AppLockPolicy {

    const val BACKGROUND_GRACE_MS = 20_000L

    fun shouldRequireUnlock(
        enabled: Boolean,
        deviceSecure: Boolean,
        lastUnlockedAt: Long,
        backgroundedAt: Long,
        now: Long,
    ): Boolean {
        if (!enabled || !deviceSecure) return false
        if (lastUnlockedAt <= 0L) return true
        if (backgroundedAt <= lastUnlockedAt) return false
        return now - backgroundedAt >= BACKGROUND_GRACE_MS
    }
}
