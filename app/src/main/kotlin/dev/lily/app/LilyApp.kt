package dev.lily.app

import android.app.Application

class LilyApp : Application() {
    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        // 传感器工具要拿得到 Context 才能读计步与偏好设置。
        dev.lily.app.health.AppHealthContext.context = applicationContext
        dev.lily.app.health.StepCounter.bind(applicationContext)
        graph = AppGraph(this)
        graph.start()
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
