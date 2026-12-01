package dev.lily.app.wellbeing

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import java.io.File

/**
 * 把计时接到 App 生命周期上：进出前台、每分钟 tick 一次。
 *
 * 由 `LilyApp.onCreate` 调 [install] 一次。设置页和界面通过 [store]、[tracker] 读同一份状态，
 * 所以不需要把 store 塞进 AppGraph，也不会和别的会话改的文件打架。
 */
object WellbeingRuntime {

    private const val TICK_MS = 60_000L

    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    var store: WellbeingStore? = null
        private set

    @Volatile
    var tracker: WellbeingTracker? = null
        private set

    @Volatile
    private var installed = false

    fun install(app: Application) {
        if (installed) return
        installed = true
        val store = WellbeingStore(File(app.filesDir, "wellbeing.json"))
        val notifier = WellbeingNotifier(app)
        notifier.ensureChannel()
        val tracker = WellbeingTracker(store) { reminder ->
            notifier.notify(reminder, store.state.value.settings)
        }
        this.store = store
        this.tracker = tracker

        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            /** 有任何一个 Activity 在栈里就算「在这里」；切页面不重置连续计时。 */
            private var startedCount = 0

            override fun onActivityStarted(activity: Activity) {
                if (startedCount == 0) tracker.onForeground()
                startedCount++
            }

            override fun onActivityStopped(activity: Activity) {
                startedCount = (startedCount - 1).coerceAtLeast(0)
                if (startedCount == 0) tracker.onBackground()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })

        val tick = object : Runnable {
            override fun run() {
                runCatching { tracker.tick() }
                handler.postDelayed(this, TICK_MS)
            }
        }
        handler.postDelayed(tick, TICK_MS)
    }
}
