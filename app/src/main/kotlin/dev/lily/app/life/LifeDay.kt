package dev.lily.app.life

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * 「角色的一天」：按作息和工作时段展开到具体时段，让角色聊天时知道自己此刻在做什么。
 *
 * 只用用户已经填过的设定推导，不编造：
 * - 起床/睡觉/工作时段全没填 → 返回空串，不说话。
 * - 只填工作时段、没填起床睡觉 → 只说得清「在上班/午休」，下班后不猜角色醒着还是睡了。
 * - 职业用「在做什么」那一栏，宠物、在读/在追也只在填了的时候出现。
 *
 * 不生成通知、不按小时推送；它只是每轮聊天/主动开口时上下文里的一行。
 */
object LifeDay {

    /** 通讯/下班这类过渡状态的宽度。 */
    private val COMMUTE = Duration.ofMinutes(60)
    private val AFTER_WORK = Duration.ofMinutes(45)
    private val MORNING = Duration.ofMinutes(60)

    /** 聊天/主动开口用的那一行；前缀「你此刻：」由调用方拼。 */
    fun promptLine(
        nowMillis: Long,
        life: LifeSettings,
        zone: ZoneId = CharacterTime.zone(life),
    ): String {
        val now = moment(nowMillis, life, zone) ?: return ""
        val later = moment(nowMillis + 3_600_000L, life, zone)
        return if (later == null || later == now || now.startsWith("已经睡了")) {
            now
        } else {
            "${now.removeSuffix("。")}；一小时后：${later.removeSuffix("。")}。"
        }
    }

    /**
     * 此刻的具体状态；返回 null 表示设定不足以判断，调用方就不写这一行。
     */
    fun moment(
        nowMillis: Long,
        life: LifeSettings,
        zone: ZoneId = CharacterTime.zone(life),
    ): String? {
        val wake = parse(life.wakeAt)
        val sleep = parse(life.sleepAt)
        val work = parseRange(life.workHours)
        if (wake == null && sleep == null && work == null) return null

        val at = Instant.ofEpochMilli(nowMillis).atZone(zone)
        val time = at.toLocalTime()
        val knownAwake = wake != null || sleep != null
        val asleep = asleep(time, wake, sleep)
        if (asleep) return "已经睡了。"

        // 上班：午休单独说，其余时间看「在做什么」有没有职业信息。
        if (work != null && inRange(time, work)) {
            if (time >= LocalTime.NOON && time < LUNCH_END) return "在吃午饭。"
            val doing = life.doing.trim()
            return if (doing.isEmpty()) "在上班，只有空的时候才回消息。" else "在上班（$doing），只有空的时候才回消息。"
        }

        // 清晨：刚醒的那一小时。
        if (wake != null && time >= wake && time < wake.plus(MORNING)) {
            return "刚起床，在洗漱吃早饭。"
        }

        // 上班前 90 分钟内算通勤；只有填了工作时段才知道。
        if (work != null && time < work.first && Duration.between(time, work.first) <= COMMUTE.plusMinutes(30)) {
            return "在通勤路上。"
        }

        // 刚下班的过渡。
        if (work != null && time >= work.second && time < work.second.plus(AFTER_WORK)) {
            return "刚下班，在回家路上。"
        }

        // 还没起床之前（比如凌晨五点前）不猜角色醒着。
        if (wake != null && time < wake) return "已经睡了。"

        // 没有起床/睡觉设定时，下班后的状态无法判断，不瞎说。
        if (!knownAwake) return null

        val pet = life.pet.trim()
        val media = life.media.trim()
        if (panel(time, 19, 0, 20, 0) && pet.isNotEmpty()) return "在家照顾$pet。"
        if (panel(time, 20, 0, 22, 30) && media.isNotEmpty()) {
            return if (media.endsWith("。")) media else "$media。"
        }
        return "在家，有空说话。"
    }

    private fun asleep(time: LocalTime, wake: LocalTime?, sleep: LocalTime?): Boolean = when {
        wake != null && sleep != null ->
            if (wake <= sleep) time < wake || time >= sleep else time >= sleep && time < wake

        sleep != null -> time >= sleep
        wake != null -> time < wake
        else -> false
    }

    private fun panel(time: LocalTime, fromH: Int, fromM: Int, toH: Int, toM: Int): Boolean =
        time >= LocalTime.of(fromH, fromM) && time < LocalTime.of(toH, toM)

    private fun inRange(time: LocalTime, range: Pair<LocalTime, LocalTime>): Boolean =
        if (range.first <= range.second) time >= range.first && time < range.second
        else time >= range.first || time < range.second

    private fun parse(raw: String): LocalTime? = runCatching {
        LocalTime.parse(raw.trim())
    }.getOrNull()

    private fun parseRange(raw: String): Pair<LocalTime, LocalTime>? {
        val parts = raw.trim().split('-', '—', '~')
        if (parts.size != 2) return null
        val start = parse(parts[0]) ?: return null
        val end = parse(parts[1]) ?: return null
        return start to end
    }

    private val LUNCH_END: LocalTime = LocalTime.of(13, 0)
}
