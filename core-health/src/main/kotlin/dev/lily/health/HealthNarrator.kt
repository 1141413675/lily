package dev.lily.health

import kotlin.math.roundToInt

/**
 * 把健康快照变成「给模型看的文字」。
 *
 * 用户选了「可传明细」，所以心率曲线与睡眠阶段都会带上——
 * 但措辞要克制：这是角色的观察，不是诊断，更不是建议用户去看病。
 */
object HealthNarrator {

    /** 注入对话上下文的健康小节；没有数据时返回空串。 */
    fun context(snapshot: HealthSnapshot?, recent: List<HealthSnapshot> = emptyList()): String {
        val today = snapshot?.takeIf { !it.isEmpty } ?: return ""
        val lines = mutableListOf<String>()
        lines += "## 用户今天的健康"
        today.metrics.forEach { metric ->
            describe(metric)?.let { lines += "- $it" }
        }
        val trend = trendNote(recent)
        if (trend != null) lines += "- $trend"
        return lines.joinToString("\n")
    }

    /** 单条指标的描述。 */
    fun describe(metric: HealthMetric): String? = when (metric) {
        is HealthMetric.Steps -> "${metric.count} 步"
        is HealthMetric.ActiveMinutes -> "活动 ${metric.minutes} 分钟"
        is HealthMetric.Sleep -> "睡了 ${formatDuration(metric.minutes)}"
        is HealthMetric.SleepStages -> metric.stages
            .filterValues { it > 0 }
            .takeIf { it.isNotEmpty() }
            ?.let { stages ->
                val deep = stages.filterKeys { it.contains("深", true) || it.contains("deep", true) }
                    .values.sum()
                val light = stages.filterKeys { it.contains("浅", true) || it.contains("light", true) }
                    .values.sum()
                val rem = stages.filterKeys { it.contains("rem", true) }.values.sum()
                val awake = stages.filterKeys { it.contains("awake", true) || it.contains("清醒", true) }
                    .values.sum()
                buildString {
                    append("睡眠阶段：")
                    if (light > 0) append("浅睡 $light 分钟")
                    if (deep > 0) append(if (isNotEmpty()) "，" else "") .append("深睡 $deep 分钟")
                    if (rem > 0) append(if (isNotEmpty()) "，" else "").append("REM $rem 分钟")
                    if (awake > 0) append(if (isNotEmpty()) "，" else "").append("清醒 $awake 分钟")
                }
            }
        is HealthMetric.HeartRates -> metric.samples.takeIf { it.isNotEmpty() }?.let {
            val low = it.min()
            val high = it.max()
            val avg = it.average().roundToInt()
            "心率 $low–$high 次/分（平均 $avg）"
        }
        is HealthMetric.RestingHeartRate -> "静息心率 ${metric.bpm} 次/分"
        is HealthMetric.BloodPressure -> "血压 ${metric.systolic}/${metric.diastolic} mmHg"
        is HealthMetric.Weight -> "体重 ${"%.1f".format(metric.kilograms)} 公斤"
        is HealthMetric.OxygenSaturation -> "血氧 ${metric.percent}%"
        is HealthMetric.Calories -> "消耗 ${metric.kilocalories} 千卡"
    }

    /**
     * 近几天的趋势——这是「主动关心」和「长期记忆」的原料。
     *
     * 只说客观变化，不做判断，更不建议就医。
     */
    fun trendNote(recent: List<HealthSnapshot>): String? {
        if (recent.size < 2) return null
        val sleeps = recent.mapNotNull { it.sleepMinutes }
        val steps = recent.mapNotNull { it.steps }
        val notes = mutableListOf<String>()

        if (sleeps.size >= 2) {
            // recent 是「新到旧」排的：第一条就是今天，其余是历史基准。
            val today = sleeps.first()
            val avg = sleeps.drop(1).average()
            if (avg > 0) {
                val delta = today - avg
                when {
                    delta <= -90 -> notes += "最近睡得比平时少（约 ${(-delta).roundToInt()} 分钟）"
                    delta >= 90 -> notes += "最近睡得比平时多（约 ${delta.roundToInt()} 分钟）"
                }
            }
            if (sleeps.takeLast(3).all { it < 6 * 60 } && sleeps.size >= 3) {
                notes += "这三天都没睡够六小时"
            }
        }
        if (steps.size >= 3) {
            val today = steps.first()
            val avg = steps.drop(1).average()
            if (avg > 0 && today < avg * 0.5) notes += "今天活动量比平时少不少"
        }
        return notes.takeIf { it.isNotEmpty() }?.joinToString("；")
    }

    /**
     * 从一段时间的快照里提炼「值得记住的模式」。
     *
     * 只收稳定复现、且用户没有明确反对的模式；一次性异常不入记忆。
     */
    fun patterns(recent: List<HealthSnapshot>): List<String> {
        if (recent.size < 4) return emptyList()
        val out = mutableListOf<String>()
        val sleeps = recent.mapNotNull { it.sleepMinutes }
        if (sleeps.size >= 4) {
            val avg = sleeps.average()
            if (avg < 6.5 * 60) out += "最近平均只睡 ${formatDuration(avg.roundToInt())}"
            if (sleeps.count { it < 6 * 60 } >= sleeps.size * 0.6) out += "常常睡不够六小时"
        }
        val active = recent.mapNotNull { it.activeMinutes }
        if (active.size >= 4 && active.average() < 20) out += "平时活动量不大"
        val resting = recent.mapNotNull { it.restingHeartRate }
        if (resting.size >= 4) {
            val avg = resting.average()
            if (avg >= 80) out += "静息心率偏高（平均 ${avg.roundToInt()}）"
        }
        return out
    }

    /** 分钟数说成「7 小时 20 分」这种。 */
    fun formatDuration(minutes: Int): String {
        if (minutes <= 0) return "0 分钟"
        val h = minutes / 60
        val m = minutes % 60
        return when {
            h == 0 -> "$m 分钟"
            m == 0 -> "$h 小时"
            else -> "$h 小时 $m 分"
        }
    }
}
