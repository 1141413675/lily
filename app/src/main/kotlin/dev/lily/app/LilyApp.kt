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
        // 之前授权过记步的话，把后台记步服务拉起来——
        // 前台服务只能由用户启动或系统重启后恢复，App 每次打开是可靠的补位。
        if (hasActivityRecognition()) {
            dev.lily.app.health.HealthStepService.start(this)
        }
    }

    private fun hasActivityRecognition(): Boolean =
        checkSelfPermission(android.Manifest.permission.ACTIVITY_RECOGNITION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}
