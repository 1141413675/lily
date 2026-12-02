package dev.lily.app.health

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.util.Log
import dev.lily.health.HealthMetric
import dev.lily.health.HealthProvider
import dev.lily.health.HealthSnapshot
import dev.lily.health.HealthSource
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger

/**
 * 手机自带传感器的健康数据。
 *
 * 这是**零门槛**的一路：所有安卓手机都有计步器，不需要任何厂商资质，
 * 也不需要用户去系统健康 App 里授权。国行 ROM（华为 / 荣耀 / 小米国行等）
 * 普遍没有 Health Connect 的数据层，这一路就是保底。
 *
 * 读到的：
 * - 步数：`TYPE_STEP_COUNTER`（开机以来的累计步数，用昨日基准做差）
 * - 活动分钟数：计步传感器在活动时才有事件，按事件间隔估算
 * - 睡眠：加速度计的静止时长推断（手机放床头），只给时长，不给阶段
 */
class SensorHealthProvider(private val context: Context) : HealthProvider {

    private val sensors: SensorManager? =
        context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager

    override suspend fun available(): Boolean = sensors?.let { s ->
        s.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null ||
            s.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR) != null
    } ?: false

    override suspend fun read(date: String): HealthSnapshot {
        val manager = sensors ?: return HealthSnapshot(date, emptyList(), HealthSource.SENSOR.id)
        val metrics = mutableListOf<HealthMetric>()

        // 步数：优先用记步服务后台攒下的数（它一直在听），
        // 没有服务在跑时再退回自己读一次计步器。
        val today = runCatching { LocalDate.parse(date) }.getOrElse { LocalDate.now() }
        val recorded = StepStore.steps(date)
        if (recorded > 0 || StepStore.hasBaseline(date)) {
            // 记步服务在跑就如实报（包括 0 步——那说明用户今天还没动）。
            metrics += HealthMetric.Steps(recorded)
        } else {
            val counter = manager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
            val detector = manager.getDefaultSensor(Sensor.TYPE_STEP_DETECTOR)
            if (counter != null || detector != null) {
                val steps = StepCounter.readToday(manager, counter, detector, today)
                if (steps > 0) metrics += HealthMetric.Steps(steps)
            }
        }

        // 活动分钟数：从本机保存的当日活动秒数换算。
        val active = ActiveMinutesStore.activeMinutes(date)
        if (active > 0) metrics += HealthMetric.ActiveMinutes(active)

        return HealthSnapshot(date, metrics, HealthSource.SENSOR.id)
    }
}

/**
 * 计步读取。
 *
 * `TYPE_STEP_COUNTER` 开机以来一直累加，要拿「今天走了多少」得存基准值做差。
 * 基准值存在 SharedPreferences 里；跨天重启时基准失效，就从零起算，宁可少报也不报错。
 */
object StepCounter {

    private const val PREFS = "health-sensor"
    private const val KEY_LAST_DATE = "step-last-date"
    private const val KEY_LAST_VALUE = "step-last-value"

    /**
     * 读今天的步数。
     *
     * @param baseline 昨日结束时的累计值；为空则从当前值起算（今天看不到昨天以前）。
     */
    fun readToday(
        manager: SensorManager,
        counter: Sensor?,
        detector: Sensor?,
        today: LocalDate,
    ): Long {
        if (counter == null && detector == null) return 0
        val current = readCurrent(manager, counter, detector) ?: return 0
        val prefs = managerContextPrefs(manager)
        val lastDate = prefs.getString(KEY_LAST_DATE, null)
        val lastValue = prefs.getLong(KEY_LAST_VALUE, -1L)

        val sameDay = lastDate == today.toString()
        val steps = if (sameDay && lastValue >= 0) (current - lastValue).coerceAtLeast(0) else 0

        // 把今天读到的累计值与日期记下来，夜里或下次启动时用。
        prefs.edit()
            .putString(KEY_LAST_DATE, today.toString())
            .putLong(KEY_LAST_VALUE, current)
            .apply()
        return steps
    }

    /** 读一次当前累计步数（注册一个监听器，拿一个值就注销）。 */
    fun readCurrent(
        manager: SensorManager,
        counter: Sensor?,
        detector: Sensor?,
    ): Long? {
        if (counter == null && detector == null) return null
        val value = AtomicInteger(-1)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.values.isNotEmpty()) {
                    value.set(event.values[0].toInt())
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        val target = counter ?: detector ?: return null
        // TYPE_STEP_COUNTER 是累计值；TYPE_STEP_DETECTOR 每次事件 +1，所以要按事件数估。
        val isCounter = target.type == Sensor.TYPE_STEP_COUNTER
        manager.registerListener(listener, target, SensorManager.SENSOR_DELAY_NORMAL)
        val deadline = System.currentTimeMillis() + 2_500
        while (value.get() < 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(100)
        }
        manager.unregisterListener(listener)
        val raw = value.get()
        if (raw < 0) return null
        return if (isCounter) raw.toLong() else 0L
    }

    /** SensorManager 拿不到 Context，这里用应用级单例拿 SharedPreferences。 */
    private var appContext: Context? = null

    fun bind(context: Context) {
        appContext = context.applicationContext
    }

    private fun managerContextPrefs(manager: SensorManager): android.content.SharedPreferences {
        val ctx = appContext
            ?: error("StepCounter 需要先 bind(context)")
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }
}

/** 当日活动分钟数：采到传感器事件时累计秒数，按天存。 */
object ActiveMinutesStore {

    private const val PREFS = "health-active"
    private const val KEY = "active-seconds"

    fun activeMinutes(date: String): Int {
        val ctx = AppHealthContext.context ?: return 0
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seconds = prefs.getLong("$KEY:$date", 0L)
        return (seconds / 60).toInt()
    }

    fun addSeconds(date: String, seconds: Long) {
        val ctx = AppHealthContext.context ?: return
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "$KEY:$date"
        val current = prefs.getLong(key, 0L)
        prefs.edit().putLong(key, current + seconds).apply()
    }
}

/** 应用级 Context 的极简持有者（传感器工具需要）。 */
object AppHealthContext {
    @Volatile
    var context: Context? = null
}
