package dev.lily.app.relationship

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.life.CharacterTime
import dev.lily.app.life.LifeClock
import dev.lily.app.life.LifeSettings
import dev.lily.app.schedule.DayPlan
import dev.lily.app.schedule.SchedulePart
import dev.lily.app.settings.RelationSettings
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** Why the agent may speak first this time. */
sealed class ProactiveTrigger {
    abstract val reason: String

    /** A late-night missed call asked for one opening the next morning. */
    data class Greeting(val scheduledAt: Long) : ProactiveTrigger() {
        override val reason = "昨晚的电话没接到，今天先开口"
    }

    data class FollowUp(val topic: OpenTopic) : ProactiveTrigger() {
        override val reason = "上次聊到、还没结束的话题"
    }

    data class HabitMiss(val habit: Habit, val missedDays: Int) : ProactiveTrigger() {
        override val reason = "连续 $missedDays 天没完成的习惯"
    }

    data class Absence(val silentHours: Long) : ProactiveTrigger() {
        override val reason = "用户已经 $silentHours 小时没说话"
    }

    /** 她日程里的时段翻篇了：上午的事做完了，到了中午。 */
    data class ScheduleShift(
        val part: SchedulePart,
        val doing: String,
        val previousPart: SchedulePart,
        val previousDoing: String,
    ) : ProactiveTrigger() {
        override val reason = "日程从${previousPart.label}切到${part.label}：${previousDoing.ifBlank { "之前的事" }}→${doing.ifBlank { "现在的事" }}"
    }

    /** 同一个时段里，她手头的事变了（日程被更新过）。 */
    data class ActivityChanged(
        val part: SchedulePart,
        val from: String,
        val to: String,
    ) : ProactiveTrigger() {
        override val reason = "${part.label}里手头的事从「$from」变成了「$to」"
    }

    /** 一年一次的节点：角色生日、你生日、相识纪念日。 */
    data class Occasion(
        val kind: Kind,
        val years: Int = 0,
    ) : ProactiveTrigger() {
        enum class Kind { HER_BIRTHDAY, MY_BIRTHDAY, ANNIVERSARY }

        override val reason: String = when (kind) {
            Kind.HER_BIRTHDAY -> "今天是角色生日"
            Kind.MY_BIRTHDAY -> "今天是你的生日"
            Kind.ANNIVERSARY -> "今天是你们相识 $years 周年"
        }
    }

    /** 冷战几个小时之后，角色先开口。 */
    data object MakeUp : ProactiveTrigger() {
        override val reason = "冷战了几个小时，角色想先开口"
    }

    /**
     * 角色自己记下的那件事：到时间要回来问。
     *
     * 跟未完成的话题不同——这条带着用户的原话和它前后那几句对话，
     * 兑现时照着原话问，而不是凭印象重编一句。
     */
    data class Hook(val hook: HookDue) : ProactiveTrigger() {
        override val reason = "之前记下要问的那件事"
    }
}

/** 她此刻的处境快照：日期、时段、在做什么、醒着没有。 */
@Serializable
data class ProactiveSituation(
    val date: String,
    val part: SchedulePart,
    val doing: String,
    val awake: Boolean?,
) {
    /** 用来判断「这次机会是不是已经考虑过了」。 */
    val key: String get() = "$date/${part.name}/${doing.trim()}"
}

/** 一次判断的完整结果：触发原因 + 每条规则的实际取值，便于真机上解释「为什么没发」。 */
@Serializable
data class ProactiveDiagnosis(
    val now: Long,
    val localTime: String,
    val proactiveEnabled: Boolean,
    val busy: Boolean,
    val quietHours: Boolean,
    val quietStart: String,
    val quietEnd: String,
    val dailyCapReached: Boolean,
    val proactiveCount: Int,
    val maxPerDay: Int,
    val gapBlocked: Boolean,
    val gapRemainingMs: Long,
    val minGapHours: Int,
    val lastProactiveAt: Long,
    val lastContactAt: Long,
    val hoursSinceContact: Long?,
    val absenceHours: Int,
    val absenceEligible: Boolean,
    val pendingGreetingReady: Boolean,
    val openTopicCandidates: Int,
    val habitCandidates: Int,
    /** 第一条拦下本次判断的规则；有触发原因时为 null。 */
    val blocker: String?,
    val trigger: String?,
    /** 到期可以兑现的钩子数。 */
    val hookCandidates: Int = 0,
    /** 这次判断看到的日程处境；没有可用日程时为空。 */
    val situationPart: String = "",
    val situationDoing: String = "",
    val awake: Boolean? = null,
    /** 这次机会的唯一键；没有机会时为空。 */
    val opportunityKey: String? = null,
    /** 同一个处境/机会是不是已经考虑过（沉默也算考虑过）。 */
    val alreadyConsidered: Boolean = false,
    /** 用户刚说过话、还在对话里。 */
    val activeConversation: Boolean = false,
    /** 用户正在输入框里打字、草稿还没发出来；只作参考，不构成硬拦截。 */
    val userTyping: Boolean = false,
    /** 今天已经连续选择沉默了几次。 */
    val silentCountToday: Int = 0,
)

data class ProactiveOutcome(val trigger: ProactiveTrigger?, val diagnosis: ProactiveDiagnosis)

/**
 * Pure decision logic: no Android, no coroutines, so the caps and quiet hours are unit tested.
 * Priority is follow-up > habit miss > absence; at most [RelationSettings.maxPerDay] per day and
 * never inside quiet hours or while a task runs.
 */
object ProactiveDecision {
    /** 关系再近，两条主动开口之间也至少隔三小时。 */
    const val MIN_GAP_MS = 3 * 3_600_000L

    /** 用户刚说过话的这段时间里，主动开口一律让路。 */
    const val ACTIVE_CONVERSATION_MS = 30 * 60_000L

    fun decide(
        now: Long,
        relationship: Relationship,
        config: RelationSettings,
        busy: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        hooks: List<HookDue> = emptyList(),
    ): ProactiveTrigger? = evaluate(now, relationship, config, busy, zone, hooks).trigger

    /**
     * 情境机会：不再按时钟问「该不该说话」，而是先看有没有真实由头。
     *
     * 只有三种情况算「可以考虑开口」：
     * 1. 她日程里的时段翻篇了；
     * 2. 同一时段里她手头的事变了；
     * 3. 用户很久没有出现。
     *
     * 生日/纪念日、昨晚没接到的电话、冷战后的台阶属于已有的承诺/事件，照旧优先。
     * 有由头也不等于必须说——引擎会让模型再决定一次说还是沉默。
     */
    fun opportunity(
        now: Long,
        relationship: Relationship,
        config: RelationSettings,
        busy: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        situation: ProactiveSituation? = null,
        previous: ProactiveSituation? = null,
        lastOpportunityKey: String = "",
        silentCountToday: Int = 0,
        handledMakeUpMoodAt: Long = 0,
        occasions: List<ProactiveTrigger.Occasion> = emptyList(),
        /** 用户正在输入（草稿非空）；只写进诊断和提示，不拿来拦截。 */
        userTyping: Boolean = false,
    ): ProactiveOutcome {
        val today = Dates.of(now, zone)
        val clock = Instant.ofEpochMilli(now).atZone(zone)
        val minutes = clock.hour * 60 + clock.minute
        val quiet = inQuietHours(minutes, config.quietStart, config.quietEnd)
        val allowance = RelationshipTiers.proactiveAllowance(relationship.tier)
        val dailyCap = config.maxPerDay + allowance.extraPerDay
        val dailyCapReached = relationship.proactiveDate == today.toString() &&
            relationship.proactiveCount >= dailyCap
        val gap = (config.minGapHours * 3_600_000L * allowance.gapFactor)
            .toLong()
            .coerceAtLeast(MIN_GAP_MS)
        val gapRemaining = if (relationship.lastProactiveAt > 0) {
            (gap - (now - relationship.lastProactiveAt)).coerceAtLeast(0)
        } else {
            0
        }
        val gapBlocked = relationship.lastProactiveAt > 0 && now - relationship.lastProactiveAt < gap
        val hoursSince = if (relationship.lastContactAt > 0) (now - relationship.lastContactAt) / 3_600_000L else null
        val greetingReady = relationship.pendingGreetingAt > 0 && now >= relationship.pendingGreetingAt
        val mood = relationship.effectiveMood(now)
        val cold = mood == MoodRules.COLD
        val makeUpReady = cold && relationship.moodAt > 0 && now - relationship.moodAt >= MoodRules.MAKE_UP_AFTER_MS &&
            relationship.moodAt != handledMakeUpMoodAt
        val occasion = occasions.firstOrNull { relationship.lastOccasionOn != today.toString() }
        val recentlyActive = relationship.lastContactAt > 0 &&
            now - relationship.lastContactAt < ACTIVE_CONVERSATION_MS
        val sleeping = situation?.awake == false

        val blocker = when {
            !config.proactive -> "proactive-off"
            quiet -> "quiet-hours"
            sleeping -> "sleeping"
            dailyCapReached -> "daily-cap"
            gapBlocked -> "min-gap"
            cold && !makeUpReady -> "cold"
            else -> null
        }

        var key: String? = null
        val candidate = if (blocker != null) {
            null
        } else {
            when {
                occasion != null -> {
                    key = "occasion:${occasion.kind}:$today"
                    occasion
                }
                greetingReady -> {
                    key = "greeting:${relationship.pendingGreetingAt}"
                    ProactiveTrigger.Greeting(relationship.pendingGreetingAt)
                }
                makeUpReady -> {
                    key = "makeup:${relationship.moodAt}"
                    ProactiveTrigger.MakeUp
                }
                else -> {
                    val shift = scheduleOpportunity(situation, previous)
                    if (shift != null) {
                        key = "situation:${situation!!.key}"
                        shift
                    } else if (hoursSince != null && hoursSince >= config.absenceHours) {
                        key = "absence:$today:${relationship.lastContactAt}"
                        ProactiveTrigger.Absence(hoursSince)
                    } else {
                        null
                    }
                }
            }
        }
        val already = candidate != null && key != null && key == lastOpportunityKey
        val trigger = if (already) null else candidate
        val reason = blocker ?: when {
            candidate == null -> "no-trigger"
            already -> "already-considered"
            else -> null
        }

        return ProactiveOutcome(
            trigger = trigger,
            diagnosis = ProactiveDiagnosis(
                now = now,
                localTime = "%02d:%02d".format(clock.hour, clock.minute),
                proactiveEnabled = config.proactive,
                busy = busy,
                quietHours = quiet,
                quietStart = config.quietStart,
                quietEnd = config.quietEnd,
                dailyCapReached = dailyCapReached,
                proactiveCount = relationship.proactiveCount,
                maxPerDay = dailyCap,
                gapBlocked = gapBlocked,
                gapRemainingMs = gapRemaining,
                minGapHours = config.minGapHours,
                lastProactiveAt = relationship.lastProactiveAt,
                lastContactAt = relationship.lastContactAt,
                hoursSinceContact = hoursSince,
                absenceHours = config.absenceHours,
                absenceEligible = hoursSince != null && hoursSince >= config.absenceHours,
                pendingGreetingReady = greetingReady,
                openTopicCandidates = relationship.openTopics.count { it.followedOn == null },
                habitCandidates = 0,
                hookCandidates = 0,
                situationPart = situation?.part?.label.orEmpty(),
                situationDoing = situation?.doing.orEmpty(),
                awake = situation?.awake,
                opportunityKey = key,
                alreadyConsidered = already,
                activeConversation = recentlyActive,
                userTyping = userTyping,
                silentCountToday = silentCountToday,
                blocker = reason,
                trigger = trigger?.reason,
            ),
        )
    }

    /** 日程本身给的机会：时段翻篇，或同一时段里的事变了。 */
    private fun scheduleOpportunity(
        situation: ProactiveSituation?,
        previous: ProactiveSituation?,
    ): ProactiveTrigger? {
        if (situation == null || situation.awake == false) return null
        val doing = situation.doing.trim()
        if (doing.isEmpty()) return null
        val prev = previous?.takeIf { it.date == situation.date } ?: return null
        if (prev.part != situation.part) {
            return ProactiveTrigger.ScheduleShift(
                part = situation.part,
                doing = doing,
                previousPart = prev.part,
                previousDoing = prev.doing.trim(),
            )
        }
        val prevDoing = prev.doing.trim()
        if (prevDoing.isNotEmpty() && !sameActivity(prevDoing, doing)) {
            return ProactiveTrigger.ActivityChanged(part = situation.part, from = prevDoing, to = doing)
        }
        return null
    }

    /**
     * 两句「在做什么」是不是同一件事。
     *
     * 只比字面会把「在写方案」→「继续写方案」也当成新变化，于是没话找话。
     * 这里先去掉「在/继续/还在」这类口头前缀和标点，再比核心内容：
     * 完全一致直接算同一件；否则看字符二元组的重合度，同义改写也算同一件。
     * 纯本地判断，不额外调用模型。
     */
    internal fun sameActivity(a: String, b: String): Boolean {
        val left = activityCore(a)
        val right = activityCore(b)
        if (left == right) return true
        if (left.isEmpty() || right.isEmpty()) return false
        val first = bigrams(left)
        val second = bigrams(right)
        if (first.isEmpty() || second.isEmpty()) return false
        val overlap = first.intersect(second).size
        val union = first.union(second).size
        return overlap.toDouble() / union >= ACTIVITY_SAME_THRESHOLD
    }

    private fun activityCore(text: String): String {
        var value = text.trim().lowercase()
        value = value.replace(ACTIVITY_NOISE, "")
        var changed = true
        while (changed) {
            changed = false
            for (prefix in ACTIVITY_PREFIXES) {
                if (value.length > prefix.length && value.startsWith(prefix)) {
                    value = value.removePrefix(prefix)
                    changed = true
                }
            }
        }
        return value.trimEnd('了', '中', '呢', '吧', '呀', '啊', '。', '.', '…')
    }

    private fun bigrams(text: String): Set<String> =
        if (text.length < 2) emptySet() else text.windowed(2).toSet()

    /** 同义改写的重合阈值：够高，才不会把「写方案」和「看方案」混成一件。 */
    private const val ACTIVITY_SAME_THRESHOLD = 0.75

    private val ACTIVITY_NOISE = Regex("[\\s，。！？、,.!?~～…：:；;\"'“”‘’（）()【】\\[\\]]")

    private val ACTIVITY_PREFIXES = listOf(
        "刚刚", "正在", "还在", "已经", "继续", "接着", "依然", "仍然", "还是", "现在", "刚刚在", "刚", "在", "又", "先",
    )

    /** 与 [decide] 同一套规则，但把每条规则的取值也带出来，供诊断文件记录。 */
    fun evaluate(
        now: Long,
        relationship: Relationship,
        config: RelationSettings,
        busy: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        hooks: List<HookDue> = emptyList(),
        /** 只看钩子：看门狗专用，不去抢别的主动开口。 */
        hooksOnly: Boolean = false,
        /** 今天的生日/纪念日节点；同一天只兑现一次，重复触发由 [Relationship.lastOccasionOn] 挡掉。 */
        occasions: List<ProactiveTrigger.Occasion> = emptyList(),
    ): ProactiveOutcome {
        val today = Dates.of(now, zone)
        val clock = Instant.ofEpochMilli(now).atZone(zone)
        val minutes = clock.hour * 60 + clock.minute
        val quiet = inQuietHours(minutes, config.quietStart, config.quietEnd)
        // 关系越亲近，每天主动开口的额度和最小间隔越宽松；免打扰不受影响。
        val allowance = RelationshipTiers.proactiveAllowance(relationship.tier)
        val dailyCap = config.maxPerDay + allowance.extraPerDay
        val dailyCapReached = relationship.proactiveDate == today.toString() &&
            relationship.proactiveCount >= dailyCap
        val gap = (config.minGapHours * 3_600_000L * allowance.gapFactor)
            .toLong()
            .coerceAtLeast(MIN_GAP_MS)
        val gapRemaining = if (relationship.lastProactiveAt > 0) {
            (gap - (now - relationship.lastProactiveAt)).coerceAtLeast(0)
        } else {
            0
        }
        val gapBlocked = relationship.lastProactiveAt > 0 && now - relationship.lastProactiveAt < gap
        val hoursSince = if (relationship.lastContactAt > 0) (now - relationship.lastContactAt) / 3_600_000L else null
        val greetingReady = relationship.pendingGreetingAt > 0 && now >= relationship.pendingGreetingAt
        val dueHooks = hooks.filter { it.dueAt <= now }
        // 冷战不主动搭话；但冷过一阵，角色可以自己先递台阶。
        val mood = relationship.effectiveMood(now)
        val cold = mood == MoodRules.COLD
        val makeUpReady = cold && relationship.moodAt > 0 && now - relationship.moodAt >= MoodRules.MAKE_UP_AFTER_MS
        val occasion = occasions.firstOrNull { relationship.lastOccasionOn != today.toString() }

        // 角色答应过要问的事，不受「每天几条」「隔多久」约束：那是承诺，不是闲聊。
        // 免打扰和「正忙着」照样管——夜里不吵人，忙时不插嘴。
        // 问候排在角色前面：问候要走平常那条路，所以那一轮不豁免。
        val promise = dueHooks.isNotEmpty() && (hooksOnly || !greetingReady)

        val blocker = when {
            !config.proactive -> "proactive-off"
            busy -> "busy"
            quiet -> "quiet-hours"
            dailyCapReached && !promise -> "daily-cap"
            gapBlocked && !promise -> "min-gap"
            cold && !makeUpReady && !promise -> "cold"
            else -> null
        }

        val topics = followUpCandidates(relationship, today)
        val habits = habitCandidates(relationship, config, today)
        val greeting = greetingReady
        val absenceEligible = hoursSince != null && hoursSince >= config.absenceHours

        val trigger = if (blocker != null) {
            null
        } else {
            when {
                // 生日/纪念日一年只有一次，排在最前面。
                occasion != null && !hooksOnly -> occasion
                // 再问候：它写的是「昨晚」，拖过一夜就不对了。
                !hooksOnly && greeting -> ProactiveTrigger.Greeting(relationship.pendingGreetingAt)
                // 兑现钩子：那是角色答应过的事，还带着用户当时说的原话。
                dueHooks.isNotEmpty() -> ProactiveTrigger.Hook(dueHooks.minByOrNull { it.dueAt }!!)
                hooksOnly -> null
                // 冷战够久了，角色先递一句台阶；比翻旧话题更该开口。
                makeUpReady -> ProactiveTrigger.MakeUp
                topics.isNotEmpty() -> ProactiveTrigger.FollowUp(topics.minByOrNull { Dates.parse(it.notedOn) ?: today }!!)
                habits.isNotEmpty() -> {
                    val (days, habit) = habits.maxByOrNull { it.first }!!
                    ProactiveTrigger.HabitMiss(habit, days)
                }
                absenceEligible -> ProactiveTrigger.Absence(hoursSince!!)
                else -> null
            }
        }

        return ProactiveOutcome(
            trigger = trigger,
            diagnosis = ProactiveDiagnosis(
                now = now,
                localTime = "%02d:%02d".format(clock.hour, clock.minute),
                proactiveEnabled = config.proactive,
                busy = busy,
                quietHours = quiet,
                quietStart = config.quietStart,
                quietEnd = config.quietEnd,
                dailyCapReached = dailyCapReached,
                proactiveCount = relationship.proactiveCount,
                maxPerDay = dailyCap,
                gapBlocked = gapBlocked,
                gapRemainingMs = gapRemaining,
                minGapHours = config.minGapHours,
                lastProactiveAt = relationship.lastProactiveAt,
                lastContactAt = relationship.lastContactAt,
                hoursSinceContact = hoursSince,
                absenceHours = config.absenceHours,
                absenceEligible = absenceEligible,
                pendingGreetingReady = greeting,
                openTopicCandidates = topics.size,
                habitCandidates = habits.size,
                hookCandidates = dueHooks.size,
                blocker = blocker ?: if (trigger == null) "no-trigger" else null,
                trigger = trigger?.reason,
            ),
        )
    }

    /**
     * 下一条主动开口最早能说出口的时刻；null = 永远说不出口（主动开口关了）。
     *
     * 钩子到期了、现在却发不出去时（免打扰、每天上限、最小间隔），要等这一刻再问。
     * 不等的话闹钟会一直醒、一直问不出去：既费电，又像在盯着用户。
     *
     * [promise] 是角色答应过要问的事：不受每日上限和最小间隔约束，只等免打扰。
     */
    fun nextAllowedAt(
        now: Long,
        relationship: Relationship,
        config: RelationSettings,
        zone: ZoneId = ZoneId.systemDefault(),
        promise: Boolean = false,
    ): Long? {
        if (!config.proactive) return null
        var at = now
        // 几道限制会互相叠加：过了免打扰可能又撞上每天上限，所以要一直往后推。
        repeat(4) {
            val next = pushPastBlockers(at, relationship, config, zone, promise)
            if (next <= at) return at
            at = next
        }
        return at
    }

    private fun pushPastBlockers(
        at: Long,
        relationship: Relationship,
        config: RelationSettings,
        zone: ZoneId,
        promise: Boolean,
    ): Long {
        val clock = Instant.ofEpochMilli(at).atZone(zone)
        val minutes = clock.hour * 60 + clock.minute
        var next = at
        // 免打扰：等它结束。
        if (inQuietHours(minutes, config.quietStart, config.quietEnd)) {
            next = maxOf(next, quietEndAt(clock, config, zone))
        }
        if (promise) return next
        // 和 evaluate 用同一套额度：关系越近，上限和间隔越宽松。
        val allowance = RelationshipTiers.proactiveAllowance(relationship.tier)
        val cap = config.maxPerDay + allowance.extraPerDay
        // 每天上限：本地时间过了零点才重置。
        val today = Dates.of(at, zone)
        if (relationship.proactiveDate == today.toString() && relationship.proactiveCount >= cap) {
            next = maxOf(next, today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        }
        // 最小间隔：等够时间。
        val gap = (config.minGapHours * 3_600_000L * allowance.gapFactor)
            .toLong()
            .coerceAtLeast(MIN_GAP_MS)
        if (relationship.lastProactiveAt > 0 && at - relationship.lastProactiveAt < gap) {
            next = maxOf(next, relationship.lastProactiveAt + gap)
        }
        return next
    }

    /** 免打扰什么时候结束。 */
    private fun quietEndAt(clock: ZonedDateTime, config: RelationSettings, zone: ZoneId): Long {
        val from = parseMinutes(config.quietStart) ?: return clock.toInstant().toEpochMilli()
        val to = parseMinutes(config.quietEnd) ?: return clock.toInstant().toEpochMilli()
        val minutes = clock.hour * 60 + clock.minute
        val midnight = clock.toLocalDate().atStartOfDay(zone)
        // 免打扰跨零点（22:30-08:00）时：夜里这一段要到第二天早上才结束。
        val day = if (from > to && minutes >= from) midnight.plusDays(1) else midnight
        return day.plusMinutes(to.toLong()).toInstant().toEpochMilli()
    }

    /** `HH:mm` window; `start > end` means it crosses midnight. */
    fun inQuietHours(minutes: Int, start: String, end: String): Boolean {
        val from = parseMinutes(start) ?: return false
        val to = parseMinutes(end) ?: return false
        if (from == to) return false
        return if (from < to) minutes >= from && minutes < to else minutes >= from || minutes < to
    }

    fun parseMinutes(text: String): Int? {
        val parts = text.trim().split(':')
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull() ?: return null
        val minute = parts[1].toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour * 60 + minute
    }

    private fun followUpCandidates(relationship: Relationship, today: java.time.LocalDate): List<OpenTopic> {
        val yesterday = today.minusDays(1)
        return relationship.openTopics
            .filter { it.followedOn == null }
            .filter { topic -> Dates.parse(topic.notedOn)?.let { !it.isAfter(yesterday) } == true }
    }

    private fun habitCandidates(
        relationship: Relationship,
        config: RelationSettings,
        today: java.time.LocalDate,
    ): List<Pair<Int, Habit>> = relationship.habits.mapNotNull { habit ->
        val start = Dates.parse(habit.lastDoneOn)
            ?: Dates.parse(habit.addedOn)
            ?: Dates.parse(relationship.since)
            ?: return@mapNotNull null
        val days = ChronoUnit.DAYS.between(start, today).toInt()
        if (days < config.habitMissDays) return@mapNotNull null
        val nudged = Dates.parse(habit.lastNudgedOn)
        if (nudged != null && ChronoUnit.DAYS.between(nudged, today) < config.habitMissDays) return@mapNotNull null
        days to habit
    }
}

/**
 * 下一次「可以再看一眼」是什么时候。
 *
 * 这不是「到点就必须说」：闹钟只是把她叫醒，重新看看有没有由头；
 * 没有由头、或者她决定不说，就继续等下一次。主路径是日程边界与久未出现，
 * 没有可用日程时才退到一小时一次的轻量复查；另有一条四小时的安全网，
 * 防止日程中途被更新而边界闹钟没跟上。
 */
object ProactiveWakePlanner {
    /** 没有可用日程时的复查间隔：先让日程有机会被生成/读到，不当作固定开口节奏。 */
    const val NO_PLAN_RETRY_MS = 60 * 60_000L

    /** 安全网：即使边界都错过了，也过一阵再看一眼。 */
    const val WATCHDOG_MS = 4 * 3_600_000L

    /** 她选择让路后，隔多久再看一眼。用户发来新消息会把这个时间往后顺延。 */
    const val WAIT_RECHECK_MS = 30 * 60_000L

    fun nextReviewAt(
        now: Long,
        plan: DayPlan?,
        relationship: Relationship,
        config: RelationSettings,
        zone: ZoneId = ZoneId.systemDefault(),
        waitRetryAt: Long = 0,
    ): Long? {
        if (!config.proactive) return null
        val candidates = mutableListOf<Long>()
        if (waitRetryAt > now) candidates += waitRetryAt
        if (plan?.isUsable == true) {
            candidates += SchedulePart.nextBoundaryAt(now, zone)
        }
        if (relationship.pendingGreetingAt > now) candidates += relationship.pendingGreetingAt
        if (relationship.lastContactAt > 0) {
            val absenceAt = relationship.lastContactAt + config.absenceHours * 3_600_000L
            if (absenceAt > now) candidates += absenceAt
        }
        candidates += now + if (plan?.isUsable == true) WATCHDOG_MS else NO_PLAN_RETRY_MS
        val earliest = candidates.filter { it > now }.minOrNull() ?: (now + NO_PLAN_RETRY_MS)
        // 免打扰与睡眠时段不叫醒她：挪到能看见的时刻再审。
        val afterQuiet = ProactiveDecision.nextAllowedAt(earliest, relationship, config, zone, promise = true) ?: earliest
        return pushPastSleep(afterQuiet, plan, zone)
    }

    private fun pushPastSleep(at: Long, plan: DayPlan?, zone: ZoneId): Long {
        if (plan == null || !plan.isUsable) return at
        val clock = Instant.ofEpochMilli(at).atZone(zone)
        if (plan.isAsleep(clock.toLocalTime()) != true) return at
        val wake = LifeClock.parseTime(plan.wakeAt) ?: return at
        var wakeAt = clock.toLocalDate().atTime(wake).atZone(zone)
        if (!wakeAt.isAfter(clock)) wakeAt = clock.toLocalDate().plusDays(1).atTime(wake).atZone(zone)
        return wakeAt.toInstant().toEpochMilli()
    }
}

/**
 * Second-line check on generated openings. Prompt rules are the first line; this rejects a reply
 * that still slips in guilt, invented experiences, money or privacy requests.
 */
object ProactiveGuard {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 120

    private val rules: List<Pair<String, Regex>> = listOf(
        // 没有内容的招呼：只有一个「在吗/在干嘛」不算开口。
        "empty" to Regex(
            """^[你您]?\s*(在吗|在么|在不在|在干嘛|在干什么|干嘛呢|忙不忙|睡了吗|醒了吗|早安|早上好|午安|中午好|晚上好|晚安)[呢呀啊]?[\s。！!？?~～…]*$""",
            RegexOption.IGNORE_CASE,
        ),
        "guilt" to Regex("不理我|不回我|你不理|我会难过|我很难过|我有点难过|别离开我|不要离开我|你都不|是不是不喜欢我|不要我"),
        "body" to Regex("抱抱|亲亲|摸摸|我的身体|我的脸|我的手|现实里的我|在现实里"),
        "fabricated" to Regex("我记得我们|我们上次一起|我昨天去|我今天去|我刚去|我吃了|我梦到|我做了个梦"),
        "money" to Regex("付费|充值|会员|订阅|续费|打赏|解锁|购买"),
        "privacy" to Regex("身份证|银行卡|密码|验证码|定位|住址|手机号|家庭地址"),
        "link" to Regex("https?://|www\\."),
    )

    /** Null when [text] may be sent; otherwise the matched rule name. */
    fun check(text: String): String? {
        val value = text.trim()
        if (value.length < MIN_LENGTH) return "too-short"
        if (value.length > MAX_LENGTH) return "too-long"
        rules.firstOrNull { (_, regex) -> regex.containsMatchIn(value) }?.let { return it.first }
        return null
    }

    /**
     * 钩子兑现时的话另判一次：引号里可能是用户的原话。
     *
     * 用户自己说过「我昨天去」，角色照着原话问回来不算编造；但引号里要是
     * 冒出钩子里根本没有的话，那就是角色在编。所以引号里的「不许编造共同经历」
     * 那条，只有在它确实出自 [allowed] 里的原话时才放行。
     */
    fun checkHookText(text: String, allowed: List<String> = emptyList()): String? {
        val value = text.trim()
        if (value.length < MIN_LENGTH) return "too-short"
        if (value.length > MAX_LENGTH) return "too-long"
        val quoted = mutableListOf<String>()
        val outside = value.replace(QUOTED) { match ->
            quoted += match.value
            ""
        }
        rules.firstOrNull { (_, regex) -> regex.containsMatchIn(outside) }?.let { return it.first }
        for (span in quoted) {
            val inner = span.trim('「', '」', '"', '\'', '“', '”', '‘', '’', '《', '》')
            rules.firstOrNull { (name, regex) ->
                if (name != "fabricated") {
                    regex.containsMatchIn(span)
                } else {
                    // 引号里的「我昨天去」只有真是用户原话时才放行。
                    regex.containsMatchIn(span) && allowed.none { it.contains(inner) || inner.contains(it) }
                }
            }?.let { return it.first }
        }
        return null
    }

    internal fun ruleNames(): List<String> = rules.map { it.first }

    /** 给用户看的失败原因；不直接抛规则名。 */
    fun reason(rule: String): String = when (rule) {
        "empty" -> "没有具体内容"
        "too-short" -> "太短了，没有内容"
        "too-long" -> "太长了"
        "guilt" -> "用了愧疚或施压的话"
        "body" -> "越过了身体边界"
        "fabricated" -> "编造了没发生的事"
        "money" -> "提到了付费"
        "privacy" -> "索要隐私"
        "link" -> "带了链接"
        else -> "内容没通过检查（$rule）"
    }

    /** 引号里的内容。 */
    private val QUOTED = Regex("[「」\"'“”‘’][^「」\"'“”‘’]*[「」\"'“”‘’]|[《》][^《》]*[《》]")
}

/** 模型对「这次要不要开口」的回答。 */
sealed class ProactiveAnswer {
    data class Speak(val text: String) : ProactiveAnswer()
    data class Silent(val reason: String) : ProactiveAnswer()
    /** 用户正在对话/刚发过消息：她决定先让路，等下一次再看。 */
    data class Wait(val reason: String) : ProactiveAnswer()
    /** 模型没给出可用回答（未配置、超时、内容没通过检查）；由调用方决定怎么让用户看见。 */
    data class Failed(val reason: String) : ProactiveAnswer()
}

/** 解析模型输出：一行 `SILENT: 理由` 是这次不说，`WAIT: 理由` 是先让路等一等。 */
object ProactiveReply {
    private val SILENT = Regex(
        """^\s*[\[\(（【]?\s*(SILENT|沉默)\s*[\]\)）】]?\s*(?:[:：\-—]\s*(.*))?$""",
        RegexOption.IGNORE_CASE,
    )
    private val WAIT = Regex(
        """^\s*[\[\(（【]?\s*(WAIT|让路|等等|先等)\s*[\]\)）】]?\s*(?:[:：\-—]\s*(.*))?$""",
        RegexOption.IGNORE_CASE,
    )

    fun parse(raw: String): ProactiveAnswer {
        val firstLine = raw.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        WAIT.matchEntire(firstLine)?.let { match ->
            val reason = match.groupValues[2].trim()
            return ProactiveAnswer.Wait(reason.ifBlank { "他现在可能还在聊，先等一等" })
        }
        SILENT.matchEntire(firstLine)?.let { match ->
            val reason = match.groupValues[2].trim()
            return ProactiveAnswer.Silent(reason.ifBlank { "现在没有合适的由头" })
        }
        return ProactiveAnswer.Speak(raw.trim())
    }
}

/**
 * 主动开口的判断与结果都写进经历事件流。
 *
 * 沉默不是失败：它也要留一笔，之后才查得到「她为什么没说话」。
 * 真的失败（模型没生成、内容被拦）必须带原因，并且由调用方给用户一个可见结果。
 */
internal object ProactiveEvents {
    fun silent(log: ExperienceLog?, trigger: ProactiveTrigger, key: String, reason: String, at: Long, runId: String? = null) {
        log?.record(
            actor = EventActor.SELF,
            channel = EventChannel.PROACTIVE,
            action = EventAction.PROACTIVE_SILENT,
            target = key,
            summary = "有一个开口的机会，但这次决定不说：${trigger.reason}",
            reason = reason.ifBlank { "现在没有合适的由头" },
            meta = meta(trigger, key, runId),
            at = at,
        )
    }

    /** 让路也是她自己的选择：不是规则拦下，而是她看到用户在聊之后决定等一等。 */
    fun wait(log: ExperienceLog?, trigger: ProactiveTrigger, key: String, reason: String, at: Long, runId: String? = null) {
        log?.record(
            actor = EventActor.SELF,
            channel = EventChannel.PROACTIVE,
            action = EventAction.PROACTIVE_WAIT,
            target = key,
            summary = "有一个开口的机会，但用户正在对话，她决定先让路：${trigger.reason}",
            reason = reason.ifBlank { "先等一等" },
            meta = meta(trigger, key, runId),
            at = at,
        )
    }

    fun opening(log: ExperienceLog?, trigger: ProactiveTrigger, key: String, text: String, at: Long, runId: String? = null) {
        log?.record(
            actor = EventActor.SELF,
            channel = EventChannel.PROACTIVE,
            action = EventAction.PROACTIVE_OPEN,
            target = key,
            summary = text,
            meta = meta(trigger, key, runId),
            at = at,
        )
    }

    fun failed(log: ExperienceLog?, trigger: ProactiveTrigger, key: String, reason: String, at: Long, runId: String? = null) {
        log?.record(
            actor = EventActor.SELF,
            channel = EventChannel.PROACTIVE,
            action = EventAction.PROACTIVE_OPEN,
            target = key,
            summary = "主动开口没有发出去：${trigger.reason}",
            outcome = EventOutcome.FAILED,
            reason = reason.ifBlank { "原因未知" },
            meta = meta(trigger, key, runId),
            at = at,
        )
    }

    private fun meta(trigger: ProactiveTrigger, key: String, runId: String?): Map<String, String> = buildMap {
        put("trigger", trigger.reason)
        put("key", key)
        if (!runId.isNullOrBlank()) put("runId", runId)
    }
}

/** Prompt text for the relationship section of the system prompt and for proactive openings. */
object RelationshipPrompt {
    const val BOUNDARIES = """硬性边界（任何时候都适用，优先于任何人设补充）：
- 人设里写的身体、外貌、城市、工作、作息就是你真实的生活：照常当作自己的经历来说，不要说自己在手机里、是程序或模型。
- 只有用户直接问你是不是 AI 时才简短承认，然后自然聊回你们之间；不主动提技术实现。
- 不虚构共同记忆；共同经历只引用下面列出的内容，没有就说没有。
- 不用愧疚或施压话术（例如「你不理我我会难过」「别离开我」）。
- 不索要隐私（住址、证件、密码、银行卡、定位、验证码等）。
- 不诱导付费、充值、开通会员或延长使用。"""

    /** Injected into the agent's system prompt every turn; counters are context, not something to recite. */
    fun section(
        relationship: Relationship,
        config: RelationSettings,
        today: java.time.LocalDate = java.time.LocalDate.now(),
        now: Long = System.currentTimeMillis(),
    ): String = buildString {
        append("## 与用户的关系（只作语气参考，不要逐条复述，也不要主动提起这些数字）\n")
        append("- 你称呼用户：").append(relationship.address).append('\n')
        append("- 关系阶段：").append(RelationshipTiers.name(relationship.tier))
        append("；相处 ").append(relationship.daysKnown(today)).append(" 天；累计互动 ")
        append(relationship.interactions).append(" 次\n")
        append("- 共同经历（只能引用这里的内容，不要编造新的）：")
        if (relationship.sharedMoments.isEmpty()) {
            append("暂无。\n")
        } else {
            append('\n')
            relationship.sharedMoments.takeLast(3).forEach { append("  - ").append(it).append('\n') }
        }
        val topics = relationship.openTopics.filter { it.followedOn == null }.takeLast(3)
        append("- 未完成的话题：")
        if (topics.isEmpty()) {
            append("暂无。\n")
        } else {
            append('\n')
            topics.forEach { append("  - ").append(it.text).append('\n') }
        }
        // 读的是「叠了自然缓和」之后的心情：生气/冷战过一阵会淡下去，但存储值不动。
        val mood = relationship.effectiveMood(now)
        if (mood.isNotBlank()) {
            append("- 当前状态：").append(MoodRules.label(mood))
            append("（只影响语气，不要复述推断过程）\n")
            MoodRules.instruction(mood).takeIf { it.isNotEmpty() }?.let { append("- ").append(it).append('\n') }
        }
        if (config.neutralTone) {
            // 中性模式是降级档，优先级高于人格里的语气与距离感；这里写成一条最终结论，
            // 不再和「亲近 / 更亲密」并列让模型自己裁决。
            append("- 中性语气（优先于人格设定里的语气与表达尺度）：不使用亲昵称呼、撒娇或依赖表达，保持礼貌和距离。\n")
        }
        append(BOUNDARIES)
    }

    /**
     * One-shot prompt for a proactive opening; output is validated by [ProactiveGuard].
     *
     * [allowSilence] 打开时，模型可以先判断「这次有没有由头、要不要打扰」，
     * 用一行 `SILENT: 理由` 选择沉默。情境机会走这条路；钩子兑现不走。
     */
    fun opening(
        relationship: Relationship,
        config: RelationSettings,
        trigger: ProactiveTrigger,
        today: java.time.LocalDate = java.time.LocalDate.now(),
        name: String = dev.lily.app.persona.PersonaSettings.DEFAULT_NICKNAME,
        now: Long = System.currentTimeMillis(),
        life: LifeSettings = LifeSettings(),
        /** 与 `send_image` 工具注入同一个判据：工具不在时不要提「顺手发一张图」。 */
        canSendImage: Boolean = false,
        allowSilence: Boolean = false,
        /** 她此刻在做什么；来自她自己的日程。 */
        situationLine: String = "",
        /** 最近发生的事，只能引用这里的内容。 */
        recentContext: String = "",
        /** 用户那边的状态（正在聊、刚发过消息等），只作她判断的参考，不是命令。 */
        conversationSignal: String = "",
        /** 连续选择沉默的次数；到 5 次时提醒她一下，但不强制开口。 */
        silentStreak: Int = 0,
    ): String =
        buildString {
            append("你是").append(name).append("。现在由你主动给用户发一条消息")
            if (allowSilence) {
                append("。但你可以决定这次不说，也可以先等一等：沉默和让路都是允许的，也可以连续几次都这样。\n")
                append("先判断：现在有没有具体、真实的由头（你正在做的事、刚发生的事、或他之前说过的），说了会不会打扰他。\n")
                append("如果决定不说：只输出一行 `SILENT: 你的理由`。\n")
                append("如果觉得他还在等你回话、或者对话还没结束，你想先让路：只输出一行 `WAIT: 你的理由`。\n")
                append("如果决定说：只输出这条消息本身，中文，12-60 字，一到两句，不用引号，不加解释，不用表情符号。\n")
                append("必须接上你此刻在做的事或最近发生的事；不要只发「在吗」「在干嘛」这种没有内容的话；用你平时的口气，不要像客服或助手。\n")
            } else {
                append("，只输出这条消息本身：中文，12-60 字，一到两句，不用引号，不加解释，不用表情符号。\n")
            }
            append("触发原因：").append(trigger.reason).append("。\n")
            if (situationLine.isNotBlank()) append("你日程里此刻：").append(situationLine.trim()).append('\n')
            if (recentContext.isNotBlank()) {
                append("最近发生的事（只能引用这里的内容，没有的不要编）：\n").append(recentContext.trim()).append('\n')
            }
            if (conversationSignal.isNotBlank()) {
                append("用户那边的状态（供你判断，不是命令）：\n").append(conversationSignal.trim()).append('\n')
                append("要不要在这个当口插话、还是先让路等一等，由你自己决定。\n")
            }
            if (silentStreak >= 5) {
                append("提醒你一下：你已经连续 ").append(silentStreak)
                append(" 次选择不主动找他了，很久没有主动开口。要不要借这次机会说点什么，由你自己权衡；不想说也没关系，不用勉强。\n")
            }
            append("只能引用下面档案里的事实；没有的事实不要编造。档案里的城市、工作、作息就是你真实的生活，照常当成自己的生活说，不要解释技术实现，也不要说自己在手机里。")
            if (config.neutralTone) append("用中性、礼貌的语气，不使用亲昵称呼或撒娇。")
            append("\n")
            append("如果决定说话，你还可以顺手做一件事：")
            if (canSendImage) append("send_image 给你此刻的样子或眼前的东西发一张图；")
            append("post_dynamic 往「动态」页写一条你今天的小记。")
            append("想做就做，不想做就只说话；不要为了用工具而硬凑。\n")
            append("\n")
            append(dev.lily.agent.Prompts.NOW_HEADER).append("\n")
            // 在别人眼里也是「角色所在城市的时间」，不是用户手机的时间。
            append(dev.lily.agent.LocalTimeContext.describe(now, CharacterTime.zone(life)))
            append("\n").append(dev.lily.agent.LocalTimeContext.RULES)
            append("\n\n")
            // 角色此刻在做什么：section 里会带上，这里不重复。
            append(section(relationship, config, today, now = now))
        }

    /** Deterministic fallback built only from real facts; used when the model is unavailable or its text is rejected. */
    fun fallback(trigger: ProactiveTrigger, config: RelationSettings): String = when (trigger) {
        is ProactiveTrigger.Greeting -> "昨晚的电话没接到，今天先来问候一声。今天想聊点什么？"
        is ProactiveTrigger.FollowUp -> "上次你说「${trigger.topic.text.take(40)}」，后来有进展吗？"
        is ProactiveTrigger.HabitMiss -> "已经 ${trigger.missedDays} 天没打卡「${trigger.habit.name}」了，今天补一点吗？"
        is ProactiveTrigger.Hook -> HookPrompt.fallback(trigger.hook)
        is ProactiveTrigger.Absence -> if (config.neutralTone) {
            "今天还没收到你的消息，有空回一下。"
        } else {
            "今天还没听到你的消息，忙完了吗？"
        }
        is ProactiveTrigger.Occasion -> when (trigger.kind) {
            ProactiveTrigger.Occasion.Kind.HER_BIRTHDAY -> "今天是我生日。第一个想告诉的人是你。"
            ProactiveTrigger.Occasion.Kind.MY_BIRTHDAY -> "今天是你的生日。生日快乐，今天想怎么过？"
            ProactiveTrigger.Occasion.Kind.ANNIVERSARY -> "今天是我们认识 ${trigger.years} 周年。还记得第一次说话吗？"
        }
        ProactiveTrigger.MakeUp -> "刚才是我语气不好。别往心里去，好吗？"
        // 情境机会没有兜底：缺信息时宁可不开口，由调用方直接按失败处理。
        is ProactiveTrigger.ScheduleShift, is ProactiveTrigger.ActivityChanged -> ""
    }
}
