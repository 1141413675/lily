package dev.lily.app.relationship

import android.util.Log
import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ModelRole
import dev.lily.app.MessageSource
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
import java.io.File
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
    /** 每次检查的结论落在这里（`<files>/proactive/last-decision.json`），logcat 被系统日志淹没时也能事后看。 */
    private val decisionFile: File? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 用户生日（`yyyy-MM-dd`）；空串表示没填，生日当天就不动作。 */
    private val myBirthday: () -> String = { "" },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
    /** 主动开口时顺带发一张图；null 表示这台设备发不了。 */
    private val sendImage: (suspend (description: String, selfie: Boolean?) -> String)? = null,
    /** 主动开口时顺带发一条动态；null 表示这台设备发不了。配图由她在同一次调用里决定。 */
    private val postDynamic: (suspend (text: String, photo: dev.lily.agent.DynamicPhoto?) -> String)? = null,
    /** 这个角色的钩子登记簿；null 表示这个角色不记钩子。 */
    private val hooks: HookStore? = null,
    /** 兑现钩子时回头重读当时那几句对话。 */
    private val hookContext: (HookDue) -> String = { "" },
) {
    private val running = AtomicBoolean(false)

    /** Called by the periodic alarm and by the relationship screen's "现在检查一次". */
    fun check() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                runOnce()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("proactive: skipped (${e.javaClass.simpleName})")
            } finally {
                running.set(false)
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
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                runOnce(hooksOnly = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("hook: skipped (${e.javaClass.simpleName})")
            } finally {
                running.set(false)
                onDone()
            }
        }
    }

    private suspend fun runOnce(hooksOnly: Boolean = false) {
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
        val trigger = outcome.trigger ?: run {
            record(diagnosis, "no-send:${diagnosis.blocker ?: "no-trigger"}")
            // 到期了却发不出去（免打扰、每天上限、太密了）：别让闹钟一直响。
            // 把它挪到下一个真能说出口的时刻，否则闹钟会在「现在」和「现在」之间空转。
            deferDueHooks(dueHooks, relationship, config, now)
            return
        }
        // 角色能引用的证据：这条主动开口里出现的用户原话。
        val evidence = evidenceOf(trigger)
        val text = compose(trigger, relationship, current, evidence)
        val rejected = ProactiveGuard.checkHookText(text, evidence.parts)
        rejected?.let { rule ->
            record(diagnosis, "rejected:$rule", text)
            // 问不出来就记一次：同一件事追着不放会让人烦。
            (trigger as? ProactiveTrigger.Hook)?.let { hooks?.markAttempted(it.hook.id, now) }
            return
        }
        // A task may have started while the model was composing; do not cut into it.
        if (session.busy.value) {
            record(diagnosis, "aborted:busy", text)
            deferDueHooks(dueHooks, relationship, config, now)
            return
        }
        if (!settings().relation.proactive) {
            record(diagnosis, "aborted:disabled")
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
        )
        // 兑现过了：这笔账结了，不用再问第二次。
        (trigger as? ProactiveTrigger.Hook)?.let { hooks?.markDone(it.hook.id) }
        val notified = !uiVisible.value
        if (notified) notify(text)
        record(diagnosis, if (notified) "sent+notified" else "sent", text)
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

    /** 一行固定前缀的日志 + 同内容落盘；两条通道都失败也不影响主动开口本身。 */
    private fun record(diagnosis: ProactiveDiagnosis, conclusion: String, text: String? = null) {
        val json = buildString {
            append('{')
            append("\"now\":").append(diagnosis.now)
            append(",\"localTime\":\"").append(diagnosis.localTime).append('"')
            append(",\"proactiveEnabled\":").append(diagnosis.proactiveEnabled)
            append(",\"busy\":").append(diagnosis.busy)
            append(",\"quietHours\":").append(diagnosis.quietHours)
            append(",\"quietStart\":\"").append(diagnosis.quietStart).append('"')
            append(",\"quietEnd\":\"").append(diagnosis.quietEnd).append('"')
            append(",\"dailyCapReached\":").append(diagnosis.dailyCapReached)
            append(",\"proactiveCount\":").append(diagnosis.proactiveCount)
            append(",\"maxPerDay\":").append(diagnosis.maxPerDay)
            append(",\"gapBlocked\":").append(diagnosis.gapBlocked)
            append(",\"gapRemainingMs\":").append(diagnosis.gapRemainingMs)
            append(",\"minGapHours\":").append(diagnosis.minGapHours)
            append(",\"lastProactiveAt\":").append(diagnosis.lastProactiveAt)
            append(",\"lastContactAt\":").append(diagnosis.lastContactAt)
            append(",\"hoursSinceContact\":").append(diagnosis.hoursSinceContact ?: "null")
            append(",\"absenceHours\":").append(diagnosis.absenceHours)
            append(",\"absenceEligible\":").append(diagnosis.absenceEligible)
            append(",\"pendingGreetingReady\":").append(diagnosis.pendingGreetingReady)
            append(",\"openTopicCandidates\":").append(diagnosis.openTopicCandidates)
            append(",\"habitCandidates\":").append(diagnosis.habitCandidates)
            append(",\"hookCandidates\":").append(diagnosis.hookCandidates)
            append(",\"blocker\":").append(diagnosis.blocker?.let { "\"$it\"" } ?: "null")
            append(",\"trigger\":").append(diagnosis.trigger?.let { "\"${it.escape()}\"" } ?: "null")
            append(",\"conclusion\":\"").append(conclusion).append('"')
            if (text != null) append(",\"text\":\"").append(text.escape()).append('"')
            append('}')
        }
        log("PROACTIVE_DECISION $json")
        val file = decisionFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json)
        }
    }

    private fun String.escape(): String =
        replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "")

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
    ): String {
        val config = current.relation
        val fallback = RelationshipPrompt.fallback(trigger, config)
        val chat = current.runtime.chat()
        if (!chat.available) return fallback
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
            // 引号里是用户的原话，守卫对它网开一面：用户说自己昨天去过哪儿，不算角色编。
            said.trim().takeIf { ProactiveGuard.checkHookText(it, evidence.parts) == null } ?: fallback
        } catch (e: TimeoutCancellationException) {
            log("proactive: compose timed out")
            fallback
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("proactive: compose failed (${e.javaClass.simpleName})")
            fallback
        }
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
