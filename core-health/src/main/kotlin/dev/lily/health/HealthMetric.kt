package dev.lily.health

/**
 * 一条健康指标。
 *
 * 采集层（手机传感器 / Health Connect）只负责把原始记录读出来，
 * 统一变成这个模型；聚合、给模型看的措辞、长期模式的提炼都在这一层做。
 */
sealed interface HealthMetric {

    /** 一天里的步数。 */
    data class Steps(val count: Long) : HealthMetric

    /** 一天里的活动分钟数（步数之外的中等强度活动）。 */
    data class ActiveMinutes(val minutes: Int) : HealthMetric

    /** 一天里的睡眠时长，单位分钟。 */
    data class Sleep(val minutes: Int) : HealthMetric

    /** 一天里的睡眠阶段（分钟），键是阶段名。 */
    data class SleepStages(val stages: Map<String, Int>) : HealthMetric

    /** 心率序列（次/分）。 */
    data class HeartRates(val samples: List<Int>) : HealthMetric

    /** 静息心率。 */
    data class RestingHeartRate(val bpm: Int) : HealthMetric

    /** 血压（收缩压 / 舒张压，mmHg）。 */
    data class BloodPressure(val systolic: Int, val diastolic: Int) : HealthMetric

    /** 体重（千克）。 */
    data class Weight(val kilograms: Double) : HealthMetric

    /** 血氧饱和度（百分比）。 */
    data class OxygenSaturation(val percent: Int) : HealthMetric

    /** 卡路里（千卡）。 */
    data class Calories(val kilocalories: Int) : HealthMetric
}

/** 一天的健康快照：agent 看到的就是它。 */
data class HealthSnapshot(
    /** 这一天的日期，yyyy-MM-dd。 */
    val date: String,
    val metrics: List<HealthMetric> = emptyList(),
    /** 数据来自哪一路（传感器 / Health Connect），用于说明可信度。 */
    val source: String = "",
) {
    val steps: Long? get() = metrics.filterIsInstance<HealthMetric.Steps>().maxOfOrNull { it.count }
    val activeMinutes: Int? get() = metrics.filterIsInstance<HealthMetric.ActiveMinutes>().maxOfOrNull { it.minutes }
    val sleepMinutes: Int? get() = metrics.filterIsInstance<HealthMetric.Sleep>().maxOfOrNull { it.minutes }
    val restingHeartRate: Int? get() = metrics.filterIsInstance<HealthMetric.RestingHeartRate>().maxOfOrNull { it.bpm }
    val weight: Double? get() = metrics.filterIsInstance<HealthMetric.Weight>().maxByOrNull { it.kilograms }?.kilograms
    val calories: Int? get() = metrics.filterIsInstance<HealthMetric.Calories>().maxOfOrNull { it.kilocalories }

    val heartRates: List<Int>
        get() = metrics.filterIsInstance<HealthMetric.HeartRates>().flatMap { it.samples }

    val sleepStages: Map<String, Int>
        get() {
            val merged = mutableMapOf<String, Int>()
            metrics.filterIsInstance<HealthMetric.SleepStages>().forEach { s ->
                s.stages.forEach { (k, v) -> merged[k] = (merged[k] ?: 0) + v }
            }
            return merged
        }

    val isEmpty: Boolean get() = metrics.isEmpty()
}

/** 数据来源。 */
enum class HealthSource(val id: String, val label: String) {
    /** 手机自带传感器：零门槛，人人可用，但只有步数与活动。 */
    SENSOR("sensor", "手机传感器"),

    /** Android 系统的 Health Connect：数据最全，但国行 ROM 多数没有这层。 */
    HEALTH_CONNECT("health_connect", "系统健康数据"),
}

/** 采集器的统一接口。 */
interface HealthProvider {
    /** 这台设备上这个来源是否可用（没装 Health Connect、没传感器都算不可用）。 */
    suspend fun available(): Boolean

    /** 读某一天的数据。 */
    suspend fun read(date: String): HealthSnapshot
}
