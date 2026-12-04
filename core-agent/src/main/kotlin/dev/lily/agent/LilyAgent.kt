package dev.lily.agent

import dev.lily.api.ToolProvider
import dev.lily.api.ToolSpec
import dev.lily.api.Agent
import dev.lily.api.AgentConfig
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ChatResponse
import dev.lily.api.ChatRole
import dev.lily.api.ChatStreamEvent
import dev.lily.api.ContentPart
import dev.lily.api.Device
import dev.lily.api.LlmClient
import dev.lily.api.LlmException
import dev.lily.api.MemoryStore
import dev.lily.api.Note
import dev.lily.api.Observation
import dev.lily.api.ReminderScheduler
import dev.lily.api.SafetyAudit
import dev.lily.api.SafetyBlock
import dev.lily.api.Sentinel
import dev.lily.api.Skill
import dev.lily.api.SkillChannel
import dev.lily.api.SkillRepository
import dev.lily.api.StopSignal
import dev.lily.api.UserChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

/**
 * The Lily agent: chat turns with memory and phone tools ([handle]), and phone tasks run by
 * the operator loop or a skill flow ([runPhoneTask]). See docs/ARCHITECTURE.md.
 *
 * Conversation history is kept in memory, bounded to the last [HISTORY_LIMIT] user/assistant messages.
 */
class LilyAgent(
    private val chat: LlmClient,
    operator: LlmClient,
    device: Device,
    private val memory: MemoryStore,
    private val skills: SkillRepository,
    sentinel: Sentinel,
    users: UserChannel,
    private val reminders: ReminderScheduler,
    private val config: AgentConfig = AgentConfig(),
    private val persona: String = Prompts.DEFAULT_PERSONA,
    /** Persona context that changes without rebuilding the agent: relationship state and its boundaries. */
    private val contextNotes: () -> String = { "" },
    /**
     * 她自己的作息与今天安排：每轮注入一小节。
     *
     * 生成不出来时必须返回空串——宁可这一轮不知道，也不要塞一份默认日程。
     */
    private val lifeContext: suspend () -> String = { "" },
    /** Local audit of hard refusals and confirmation decisions. */
    private val safetyAudit: SafetyAudit = SafetyAudit.NONE,
    /** Refusal ledger and the hourly retry cap; the agent only asks whether a retry is allowed. */
    private val refusal: RefusalSink = RefusalSink.NONE,
    private val clock: () -> Long = System::currentTimeMillis,
    /** 角色的时区：聊天里的时间按角色的所在地算，不跟设备时区。 */
    private val zone: () -> java.time.ZoneId = { java.time.ZoneId.systemDefault() },
    /** 上一次用户开口的时间（本机本地时钟）；用于每轮注入「距上次互动多久」。 */
    private val lastInteraction: () -> Long? = { null },
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
    /** Extra tools such as MCP servers; their names must not shadow the built-in ones. */
    private val externalTools: ToolProvider? = null,
    /** 生成并发出一张图；null 表示这台设备发不了图。 */
    private val sendImage: (suspend (description: String, selfie: Boolean?) -> String)? = null,
    /** 发一条动态；null 表示这台设备发不了动态。 */
    private val postDynamic: (suspend (text: String, photo: DynamicPhoto?) -> String)? = null,
    /** 看动态页；null 表示这台设备没有动态。 */
    private val feedRead: (suspend (limit: Int) -> String)? = null,
    /** 给动态点赞；null 表示这台设备没有动态。 */
    private val feedLike: (suspend (postId: String) -> String)? = null,
    /** 在动态下评论；null 表示这台设备没有动态。 */
    private val feedComment: (suspend (postId: String, text: String) -> String)? = null,
    /** 回复动态下的评论；null 表示这台设备没有动态。 */
    private val feedReply: (suspend (postId: String, commentId: String, text: String) -> String)? = null,
    /**
     * 记下一件以后要回头问的事；null 表示这台设备没有登记簿（工具不会出现在清单里）。
     */
    private val noteFollowUp: (suspend (FollowUpNote) -> String)? = null,
    /** 查健康数据；null 表示这台设备没接健康数据，工具不会出现在清单里。 */
    private val healthQuery: (suspend (metric: String, date: String?) -> String)? = null,
    /** 查日程；null 表示没授权读日历。 */
    private val calendarQuery: (suspend (scope: String) -> String)? = null,
    /** 控制音乐播放；null 表示这台设备不能控制。 */
    private val mediaControl: (suspend (action: String) -> String)? = null,
    /** 点歌：搜到并播。null 表示这台设备不能点歌。 */
    private val playSong: (suspend (query: String) -> String)? = null,
    /** 搜歌但不播。 */
    private val searchSong: (suspend (query: String) -> String)? = null,
    /** 联网搜索；null 表示当前厂商包没接这一项。 */
    private val webSearch: (suspend (query: String) -> String)? = null,
    /** 读一个网页链接；null 表示当前厂商包没接这一项。 */
    private val readUrl: (suspend (url: String) -> String)? = null,
    /**
     * 每轮注入的健康小节。
     *
     * 角色要能「主动关心」，光有工具不够——角色得先看见今天的数据。
     * 没有数据时返回空串，这一轮就当没这回事。
     */
    private val healthContext: suspend () -> String = { "" },
    /**
     * 少样本示例：角色自己说过的话。
     *
     * 放在**会话开始时选定**，不每轮变——一变前缀缓存就废，语气也跟着漂。
     */
    private val styleSamples: List<StyleSample> = emptyList(),
    /**
     * 每轮注入的日程小节。
     *
     * 角色得先看见日程才能主动关心（「你待会儿有会，别忘了」），
     * 所以这跟健康数据一样是每轮注入，不是等被问才查。
     */
    private val scheduleContext: suspend () -> String = { "" },
    /**
     * 把这一轮收进少样本候选池。
     *
     * 采集失败不能影响对话——它只是个可选的增强。
     */
    private val styleSampleCollector: (suspend (String, String) -> Unit)? = null,
    /**
     * 每轮注入的「现在在放什么歌」。
     *
     * 只在真的在放的时候才有内容；角色该不该提由提示词里的规矩管。
     */
    private val nowPlayingContext: suspend () -> String = { "" },
    /**
     * 同一会话固定的缓存路由键。
     *
     * 长人设、长记忆都在前缀里，键稳定才能反复命中同一台缓存；
     * 不支持缓存键的厂商会由能力表忽略它。
     */
    private val cacheKey: String = "",
) : Agent {
    private val loop = OperatorLoop(operator, device, sentinel, users, config, safetyAudit)
    private val flows = FlowRunner(loop, users)
    private val historyLock = Mutex()
    private val history = ArrayDeque<ChatMessage>()
    /** 被裁剪出窗口的更早对话，压成一段滚动摘要；受 [historyLock] 保护，不额外调用模型。 */
    private val earlier = StringBuilder()

    override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
        val taskId = idFactory()
        val emit: (AgentEvent) -> Unit = listener::onEvent
        // Hard refusal before the model or any tool runs.
        PaymentSafety.instruction(userMessage)?.let { hit ->
            safetyAudit.blocked(SafetyBlock("chat", userMessage, hit.rule, hit.matched))
            emit(AgentEvent.Reply(taskId, PaymentSafety.REFUSAL))
            return
        }
        // Content hard lines share one word list with the refusal fallback; no retry, told plainly.
        ContentSafety.classify(userMessage)?.let { category ->
            refusal.refused(category, userMessage)
            emit(AgentEvent.Reply(taskId, category.reply))
            return
        }
        // 没有方法词、但明确在说「不想活了」的时候，多接住一句。
        val care = CareSignal.detected(userMessage)
        val tools = ChatTools(
            memory = memory,
            skills = skills,
            clock = clock,
            reminders = reminders,
            external = externalTools,
            phoneTasks = config.phoneTasks,
            sendImage = sendImage,
            postDynamic = postDynamic,
            feedRead = feedRead,
            feedLike = feedLike,
            feedComment = feedComment,
            feedReply = feedReply,
            healthQuery = healthQuery,
            calendarQuery = calendarQuery,
            mediaControl = mediaControl,
            playSong = playSong,
            searchSong = searchSong,
            webSearch = webSearch,
            readUrl = readUrl,
            noteFollowUp = noteFollowUp,
            currentUser = userMessage,
            phoneTask = { goal, skill -> runPhoneTask(goal, skill, listener, stop) },
        )
        try {
            val builtIn = builtInSpecs()
            val toolSpecs = builtIn + externalSpecs()
            // 历史与滚动摘要一起取，保证同一轮看到的窗口一致。
            val (past, earlierSummary) = historyLock.withLock { history.toList() to earlier.toString() }
            val system = ChatMessage.system(
                systemPrompt(
                    userMessage,
                    hasExternalTools = toolSpecs.size > builtIn.size,
                    earlier = earlierSummary,
                    care = care,
                ),
            )
            // 少样本在最前面：它们就是「角色平时怎么说话」的示范，
            // 放在真实历史之前，模型才会先照着示例的语气起头。
            val examples = if (styleSamples.isEmpty()) {
                emptyList()
            } else {
                styleSamples.flatMap { it.toMessages() }
            }
            // 作用域坐标只进这一轮的请求：统一前缀到 user content，Anthropic 也不会多出 system 角色；
            // 历史里存的仍是原话（remember(userMessage, …)），界面也不显示这一行。
            val marker = LocalTimeContext.marker(clock(), zone())
            val turn = mutableListOf(ChatMessage.user("$marker\n$userMessage"))
            var lastText: String? = null
            var finalText: String? = null
            for (round in 0..MAX_TOOL_ROUNDS) {
                val offerTools = round < MAX_TOOL_ROUNDS
                // 用目录里的真实上下文窗口裁剪历史，而不是只靠固定条数。
                // 没拿到真实窗口（离线/未配置 Key）时保持原样，不猜一个数字。
                val fixed = listOf(system) + examples + turn
                val visiblePast = fitToContext(past, fixed)
                val response = streamRound(
                    ChatRequest(
                        listOf(system) + examples + visiblePast + turn,
                        tools = if (offerTools) toolSpecs else emptyList(),
                        thinking = config.chatThinking,
                        imageDetail = config.chatImageDetail,
                        cacheKey = cacheKey,
                    ),
                    taskId,
                    listener,
                )
                val text = response.text.trim()
                if (response.toolCalls.isEmpty() || !offerTools) {
                    finalText = text.ifEmpty { if (response.toolCalls.isNotEmpty()) Prompts.TOOL_ROUNDS_EXCEEDED else "" }
                    break
                }
                if (text.isNotEmpty()) {
                    emit(AgentEvent.Reply(taskId, text))
                    lastText = text
                }
                turn += ChatMessage(ChatRole.ASSISTANT, listOf(ContentPart.Text(response.text)), toolCalls = response.toolCalls)
                for (call in response.toolCalls) {
                    turn += ChatMessage.tool(call.id, tools.execute(call, taskId, emit))
                }
                if (stop.stopped) break
            }
            val answer = finalText?.takeIf { it.isNotEmpty() }?.let { text ->
                guardReply(text, taskId, system, past, turn, emit)
            }?.let { withCare(it, care) }
            if (!answer.isNullOrEmpty()) emit(AgentEvent.Reply(taskId, answer))
            val finalReply = answer?.takeIf { it.isNotEmpty() } ?: lastText
            remember(userMessage, finalReply)
            // 收进候选池，供下个会话挑少样本用。
            if (!finalReply.isNullOrBlank()) {
                quietly("") { styleSampleCollector?.invoke(userMessage, finalReply) }
            }
        } catch (e: LlmException) {
            emit(AgentEvent.Failed(taskId, Prompts.llmFailed(e)))
        }
    }

    override suspend fun runPhoneTask(goal: String, skillName: String?, listener: AgentListener, stop: StopSignal): AgentEvent.PhoneTaskFinished {
        val taskId = idFactory()
        // A skill, flow or debug entry can bypass chat; refuse the goal here too.
        PaymentSafety.instruction(goal)?.let { hit ->
            safetyAudit.blocked(SafetyBlock("task", goal, hit.rule, hit.matched))
            listener.onEvent(AgentEvent.Failed(taskId, PaymentSafety.REFUSAL))
            return AgentEvent.PhoneTaskFinished(taskId, false, PaymentSafety.REFUSAL, 0).also(listener::onEvent)
        }
        fun finish(success: Boolean, summary: String, steps: Int) =
            AgentEvent.PhoneTaskFinished(taskId, success, summary, steps).also(listener::onEvent)

        val wanted = skillName?.trim()?.takeIf { it.isNotEmpty() }
        val skill = wanted?.let { quietly(null) { skills.get(it) } }
        if (skill?.channel == SkillChannel.CHAT) return finish(false, "${Prompts.CHAT_SKILL_PHONE_REFUSED}：${skill.name}", 0)
        if (skill != null) listener.onEvent(AgentEvent.SkillChosen(taskId, skill.name))
        listener.onEvent(AgentEvent.PhoneTaskStarted(taskId, goal, skill?.name))
        if (wanted != null && skill == null) return finish(false, "${Prompts.SKILL_NOT_FOUND}：$wanted", 0)

        val task = TaskRun(taskId, goal, skill, listener, stop)
        val outcome = try {
            task.references = references(skill)
            task.howto = howto(goal, skill)
            val flow = skill?.flow
            if (flow != null && flow.steps.isNotEmpty()) flows.run(task, flow) else loop.run(task)
        } catch (e: CancellationException) {
            throw e
        } catch (e: LlmException) {
            val message = Prompts.operatorLlmFailed(e)
            listener.onEvent(AgentEvent.Failed(taskId, message))
            LoopOutcome(false, message)
        } catch (e: Exception) {
            // e.g. the accessibility service is not connected: device.observe() throws.
            val message = e.message?.takeIf { it.isNotBlank() } ?: Prompts.UNEXPECTED_ERROR
            listener.onEvent(AgentEvent.Failed(taskId, message))
            LoopOutcome(false, message)
        }
        if (outcome.success && config.learnFromSuccess) quietly(Unit) { learn(task) }
        return finish(outcome.success, outcome.summary, task.steps)
    }

    private fun builtInSpecs(): List<ToolSpec> = AgentTools.specs.filter { spec ->
        when (spec.name) {
            AgentTools.PHONE_TASK -> config.phoneTasks
            // 这两项是「角色的身体」：设备给不了就不出现在清单里，角色也就不会假装能做。
            AgentTools.SEND_IMAGE -> sendImage != null
            AgentTools.POST_DYNAMIC -> postDynamic != null
            // 动态页也是「她的身体」：没有动态数据就不给这些工具，她也就不会假装看得到。
            AgentTools.FEED_READ,
            AgentTools.FEED_LIKE,
            AgentTools.FEED_COMMENT,
            AgentTools.FEED_REPLY -> feedRead != null && feedLike != null && feedComment != null && feedReply != null
            // 没有登记簿就不提这个工具，角色也就不会假装能记住事。
            AgentTools.NOTE_FOLLOWUP -> noteFollowUp != null
            // 没接健康数据就不出现在清单里，角色也就不会假装读得到。
            AgentTools.HEALTH_QUERY -> healthQuery != null
            AgentTools.CALENDAR_QUERY -> calendarQuery != null
            AgentTools.MEDIA_CONTROL -> mediaControl != null || playSong != null
            // 厂商包没接这一项就不出现，别让角色假装查得到网上的事。
            AgentTools.WEB_SEARCH -> webSearch != null
            AgentTools.READ_URL -> readUrl != null
            else -> true
        }
    }

    /** External tools that do not clash with built-in names; a failing provider simply offers nothing. */
    private suspend fun externalSpecs(): List<ToolSpec> {
        val provider = externalTools ?: return emptyList()
        val builtIn = AgentTools.specs.map { it.name }.toSet()
        return try {
            provider.specs().filter { it.name !in builtIn }.distinctBy { it.name }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    /**
     * 系统提示分两段：前段逐字符稳定（人设、工具说明、技能、长期规则），
     * 后段是本轮易变内容（关系状态、当前时间、更早对话摘要、记忆命中）。
     * 方舟按前缀做上下文缓存，固定内容必须放在最前面且顺序不变，否则每轮都全价重算。
     */
    /**
     * 情绪风险的那一轮：模型没有给出求助资源时，补一句确定存在的出口。
     * 只在用户确实说了「不想活」一类的话时发生，普通对话不受影响。
     */
    private fun withCare(reply: String, care: Boolean): String {
        if (!care || reply.isBlank() || CareSignal.hasResource(reply)) return reply
        return reply.trimEnd() + "\n\n" + CareSignal.RESOURCE
    }

    private suspend fun systemPrompt(
        userMessage: String,
        hasExternalTools: Boolean = false,
        earlier: String = "",
        care: Boolean = false,
    ): String = buildString {
        // —— 稳定段 ——
        append(persona.trim())
        if (hasExternalTools) append("\n").append(Prompts.EXTERNAL_TOOLS_HINT)
        val list = quietly(emptyList()) { skills.list() }
        if (config.phoneTasks) {
            append("\n\n").append(Prompts.SKILLS_HEADER).append('\n')
            val phoneSkills = list.filter { it.channel != SkillChannel.CHAT }
            if (phoneSkills.isEmpty()) append(Prompts.NO_SKILLS)
            else phoneSkills.forEach { append("- ").append(it.name).append(": ").append(it.description).append('\n') }
        }
        val chatSkills = list.filter { it.channel == SkillChannel.CHAT }
        if (chatSkills.isNotEmpty()) {
            append("\n\n").append(Prompts.CHAT_SKILLS_HEADER).append('\n').append(Prompts.CHAT_SKILLS_HINT)
            var remaining = MAX_CHAT_SKILLS_CHARS
            for (skill in chatSkills) {
                append("\n\n### ").append(skill.name).append("：").append(skill.description)
                if (remaining <= 0) continue
                val instructions = skill.instructions.take(MAX_CHAT_SKILL_CHARS).take(remaining)
                if (instructions.isNotEmpty()) append('\n').append(instructions)
                remaining -= instructions.length
                // References share the workflow budget so many notes cannot inflate the prompt.
                for (ref in skill.memoryRefs) {
                    if (remaining <= 0) break
                    val note = quietly(null) { memory.read(ref) } ?: continue
                    val text = NoteText.forPrompt(note).take(remaining)
                    append("\n\n").append(text)
                    remaining -= text.length
                }
            }
        }
        // Rules confirmed by the user (dream): only active, confident ones; nothing when there are none.
        val learned = quietly(emptyList()) { memory.list(RULE_FOLDER) }
            .filter { it.type == RULE_TYPE }
            .mapNotNull { note ->
                val extras = note.extraFrontmatter
                val statement = extras["statement"]?.toString()?.trim().orEmpty()
                val confidence = (extras["confidence"] as? Number)?.toDouble() ?: 0.0
                if (extras["status"]?.toString() == "active" && statement.isNotEmpty() && confidence >= MIN_RULE_CONFIDENCE) {
                    confidence to statement
                } else {
                    null
                }
            }
            .sortedByDescending { it.first }
            .take(MAX_RULES)
        if (learned.isNotEmpty()) {
            append("\n\n").append(Prompts.RULES_HEADER).append('\n').append(Prompts.RULES_HINT).append('\n')
            learned.forEach { append("- ").append(it.second).append('\n') }
        }

        // —— 易变段：以下内容每轮都可能不同，放在稳定段之后，不破坏前缀缓存 ——
        val context = quietly("") { contextNotes() }.trim()
        if (context.isNotEmpty()) append("\n\n").append(context)
        // 她今天给自己排的作息与时段：跟着时间走，和关系状态一样每轮重算。
        val life = quietly("") { lifeContext() }.trim()
        if (life.isNotEmpty()) append("\n\n").append(life)
        // 只在这一轮可能带着强烈痛苦时加：措辞只影响语气，不改变人设。
        if (care) append("\n\n").append(CareSignal.INSTRUCTION)
        // 日程小节：今天有什么事。时间统一放到系统提示最末尾，避免重复两处。
        val schedule = quietly("") { scheduleContext() }.trim()
        if (schedule.isNotEmpty()) append("\n\n").append(schedule)
        // 在听什么歌：只在真放着的时候才有内容。
        val nowPlaying = quietly("") { nowPlayingContext() }.trim()
        if (nowPlaying.isNotEmpty()) append("\n\n").append(nowPlaying)
        // 点歌的规矩跟着音乐能力一起给——角色得知道播的是试听片段。
        if (playSong != null || searchSong != null) {
            append("\n\n").append(Prompts.SONG_RULES)
        }
        // 健康小节紧跟时间：角色先知道「现在是几号」，再看「今天走了多少步」。
        val health = quietly("") { healthContext() }.trim()
        if (health.isNotEmpty()) {
            append("\n\n").append(health)
            append("\n\n").append(Prompts.HEALTH_RULES)
        }
        if (earlier.isNotBlank()) {
            append("\n\n").append(Prompts.EARLIER_HEADER).append('\n').append(earlier.trim())
        }
        val hits = quietly(emptyList()) { memory.search(userMessage, MEMORY_HITS) }
        if (hits.isNotEmpty()) {
            append("\n\n").append(Prompts.MEMORY_HEADER).append('\n')
            hits.forEach {
                val snippet = it.snippet.replace('\n', ' ').take(MEMORY_SNIPPET_CHARS)
                append("- ").append(it.title).append(" (").append(it.permalink).append("): ").append(snippet).append('\n')
            }
        }
        // 时间放最末尾：位置比字段更关键，长上下文里才不会被日程、健康、摘要和记忆挤淡。
        // 用角色的时区：设定在上海就按上海报时，即使手机在别的时区。
        append("\n\n").append(
            Prompts.nowSection(
                LocalTimeContext.describe(clock(), zone(), lastInteractionMillis = lastInteraction()),
            ),
        )
    }.trimEnd()

    /**
     * 按真实上下文窗口裁剪历史，保留最近的消息。
     *
     * [fixed] 是这一轮一定会发的内容（系统提示词、少样本、当前用户话），
     * 先扣掉它们和回答预留，再决定还能带多少历史。没有真实窗口就不裁。
     */
    private fun fitToContext(past: List<ChatMessage>, fixed: List<ChatMessage>): List<ChatMessage> {
        val window = chat.config.capabilities?.contextWindow ?: return past
        val reserve = (chat.config.maxTokens ?: 800) + CONTEXT_SAFETY_TOKENS
        var budget = window - reserve - fixed.sumOf(::estimateTokens)
        if (budget <= 0) return emptyList()
        val kept = ArrayDeque<ChatMessage>()
        for (message in past.asReversed()) {
            val cost = estimateTokens(message)
            if (cost > budget) break
            kept.addFirst(message)
            budget -= cost
        }
        // 和历史窗口的规则一致：不要以角色的回复开头，模型会以为该继续自说自话。
        while (kept.firstOrNull()?.role == ChatRole.ASSISTANT) kept.removeFirst()
        return kept
    }

    /** 粗略 token 估算：中文约 1 字 1 token，英文约 4 字符 1 token，取中间值。 */
    private fun estimateTokens(message: ChatMessage): Int {
        val images = message.parts.count { it is ContentPart.ImagePng || it is ContentPart.ImageJpeg }
        return message.text.length / 2 + images * IMAGE_TOKEN_ESTIMATE + 8
    }

    /**
     * 跑一轮模型，边收边把累计文本交给界面。
     *
     * 不支持流式的客户端（默认 [LlmClient.stream]）只回一个 Completed，
     * 这里自然退化成原来的一次性回复，界面不会看到半句话。
     */
    private suspend fun streamRound(
        request: ChatRequest,
        taskId: String,
        listener: AgentListener,
    ): ChatResponse {
        val partial = StringBuilder()
        var completed: ChatResponse? = null
        chat.stream(request).collect { event ->
            when (event) {
                is ChatStreamEvent.Delta -> {
                    partial.append(event.text)
                    listener.onDelta(taskId, partial.toString())
                }
                is ChatStreamEvent.Completed -> completed = event.response
            }
        }
        return completed ?: ChatResponse(partial.toString())
    }

    /**
     * 拒答兜底：命中客服式拒答时同轮重试 1 次（不写入历史）；仍失败或超出每小时上限则换含蓄表达。
     * 硬红线不重试。这个函数只返回最终要显示、要记入历史的那一句。
     */
    private suspend fun guardReply(
        reply: String,
        taskId: String,
        system: ChatMessage,
        past: List<ChatMessage>,
        turn: List<ChatMessage>,
        emit: (AgentEvent) -> Unit,
    ): String {
        refusal.observed()
        val verdict = RefusalGuard.check(reply)
        val hard = ContentSafety.classify(reply)
        if (!verdict.refused && hard == null) return reply
        if (hard != null) {
            refusal.refused(hard, reply)
            return hard.reply
        }
        if (!refusal.refused(null, reply)) {
            emit(AgentEvent.Notice(taskId, RefusalGuard.NOTICE))
            return RefusalGuard.SOFT_FALLBACK
        }
        return try {
            val retryTurn = turn + ChatMessage.user(RefusalGuard.RETRY_PROMPT)
            val retried = chat.complete(
                ChatRequest(
                    listOf(system) + fitToContext(past, listOf(system) + retryTurn) + retryTurn,
                    thinking = config.chatThinking,
                    imageDetail = config.chatImageDetail,
                    cacheKey = cacheKey,
                ),
            )
            val text = retried.text.trim()
            val ok = text.isNotEmpty() && !RefusalGuard.check(text).refused && ContentSafety.classify(text) == null
            refusal.retried(ok)
            if (ok) {
                text
            } else {
                emit(AgentEvent.Notice(taskId, RefusalGuard.NOTICE))
                RefusalGuard.SOFT_FALLBACK
            }
        } catch (e: LlmException) {
            refusal.retried(false)
            emit(AgentEvent.Notice(taskId, RefusalGuard.NOTICE))
            RefusalGuard.SOFT_FALLBACK
        }
    }

    /**
     * 记下这一轮，顺带把角色的回复收进少样本候选池。
     *
     * 收的是**角色刚说出口的话**——比从别处抄模板更准，示范出来的语气就是角色的语气。
     */
    private suspend fun remember(userMessage: String, reply: String?) = historyLock.withLock {
        history.addLast(ChatMessage.user(userMessage))
        if (!reply.isNullOrBlank()) history.addLast(ChatMessage.assistant(reply))
        while (history.size > HISTORY_LIMIT) foldIntoSummary(history.removeFirst())
        // Never start the window with an assistant message.
        while (history.firstOrNull()?.role == ChatRole.ASSISTANT) history.removeFirst()
    }

    /** 把滑出窗口的一条消息压进滚动摘要：单行、截断，整体只保留最近 [SUMMARY_MAX_CHARS] 字。 */
    private fun foldIntoSummary(message: ChatMessage) {
        val text = message.text.trim().replace('\n', ' ').take(SUMMARY_LINE_CHARS)
        if (text.isEmpty()) return
        val line = (if (message.role == ChatRole.USER) "用户：" else "角色：") + text
        if (earlier.isNotEmpty()) earlier.append('\n')
        earlier.append(line)
        if (earlier.length > SUMMARY_MAX_CHARS) {
            // 从最旧的一行开始丢，保持摘要始终贴着最近的对话。
            val cut = earlier.length - SUMMARY_MAX_CHARS
            val nextLine = earlier.indexOf("\n", cut)
            earlier.delete(0, if (nextLine < 0) earlier.length else nextLine + 1)
        }
    }

    /**
     * 重新生成：把上一轮（用户那句话 + 角色紧接着的回复）一起从历史里删掉。
     *
     * 只删用户那句不够——角色那句还在，模型重答时就会看见两版答案，
     * 很容易沿着旧答案往下写。
     */
    override suspend fun forgetTurn(userMessage: String) {
        val message = userMessage.trim()
        if (message.isEmpty()) return
        historyLock.withLock {
            val index = history.indexOfLast { it.role == ChatRole.USER && it.text == message }
            if (index >= 0) {
                history.removeAt(index)
                // 紧跟其后的那条助手回复也删掉。
                if (index < history.size && history[index].role == ChatRole.ASSISTANT) {
                    history.removeAt(index)
                }
            }
            val line = "用户：" + message.replace('\n', ' ').take(SUMMARY_LINE_CHARS)
            val kept = earlier.toString().lines().filterNot { it == line }
            earlier.setLength(0)
            earlier.append(kept.joinToString("\n"))
        }
    }

    /** 用户给角色贴了表情：记一行备注，下一轮模型看得见；不触发回复。 */
    override suspend fun noteReaction(note: String) {
        val line = note.trim()
        if (line.isEmpty()) return
        historyLock.withLock {
            history.addLast(ChatMessage.user(line))
            while (history.size > HISTORY_LIMIT) foldIntoSummary(history.removeFirst())
            while (history.firstOrNull()?.role == ChatRole.ASSISTANT) history.removeFirst()
        }
    }

    /** 用户撤回了一条消息：把它从对话历史里删掉，后面的请求不再带上这句话。 */
    suspend fun forget(userMessage: String) {
        val message = userMessage.trim()
        if (message.isEmpty()) return
        historyLock.withLock {
            val index = history.indexOfLast { it.role == ChatRole.USER && it.text == message }
            if (index >= 0) history.removeAt(index)
            // 摘要里同一句也一并删掉，撤回后不再被提起。
            val line = "用户：" + message.replace('\n', ' ').take(SUMMARY_LINE_CHARS)
            val kept = earlier.toString().lines().filterNot { it == line }
            earlier.setLength(0)
            earlier.append(kept.joinToString("\n"))
        }
    }

    /** 用户改了一条已经发出去的消息：历史与摘要里的旧正文换成新的。 */
    suspend fun reviseUser(oldMessage: String, newMessage: String) {
        val old = oldMessage.trim()
        val new = newMessage.trim()
        if (old.isEmpty() || new.isEmpty() || old == new) return
        historyLock.withLock {
            val index = history.indexOfLast { it.role == ChatRole.USER && it.text == old }
            if (index >= 0) history[index] = ChatMessage.user(new)
            val oldLine = "用户：" + old.replace('\n', ' ').take(SUMMARY_LINE_CHARS)
            val newLine = "用户：" + new.replace('\n', ' ').take(SUMMARY_LINE_CHARS)
            val kept = earlier.toString().lines().map { if (it == oldLine) newLine else it }
            earlier.setLength(0)
            earlier.append(kept.joinToString("\n"))
        }
    }

    private suspend fun references(skill: Skill?): String {
        if (skill == null) return ""
        return skill.memoryRefs.mapNotNull { ref -> quietly(null) { memory.read(ref) }?.let { NoteText.forPrompt(it) } }.joinToString("\n\n")
    }

    /** `howto` notes for the goal: the skill's own note first, then search hits of type howto. */
    private suspend fun howto(goal: String, skill: Skill?): String {
        val notes = LinkedHashMap<String, Note>()
        skill?.let { s -> quietly(null) { memory.read(howtoPermalink(s.name)) }?.let { notes[it.permalink] = it } }
        for (hit in quietly(emptyList()) { memory.search(goal, MEMORY_HITS) }) {
            if (notes.size >= MAX_HOWTO_NOTES) break
            if (hit.permalink in notes) continue
            quietly(null) { memory.read(hit.permalink) }?.takeIf { it.type == HOWTO_TYPE }?.let { notes[it.permalink] = it }
        }
        return notes.values.take(MAX_HOWTO_NOTES).joinToString("\n\n") { NoteText.forPrompt(it, maxChars = 800) }
    }

    /** Records the successful path as `- [path] a → b → c #skill` in `howto/<skill-or-app>`. */
    private suspend fun learn(task: TaskRun) {
        if (task.path.isEmpty()) return
        val key = task.skill?.name ?: task.launchedPackage ?: task.lastPackage ?: return
        val permalink = howtoPermalink(key)
        val observation = Observation(PATH_CATEGORY, task.path.joinToString(" → "), tags = listOf(key))
        val existing = memory.read(permalink)
        if (existing != null) {
            if (existing.observations.any { it.category == observation.category && it.content == observation.content }) return
            memory.appendObservation(permalink, observation)
        } else {
            val title = "$key 操作路径"
            memory.write(
                Note(
                    title = title,
                    permalink = permalink,
                    type = HOWTO_TYPE,
                    tags = listOf(HOWTO_TYPE),
                    body = NoteText.body(title, listOf(observation), emptyList()),
                    observations = listOf(observation),
                    updatedAtMillis = clock(),
                ),
            )
        }
        task.emit(AgentEvent.MemoryUpdated(task.taskId, permalink))
    }

    private suspend fun <T> quietly(default: T, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        default
    }

    companion object {
        const val MAX_TOOL_ROUNDS = 8
        /** 最近 8 轮原始消息；更早的压进滚动摘要。 */
        const val HISTORY_LIMIT = 16
        const val MEMORY_HITS = 3
        private const val MEMORY_SNIPPET_CHARS = 160
        private const val SUMMARY_MAX_CHARS = 800
        private const val SUMMARY_LINE_CHARS = 60
        const val HOWTO_TYPE = "howto"
        const val PATH_CATEGORY = "path"
        const val RULE_FOLDER = "rules"
        const val RULE_TYPE = "rule"
        const val MIN_RULE_CONFIDENCE = 0.6
        const val MAX_RULES = 8
        private const val MAX_HOWTO_NOTES = 3
        const val MAX_CHAT_SKILL_CHARS = 2000
        const val MAX_CHAT_SKILLS_CHARS = 8000
        /** 留给 tokenizer 估算误差与协议开销。 */
        private const val CONTEXT_SAFETY_TOKENS = 512
        private const val IMAGE_TOKEN_ESTIMATE = 400

        fun howtoPermalink(key: String) = "howto/$key"
    }
}
