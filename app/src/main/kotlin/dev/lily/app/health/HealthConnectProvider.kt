package dev.lily.app.health

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import dev.lily.health.HealthMetric
import dev.lily.health.HealthProvider
import dev.lily.health.HealthSnapshot
import dev.lily.health.HealthSource
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * 系统健康数据（Health Connect）。
 *
 * 这一路数据最全——心率、血压、血氧、睡眠阶段、卡路里都有。
 * 但**国行 ROM 普遍没有这一层**：华为 / 荣耀 / 小米国行出厂不带，
 * 设备上只有 `healthconnect.controller` 的壳而没有数据 provider。
 * 所以 [available] 会老老实实检查，装不上就返回 false，由上层降级到传感器。
 *
 * 另外注意：Google Play 上架需要填「健康应用声明」，逐项列出读写的数据类型。
 */
class HealthConnectProvider(private val context: Context) : HealthProvider {

    private val client: HealthConnectClient? by lazy {
        if (HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE) {
            runCatching { HealthConnectClient.getOrCreate(context) }.getOrNull()
        } else {
            null
        }
    }

    /** 设备上是否装了可用的 Health Connect（不看授权）。 */
    fun installed(): Boolean = client != null

    /** 这一路当前能不能用：装了 Health Connect，且用户授了权。 */
    override suspend fun available(): Boolean {
        val c = client ?: return false
        val granted = runCatching { c.permissionController.getGrantedPermissions() }.getOrNull()
            ?: return false
        return granted.any { it in READ_PERMISSIONS }
    }

    /** 用户还没授权时，返回需要申请的权限集合。 */
    suspend fun requiredPermissions(): Set<String> = READ_PERMISSIONS

    /** 已授权的权限集合（界面上显示「已接入哪些数据」）。 */
    suspend fun grantedPermissions(): Set<String> {
        val c = client ?: return emptySet()
        return runCatching { c.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
    }

    override suspend fun read(date: String): HealthSnapshot {
        val c = client ?: return HealthSnapshot(date, emptyList(), HealthSource.HEALTH_CONNECT.id)
        // 没授权就不要去问系统：每种数据类型都会抛一次 SecurityException，
        // 八条挨个抛一遍，Today 页启动会被白白拖慢好几秒。
        val granted = grantedPermissions()
        if (granted.none { it in READ_PERMISSIONS }) {
            return HealthSnapshot(date, emptyList(), HealthSource.HEALTH_CONNECT.id)
        }
        val day = runCatching { LocalDate.parse(date) }.getOrElse { LocalDate.now() }
        val zone = ZoneId.systemDefault()
        val start = day.atStartOfDay(zone).toInstant()
        val end = day.plusDays(1).atStartOfDay(zone).toInstant()
        val filter = TimeRangeFilter.between(start, end)
        val metrics = mutableListOf<HealthMetric>()

        // 步数用聚合接口：多个 App 会写同一段时间的步数，直接求和会重复计数。
        if (HealthPermission.getReadPermission(StepsRecord::class) in granted) {
            runCatching {
                val res = c.aggregate(
                    AggregateRequest(
                        metrics = setOf(StepsRecord.COUNT_TOTAL),
                        timeRangeFilter = filter,
                    ),
                )
                val total = res[StepsRecord.COUNT_TOTAL] ?: 0L
                if (total > 0) metrics += HealthMetric.Steps(total)
            }.onFailure { Log.w(TAG, "aggregate steps failed: ${it.message}") }
        }

        if (HealthPermission.getReadPermission(HeartRateRecord::class) in granted) {
            readAll<HeartRateRecord>(c, filter)?.let { records ->
                val samples = records.flatMap { r -> r.samples.map { it.beatsPerMinute.toInt() } }
                if (samples.isNotEmpty()) metrics += HealthMetric.HeartRates(samples)
            }
        }
        if (HealthPermission.getReadPermission(RestingHeartRateRecord::class) in granted) {
            readAll<RestingHeartRateRecord>(c, filter)?.let { records ->
                val bpm = records.maxOfOrNull { it.beatsPerMinute }?.toInt()
                if (bpm != null) metrics += HealthMetric.RestingHeartRate(bpm)
            }
        }
        if (HealthPermission.getReadPermission(BloodPressureRecord::class) in granted) {
            readAll<BloodPressureRecord>(c, filter)?.let { records ->
                records.lastOrNull()?.let {
                    metrics += HealthMetric.BloodPressure(
                        HealthUnits.mmHg(it.systolic),
                        HealthUnits.mmHg(it.diastolic),
                    )
                }
            }
        }
        if (HealthPermission.getReadPermission(OxygenSaturationRecord::class) in granted) {
            readAll<OxygenSaturationRecord>(c, filter)?.let { records ->
                val pct = records.maxOfOrNull { HealthUnits.percent(it.percentage) }?.toInt()
                if (pct != null) metrics += HealthMetric.OxygenSaturation(pct)
            }
        }
        if (HealthPermission.getReadPermission(WeightRecord::class) in granted) {
            readAll<WeightRecord>(c, filter)?.let { records ->
                records.lastOrNull()?.let {
                    metrics += HealthMetric.Weight(HealthUnits.kg(it.weight))
                }
            }
        }
        // 只读「活动消耗」。总消耗 = 基础代谢 + 活动消耗，若两条都读会重复计入，
        // 而且 READ_TOTAL_CALORIES_BURNED 没有申请权限，读它只会每次抛 SecurityException。
        if (HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class) in granted) {
            readAll<ActiveCaloriesBurnedRecord>(c, filter)?.let { records ->
                val kcal = records.sumOf { HealthUnits.kcal(it.energy) }.toInt()
                if (kcal > 0) metrics += HealthMetric.Calories(kcal)
            }
        }
        if (HealthPermission.getReadPermission(SleepSessionRecord::class) in granted) {
            readAll<SleepSessionRecord>(c, filter)?.let { records ->
                val minutes = records.sumOf { java.time.Duration.between(it.startTime, it.endTime).toMinutes() }.toInt()
                if (minutes > 0) metrics += HealthMetric.Sleep(minutes)
                // 睡眠阶段是 int 常量（深睡/浅睡/REM/清醒），按名字归档。
                val stages = mutableMapOf<String, Int>()
                records.forEach { record ->
                    record.stages.forEach { stage ->
                        val minutesOfStage = java.time.Duration.between(stage.startTime, stage.endTime).toMinutes().toInt()
                        val name = stageName(stage.stage)
                        stages[name] = (stages[name] ?: 0) + minutesOfStage
                    }
                }
                if (stages.isNotEmpty()) metrics += HealthMetric.SleepStages(stages)
            }
        }

        return HealthSnapshot(date, metrics, HealthSource.HEALTH_CONNECT.id)
    }

    private suspend inline fun <reified T : androidx.health.connect.client.records.Record> readAll(
        client: HealthConnectClient,
        filter: TimeRangeFilter,
    ): List<T>? {
        val request = ReadRecordsRequest(recordType = T::class, timeRangeFilter = filter)
        return runCatching { client.readRecords(request).records }
            .onFailure { Log.w(TAG, "read ${T::class.simpleName} failed: ${it.message}") }
            .getOrNull()
    }

    /**
     * 单位的取值。
     *
     * Health Connect 的 Pressure / Mass / Energy / Percentage 是 value class，
     * 它们的 getter 在 Kotlin 侧不可见（只有 JVM 层的 public getter），
     * 所以这里用 Java 反射取数值。getter 名不带模块后缀，公开可调。
     */
    private object HealthUnits {
        private fun read(instance: Any?, getter: String): Double {
            if (instance == null) return 0.0
            return runCatching {
                instance.javaClass.getMethod(getter).invoke(instance) as Double
            }.getOrDefault(0.0)
        }

        fun mmHg(pressure: Any?): Int = read(pressure, "getMillimetersOfMercury").toInt()
        fun kg(mass: Any?): Double = read(mass, "getKilograms")
        fun kcal(energy: Any?): Double = read(energy, "getKilocalories")
        fun percent(percentage: Any?): Double = read(percentage, "getPercentage")
    }

    companion object {
        private const val TAG = "Lily"

        /** 只申请读，不写——Lily 不往系统健康里塞数据。 */
        val READ_PERMISSIONS: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(HeartRateRecord::class),
            HealthPermission.getReadPermission(RestingHeartRateRecord::class),
            HealthPermission.getReadPermission(SleepSessionRecord::class),
            HealthPermission.getReadPermission(BloodPressureRecord::class),
            HealthPermission.getReadPermission(OxygenSaturationRecord::class),
            HealthPermission.getReadPermission(WeightRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
        )

        /** 睡眠阶段常量 → 中文名。 */
        fun stageName(stage: Int): String = when (stage) {
            androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_DEEP -> "深睡"
            androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_LIGHT -> "浅睡"
            androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_REM -> "REM"
            androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_AWAKE,
            androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED -> "清醒"
            androidx.health.connect.client.records.SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> "起床"
            else -> "睡眠"
        }

        /** 权限对应的数据名，界面上给用户看「接了哪些」。 */
        fun labelOf(permission: String): String = when {
            permission.contains("STEPS") -> "步数"
            permission.contains("HEART_RATE") && permission.contains("RESTING") -> "静息心率"
            permission.contains("HEART_RATE") -> "心率"
            permission.contains("SLEEP") -> "睡眠"
            permission.contains("BLOOD_PRESSURE") -> "血压"
            permission.contains("OXYGEN") -> "血氧"
            permission.contains("WEIGHT") -> "体重"
            permission.contains("CALORIES") -> "消耗"
            else -> "健康数据"
        }
    }
}
