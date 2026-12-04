package dev.lily.app.relationship

import dev.lily.app.life.CharacterTime
import dev.lily.app.life.LifeDay
import dev.lily.app.life.LifeSettings
import dev.lily.app.settings.RelationSettings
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

/** 一次判断的完整结果：触发原因 + 每条规则的实际取值，便于真机上解释「为什么没发」。 */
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
)

data class ProactiveOutcome(val trigger: ProactiveTrigger?, val diagnosis: ProactiveDiagnosis)

/**
 * Pure decision logic: no Android, no coroutines, so the caps and quiet hours are unit tested.
 * Priority is follow-up > habit miss > absence; at most [RelationSettings.maxPerDay] per day and
 * never inside quiet hours or while a task runs.
 */
object ProactiveDecision {
    /** 关系再近，两条主动开口之间也至少隔两小时。 */
    const val MIN_GAP_MS = 2 * 3_600_000L
    fun decide(
        now: Long,
        relationship: Relationship,
        config: RelationSettings,
        busy: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        hooks: List<HookDue> = emptyList(),
    ): ProactiveTrigger? = evaluate(now, relationship, config, busy, zone, hooks).trigger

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
 * Second-line check on generated openings. Prompt rules are the first line; this rejects a reply
 * that still slips in guilt, invented experiences, money or privacy requests.
 */
object ProactiveGuard {
    const val MIN_LENGTH = 4
    const val MAX_LENGTH = 120

    private val rules: List<Pair<String, Regex>> = listOf(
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

    /** 引号里的内容。 */
    private val QUOTED = Regex("[「」\"'“”‘’][^「」\"'“”‘’]*[「」\"'“”‘’]|[《》][^《》]*[《》]")
}

/** Prompt text for the relationship section of the system prompt and for proactive openings. */
object RelationshipPrompt {
    const val BOUNDARIES = """硬性边界（任何时候都适用）：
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
        life: LifeSettings = LifeSettings(),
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
        // 此刻角色在做什么：按角色所在地的作息展开到具体时段（通勤/上班/午休/下班/在家）。
        LifeDay.promptLine(now, life, CharacterTime.zone(life)).takeIf { it.isNotEmpty() }?.let {
            append("- 你此刻：").append(it).append('\n')
        }
        if (config.neutralTone) {
            append("- 中性语气：不使用亲昵称呼、撒娇或依赖表达，保持礼貌和距离。\n")
        }
        append(BOUNDARIES)
    }

    /** One-shot prompt for a proactive opening; output is validated by [ProactiveGuard]. */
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
    ): String =
        buildString {
            append("你是").append(name).append("。现在由你主动给用户发一条消息，只输出这条消息本身：中文，12-60 字，一到两句，")
            append("不用引号，不加解释，不用表情符号。\n")
            append("触发原因：").append(trigger.reason).append("。\n")
            append("只能引用下面档案里的事实；没有的事实不要编造。档案里的城市、工作、作息就是你真实的生活，照常当成自己的生活说，不要解释技术实现，也不要说自己在手机里。")
            if (config.neutralTone) append("用中性、礼貌的语气。")
            append("\n")
            append("除了说话，你还可以顺手做一件事：")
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
            append(section(relationship, config, today, now = now, life = life))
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
    }
}
