package dev.lily.app.life

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** 此刻角色生活里的状态。 */
enum class LifeMoment {
    /** 已经睡了，不该被消息吵醒。 */
    ASLEEP,

    /** 在上班，只能抽空看手机。 */
    WORKING,

    /** 午休吃饭。 */
    LUNCH,

    /** 起床了但不在上班，在家或自由时间。 */
    FREE,
}

/** 算出来的一刻：状态 + 钟点 + 一句能直接进 prompt 的话。 */
data class LifeNow(
    val moment: LifeMoment,
    val clock: String,
    val line: String,
)

/**
 * 把「作息」与「工作时段」推成此刻在做什么。
 *
 * 只读 [LifeSettings]，不改任何状态——种「已经睡了」是按钟点算出来的，
 * 不是写死的字段，所以隔一小时再问，答案会跟着变。
 *
 * 时间格式接受 `7:00`、`07:00`；工作时段接受 `09:00-18:00`、`9:00~18:00`、`9:00到18:00`。
 */
object LifeClock {

    private val NOON = LocalTime.of(12, 0)
    private val LUNCH_END = LocalTime.of(13, 0)

    fun parseTime(raw: String): LocalTime? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val parts = text.split(':')
        val hour = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: return null
        val minute = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 0
        if (parts.size > 2) return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return LocalTime.of(hour, minute)
    }

    fun parseRange(raw: String): Pair<LocalTime, LocalTime>? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val split = text.split('-', '~', '到').map { it.trim() }.filter { it.isNotEmpty() }
        if (split.size != 2) return null
        val start = parseTime(split[0]) ?: return null
        val end = parseTime(split[1]) ?: return null
        if (start == end) return null
        return start to end
    }

    /** 起床、睡觉、工作时段全都没填才返回 null：没设定就不假装知道角色在干什么。 */
    fun at(
        nowMillis: Long,
        life: LifeSettings,
        zone: ZoneId = ZoneId.systemDefault(),
    ): LifeNow? {
        val wake = parseTime(life.wakeAt)
        val sleep = parseTime(life.sleepAt)
        val work = parseRange(life.workHours)
        if (wake == null && sleep == null && work == null) return null

        val at = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val time = at.toLocalTime()
        val clock = "%02d:%02d".format(at.hour, at.minute)
        val asleep = when {
            wake != null && sleep != null ->
                // 起床晚于睡觉（例如夜班 23:00 起）时，睡着的区间跨夜。
                if (wake <= sleep) time < wake || time >= sleep else time >= sleep && time < wake

            sleep != null -> time >= sleep
            wake != null -> time < wake
            // 只填了工作时段：不知道角色几点睡，就不猜「睡了」。
            else -> false
        }
        val moment = when {
            asleep -> LifeMoment.ASLEEP
            time >= NOON && time < LUNCH_END -> LifeMoment.LUNCH
            work?.let { (start, end) ->
                if (start <= end) time >= start && time < end else time >= start || time < end
            } == true -> LifeMoment.WORKING
            else -> LifeMoment.FREE
        }
        // 只说「在做什么」，不重复钟点和主语：时间放在系统提示末尾那条事实里，
        // 这一行由「你此刻：」引导，拼起来读着自然。
        val line = when (moment) {
            LifeMoment.ASLEEP -> "已经睡了。"
            LifeMoment.WORKING -> "在上班（${life.workHours}），只有空的时候才回消息。"
            LifeMoment.LUNCH -> "在吃午饭。"
            LifeMoment.FREE -> "在家，有空说话。"
        }
        return LifeNow(moment = moment, clock = clock, line = line)
    }

    /** 进 prompt 的一行；没填作息就返回空串，不占位置。 */
    fun promptLine(
        nowMillis: Long,
        life: LifeSettings,
        zone: ZoneId = ZoneId.systemDefault(),
    ): String = at(nowMillis, life, zone)?.line.orEmpty()
}
