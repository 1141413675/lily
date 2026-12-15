package dev.lily.app

import android.app.Application
import dev.lily.app.diagnostics.FailureLog

class LilyApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        // 传感器工具要拿得到 Context 才能读计步与偏好设置。
        dev.lily.app.health.AppHealthContext.context = applicationContext
        dev.lily.app.health.StepCounter.bind(applicationContext)
        FailureLog.install(this)
        graph = AppGraph(this)
        graph.start()
        // 陪伴时长计时：进出前台 + 每分钟记账，供依赖提醒与未成年人模式使用。
        dev.lily.app.wellbeing.WellbeingRuntime.install(this)
        // 隐私开关：应用锁与通知内容隐藏，通知可能在界面之前发出，所以启动时就装好。
        dev.lily.app.privacy.Privacy.install(this)
        // 年龄声明：首次进入要问一次，启动前读好，避免先露出界面再弹。
        dev.lily.app.privacy.AgeGate.install(this)
        // 未读账本：每个对话读到哪一条，只在打开对话时推进。
        dev.lily.app.chat.Unread.install(this)
    }

    /**
     * 之前授权过记步的话，把后台记步服务拉起来。
     *
     * 放在 [MainActivity.onStart] 而不是这里：Application.onCreate 跑的时候
     * 还没有任何 Activity 在前台，Android 12 起会被系统拒绝启动前台服务，
     * 异常顺着 onCreate 抛出去，整个 App 都起不来。
     * 到了 Activity 已经在前台的时候再起，才是系统允许的。
     */
    fun startStepServiceIfAllowed() {
        if (hasActivityRecognition()) {
            dev.lily.app.health.HealthStepService.start(this)
        }
    }

    private fun hasActivityRecognition(): Boolean =
        checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}
