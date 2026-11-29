package dev.lily.app.health

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import dev.lily.app.MainActivity
import dev.lily.app.R
import java.time.LocalDate

/**
 * 记步服务：在后台听计步器，把当天的步数攒下来。
 *
 * 为什么不用 `TYPE_STEP_COUNTER` 的累计值直接做差：那是「开机以来的累计」，
 * 差值要跨天存基准才准；而且用户不打开 App 时没人去读。
 * 直接听事件累加，跟系统计步服务一个思路，简单也可靠。
 *
 * 需要 `ACTIVITY_RECOGNITION` 运行时权限（Android 10+）。
 */
class HealthStepService : android.app.Service() {

    private var sensors: SensorManager? = null
    private var sensor: Sensor? = null
    private var lastDate: String = ""
    private var counted = 0L

    private val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val today = LocalDate.now().toString()
            when (event.sensor.type) {
                // 探测器：每检测到一步就一个事件，直接 +1。
                // 优先用它是必须的——厂商的累计计步器常常是 Non-wakeup，
                // 息屏或 App 在后台时根本不递送事件，记步就断了。
                Sensor.TYPE_STEP_DETECTOR -> {
                    if (today != lastDate) {
                        lastDate = today
                        counted = 0L
                        StepStore.setSteps(today, 0L)
                        StepStore.setBaseline(today, 0L)
                    }
                    counted += 1L
                    StepStore.setSteps(today, counted)
                }
                // 累计计步器：开机以来的总数，减去当天的基准。
                Sensor.TYPE_STEP_COUNTER -> {
                    val total = event.values.firstOrNull()?.toLong() ?: return
                    if (today != lastDate) {
                        lastDate = today
                        counted = 0L
                        StepStore.setBaseline(today, total)
                    }
                    counted = total - StepStore.baseline(today)
                    StepStore.setSteps(today, counted)
                }
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        sensors = getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        // 优先要唤醒版的步数探测器：它能在息屏时继续数。
        sensor = sensors?.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
            ?: sensors?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createChannel()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        val manager = sensors
        val target = sensor
        if (manager != null && target != null) {
            manager.registerListener(listener, target, SensorManager.SENSOR_DELAY_NORMAL)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        sensors?.unregisterListener(listener)
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.health_step_notification_title))
            .setContentText(getString(R.string.health_step_notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.health_step_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
    }

    companion object {
        private const val CHANNEL_ID = "health-step"
        private const val NOTIFICATION_ID = 4201

        /**
         * 启动记步服务。
         *
         * Android 12 起，后台启动前台服务会被系统拒绝（`ForegroundServiceStartNotAllowedException`），
         * 而 [dev.lily.app.LilyApp.onCreate] 跑的时候还没有任何 Activity 在前台——
         * 那时启动必然被拒，异常还会顺着 onCreate 抛出去，整个 App 起不来。
         * 所以这里必须兜住：起不来就算了，下次进「健康数据」页时用户手动开，那是允许的。
         */
        fun start(context: Context) {
            val intent = Intent(context, HealthStepService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                // 后台不让起服务就算了，不影响 App 其余部分。
                android.util.Log.i("Lily", "health-step: 后台启动被系统拒绝，等用户进健康页时再开")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, HealthStepService::class.java))
        }
    }
}

/** 当日步数的存放处。 */
object StepStore {
    private const val PREFS = "health-steps"
    private const val KEY_STEPS = "steps"
    private const val KEY_BASELINE = "baseline"

    fun steps(date: String): Long {
        val prefs = AppHealthContext.context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?: return 0L
        return prefs.getLong("$KEY_STEPS:$date", 0L)
    }

    fun setSteps(date: String, steps: Long) {
        val ctx = AppHealthContext.context ?: return
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong("$KEY_STEPS:$date", steps).apply()
    }

    /** 换天时记下的累计值起点，用来算当天走了多少。 */
    fun baseline(date: String): Long {
        val prefs = AppHealthContext.context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?: return 0L
        return prefs.getLong("$KEY_BASELINE:$date", 0L)
    }

    /** 这一天是否已经开始记了（有基准值就说明服务在跑）。 */
    fun hasBaseline(date: String): Boolean {
        val prefs = AppHealthContext.context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            ?: return false
        return prefs.contains("$KEY_BASELINE:$date")
    }

    fun setBaseline(date: String, value: Long) {
        val ctx = AppHealthContext.context ?: return
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putLong("$KEY_BASELINE:$date", value).apply()
    }
}
