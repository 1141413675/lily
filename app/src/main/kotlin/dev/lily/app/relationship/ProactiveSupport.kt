package dev.lily.app.relationship

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.life.LifeClock
import java.time.Instant
import dev.lily.app.schedule.DayPlan
import dev.lily.app.schedule.SchedulePart
import dev.lily.app.settings.RelationSettings
import java.time.ZoneId

object ProactiveWakePlanner {
    /** 没有可用日程时的复查间隔：先让日程有机会被生成/读到，不当作固定开口节奏。 */
    const val NO_PLAN_RETRY_MS = 60 * 60_000L

    /** 安全网：即使边界都错过了，也过一阵再看一眼。 */
    const val WATCHDOG_MS = 4 * 3_600_000L

    /** 回音选择让路后，隔多久再看一眼。用户发来新消息会把这个时间往后顺延。 */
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
        // 免打扰与睡眠时段不叫醒回音：挪到能看见的时刻再审。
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
    /** 用户正在对话/刚发过消息：回音决定先让路，等下一次再看。 */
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
 * 沉默不是失败：它也要留一笔，之后才查得到「回音为什么没说话」。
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

    /** 让路也是回音自己的选择：不是规则拦下，而是回音看到用户在聊之后决定等一等。 */
    fun wait(log: ExperienceLog?, trigger: ProactiveTrigger, key: String, reason: String, at: Long, runId: String? = null) {
        log?.record(
            actor = EventActor.SELF,
            channel = EventChannel.PROACTIVE,
            action = EventAction.PROACTIVE_WAIT,
            target = key,
            summary = "有一个开口的机会，但用户正在对话，回音决定先让路：${trigger.reason}",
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
