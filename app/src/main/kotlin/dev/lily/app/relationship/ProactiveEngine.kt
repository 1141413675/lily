package dev.lily.app.relationship
import dev.lily.app.session.postAssistant

import android.util.Log
import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ModelRole
import dev.lily.app.MessageSource
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.life.CharacterTime
import dev.lily.app.schedule.DayPlan
import dev.lily.app.schedule.DayPlanText
import dev.lily.app.settings.RoleSettings
import dev.lily.app.session.AgentSession
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.runtime
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 主动开口：按 [ProactiveDecision] 判断要不要说，用一次模型调用生成一句（失败用真实档案的模板兜底），
 * 通过 [AgentSession] 进聊天列表，前台不可见时复用提醒通知渠道。
 *
 * One attempt per check, at most [RelationSettings.maxPerDay] sends a day; failures only log.
 */
class ProactiveEngine(
    private val store: RelationshipStore,
    private val settings: () -> RoleSettings,
    private val session: AgentSession,
    private val notify: (String) -> Unit,
    private val llm: LlmClientFactory,
    private val scope: CoroutineScope,
    private val uiVisible: StateFlow<Boolean>,
    /** 昵称为空时用的回退名（当前应用名），避免主动消息里写死旧默认名。 */
    private val appName: String,
    /** 每次检查的感知快照、阶段与终态；null 表示旧测试装配不写运行记录。 */
    private val traceStore: ProactiveTraceStore? = null,
    private val agentId: String = "",
    private val clock: () -> Long = System::currentTimeMillis,
    /** 用户生日（`yyyy-MM-dd`）；空串表示没填，生日当天就不动作。 */
    private val myBirthday: () -> String = { "" },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
    /** 主动开口时顺带发一张图；null 表示这台设备发不了。 */
    private val sendImage: (suspend (description: String, selfie: Boolean?) -> String)? = null,
    /** 主动开口时顺带发一条动态；null 表示这台设备发不了。配图由回音在同一次调用里决定。 */
    private val postDynamic: (suspend (text: String, photo: dev.lily.agent.DynamicPhoto?) -> String)? = null,
    /**
     * 主动开口时替用户跑一次手机任务（到点该做的那件事）。
     *
     * null 表示这台设备不给这个角色开手：模型看不到 phone_task，也就不会自己决定去点手机。
     */
    private val phoneTask: (suspend (goal: String, skill: String?) -> dev.lily.api.AgentEvent.PhoneTaskFinished)? = null,
    /** 这个角色的钩子登记簿；null 表示这个角色不记钩子。 */
    private val hooks: HookStore? = null,
    /** 兑现钩子时回头重读当时那几句对话。 */
    private val hookContext: (HookDue) -> String = { "" },
    /** 回音自己的日程；null 表示这个角色读不到日程，那就只保留久未出现与承诺类机会。 */
    private val dayPlan: (suspend (Long) -> DayPlan?)? = null,
    /** 在同一个时段里，让回音判断手头的事是否做完/变了；每天最多两次。 */
    private val reviseDayPlan: (suspend (Long, String) -> Boolean)? = null,
    /** 角色经历事件流：沉默、开口、失败都落这里。 */
    private val experience: ExperienceLog? = null,
    /** 上次看到的处境与已考虑过的机会。 */
    private val stateStore: ProactiveStateStore? = null,
    /** 主动开口失败时给用户一个可见原因，不静默吞掉。 */
    private val reportFailure: (String) -> Unit = {},
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    private val running = AtomicBoolean(false)

    /** 一次检查的可变运行上下文；只有 finish 后才成为不可变记录。 */
    private inner class RunSession(val source: ProactiveSource, val startedAt: Long) {
        val runId = UUID.randomUUID().toString()
        val stages = mutableListOf<ProactiveTraceEvent>()
        var perception: ProactivePerception? = null
        var diagnosis: ProactiveDiagnosis? = null
        var chatAppended = false
        var notification = ProactiveNotificationStatus.NOT_REQUIRED
        var finished = false

        init {
            stage("start", source.name.lowercase())
            traceStore?.start(snapshot())
        }

        fun stage(name: String, detail: String = "") {
            stages += ProactiveTraceEvent(clock(), name, detail.take(300))
            traceStore?.start(snapshot())
        }

        fun snapshot(
            action: ProactiveAction? = null,
            conclusion: String = "",
            error: String? = null,
            text: String? = null,
        ) = ProactiveRunRecord(
            runId = runId,
            agentId = agentId,
            source = source,
            startedAt = startedAt,
            status = if (finished) ProactiveRunRecord.STATUS_FINISHED else ProactiveRunRecord.STATUS_RUNNING,
            action = action,
            conclusion = conclusion,
            trigger = diagnosis?.trigger,
            blocker = diagnosis?.blocker,
            opportunityKey = diagnosis?.opportunityKey ?: perception?.lastOpportunityKey,
            perception = perception,
            diagnosis = diagnosis,
            stages = stages.toList(),
            chatAppended = chatAppended,
            notificationShown = notification == ProactiveNotificationStatus.SHOWN,
            notification = notification,
            error = error,
            text = text,
        ).let { record ->
            if (!finished) record else record.copy(
                finishedAt = clock(),
                durationMs = (clock() - startedAt).coerceAtLeast(0),
            )
        }

        fun finish(action: ProactiveAction, conclusion: String, error: String? = null, text: String? = null) {
            if (finished) return
            finished = true
            stage("finish", conclusion)
            val record = snapshot(action, conclusion, error, text)
            traceStore?.finish(record)
            log("PROACTIVE_DECISION runId=$runId action=$action conclusion=$conclusion")
        }
    }

    /** Called by the situational alarm and by the relationship screen's "现在检查一次". */
    fun check(source: ProactiveSource = ProactiveSource.ALARM, onDone: () -> Unit = {}) {
        if (!running.compareAndSet(false, true)) {
            onDone()
            return
        }
        scope.launch {
            val run = RunSession(source, clock())
            try {
                runOpportunity(run)
                if (!run.finished) run.finish(ProactiveAction.SKIPPED, "completed-without-explicit-action")
            } catch (e: CancellationException) {
                run.finish(ProactiveAction.INCOMPLETE, "cancelled", e.javaClass.simpleName)
                throw e
            } catch (e: Exception) {
                log("proactive: skipped (${e.javaClass.simpleName})")
                run.finish(
                    ProactiveAction.FAILED,
                    "exception:${e.javaClass.simpleName}",
                    e.message?.take(500) ?: e.javaClass.simpleName,
                )
            } finally {
                running.set(false)
                onDone()
            }
        }
    }

    /**
     * 看门狗的一趟：只兑现到期的钩子。
     *
     * 不顺带发别的主动开口——它半小时一趟，要是顺带发，消息就密了。
     *
     * [onDone] 在这一趟做完时调用：闹钟要在这之后才重排，
     * 这样重排时看到的才是「真正问出去没有」，而不是「正要问」。
     */
    fun checkHooks(onDone: () -> Unit = {}) {
        if (!running.compareAndSet(false, true)) {
            onDone()
            return
        }
        scope.launch {
            val run = RunSession(ProactiveSource.HOOK_WATCHDOG, clock())
            try {
                runOnce(run, hooksOnly = true)
                if (!run.finished) run.finish(ProactiveAction.SKIPPED, "completed-without-explicit-action")
            } catch (e: CancellationException) {
                run.finish(ProactiveAction.INCOMPLETE, "cancelled", e.javaClass.simpleName)
                throw e
            } catch (e: Exception) {
                log("hook: skipped (${e.javaClass.simpleName})")
                run.finish(ProactiveAction.FAILED, "exception:${e.javaClass.simpleName}", e.message?.take(500))
            } finally {
                running.set(false)
                onDone()
            }
        }
    }

    /**
     * 情境机会的一趟：先看有没有由头，再由模型决定说还是沉默。
     *
     * 没有由头就不调用模型；有由头也可能沉默。沉默同样落事件流，方便事后查「回音为什么没说话」。
     */
    private suspend fun runOpportunity(run: RunSession) {
        val now = clock()
        val relationship = store.load()
        val current = settings()
        val config = current.relation
        if (!config.proactive) {
            run.perception = ProactivePerception(
                now = now,
                timeZone = zone().id,
                localDate = Dates.text(now, zone()),
                busy = session.busy.value,
                userDrafting = session.userDrafting.value,
                uiVisible = uiVisible.value,
                relationshipTier = relationship.tier,
                interactions = relationship.interactions,
                lastContactAt = relationship.lastContactAt,
                previousContactAt = relationship.previousContactAt,
                lastProactiveAt = relationship.lastProactiveAt,
                mood = relationship.mood,
                moodAt = relationship.moodAt,
            )
            run.stage("rule", "proactive-disabled")
            run.finish(ProactiveAction.SKIPPED, "disabled")
            log("proactive: skipped (off)")
            return
        }
        fun snapshot(plan: DayPlan?): ProactiveSituation? {
            val moment = plan?.let { DayPlanText.now(it, now, CharacterTime.zone(current.life)) } ?: return null
            return ProactiveSituation(
                date = Dates.text(now, zone()),
                part = moment.part,
                doing = moment.doing.orEmpty().trim(),
                awake = moment.awake,
            )
        }

        var plan = dayPlan?.invoke(now)
        var situation = snapshot(plan)
        val state = stateStore?.read() ?: ProactiveState()
        val previousSituation = state.situation

        val dueHooks = hooks?.due(now).orEmpty()
        val recent = recentContext()
        fun perceive() {
            run.perception = ProactivePerception(
                now = now,
                timeZone = zone().id,
                localDate = Dates.text(now, zone()),
                situationPart = situation?.part?.label.orEmpty(),
                situationDoing = situation?.doing.orEmpty(),
                awake = situation?.awake,
                busy = session.busy.value,
                userDrafting = session.userDrafting.value,
                uiVisible = uiVisible.value,
                relationshipTier = relationship.tier,
                interactions = relationship.interactions,
                lastContactAt = relationship.lastContactAt,
                previousContactAt = relationship.previousContactAt,
                lastProactiveAt = relationship.lastProactiveAt,
                mood = relationship.mood,
                moodAt = relationship.moodAt,
                openTopicCandidates = relationship.openTopics.count { it.followedOn == null },
                habitCandidates = relationship.habits.count { it.lastDoneOn != Dates.text(now, zone()) },
                dueHookIds = dueHooks.map { it.id },
                lastOpportunityKey = state.lastOpportunityKey,
                retryAt = state.retryAt,
                silentCountToday = state.silentCount,
                silentStreak = state.silentStreak,
                recentExperienceCount = recent.lineSequence().count { it.isNotBlank() },
            ).let { it.copy(snapshotHash = Integer.toHexString(it.toString().hashCode())) }
        }
        perceive()

        // 答应过的事优先：钩子该问就问，不让闲聊抢在承诺前面。
        if (dueHooks.isNotEmpty()) {
            stateStore?.update { it.copy(situation = situation) }
            run.stage("rule", "hook-due")
            run.finish(ProactiveAction.SKIPPED, "hook-due")
            log("proactive: skipped (hook-due)")
            return
        }

        val today = Dates.of(now, zone())
        val occasions = Occasions.today(
            today = today,
            herBirthday = current.persona.birthdayMonthDay(),
            myBirthday = Occasions.monthDayOf(myBirthday()),
            since = Occasions.localDateOf(relationship.since),
        )
        run.perception = run.perception?.copy(
            occasionKeys = occasions.map { it.kind.name + (if (it.years > 0) ":${it.years}" else "") },
        )
        fun evaluateOpportunity(): ProactiveOutcome = ProactiveDecision.opportunity(
            now = now,
            relationship = relationship,
            config = config,
            busy = session.busy.value,
            zone = zone(),
            situation = situation,
            previous = previousSituation,
            lastOpportunityKey = state.lastOpportunityKey,
            silentCountToday = state.silentCount,
            handledMakeUpMoodAt = state.handledMakeUpMoodAt,
            occasions = occasions,
            userTyping = session.userDrafting.value,
        )

        var outcome = evaluateOpportunity()
        // 没有由头时，让回音看一眼：手头的事是不是已经做完/变了。每天最多两次，
        // 改完之后这次「活动变化」就会成为真正的开口机会。
        if (outcome.trigger == null && outcome.diagnosis.blocker == "no-trigger" &&
            situation != null && previousSituation?.date == situation.date && reviseDayPlan != null
        ) {
            val revised = try {
                reviseDayPlan.invoke(now, recent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                false
            }
            if (revised) {
                plan = dayPlan?.invoke(now)
                situation = snapshot(plan)
                outcome = evaluateOpportunity()
            }
        }
        val diagnosis = outcome.diagnosis
        val trigger = outcome.trigger
        run.diagnosis = diagnosis
        run.stage("rule", "trigger=${trigger?.reason ?: diagnosis.blocker ?: "none"}")

        if (trigger == null) {
            stateStore?.update { it.copy(situation = situation, retryAt = 0) }
            run.finish(
                ProactiveAction.SKIPPED,
                "no-send:${diagnosis.blocker ?: "no-trigger"}",
            )
            return
        }

        val key = diagnosis.opportunityKey ?: "opening:$now"
        run.stage("model", "compose")
        val answer = compose(
            trigger = trigger,
            relationship = relationship,
            current = current,
            evidence = evidenceOf(trigger),
            allowSilence = true,
            situationLine = situationLine(plan, now, current),
            recentContext = recent,
            conversationSignal = conversationSignal(now, relationship, session.busy.value),
            silentStreak = state.silentStreak,
        )
        run.stage("model", "answer=${answer.javaClass.simpleName}")
        when (answer) {
            is ProactiveAnswer.Silent -> {
                consumeSignal(trigger, today)
                markConsidered(
                    situation, key, now, silent = true,
                    consumeMakeUpMoodAt = if (trigger is ProactiveTrigger.MakeUp) relationship.moodAt else 0L,
                )
                ProactiveEvents.silent(experience, trigger, key, answer.reason, now, run.runId)
                run.finish(ProactiveAction.SILENT, "silent:${answer.reason}")
            }

            is ProactiveAnswer.Wait -> {
                // 让路也是「这次没开口」：不消耗机会、不推进处境基线，但要计入连续沉默；30 分钟后再看一次。
                markWait(now)
                ProactiveEvents.wait(experience, trigger, key, answer.reason, now, run.runId)
                run.finish(ProactiveAction.WAIT, "wait:${answer.reason}")
            }

            is ProactiveAnswer.Speak -> {
                if (!settings().relation.proactive) {
                    stateStore?.update { it.copy(situation = situation) }
                    run.finish(ProactiveAction.SKIPPED, "aborted:disabled")
                    return
                }
                val text = answer.text.trim()
                store.markProactive(
                    now = now,
                    topic = null,
                    habit = null,
                    clearGreeting = trigger is ProactiveTrigger.Greeting,
                    occasionOn = if (trigger is ProactiveTrigger.Occasion) today.toString() else "",
                )
                session.postAssistant(
                    text,
                    MessageSource.PROACTIVE,
                    experienceMeta = mapOf("trigger" to key, "runId" to run.runId),
                )
                run.chatAppended = true
                run.stage("chat", "appended")
                ProactiveEvents.opening(experience, trigger, key, text, now, run.runId)
                markConsidered(
                    situation, key, now, silent = false, spoke = true, said = text,
                    consumeMakeUpMoodAt = if (trigger is ProactiveTrigger.MakeUp) relationship.moodAt else 0L,
                )
                val shouldNotify = !uiVisible.value
                if (shouldNotify) {
                    run.notification = ProactiveNotificationStatus.PENDING
                    run.stage("notification", "pending")
                    try {
                        notify(text)
                        run.notification = ProactiveNotificationStatus.SHOWN
                        run.stage("notification", "shown")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        run.notification = ProactiveNotificationStatus.FAILED
                        run.stage("notification", "failed:${e.javaClass.simpleName}")
                    }
                }
                run.finish(
                    ProactiveAction.SPEAK,
                    when (run.notification) {
                        ProactiveNotificationStatus.SHOWN -> "sent+notified"
                        ProactiveNotificationStatus.FAILED -> "sent;notification-failed"
                        else -> "sent"
                    },
                    text = text,
                )
            }

            is ProactiveAnswer.Failed -> {
                // 失败不静默吞掉：事件流里带原因，聊天里也留一行可见结果。
                ProactiveEvents.failed(experience, trigger, key, answer.reason, now, run.runId)
                consumeSignal(trigger, today)
                markConsidered(
                    situation, key, now, silent = false,
                    consumeMakeUpMoodAt = if (trigger is ProactiveTrigger.MakeUp) relationship.moodAt else 0L,
                )
                reportFailure("这次没能主动开口：${answer.reason}。")
                run.finish(ProactiveAction.FAILED, "failed:${answer.reason}", answer.reason)
            }
        }
    }

    /**
     * 记住这次处境与机会。
     *
     * 沉默和让路都累计连续沉默；真正开口才归零。当天沉默次数只用于诊断，不参与开口上限。
     */
    private fun markConsidered(
        situation: ProactiveSituation?,
        key: String,
        now: Long,
        silent: Boolean,
        spoke: Boolean = false,
        said: String? = null,
        consumeMakeUpMoodAt: Long = 0,
    ) {
        val today = Dates.text(now, zone())
        stateStore?.update { current ->
            val next = when {
                silent -> current.afterSilence(today)
                spoke -> current.afterSpoke(said)
                else -> current
            }
            next.copy(
                situation = situation,
                lastOpportunityKey = key,
                lastOpportunityAt = now,
                retryAt = 0,
                handledMakeUpMoodAt = if (consumeMakeUpMoodAt > 0) consumeMakeUpMoodAt else current.handledMakeUpMoodAt,
            )
        }
    }

    /** WAIT 后 30 分钟再看一眼；这个时间会被用户的新消息往后顺延，同时计入连续沉默。 */
    private fun markWait(now: Long) {
        val today = Dates.text(now, zone())
        stateStore?.update {
            it.afterWait(today, now + ProactiveWakePlanner.WAIT_RECHECK_MS)
        }
    }

    /** 沉默等于这件事已经处理过：问候不用一直挂着，生日也不用同一天反复想。 */
    private suspend fun consumeSignal(trigger: ProactiveTrigger, today: java.time.LocalDate) {
        when (trigger) {
            is ProactiveTrigger.Greeting -> store.clearGreeting()
            is ProactiveTrigger.Occasion -> store.markOccasion(today.toString())
            else -> Unit
        }
    }

    private fun situationLine(plan: DayPlan?, now: Long, current: RoleSettings): String {
        val moment = plan?.let { DayPlanText.now(it, now, CharacterTime.zone(current.life)) } ?: return ""
        val doing = moment.doing?.trim().orEmpty()
        return if (doing.isEmpty()) "（${moment.part.label}）" else "（${moment.part.label}）$doing"
    }

    /**
     * 用户那边的状态：正在等回复、刚说过话。
     *
     * 只作为回音判断的材料，不在这里做硬性拦截——插不插话由回音自己决定。
     */
    private fun conversationSignal(now: Long, relationship: Relationship, busy: Boolean): String {
        val lines = buildList {
            if (session.userDrafting.value) {
                add("- 用户正在输入框里打字、草稿还没发出来，可能马上要说话。")
            }
            if (busy) add("- 用户刚发来消息，你这边还没回完；现在发会插在回复中间。")
            if (relationship.lastContactAt > 0) {
                val minutes = ((now - relationship.lastContactAt) / 60_000L).coerceAtLeast(0)
                if (minutes < ProactiveDecision.ACTIVE_CONVERSATION_MS / 60_000L) {
                    add("- 用户 ${minutes} 分钟前还在和你说话，对话可能还没结束。")
                }
            }
        }
        return lines.joinToString("\n")
    }

    /** 最近发生的事：只取真实事件，不把主动开口自己的记录再喂回去。 */
    private fun recentContext(): String {
        val log = experience ?: return ""
        val events = log.recent(12)
            .filter { it.channel != EventChannel.PROACTIVE && it.summary.isNotBlank() }
            .takeLast(5)
        if (events.isEmpty()) return ""
        return events.joinToString("\n") { "- ${it.summary.take(80)}" }
    }

    private suspend fun runOnce(run: RunSession, hooksOnly: Boolean = false) {
        val now = clock()
        val relationship = store.load()
        val current = settings()
        val config = current.relation
        // 到期的钩子：先扔掉过期的（对话原文只留三十天），再取该问的。
        val dueHooks = hooks?.let { registry ->
            registry.expire(now - HookStore.KEEP_MILLIS)
            registry.due(now)
        }.orEmpty()
        // 生日/纪念日：角色生日来自人设，你的生日来自你的档案，相识纪念日来自关系起始日。
        val today = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        val occasions = Occasions.today(
            today = today,
            herBirthday = current.persona.birthdayMonthDay(),
            myBirthday = Occasions.monthDayOf(myBirthday()),
            since = Occasions.localDateOf(relationship.since),
        )
        val outcome = ProactiveDecision.evaluate(
            now,
            relationship,
            config,
            session.busy.value,
            hooks = dueHooks,
            hooksOnly = hooksOnly,
            occasions = occasions,
        )
        val diagnosis = outcome.diagnosis
        run.diagnosis = diagnosis
        run.perception = ProactivePerception(
            now = now,
            timeZone = zone().id,
            localDate = Dates.text(now, zone()),
            busy = diagnosis.busy,
            uiVisible = uiVisible.value,
            relationshipTier = relationship.tier,
            interactions = relationship.interactions,
            lastContactAt = relationship.lastContactAt,
            previousContactAt = relationship.previousContactAt,
            lastProactiveAt = relationship.lastProactiveAt,
            mood = relationship.mood,
            moodAt = relationship.moodAt,
            openTopicCandidates = diagnosis.openTopicCandidates,
            habitCandidates = diagnosis.habitCandidates,
            dueHookIds = dueHooks.map { it.id },
        )
        val trigger = outcome.trigger ?: run {
            // 到期了却发不出去（免打扰、每天上限、太密了）：别让闹钟一直响。
            // 把它挪到下一个真能说出口的时刻，否则闹钟会在「现在」和「现在」之间空转。
            deferDueHooks(dueHooks, relationship, config, now)
            run.finish(ProactiveAction.DEFERRED, "no-send:${diagnosis.blocker ?: "no-trigger"}")
            return
        }
        // 角色能引用的证据：这条主动开口里出现的用户原话。
        val evidence = evidenceOf(trigger)
        val answer = compose(trigger, relationship, current, evidence, allowSilence = false)
        run.stage("model", "answer=${answer.javaClass.simpleName}")
        val text = when (answer) {
            is ProactiveAnswer.Speak -> answer.text
            is ProactiveAnswer.Silent -> {
                run.finish(ProactiveAction.SILENT, "silent:${answer.reason}")
                return
            }
            is ProactiveAnswer.Wait -> {
                run.finish(ProactiveAction.WAIT, "wait:${answer.reason}")
                return
            }
            is ProactiveAnswer.Failed -> {
                reportFailure("这次没能主动开口：${answer.reason}。")
                // 问不出来就记一次：同一件事追着不放会让人烦。
                (trigger as? ProactiveTrigger.Hook)?.let { hooks?.markAttempted(it.hook.id, now) }
                run.finish(ProactiveAction.FAILED, "failed:${answer.reason}", answer.reason)
                return
            }
        }
        // A task may have started while the model was composing; do not cut into it.
        if (session.busy.value) {
            deferDueHooks(dueHooks, relationship, config, now)
            run.finish(ProactiveAction.DEFERRED, "aborted:busy", text = text)
            return
        }
        if (!settings().relation.proactive) {
            run.finish(ProactiveAction.SKIPPED, "aborted:disabled", text = text)
            return
        }
        store.markProactive(
            now = now,
            topic = (trigger as? ProactiveTrigger.FollowUp)?.topic,
            habit = (trigger as? ProactiveTrigger.HabitMiss)?.habit,
            clearGreeting = trigger is ProactiveTrigger.Greeting,
            occasionOn = if (trigger is ProactiveTrigger.Occasion) today.toString() else "",
        )
        session.postAssistant(
            text,
            if (trigger is ProactiveTrigger.FollowUp || trigger is ProactiveTrigger.Hook) {
                MessageSource.FOLLOW_UP
            } else {
                MessageSource.PROACTIVE
            },
            experienceMeta = mapOf(
                "trigger" to (diagnosis.opportunityKey ?: trigger.reason),
                "runId" to run.runId,
            ),
        )
        // 兑现过了：这笔账结了，不用再问第二次。
        (trigger as? ProactiveTrigger.Hook)?.let { hooks?.markDone(it.hook.id) }
        // 和情境机会那条路保持一致：真正开口了就清零连续沉默，并取消等待中的复查。
        stateStore?.update { it.afterSpoke(text) }
        run.chatAppended = true
        run.stage("chat", "appended")
        val shouldNotify = !uiVisible.value
        if (shouldNotify) {
            run.notification = ProactiveNotificationStatus.PENDING
            run.stage("notification", "pending")
            try {
                notify(text)
                run.notification = ProactiveNotificationStatus.SHOWN
                run.stage("notification", "shown")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                run.notification = ProactiveNotificationStatus.FAILED
                run.stage("notification", "failed:${e.javaClass.simpleName}")
            }
        }
        run.finish(
            ProactiveAction.SPEAK,
            when (run.notification) {
                ProactiveNotificationStatus.SHOWN -> "sent+notified"
                ProactiveNotificationStatus.FAILED -> "sent;notification-failed"
                else -> "sent"
            },
            text = text,
        )
    }

    /**
     * 到期了却没问出去：把它们挪到下一个真能说出口的时刻。
     *
     * 不挪的话闹钟会一直定在「现在」：响一次、问不出去、再定在「现在」——
     * 一晚上能响几百次，既费电又吵。这一挪，下次闹钟就定在真能问的时候。
     */
    private fun deferDueHooks(
        dueHooks: List<HookDue>,
        relationship: Relationship,
        config: RelationSettings,
        now: Long,
    ) {
        val registry = hooks ?: return
        if (dueHooks.isEmpty()) return
        val next = ProactiveDecision.nextAllowedAt(now, relationship, config, promise = true) ?: return
        // 挪过去也不能比现在更早——那还是「马上」，还是空转。
        val at = maxOf(next, now + HookStore.RETRY_DELAY_MS)
        dueHooks.forEach { registry.defer(it.id, at) }
    }

    /**
     * 这条主动开口里能引用的证据：用户当时说过的原话。
     *
     * 引号里是用户自己的话——用户昨天去过哪儿、想做什么——照着原话问回来不是编造。
     * 所以引号里的「不许编造共同经历」那条，只在它确实出自这里时才放行；引号外照旧全查。
     */
    private data class Evidence(
        /** 用户当时说的原话。 */
        val quote: String,
        /** 原话前后那几句对话。 */
        val context: String,
    ) {
        /** 能被引用的全部片段。 */
        val parts: List<String> get() = listOfNotNull(quote.takeIf { it.isNotBlank() }, context.takeIf { it.isNotBlank() })
    }

    private fun evidenceOf(trigger: ProactiveTrigger): Evidence = when (trigger) {
        is ProactiveTrigger.Hook -> Evidence(trigger.hook.quote, hookContext(trigger.hook))
        is ProactiveTrigger.FollowUp -> Evidence(trigger.topic.text, "")
        is ProactiveTrigger.HabitMiss -> Evidence(trigger.habit.name, "")
        else -> Evidence("", "")
    }

    private suspend fun compose(
        trigger: ProactiveTrigger,
        relationship: Relationship,
        current: RoleSettings,
        evidence: Evidence,
        allowSilence: Boolean = false,
        situationLine: String = "",
        recentContext: String = "",
        conversationSignal: String = "",
        silentStreak: Int = 0,
    ): ProactiveAnswer {
        val config = current.relation
        // 情境机会没有兜底台词：模型给不出来就不说；钩子兑现仍可用带原话的兜底。
        val fallback = if (allowSilence) null else RelationshipPrompt.fallback(trigger, config).takeIf { it.isNotBlank() }
        val chat = current.runtime.chat()
        if (!chat.available) {
            return fallback?.let { ProactiveAnswer.Speak(it) } ?: ProactiveAnswer.Failed("模型未配置")
        }
        return try {
            val client = llm.create(current.runtime.chatModel(ModelRole.CHAT))
            val prompt = if (trigger is ProactiveTrigger.Hook) {
                HookPrompt.opening(
                    hook = trigger.hook,
                    context = evidence.context,
                    address = relationship.address,
                    name = current.persona.nameOr(appName),
                    neutral = config.neutralTone,
                    now = clock(),
                )
            } else {
                RelationshipPrompt.opening(
                    relationship,
                    config,
                    trigger,
                    name = current.persona.nameOr(appName),
                    now = clock(),
                    life = current.life,
                    canSendImage = sendImage != null,
                    allowSilence = allowSilence,
                    situationLine = situationLine,
                    recentContext = recentContext,
                    conversationSignal = conversationSignal,
                    silentStreak = silentStreak,
                    saidRecently = stateStore?.read()?.recentSaid.orEmpty(),
                )
            }
            val response = withTimeout(COMPOSE_TIMEOUT_MS) {
                client.complete(
                    ChatRequest(
                        listOf(ChatMessage.system(prompt)),
                        tools = companionTools(),
                    ),
                )
            }
            // 没有工具调用的纯文字回答：可能直接就是「这次不说」。
            if (allowSilence && response.toolCalls.isEmpty()) {
                return answerFrom(response.text, allowSilence, evidence, null)
            }
            // 角色可能在这一轮里顺带发一张图或一条动态：执行掉，把结果回灌，再让角色补一句嘴上说的话。
            val said = if (response.toolCalls.isEmpty()) {
                response.text
            } else {
                val results = runCompanionTools(response.toolCalls)
                val follow = withTimeout(COMPOSE_TIMEOUT_MS) {
                    client.complete(
                        ChatRequest(
                            listOf(
                                ChatMessage.system(prompt),
                                ChatMessage.assistant(response.text.ifBlank { "（我先把东西发出去）" }),
                            ) + results,
                            // 这一轮不再递工具：角色已经做完了，再给一次可能重复发。
                            tools = emptyList(),
                        ),
                    )
                }
                follow.text
            }
            answerFrom(said, allowSilence, evidence, fallback)
        } catch (e: TimeoutCancellationException) {
            log("proactive: compose timed out")
            fallback?.let { ProactiveAnswer.Speak(it) } ?: ProactiveAnswer.Failed("生成超时")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("proactive: compose failed (${e.javaClass.simpleName})")
            fallback?.let { ProactiveAnswer.Speak(it) } ?: ProactiveAnswer.Failed("生成失败（${e.javaClass.simpleName}）")
        }
    }

    /** 把模型的一行输出变成可说/沉默/失败；情境机会必须带得出理由，不会拿兜底顶上。 */
    private fun answerFrom(
        raw: String,
        allowSilence: Boolean,
        evidence: Evidence,
        fallback: String?,
    ): ProactiveAnswer {
        if (allowSilence) {
            return when (val parsed = ProactiveReply.parse(raw)) {
                is ProactiveAnswer.Silent -> parsed
                is ProactiveAnswer.Wait -> parsed
                is ProactiveAnswer.Speak -> {
                    val text = parsed.text.trim()
                    if (text.isEmpty()) {
                        ProactiveAnswer.Failed("生成内容为空")
                    } else {
                        val rejected = ProactiveGuard.checkHookText(text, evidence.parts)
                        if (rejected != null) {
                            ProactiveAnswer.Failed(ProactiveGuard.reason(rejected))
                        } else {
                            ProactiveAnswer.Speak(text)
                        }
                    }
                }
                is ProactiveAnswer.Failed -> parsed
            }
        }
        val text = raw.trim().takeIf {
            it.isNotEmpty() && ProactiveGuard.checkHookText(it, evidence.parts) == null
        }
        return text?.let { ProactiveAnswer.Speak(it) }
            ?: fallback?.let { ProactiveAnswer.Speak(it) }
            ?: ProactiveAnswer.Failed("内容没通过检查")
    }

    /** 主动开口时角色能用的「身体」：发图与发动态。设备给不了就不给。 */
    private fun companionTools(): List<dev.lily.api.ToolSpec> = buildList {
        if (sendImage != null) {
            add(
                dev.lily.api.ToolSpec(
                    dev.lily.agent.AgentTools.SEND_IMAGE,
                    "生成并发出一张图，让用户看到你此刻的样子或你眼前的东西。",
                    dev.lily.agent.AgentTools.specs
                        .first { it.name == dev.lily.agent.AgentTools.SEND_IMAGE }.parameters,
                ),
            )
        }
        if (postDynamic != null) {
            add(
                dev.lily.api.ToolSpec(
                    dev.lily.agent.AgentTools.POST_DYNAMIC,
                    "发一条动态到「动态」页，写你今天做了什么、看到了什么、心情如何。",
                    dev.lily.agent.AgentTools.specs
                        .first { it.name == dev.lily.agent.AgentTools.POST_DYNAMIC }.parameters,
                ),
            )
        }
        if (phoneTask != null) {
            add(
                dev.lily.api.ToolSpec(
                    dev.lily.agent.AgentTools.PHONE_TASK,
                    "在用户手机上替他完成一件该做的事（跑一个技能或一段操作）。" +
                        "只在到点、确实该动手时用；用户正在用手机、或在做别的事时不要抢屏。",
                    dev.lily.agent.AgentTools.specs
                        .first { it.name == dev.lily.agent.AgentTools.PHONE_TASK }.parameters,
                ),
            )
        }
    }

    /**
     * 执行角色主动开口时点的工具。
     *
     * @return 给模型看的 tool 消息：每条工具调用一条，让模型知道到底成没成。
     */
    private suspend fun runCompanionTools(calls: List<dev.lily.api.ToolCall>): List<dev.lily.api.ChatMessage> {
        // 一次主动开口里，同一项能力只做一次：角色可以发图又发动态，但不能一口气发五张图。
        val used = HashSet<String>()
        return calls.mapNotNull { call ->
            val outcome = try {
                when (call.name) {
                    dev.lily.agent.AgentTools.SEND_IMAGE -> {
                        if (!used.add(call.name)) "这一轮已经发过一张了。"
                        else {
                            val args = parseArgs(call.argumentsJson)
                            val description = args["description"].orEmpty().trim()
                            val selfie = when (args["selfie"]?.trim()?.lowercase()) {
                                "true" -> true
                                "false" -> false
                                else -> null
                            }
                            sendImage?.invoke(description, selfie) ?: "这台设备发不了图。"
                        }
                    }
                    dev.lily.agent.AgentTools.POST_DYNAMIC -> {
                        if (!used.add(call.name)) "这一轮已经发过一条了。"
                        else {
                            val args = parseArgs(call.argumentsJson)
                            val text = args["text"].orEmpty().trim()
                            val kind = args["photo_kind"].orEmpty().trim()
                            val description = args["photo_description"].orEmpty().trim()
                            if (text.isEmpty()) {
                                "要发的内容是空的，没发出去。"
                            } else {
                                val photo = if (kind.isEmpty() && description.isEmpty()) {
                                    null
                                } else {
                                    dev.lily.agent.DynamicPhoto(kind, description)
                                }
                                postDynamic?.invoke(text, photo) ?: "这台设备发不了动态。"
                            }
                        }
                    }
                    dev.lily.agent.AgentTools.PHONE_TASK -> {
                        if (!used.add(call.name)) "这一轮已经跑过一件了。"
                        else {
                            val args = parseArgs(call.argumentsJson)
                            val goal = args["goal"].orEmpty().trim()
                            if (goal.isEmpty()) {
                                "要做什么是空的，没动手。"
                            } else {
                                val run = phoneTask
                                if (run == null) {
                                    "这台设备现在没法操作手机。"
                                } else {
                                    val skill = args["skill"]?.trim()?.takeIf { it.isNotEmpty() }
                                    val done = run(goal, skill)
                                    if (done.success) {
                                        "做完了：" + done.summary
                                    } else {
                                        "没做成：" + done.summary
                                    }
                                }
                            }
                        }
                    }
                    else -> return@mapNotNull null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("proactive: tool ${call.name} failed (${e.javaClass.simpleName})")
                "这次没能发出去。"
            }
            log("proactive: ${call.name} -> $outcome")
            dev.lily.api.ChatMessage.tool(call.id, outcome)
        }
    }

    /** 工具参数：只取字符串值，其余按空处理。 */
    private fun parseArgs(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val obj = kotlinx.serialization.json.Json.parseToJsonElement(raw) as? kotlinx.serialization.json.JsonObject
                ?: return emptyMap()
            obj.mapValues { (_, v) ->
                (v as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
            }
        }.getOrDefault(emptyMap())
    }

    companion object {
        private const val TAG = "Lily"
        private const val COMPOSE_TIMEOUT_MS = 8_000L
    }
}
