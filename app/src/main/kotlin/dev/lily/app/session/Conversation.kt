package dev.lily.app.session

import dev.lily.agent.LilyAgent
import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.dream.DreamEngine
import dev.lily.app.dream.DreamScheduler
import dev.lily.app.dream.RuleStore
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.heart.HeartModule
import dev.lily.app.heart.HeartStore
import dev.lily.app.heart.LlmHeartJudge
import dev.lily.app.memory.HybridMemoryStore
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.AgentProfile
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.relationship.ProactiveEngine
import dev.lily.app.relationship.ProactiveStateStore
import dev.lily.app.relationship.ProactiveTraceStore
import dev.lily.app.relationship.ProactiveWakePlanner
import dev.lily.app.relationship.RelationshipStore
import dev.lily.app.schedule.DayPlanRequest
import dev.lily.app.schedule.DayPlanService
import dev.lily.app.schedule.DayPlanStore
import dev.lily.app.schedule.LlmDayPlanSource
import dev.lily.app.settings.MemoryEmbeddingSettings
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.RoleSettings
import dev.lily.app.voice.CallController
import dev.lily.app.voice.CallLogStore
import dev.lily.app.voice.VoiceMessages
import dev.lily.mcp.McpSelection
import dev.lily.mcp.McpToolProvider
import dev.lily.mcp.UserChannelApprovals
import dev.lily.memory.FileMemoryStore
import dev.lily.memory.PersistentVectorIndex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.ZoneId

/**
 * 每个角色的子容器：设置、记忆、关系、梦境、主动开口、日程、通话、照片、表情与发图。
 *
 * 从 [AppGraph] 原样搬出，只把外层引用显式写成 [graph]；装配入口仍是
 * [AppGraph.conversation]。主角色只是 id == [AgentDirectory.PRIMARY_ID] 的那一条，
 * 数据目录见 [RoleStorage]。
 */
internal open class Conversation internal constructor(
    protected val graph: AppGraph,
    val id: String,
) {
    /** 只用于界面分组：动态只有主角色那一条流。装配逻辑不看它。 */
    val isPrimary get() = id == AgentDirectory.PRIMARY_ID
    private val storage = RoleStorage(graph, id)

    /** 这个角色当前那一份档案；主角色也是普通一条。 */
    fun profile(): AgentProfile = graph.agentDirectory.find(id)
        ?: AgentProfile(id = id, persona = PersonaSettings())

    /** 导入 / 恢复前：停掉这一轮、丢弃内存消息，但不删任何落盘文件。 */
    internal fun discardInMemory() {
        session.discardInMemory()
    }

    /** 这一刻生效的设置：全局基础设施 + 这个角色自己的档案。 */
    fun current(): RoleSettings = RoleSettings(graph.settings.current, profile())

    val effectiveSettings: StateFlow<RoleSettings> by lazy {
        combine(graph.settings.settings, graph.agentDirectory.profiles) { shared, profiles ->
            RoleSettings(shared, profiles.firstOrNull { it.id == id } ?: profile())
        }.stateIn(graph.scope, SharingStarted.Eagerly, current())
    }

    /**
     * 允许她发图吗。
     *
     * null 表示「跟随全局默认」——三态开关（开 / 关 / 跟随），
     * 这样全局改一次默认不会把所有角色单独定过的都抹掉。
     */
    fun imagesEnabledOverride(): Boolean? = graph.agentDirectory.find(id)?.imagesEnabled

    /** 设置这个角色能不能发图；null 表示回到跟随默认。 */
    fun setImagesEnabled(enabled: Boolean?): Boolean =
        graph.agentDirectory.setImagesEnabled(id, enabled)

    /**
     * 群聊里借她一句话：用这个群自己的上下文，不写私聊那一本。
     *
     * 和私聊、通话、主动开口共用同一个忙碌门；忙的时候返回 null，调用方按这次没说处理。
     */
    internal suspend fun sayInGroup(groupId: String, prompt: String): String? {
        val target = groupAgent(groupId) ?: return null
        return session.exclusive {
            val text = StringBuilder()
            val collector = AgentListener { event ->
                if (event is AgentEvent.Reply && event.final) text.append(event.text)
            }
            try {
                target.handle(prompt, collector, session.stopSignal)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@exclusive null
            }
            text.toString().trim().ifEmpty { null }
        }
    }

    /** 保存这个角色自己的设定；整台设备的基础设施不动。 */
    fun saveSettings(value: RoleSettings): Boolean = graph.agentDirectory.update(id) {
        it.copy(
            persona = value.persona.copy(nickname = value.persona.nickname.trim()),
            life = value.life,
            emojiStyle = value.emojiStyle,
            speechSpeed = value.speechSpeed,
        )
    }

    fun saveRelation(relation: RelationSettings): Boolean {
        val saved = graph.agentDirectory.updateRelation(id, relation)
        if (saved) {
            graph.proactiveScheduler.schedule()
            // 开关一开，答应过的事也该有人去问。
            runCatching { graph.hookScheduler.schedule() }
        }
        return saved
    }

    val portrait by lazy {
        dev.lily.app.portrait.PortraitStore(File(storage.files, "portrait"))
    }
    /** 角色外貌参考图：生图时优先用它们锁脸。 */
    val appearanceRefs by lazy {
        dev.lily.app.portrait.AppearanceRefsStore(File(storage.files, "appearance"))
    }
    val photos by lazy {
        dev.lily.app.media.PhotoStore(File(storage.files, "photos"))
    }
    val scenery by lazy {
        dev.lily.app.media.SceneryStore(File(storage.external, "scenery"))
    }

    val memory by lazy {
        FileMemoryStore(File(storage.external, "memory"))
    }
    val memorySearch by lazy {
        HybridMemoryStore(
            notes = memory,
            index = PersistentVectorIndex(File(graph.app.filesDir, "memory-vectors/$id.bin")),
            settings = { graph.settings.current.memoryEmbedding },
            scope = graph.scope,
            embed = { config, inputs ->
                graph.embeddingClient.embed(checkNotNull(config.requestUrl), config.model.trim(), config.apiKey, inputs)
            },
        )
    }
    val relationship by lazy { RelationshipStore(memory, graph.scope) }
    val dreamStore by lazy {
        graph.dreamStoreFor(id)
    }
    private val dreamScheduler by lazy { DreamScheduler(graph.app, id, dreamStore::config) }
    val dream by lazy {
        DreamEngine(
            memory = memory,
            settings = ::current,
            llm = graph.llm,
            store = dreamStore,
            rules = RuleStore(memory),
            scope = graph.scope,
            appName = graph.app.getString(R.string.app_name),
            onSchedule = dreamScheduler::schedule,
        )
    }
    private val proactiveTrace by lazy {
        ProactiveTraceStore(File(storage.files, "proactive"))
    }

    /** 启动时只收口中断记录；不创建主动引擎，也不重放检查。 */
    fun recoverProactiveTrace() {
        proactiveTrace.recoverInterrupted(System.currentTimeMillis())
    }

    val proactive by lazy {
        ProactiveEngine(
            store = relationship,
            settings = ::current,
            session = session,
            notify = { text ->
                graph.notifier.showProactive(
                    text,
                    agentId = id,
                    agentName = profile().persona.nameOr(graph.app.getString(R.string.app_name)),
                )
            },
            llm = graph.llm,
            scope = graph.scope,
            uiVisible = graph.uiVisible,
            appName = graph.app.getString(R.string.app_name),
            traceStore = proactiveTrace,
            agentId = id,
            myBirthday = { graph.myProfile.state.value.birthday },
            // 与聊天里同一个判据：能生图才给她这个工具，主动开口的措辞也跟着它走。
            sendImage = if (current().canSendImage) {
                { description, selfie -> chatImages.generateAndPost(description, selfie) }
            } else {
                null
            },
            postDynamic = { text, photo ->
                graph.postDynamic(text, photo?.kind, photo?.description, agentId = id)
            },
            // 她记着要回头问的事：到期了就兑现。
            hooks = graph.hookStoreFor(id),
            hookContext = { hook -> dreamStore.contextText(hook.anchorLineId) },
            // 她自己的日程：什么时候翻篇、手头的事变没变，由它给由头。
            dayPlan = { now -> dayPlan.planFor(now) },
            reviseDayPlan = { now, context -> dayPlan.maybeReviseActivity(now, context) },
            experience = experience,
            stateStore = proactiveState,
            reportFailure = { session.postFailure(it) },
        )
    }

    /** 主动开口的本地状态：上次看到的处境、已考虑过的机会。 */
    private val proactiveState by lazy {
        ProactiveStateStore(File(storage.files, "proactive/state.json"))
    }

    /**
     * 下一次可以再审一眼的时刻：日程边界、久未出现，或安全网。
     *
     * 这只是一个「醒来看看」的时间，不是「到点必须说」。
     */
    internal fun nextProactiveReviewAt(now: Long): Long? {
        val config = current().relation
        if (!config.proactive) return null
        return ProactiveWakePlanner.nextReviewAt(
            now = now,
            plan = dayPlan.peek(now),
            relationship = relationship.state.value,
            config = config,
            zone = ZoneId.systemDefault(),
            waitRetryAt = proactiveState.read().retryAt,
        )
    }

    val sentinel by lazy { graph.newSentinel(session) }
    /**
     * 会话级的模型上下文：Agent 重建时继续用这一份，不会当场失忆。
     *
     * 同时落到聊天记录旁边的一小块快照里：进程被杀后重启，模型不再从空历史开始，
     * 重试去重用的副作用记录也跟着一起活下来。
     */
    private val chatMemory by lazy {
        val file = File(storage.history.parentFile, "${storage.history.nameWithoutExtension}.memory.json")
        dev.lily.agent.ChatMemory(store = ChatMemoryFile(file))
    }
    private var cached: Pair<Pair<RoleSettings, McpSelection>, Agent>? = null
    /** 每个群一本上下文、一个 Agent；切回同一个群直接复用，不重读历史。 */
    private val groupAgents = mutableMapOf<String, Pair<Pair<RoleSettings, McpSelection>, Agent>>()
    /** 这个会话自己的外部工具连接；勾选的服务变了才重建。 */
    private var mcp: Pair<McpSelection, McpToolProvider?>? = null

    @Synchronized
    private fun mcpProvider(selection: McpSelection): McpToolProvider? {
        mcp?.let { (s, provider) -> if (s == selection) return provider }
        mcp?.second?.close()
        val config = graph.mcpConfig(selection)
        // 没有勾选任何服务就是 null：Agent 那边不会注入空段落，也不会报错。
        val provider = if (config.servers.isEmpty()) {
            null
        } else {
            McpToolProvider(config, UserChannelApprovals(session))
        }
        mcp = selection to provider
        return provider
    }

    @Synchronized
    internal fun agent(): Agent? {
        val current = current()
        if (!current.configured) return null
        val key = cacheKey(current)
        cached?.let { (previous, agent) -> if (previous == key) return agent }
        return buildAgent(current, chatMemory, key, cacheSuffix = "", recentSource = "私聊").also {
            cached = key to it
        }
    }

    /** 群聊用的 Agent：同一个角色，但上下文换成这个群自己的那一本。 */
    @Synchronized
    private fun groupAgent(groupId: String): Agent? {
        val current = current()
        if (!current.configured) return null
        val key = cacheKey(current)
        groupAgents[groupId]?.let { (previous, agent) -> if (previous == key) return agent }
        return buildAgent(
            current,
            graph.groupMemory(groupId),
            key,
            cacheSuffix = ":group-$groupId",
        ).also { groupAgents[groupId] = key to it }
    }

    private fun cacheKey(current: RoleSettings): Pair<RoleSettings, McpSelection> {
        val selection = graph.mcpSettings.current
        return current.copy(base = current.base.copy(memoryEmbedding = MemoryEmbeddingSettings())) to selection
    }

    private fun buildAgent(
        current: RoleSettings,
        memory: dev.lily.agent.ChatMemory,
        key: Pair<RoleSettings, McpSelection>,
        cacheSuffix: String,
        /** 私聊回合结束时把要点记进角色级近期经历；群聊由 GroupRoom 按群来源记。 */
        recentSource: String? = null,
    ): Agent = graph.newAgent(
        current,
        session,
        memorySearch,
        relationship,
        sentinel,
        tools = mcpProvider(key.second),
        agentId = id,
        lifeContext = { dayPlan.context() },
        chatMemory = memory,
        // 睡着时把「被这条消息叫醒」的处境带进这一轮；醒着就是 null。
        wakeUp = { dayPlan.wakeSignal()?.let { dev.lily.agent.WakeUp(it.sleepAt) } },
        // 私聊和每个群的缓存前缀各走各的，别让同一角色串用同一份前缀缓存。
        cacheKeySuffix = cacheSuffix,
        onExchange = recentSource?.let { source ->
            { user, reply -> recentExperiences.recordExchange(source, user, reply) }
        },
        heartImpression = { heart.impressionText() },
    )

    /** 角色自己的经历事件流：`<files>/events`（主角色）或 `agents/<id>/events`。 */
    val experience by lazy {
        ExperienceLog(File(storage.files, "events"))
    }

    /**
     * 角色级近期经历：只留要点，跨私聊与所有群注入。
     *
     * 窗口原文仍各自隔离；这层只负责让她知道自己刚在别的窗口经历过什么。
     */
    val recentExperiences by lazy {
        dev.lily.app.experience.RecentExperienceStore(File(storage.files, "recent-experiences.json"))
    }

    /**
     * 角色的心率。
     *
     * E 跟角色走：`<files>/heart/state.json`（主角色）或 `agents/<id>/heart/state.json`。
     * 判定复用聊天模型，但走独立的一次小调用；模型不可用时不写。
     */
    val heart: HeartModule by lazy {
        HeartModule(
            scope = graph.scope,
            store = HeartStore(File(storage.files, "heart/state.json")),
            experience = experience,
            judge = LlmHeartJudge(graph.llm, ::current),
            characterName = { current().persona.nameOr(graph.app.getString(R.string.app_name)) },
        )
    }

    /**
     * 她自己的日程与作息：`<files>/schedule`（主角色）或 `agents/<id>/schedule`。
     *
     * 当天第一次聊天时生成，之后复用；失败就留一份失败记录，不编造默认日程。
     */
    val dayPlan by lazy {
        DayPlanService(
            store = DayPlanStore(File(storage.files, "schedule")),
            source = LlmDayPlanSource(llm = graph.llm, settings = ::current),
            experience = experience,
            zone = { dev.lily.app.life.CharacterTime.zone(current().life) },
            request = { date ->
                val now = current()
                DayPlanRequest(
                    date = date,
                    name = now.persona.nameOr(graph.app.getString(R.string.app_name)),
                    persona = now.persona,
                    life = now.life,
                )
            },
        )
    }

    val session: AgentSession by lazy {
        graph.newSession(
            ::agent,
            { sentinel },
            storage.history,
            experience,
            heart,
            seedMemory = chatMemory::seed,
            // 主动开口等不在模型回合里的那句，也要写进私聊上下文。
            rememberAssistant = chatMemory::noteAssistant,
            rememberToolStatus = chatMemory::noteToolStatus,
        ).apply {
            // 一次性清理旧版本混进普通聊天的免提逐句内容；通话明细仍完整保留。
            removeLegacyCallTurns(callLogs.list().flatMap { log ->
                log.turns.filter { it.fromMe }.map { it.text }
            }.toSet())
            // 用 lambda 而不是绑定引用：这里的 session 还在懒初始化，
            // 立刻取 voice 会反过来触发 session，形成递归。
            renderReply = { parts, itemId -> voice.onReply(parts, itemId) }
            voicePreview = { raw -> voice.prefersVoice(raw) }
            onUtterance = { role, text, source ->
                dream.record(role, text, source)
                relationship.record(role, text)
                // 用户发来新消息：如果她正在「等一等」，把复查往后顺延，别插进热聊。
                if (role == "user") {
                    graph.scope.launch(Dispatchers.IO) {
                        if (proactiveState.noteUserMessage()) graph.proactiveScheduler.schedule()
                    }
                }
            }
            onRecall = { text, turnId, remainingPrompt ->
                val current = agent()
                if (current is LilyAgent) graph.scope.launch(Dispatchers.IO) {
                    runCatching { current.forgetRecalledTurn(text, turnId, remainingPrompt) }
                }
                dreamStore.forget("user", text)
            }
            onEdit = { old, new ->
                val current = agent()
                if (current is LilyAgent) graph.scope.launch(Dispatchers.IO) { runCatching { current.reviseUser(old, new) } }
            }
            graph.scope.launch(Dispatchers.IO) {
                runCatching { relationship.load() }
                runCatching { dreamStore.cleanup() }
            }
        }
    }

    val callLogs by lazy {
        dev.lily.app.voice.CallLogStore(File(storage.files, "calls"))
    }
    private val localCall = lazy {
        CallController(
            graph.app, session, ::current, graph.scope, relationship, callLogs,
            canStart = { graph.activeCallAgentId() == null },
            experience = experience,
            chatImages = { chatImages },
            lifeContext = {
                val now = System.currentTimeMillis()
                val life = current().life
                val zone = dev.lily.app.life.CharacterTime.zone(life)
                dev.lily.app.schedule.DayPlanText.promptLine(dayPlan.peek(now), now, zone)
                    .ifBlank { dev.lily.app.life.LifeDay.promptLine(now, life, zone) }
            },
        ).also { graph.watchCall(id, it) }
    }
    val call get() = localCall.value
    fun hasActiveCall(): Boolean = localCall.isInitialized() && localCall.value.state.value.active

    /** 拉黑或已进最近删除的人，不再主动找上来。 */
    private fun silenced(): Boolean =
        profile().let { it.blocked || it.deletedAt != null }

    fun ringIncoming() {
        if (silenced()) return
        if (call.ringIncoming()) graph.openCall.value = id
    }

    val voice by lazy {
        VoiceMessages(graph.app, session, ::current, graph.scope, { call }, { graph.openCall.value = id }, File(storage.files, "audio"))
    }

    /** 生成图的唯一实例：本角色的目录。 */
    val imageStore by lazy {
        dev.lily.app.image.ChatImageStore(File(storage.files, "images"))
    }
    val chatImages by lazy {
        graph.newChatImages(session, ::current, portrait, appearanceRefs, imageStore, experience)
    }
}

/** 一个角色的数据落在哪：主角色沿用升级前的根目录，其余各自一个文件夹。 */
private class RoleStorage(private val graph: AppGraph, id: String) {
    val files: File = if (id == AgentDirectory.PRIMARY_ID) graph.app.filesDir else File(graph.app.filesDir, "agents/$id")
    val external: File = if (id == AgentDirectory.PRIMARY_ID) graph.externalRoot else File(graph.externalRoot, "agents/$id")
    val history: File = if (id == AgentDirectory.PRIMARY_ID) {
        File(File(graph.app.filesDir, "chat"), "$id.json")
    } else {
        File(File(files, "chat"), "history.json")
    }
}
