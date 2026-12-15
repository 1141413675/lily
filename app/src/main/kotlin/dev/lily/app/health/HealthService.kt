package dev.lily.app.health

import android.content.Context
import android.util.Log
import dev.lily.health.HealthMetric
import dev.lily.health.HealthNarrator
import dev.lily.health.HealthProvider
import dev.lily.health.HealthSnapshot
import dev.lily.health.HealthSource
import java.time.LocalDate

/**
 * 健康数据的总入口：两路来源，自动降级。
 *
 * 优先用系统健康数据（Health Connect）——心率、血压、睡眠阶段都在那儿；
 * 设备上没有这一层（国行 ROM 普遍如此），就退回手机传感器（步数、活动）。
 * 两路都没有时返回空快照，界面照实说「没接上」，不假装有数据。
 */
class HealthService(private val context: Context) {

    private val sensor = SensorHealthProvider(context)
    private val connect = HealthConnectProvider(context)

    /** 设备上是否装了可用的 Health Connect（不看授权）。 */
    suspend fun connectInstalled(): Boolean = connect.installed()

    /** 系统健康数据这一路是否可用（装了 Health Connect 且用户授了权）。 */
    suspend fun connectAvailable(): Boolean = connect.available()

    /** 已授权的数据项，界面上告诉用户「接了哪些」。 */
    suspend fun grantedLabels(): List<String> =
        connect.grantedPermissions().map { HealthConnectProvider.labelOf(it) }.distinct().sorted()

    /** 需要用户授权的权限集合。 */
    suspend fun requiredPermissions(): Set<String> = connect.requiredPermissions()

    /**
     * 读某天的健康数据。
     *
     * 两条来源的数据会合并：系统有的用系统的，系统没有的用传感器补。
     */
    suspend fun read(date: String = today()): HealthSnapshot {
        val system = runCatching { connect.read(date) }.getOrNull()
        val local = runCatching { sensor.read(date) }.getOrNull()

        val metrics = mutableListOf<HealthMetric>()
        // 系统数据优先，同名指标不重复出现。
        val covered = mutableSetOf<String>()
        system?.metrics?.forEach { metric ->
            metrics += metric
            covered += metric::class.simpleName.orEmpty()
        }
        local?.metrics?.forEach { metric ->
            if (metric::class.simpleName !in covered) metrics += metric
        }
        val source = when {
            system != null && !system.isEmpty -> HealthSource.HEALTH_CONNECT.id
            local != null && !local.isEmpty -> HealthSource.SENSOR.id
            else -> ""
        }
        return HealthSnapshot(date, metrics, source)
    }

    /**
     * 快照缓存。
     *
     * 每轮对话都要注入健康小节，真去读七天的传感器会把响应拖慢；
     * 五分钟内复用上一次的结果就够——健康数据不会按秒变。
     */
    private var cached: HealthSnapshot? = null
    private var cachedAt: Long = 0L

    /** 最近若干天的数据，按新到旧。 */
    suspend fun readRecent(days: Int = 7): List<HealthSnapshot> {
        val today = LocalDate.now()
        return (0 until days).map { offset ->
            val date = today.minusDays(offset.toLong()).toString()
            runCatching { read(date) }.getOrElse { HealthSnapshot(date) }
        }
    }

    /** 给对话用的健康小节；没有数据时返回空串。 */
    suspend fun contextText(): String {
        val now = System.currentTimeMillis()
        val today = cached?.takeIf { now - cachedAt < CACHE_MS } ?: runCatching { read() }
            .getOrDefault(HealthSnapshot(today()))
            .also {
                cached = it
                cachedAt = now
            }
        return HealthNarrator.context(today, emptyList())
    }

    /**
     * 值得写进长期记忆的健康模式。
     *
     * 只收稳定复现的（比如连续好几天睡不够），一次性异常不入记忆。
     */
    suspend fun patterns(): List<String> = HealthNarrator.patterns(readRecent(14))

    /**
     * 把模式写进记忆（复用 Lily 的记忆工具）。
     *
     * @param write 记忆写入回调；返回 true 表示写成功。
     */
    suspend fun persistPatterns(write: suspend (title: String, observations: List<String>) -> Boolean): Boolean {
        val found = patterns()
        if (found.isEmpty()) return false
        return write("health-patterns", found)
    }

    companion object {
        fun today(): String = LocalDate.now().toString()

        /** 快照缓存时长：五分钟。 */
        private const val CACHE_MS = 5 * 60 * 1000L

        private const val TAG = "Lily"
    }
}
