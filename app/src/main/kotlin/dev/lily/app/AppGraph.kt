package dev.lily.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat
import dev.lily.agent.LilyAgent
import dev.lily.api.Agent
import dev.lily.api.AuditSink
import dev.lily.api.ModelRole
import dev.lily.api.MemoryStore
import dev.lily.app.dream.DreamEngine
import dev.lily.app.dream.DreamConfig
import dev.lily.app.dream.DreamScheduler
import dev.lily.app.dream.DreamStore
import dev.lily.app.dream.RuleStore
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.memory.HybridMemoryStore
import dev.lily.app.relationship.ProactiveEngine
import dev.lily.app.relationship.ProactiveScheduler
import dev.lily.app.relationship.RelationshipPrompt
import dev.lily.app.relationship.RelationshipStore
import dev.lily.app.safety.SafetyStore
import dev.lily.app.session.AgentSession
import dev.lily.app.session.SessionTexts
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.MemoryEmbeddingSettings
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.SettingsStore
import dev.lily.app.trace.RecordingDevice
import dev.lily.app.trace.TraceWriter
import dev.lily.app.voice.CallController
import dev.lily.app.voice.VoiceMessages
import dev.lily.hands.AccessibilityDevice
import dev.lily.hands.MutableStopSignal
import dev.lily.hands.LilyAccessibilityService
import dev.lily.llm.LlmClientFactory
import dev.lily.llm.EmbeddingClient
import dev.lily.llm.LlmClients
import dev.lily.app.settings.McpSettingsStore
import dev.lily.mcp.McpCatalog
import dev.lily.mcp.McpConfig
import dev.lily.mcp.McpPlatform
import dev.lily.mcp.McpSelection
import dev.lily.mcp.McpToolProvider
import dev.lily.mcp.ServerStatus
import dev.lily.mcp.UserChannelApprovals
import dev.lily.memory.FileMemoryStore
import dev.lily.memory.PersistentVectorIndex
import dev.lily.sentinel.PolicySentinel
import dev.lily.skills.DirectorySkillRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import java.io.File
import java.io.IOException

/**
 * Manual dependency container. Everything is built lazily; [start] runs once from
 * [LilyApp.onCreate].
 *
 * Folders (`<external files>` = `/sdcard/Android/data/dev.lily.app/files`):
 * `memory/`, `skills/` (user skills, override bundled ones), `traces/`, optional `mcp.json` (MCP servers,
 * HTTP only; keys are written in the file because Android has no environment); bundled skills are
 * extracted to `<files>/bundled-skills/`.
 */
class AppGraph(context: Context, baseLlm: LlmClientFactory = LlmClients.default) {
    internal val app: Context = context.applicationContext

    /** Process-wide scope; the session runs agent work here. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val externalRoot: File = app.getExternalFilesDir(null) ?: File(app.filesDir, "external")
    val memoryDir = File(externalRoot, "memory")
    val skillsDir = File(externalRoot, "skills")
    val tracesDir = File(externalRoot, "traces")
    val bundledSkillsDir = File(app.filesDir, "bundled-skills")
    val mcpFile = File(externalRoot, "mcp.json")

    val settings: SettingsStore by lazy { SettingsStore.create(app) }
    internal val agentDirectory by lazy { AgentDirectory.create(app) }

    /**
     * 用量记账：只存在本机，用来回答「这个 App 花了多少」。
     *
     * 所有模型客户端都从这里过一遍，所以聊天、操作、发动态、做梦、主动开口
     * 一次都不漏。
     */
    val usageStore by lazy { dev.lily.app.usage.UsageStore(File(app.filesDir, "usage.json")) }

    /** 包一层记用量；记账出问题也不该影响对话。 */
    private val llm: LlmClientFactory = LlmClientFactory { config ->
        dev.lily.app.usage.UsageRecordingClient(baseLlm.create(config)) { model, input, output, cached ->
            usageStore.record(model, input, output, cached)
        }
    }

    val memory by lazy { FileMemoryStore(memoryDir) }

    /**
     * 健康数据。
     *
     * 采集在本机、存在本机（§用户选择：只留本机）。给模型看的是聚合后的句子，
     * 原始记录不出这台设备。
     */
    val health by lazy { dev.lily.app.health.HealthService(app) }

    /**
     * 少样本示例库：她过去说过的话。
     *
     * 存在本机。她每次说完话都会收一条进候选池，
     * 下个会话挑几条当示范——这是让语气变稳最省事的一招。
     *
     * **每个角色一份**：小安的示范里混进 Momo 的口气，她的语气就会跑偏。
     * 所以池子按角色分开存（`<files>/agents/<id>/style-samples.json`），
     * 删掉一个角色，他的示例也跟着一起没。
     */
    private val styleSampleStores = java.util.concurrent.ConcurrentHashMap<String, dev.lily.app.style.StyleSampleStore>()

    /**
     * 这个角色的少样本池。同一个 id 永远是同一个实例——
     * 页面上看到的和说话时收集的得是同一份数据。
     */
    internal fun styleSamplesFor(agentId: String): dev.lily.app.style.StyleSampleStore =
        styleSampleStores.computeIfAbsent(agentId) { id ->
            if (id == AgentDirectory.PRIMARY_ID) migrateLegacyStyleSamples()
            dev.lily.app.style.StyleSampleStore(File(app.filesDir, "agents/$id/style-samples.json"))
        }

    /**
     * 老版本把所有角色的示例混在一个文件里（`<files>/style-samples.json`）。
     *
     * 那份数据没法再拆回各人身上，就整体交给默认角色——
     * 至少不丢，也不至于让别的角色学到不属于她的口气。
     */
    private fun migrateLegacyStyleSamples() {
        val legacy = File(app.filesDir, "style-samples.json")
        if (!legacy.isFile) return
        val target = File(app.filesDir, "agents/${AgentDirectory.PRIMARY_ID}/style-samples.json")
        if (!target.isFile) {
            target.parentFile?.mkdirs()
            if (!legacy.renameTo(target)) {
                // 挪不动就抄一份，原件留着不动，不冒险丢数据。
                runCatching { target.writeText(legacy.readText()) }
            }
        }
    }

    /**
     * 钩子登记簿：她记着要回头问用户的事。
     *
     * **每个角色一份**（`<files>/agents/<id>/hooks.json`）：谁记的只有谁能兑现，
     * 删掉一个角色，她记着的那件事也跟着一起没。
     */
    private val hookStores = java.util.concurrent.ConcurrentHashMap<String, dev.lily.app.relationship.HookStore>()

    /** 这个角色的钩子登记簿；同一个 id 永远是同一个实例。 */
    internal fun hookStoreFor(agentId: String): dev.lily.app.relationship.HookStore =
        hookStores.computeIfAbsent(agentId) { id ->
            dev.lily.app.relationship.HookStore(dev.lily.app.relationship.HookStore.fileFor(app.filesDir, id))
        }

    /**
     * 名字 → 角色 id。
     *
     * 她把一件事交给别人时只能喊名字——她认识的人就那么几个。
     */
    internal fun resolveRoleId(name: String): String? {
        val wanted = name.trim()
        if (wanted.isEmpty()) return null
        if (wanted == settings.current.persona.nickname.trim()) return AgentDirectory.PRIMARY_ID
        return agentDirectory.agents.value
            .firstOrNull { it.deletedAt == null && !it.blocked && it.persona.nickname.trim() == wanted }
            ?.id
    }

    /**
     * 这个角色记钩子用的登记员。
     *
     * 原话要拿她自己的对话日志核对——只有她能翻自己的记录。
     */
    private fun hookRegistrarFor(agentId: String, dream: DreamStore): dev.lily.app.relationship.HookRegistrar =
        dev.lily.app.relationship.HookRegistrar(
            agentId = agentId,
            store = hookStoreFor(agentId),
            dream = dream,
            storeOf = { id -> hookStoreFor(id) },
            resolveRole = { name -> resolveRoleId(name) },
        )

    /** 手机上的日程：系统日历。 */
    val calendar by lazy { dev.lily.app.device.SystemCalendarSource(app) }

    /** 音乐播放控制：媒体键 + MediaSession。 */
    val media by lazy { dev.lily.app.device.MediaControl(app) }

    /** 点歌：搜歌、挑歌、播试听片段。 */
    val songs by lazy {
        dev.lily.app.device.SongService(
            search = dev.lily.app.device.SongSearchClient(dev.lily.llm.LlmClients.sharedHttp),
            play = { candidate -> media.songPlayer.play(candidate) },
        )
    }

    /** 主角色的记忆库；健康规律往这里记。 */
    fun primaryMemory(): MemoryStore = memory
    private val embeddingClient by lazy { EmbeddingClient() }

    val skills by lazy { DirectorySkillRepository(listOf(bundledSkillsDir, skillsDir)) }

    val notifier by lazy { Notifier(app) { settings.current.persona.nameOr(app.getString(R.string.app_name)) } }

    val reminderScheduler by lazy { AlarmReminderScheduler(app) }

    /** Services ticked on the 服务 screen; keys live in the encrypted settings file. */
    val mcpSettings: McpSettingsStore by lazy { McpSettingsStore.create(app, settings.secret) }

    private var cachedMcp: Pair<McpSelection, McpToolProvider?>? = null

    /** MCP config of [selection] plus the HTTP servers of the optional `mcp.json` (stdio needs a desktop). */
    fun mcpConfig(selection: McpSelection): McpConfig {
        // MCP 是可选服务，配置坏了不该把聊天带崩——尤其是在通话里崩，一句话就整个 App 没了。
        val ticked = runCatching { McpCatalog.builtIn.toConfig(selection, McpPlatform.ANDROID) }
            .getOrElse { error ->
                Log.w(TAG, "mcp: 配置解析失败，已跳过外部服务：${error.message}")
                McpConfig(warnings = listOf("外部服务配置无效，已暂时停用"))
            }
        val file = runCatching { McpConfig.load(mcpFile, emptyMap()) }
            .getOrElse { error ->
                Log.w(TAG, "mcp: mcp.json 读取失败：${error.message}")
                McpConfig()
            }
        val fileServers = file.servers.filter { it.enabled && it.url != null && ticked.servers.none { t -> t.name == it.name } }
        (ticked.warnings + file.warnings).forEach { Log.w(TAG, "mcp: $it") }
        return McpConfig(ticked.servers + fileServers, ticked.warnings + file.warnings)
    }

    /** The provider for [selection], rebuilt (and the old one closed) when the ticked services change. */
    @Synchronized
    private fun mcpFor(selection: McpSelection): McpToolProvider? {
        cachedMcp?.let { (s, provider) -> if (s == selection) return provider }
        cachedMcp?.second?.close()
        val config = mcpConfig(selection)
        val provider = if (config.servers.isEmpty()) null else McpToolProvider(config, UserChannelApprovals(session))
        cachedMcp = selection to provider
        return provider
    }

    /** Connects to the services of [selection] once, for the 测试连接 button; never kept. */
    suspend fun testMcp(selection: McpSelection): List<ServerStatus> {
        val config = mcpConfig(selection)
        if (config.servers.isEmpty()) return emptyList()
        return McpToolProvider(config, { false }).use { it.status(refresh = true) }
    }

    val runIds = RunIds()
    val uiVisible = MutableStateFlow(false)

    val traces by lazy {
        TraceWriter(
            root = tracesDir,
            secrets = { settings.current.secrets },
            log = { Log.i(TAG, it) },
            warn = { Log.w(TAG, it) },
        )
    }

    val accessibilityDevice by lazy { AccessibilityDevice({ LilyAccessibilityService.instance.value }, app) }

    private val device by lazy { RecordingDevice(accessibilityDevice, traces::saveScreenshot) }

    /** 安全拦截与确认记录：`<files>/safety/blocks.jsonl`，在设置里可看可清空。 */
    val safetyStore by lazy { SafetyStore(File(externalRoot, "safety")) }

    /** 拒答兜底账本与每小时重试上限；只在本地。 */
    val refusals by lazy {
        dev.lily.app.safety.RefusalStore(
            prefs = app.getSharedPreferences("refusal-stats", Context.MODE_PRIVATE),
            file = File(File(externalRoot, "safety"), "refusals.jsonl"),
            info = {
                val s = settings.current
                dev.lily.app.safety.RefusalStore.Info(
                    provider = android.net.Uri.parse(s.chat.baseUrl).host ?: s.chat.baseUrl,
                    model = s.chat.model,
                    style = s.persona.expression.label,
                )
            },
        )
    }

    val sentinel by lazy {
        newSentinel(session)
    }

    val session: AgentSession by lazy {
        newSession(::agent, { sentinel }, chatHistoryFile(AgentDirectory.PRIMARY_ID))
    }

    /** 聊天记录文件：主角色放 files/chat，附属角色跟着各自的 agents 目录走。 */
    private fun chatHistoryFile(id: String) = File(File(app.filesDir, "chat"), "$id.json")

    private fun newSentinel(session: AgentSession) = PolicySentinel(
        approvals = session,
        audit = AuditSink { record ->
            traces.record(record)
            safetyStore.record(record)
        },
        selfPackage = app.packageName,
    )

    private fun newSession(
        agent: () -> Agent?,
        sentinel: () -> PolicySentinel,
        historyFile: File,
    ): AgentSession =
        AgentSession(
            scope = scope,
            agent = agent,
            runIds = runIds,
            stopSignal = MutableStopSignal(),
            trace = traces,
            onTaskEnd = { sentinel().endTask(it) },
            texts = SessionTexts(
                notConfigured = app.getString(R.string.session_not_configured),
                busy = app.getString(R.string.session_busy),
                stopped = app.getString(R.string.session_stopped),
                approvedOnce = { app.getString(R.string.approval_resolved_allowed, it) },
                approvedTask = { app.getString(R.string.approval_resolved_task, it) },
                denied = { app.getString(R.string.approval_resolved_denied, it) },
            ),
            ready = { startup.await() },
            safetyAudit = { safetyStore.record(it) },
            historyFile = historyFile,
            // 角色主动发表情：模型写 [[sticker:id]]，这里把 id 换成本机素材路径。
            stickerFile = { id -> stickers.stickers.value.firstOrNull { it.id == id }?.file },
        )

    /** 通话页的语音层：录音、识别、朗读；只调用 [AgentSession.submit]，不改变 agent 行为。 */
    val callLogs by lazy { dev.lily.app.voice.CallLogStore(File(app.filesDir, "calls")) }

    private val primaryCall = lazy {
        CallController(app, session, { settings.current }, scope, relationship, callLogs,
            canStart = { activeCallAgentId() == null })
            .also { watchCall(AgentDirectory.PRIMARY_ID, it) }
    }
    val call get() = primaryCall.value

    /**
     * 正在通话的那个会话；没有通话就是 null。
     *
     * App 内的小气泡和 App 外的胶囊都盯着它。它跟着每个角色的通话状态走，
     * 所以挂断的瞬间两边一起消失，不用谁去通知谁。
     */
    internal val activeCall = MutableStateFlow<Conversation?>(null)
    private val watchedCalls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun watchCall(agentId: String, controller: CallController) {
        if (!watchedCalls.add(agentId)) return
        scope.launch {
            controller.state.collect { refreshActiveCall() }
        }
    }

    private fun refreshActiveCall() {
        val id = activeCallAgentId()
        activeCall.value = id?.let { runCatching { conversation(it) }.getOrNull() }
    }

    /** 胶囊要的那一点：名字、头像、从什么时候算。 */
    val ongoingCall: StateFlow<dev.lily.app.voice.OngoingCall?> =
        activeCall.flatMapLatest { conversation ->
            if (conversation == null) {
                flowOf(null)
            } else {
                combine(conversation.call.state, conversation.effectiveSettings) { state, settings ->
                    if (!state.active || state.missed) {
                        null
                    } else {
                        dev.lily.app.voice.OngoingCall(
                            agentId = conversation.id,
                            name = settings.persona.nameOr(app.getString(R.string.app_name)),
                            avatar = conversation.portrait.displayFile(),
                            since = if (state.connectedAt > 0) state.connectedAt else state.startedAt,
                            muted = state.muted,
                        )
                    }
                }
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * 消息层的语音：聊天里的语音消息与语音回复。音频落在 `<files>/audio`，聊天行只存路径。
     */
    val voice by lazy {
        VoiceMessages(app, session, { settings.current }, scope, { call }, { openCall.value = AgentDirectory.PRIMARY_ID })
    }

    /** 带上发起来电的角色 ID，避免切换会话时打开错的人。 */
    val openCall = MutableStateFlow<String?>(null)

    /** 通知带上发出消息的角色 ID，由导航消费。 */
    val openChat = MutableStateFlow<String?>(null)

    /** 关系档案：现有 Markdown 记忆里的 `relationship/profile.md`，不新开存储。 */
    val relationship by lazy { RelationshipStore(memory, scope) }

    /** 表情素材库：`<files>/stickers`，只存本机。 */
    val stickers by lazy { dev.lily.app.media.StickerStore(File(externalRoot, "stickers")) }

    /** 聊天照片：`<files>/photos`，只存本机。 */
    val photos by lazy { dev.lily.app.media.PhotoStore(File(app.filesDir, "photos")) }

    /** 生活分享图库：用户自建、按地点标签，她按聊天上下文挑图。 */
    val scenery by lazy { dev.lily.app.media.SceneryStore(File(externalRoot, "scenery")) }

    /** 她主动发图：生成图只落应用私有目录 `<files>/images`；复用与图库只引用原文件。 */
    val chatImageStore by lazy { dev.lily.app.image.ChatImageStore(File(app.filesDir, "images")) }

    /** 方舟图片生成；无 Key、网络或额度失败都返回 null，由发图逻辑静默降级。 */
    private val imageGenerator by lazy { dev.lily.app.image.ImageGenerator() }

    /**
     * 按「发图」页的设置生成一张图。聊天发图与动态配图共用这一条链路。
     *
     * 生图用哪家由「发图」页决定；只有**发图厂商就是聊天厂商**时，
     * 才沿用聊天那家的 Key——否则会把别家的 Key 发到不认的接口上。
     */
    private suspend fun generateImage(prompt: String, reference: File?, size: String = "2K"): ByteArray? {
        val current = settings.current
        val key = imageApiKey(current)
        if (key.isBlank()) return null
        return imageGenerator.generate(
            baseUrl = current.image.effectiveBaseUrl,
            apiKey = key,
            model = current.image.effectiveModel,
            prompt = prompt,
            reference = reference,
            size = size,
        )
    }

    /**
     * 生图用的 Key：优先用「发图」里单独填的那把；
     * 没填时只在同一家时借聊天密钥，或借这家以前存档的密钥。
     * DeepSeek 没有生图接口，绝不可能拿 DeepSeek 的 Key 去调 Seedream。
     */
    private fun imageApiKey(current: AppSettings): String {
        val own = current.image.apiKey.trim()
        if (own.isNotBlank()) return own
        if (current.image.vendor == current.chat.vendor) return current.chat.apiKey.trim()
        return current.chatVendors[current.image.vendor]?.apiKey?.trim().orEmpty()
    }

    /** 发图：回忆语境复用旧图；想看此刻按对话细节生成；失败或没 Key 时图库静默兜底。 */
    val chatImages by lazy {
        newChatImages(session, { settings.current }, portrait, chatImageStore, scenery)
    }

    private fun newChatImages(
        session: AgentSession,
        settings: () -> AppSettings,
        portrait: dev.lily.app.portrait.PortraitStore,
        images: dev.lily.app.image.ChatImageStore,
        scenery: dev.lily.app.media.SceneryStore,
    ) = dev.lily.app.image.ChatImages(
            scope = scope,
            settings = settings,
            items = { session.items.value },
            portraitFile = { portrait.displayFile() },
            store = images,
            scenery = scenery,
            post = { session.postAssistantImage(it) },
            generate = { prompt, reference -> generateImage(prompt, reference) },
            promptFor = { selfie, context ->
                val current = settings()
                dev.lily.app.image.ImagePrompt.build(selfie, context, current.persona.nameOr(app.getString(R.string.app_name)), current.life)
            },
        )

    /** 头像：从相册选的图存在 `<files>/portrait`，只落本机。 */
    val portrait by lazy { dev.lily.app.portrait.PortraitStore(File(app.filesDir, "portrait")) }

    /** 用户本人档案：`<files>/profile/me.json`，不碰她的人设键。 */
    val myProfile by lazy { dev.lily.app.profile.MyProfileStore(File(app.filesDir, "profile/me.json")) }

    /** 用户自己的头像：`<files>/profile/avatar`，与她的 [portrait] 分开。 */
    val myAvatar by lazy { dev.lily.app.portrait.PortraitStore(File(app.filesDir, "profile/avatar")) }

    /** 克隆音色的本地索引：只存云端 uri 与名称，样本不落盘。 */
    val clones by lazy { dev.lily.app.voice.ClonedVoiceStore(File(app.filesDir, "voices")) }

    /** 她自己的动态：`<files>/feed`，只存本机；生成见 [feed]。 */
    val feedStore by lazy { dev.lily.app.feed.FeedStore(File(externalRoot, "feed")) }

    /** 动态生成：模型可用就写，不行退回模板；时间按本机时区。 */
    val feed by lazy {
        dev.lily.app.feed.FeedEngine(
            store = feedStore,
            settings = { settings.current },
            llm = llm,
            scope = scope,
            appName = app.getString(R.string.app_name),
            // 自拍/他拍拿头像当参考图：只锁长相与体型，衣服、场景、动作可以变。
            portraitFile = { portrait.displayFile() },
            generate = { prompt, reference, size -> generateImage(prompt, reference, size) },
        )
    }

    /** 动态配图：`<files>/feed/images`，复制落盘，原图不动。 */
    val feedPhotos by lazy { dev.lily.app.media.PhotoStore(File(externalRoot, "feed/images")) }

    /** 动态收藏：本机单独一个文件，不动动态库与记忆。 */
    val savedPosts by lazy { dev.lily.app.feed.SavedPostsStore(File(app.filesDir, "saved_posts.json")) }

    /** 动态 → 记忆自动抽取；情绪只更新关系心情。 */
    val feedMemory by lazy {
        dev.lily.app.feed.FeedMemory(
            store = feedStore,
            memory = memory,
            settings = { settings.current },
            llm = llm,
            scope = scope,
            onMood = { mood, basis -> relationship.setMood(mood, basis, System.currentTimeMillis()) },
        )
    }

    /** 你发动态后，她过一会儿来点赞 / 评论；你评论她的动态时，她回评论或私聊。 */
    val feedReactions by lazy {
        dev.lily.app.feed.FeedReactions(
            store = feedStore,
            settings = { settings.current },
            llm = llm,
            scope = scope,
            session = session,
            notify = { text -> notifier.showFeedActivity(text) },
            appVisible = { uiVisible.value },
            appName = app.getString(R.string.app_name),
            reschedule = ::scheduleNextFeedReaction,
        )
    }

    private val feedReactionScheduler by lazy { dev.lily.app.feed.FeedReactionScheduler(app) }

    /** 把闹钟定在最近一条还没回应的用户动态上；没有就取消。 */
    private fun scheduleNextFeedReaction() {
        val due = feedStore.posts.value
            .filter { it.author == dev.lily.app.feed.FeedStore.AUTHOR_ME && it.reactionDueAt > 0 }
            .minOfOrNull { it.reactionDueAt }
        if (due == null) {
            feedReactionScheduler.cancel()
        } else {
            // 过期的一律按「马上」算，但别定在过去，否则闹钟会连响。
            feedReactionScheduler.schedule(due.coerceAtLeast(System.currentTimeMillis() + 1_000L))
        }
    }

    /** 动态闹钟响了：该回应的补上，再重排下一次。 */
    internal fun checkFeedReactions() {
        scope.launch(Dispatchers.IO) {
            runCatching { feedReactions.processDueNow() }
            scheduleNextFeedReaction()
        }
    }

    val proactiveScheduler by lazy {
        ProactiveScheduler(app, nextAt = {
            val on = settings.current.relation.proactive || agentDirectory.agents.value.any { it.relation.proactive }
            if (on) System.currentTimeMillis() + ProactiveScheduler.PROACTIVE_INTERVAL_MS else null
        })
    }

    /**
     * 钩子的看门狗：到点就响。
     *
     * 闹钟定在最近一条钩子到期的那一刻——答应过的事不能等到下一轮主动开口那么久。
     * 没有挂着的钩子就不响：没待办的事不值得叫醒系统。
     */
    val hookScheduler by lazy {
        ProactiveScheduler(
            app,
            nextAt = { nextHookDueAt() },
            action = dev.lily.app.relationship.HookReceiver.ACTION_CHECK,
            receiver = dev.lily.app.relationship.HookReceiver::class.java,
        )
    }

    /**
     * App 退到后台后的通话胶囊。没开悬浮窗权限它就什么都不显示，
     * 系统的通话通知还在那儿顶着。
     */
    val callCapsule by lazy {
        dev.lily.app.voice.CallCapsuleController(
            context = app,
            call = ongoingCall,
            appVisible = uiVisible,
            hangUp = { id -> conversation(id)?.call?.endCall() },
            openCall = { openCall.value = activeCallAgentId() ?: AgentDirectory.PRIMARY_ID },
        )
    }

    /** 主动开口：频率上限、免打扰、话术守卫都在这里；失败只写日志。 */
    val proactive by lazy {
        ProactiveEngine(
            store = relationship,
            settings = { settings.current },
            session = session,
            notify = {
                notifier.showProactive(
                    it,
                    agentId = AgentDirectory.PRIMARY_ID,
                    agentName = settings.current.persona.nameOr(app.getString(R.string.app_name)),
                )
            },
            llm = llm,
            scope = scope,
            uiVisible = uiVisible,
            appName = app.getString(R.string.app_name),
            decisionFile = File(app.filesDir, "proactive/last-decision.json"),
            // 你的生日：当天她要主动开口。
            myBirthday = { myProfile.state.value.birthday },
            // 主动开口时她也能顺手发一张图或一条动态。
            sendImage = { description, selfie -> chatImages.generateAndPost(description, selfie) },
            postDynamic = { text -> postDynamic(text) },
            // 她记着要回头问的事：到期了就兑现。
            hooks = hookStoreFor(AgentDirectory.PRIMARY_ID),
            hookContext = { hook -> dreamStore.contextText(hook.anchorLineId) },
        )
    }

    /**
     * 她发一条动态。
     *
     * 走 [FeedEngine.shouldPost] 的同一套频率规则：每天不超过 3 条、间隔至少 4 小时。
     * 工具调用也必须守规矩，否则她能一口气连发一串。
     */
    internal fun postDynamic(text: String, explicit: Boolean = false): String {
        val body = text.trim()
        if (body.isEmpty()) return "要发的内容是空的，没发出去。"
        val at = System.currentTimeMillis()
        // 用户当面让她发：只守每天上限，不因为刚自动发过一条就拒绝。
        val allowed = if (explicit) {
            feed.shouldPostExplicit(at, feedStore.posts.value)
        } else {
            feed.shouldPost(at, feedStore.posts.value)
        }
        if (!allowed) {
            return if (explicit) {
                "今天已经发到上限了，明天再发。"
            } else {
                "今天已经发得够多了，过一会儿再说。"
            }
        }
        val post = feedStore.addHer(body, at, dev.lily.app.feed.FeedStore.SOURCE_MODEL)
            ?: return "这条动态没能发出去。"
        // 文字先发出去；配图异步补，生成失败也不影响这条动态。
        feed.attachPhoto(post.id)
        return "动态已经发出去了。"
    }

    /** 做梦（记忆整理）：文件在 `<files>/dream`，规则写进记忆的 `rules/` 下。 */
    val dreamStore by lazy { DreamStore(File(externalRoot, "dream")) }

    /**
     * 这个角色的对话日志。
     *
     * **每个角色一份**：她只翻得动自己那份对话记录——别人的记录她不该看。
     * 默认角色在根目录，别的新角色各自一个文件夹。
     */
    private val dreamStores = java.util.concurrent.ConcurrentHashMap<String, DreamStore>()

    internal fun dreamStoreFor(agentId: String): DreamStore = dreamStores.computeIfAbsent(agentId) { id ->
        if (id == AgentDirectory.PRIMARY_ID) dreamStore
        else DreamStore(File(externalRoot, "agents/$id/dream"), defaultConfig = DreamConfig(enabled = false))
    }

    val rules by lazy { RuleStore(memory) }

    private val dreamScheduler by lazy { DreamScheduler(app) { dreamStore.config() } }

    val dream by lazy {
        DreamEngine(
            memory = memory,
            settings = { settings.current },
            llm = llm,
            store = dreamStore,
            rules = rules,
            scope = scope,
            appName = app.getString(R.string.app_name),
            onSchedule = dreamScheduler::schedule,
        )
    }

    /** 充电 + 息屏时补做梦；进程在时有效，其余情况靠每晚的闹钟。 */
    private val idleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                if (isCharging()) runDueDreams()
            } else if (intent.action == Intent.ACTION_POWER_CONNECTED) {
                if (app.getSystemService(PowerManager::class.java)?.isInteractive == false) runDueDreams()
            }
        }
    }

    private fun isCharging(): Boolean {
        val intent = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    /** Bundled skills extracted and skills loaded once. */
    lateinit var startup: Deferred<Unit>
        private set

    private var cachedAgent: Pair<Pair<AppSettings, McpSelection>, Agent>? = null

    /** The agent for the current settings, rebuilt when they change; null until both models are configured. */
    @Synchronized
    fun agent(): Agent? {
        val current = settings.current
        if (!current.configured) return null
        val key = current.copy(memoryEmbedding = MemoryEmbeddingSettings()) to mcpSettings.current
        cachedAgent?.let { (k, agent) -> if (k == key) return agent }
        val agent = newAgent(current, session, checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).memorySearch, relationship, sentinel, mcpFor(key.second), AgentDirectory.PRIMARY_ID, primary = true)
        cachedAgent = key to agent
        return agent
    }

    /** 她可用表情的精简目录；空库返回空串，不占提示词。 */
    private fun stickerCatalogNote(): String {
        val list = stickers.stickers.value
        if (list.isEmpty()) return ""
        return buildString {
            append("### 可用表情\n")
            append("这些是用户放进表情库、所有角色都能用的表情：\n")
            list.take(40).forEach { append("- ").append(it.id).append("：").append(it.name).append("\n") }
            append("想发时在正文里单独写 [[sticker:id]]，一条最多一个；客户端会从正文里去掉标记并发出表情。不要解释这个标记。\n")
        }
    }

    private fun newAgent(
        current: AppSettings,
        session: AgentSession,
        memory: MemoryStore,
        relationship: RelationshipStore,
        sentinel: PolicySentinel,
        tools: McpToolProvider?,
        agentId: String,
        primary: Boolean,
    ): Agent {
        // 少样本池是这个角色自己的：她的示范里只有她说过的话。
        val samples = styleSamplesFor(agentId)
        // 联网与读链接跟着整包走；没接这一项就不给工具，她也就不会假装查得到。
        val webCapability = dev.lily.app.web.WebCapabilityFactory.of(current)
        val webSearch: (suspend (String) -> String)? =
            if (webCapability == null) null else { query: String -> webCapability.search(query) }
        val readUrl: (suspend (String) -> String)? =
            if (webCapability == null) null else { url: String -> webCapability.read(url) }
        return LilyAgent(
            chat = llm.create(
                current.chat.toModelConfig(ModelRole.CHAT).copy(
                    // 按人设长度收紧硬上限：偏短句 350、偏细腻 700；正常回复远低于上限，只挡超长输出。
                    maxTokens = if (current.persona.length == dev.lily.app.persona.Length.SHORT) 350 else 700,
                ),
            ),
            // 操作模型只用来读屏、点按钮：温度按用途压到 0，不跟聊天那个可调值走。
            operator = llm.create(current.operator.toModelConfig(ModelRole.OPERATOR).copy(temperature = ModelTuning.OPERATOR)),
            device = device,
            memory = memory,
            skills = skills,
            sentinel = sentinel,
            users = session,
            reminders = reminderScheduler,
            config = current.agentConfig().copy(phoneTasks = primary),
            persona = dev.lily.app.persona.PersonaPrompt.rewrite(
                dev.lily.agent.Prompts.DEFAULT_PERSONA,
                current.persona,
                current.emojiStyle,
                // 没设昵称时用当前应用名，改 app_name 后重新构建 Agent 即生效。
                fallbackName = app.getString(R.string.app_name),
                replyMode = current.replyMode,
                life = current.life,
                imagesEnabled = current.image.enabled,
            ),
            idFactory = runIds::next,
            lastInteraction = { relationship.state.value.previousContactAt.takeIf { it > 0 } },
            // 时间按她所在的城市算（临时所在地优先），认不出城市才退回设备时区。
            zone = { dev.lily.app.life.CharacterTime.zone(settings.current.life) },
            // 易变段：关系状态 + 用户本人档案。用户档案只读 StateFlow，改完下一次回复就生效，
            // 不需要重建 Agent，也不会动到稳定前缀的缓存。
            contextNotes = {
                listOf(
                    RelationshipPrompt.section(
                        relationship.state.value,
                        current.relation,
                        now = System.currentTimeMillis(),
                        // 她此刻在做什么：按作息与工作时段算出来，每轮重新注入。
                        life = current.life,
                    ),
                    dev.lily.app.profile.MyProfilePrompt.section(myProfile.state.value),
                    stickerCatalogNote(),
                ).filter { it.isNotBlank() }.joinToString("\n\n")
            },
            safetyAudit = { safetyStore.record(it) },
            refusal = refusals,
            externalTools = tools,
            // 「她的身体」：设备给不了就不给她这个工具，她也就不会假装能做到。
            // 一体化时还要求整包真的有生图这一项：DeepSeek 包没有，就不接管发图。
            sendImage = if (current.image.enabled && imageCapabilityAvailable(current)) {
                { description, selfie -> chatImages.generateAndPost(description, selfie) }
            } else {
                null
            },
            postDynamic = { text -> postDynamic(text, explicit = true) },
            // 她记下一件以后要回头问的事：原话要拿她自己的对话日志核对。
            // 不主动开口的角色就不给这个工具——答应了却不去问，比不答应更糟。
            noteFollowUp = if (current.relation.proactive) {
                { note ->
                    val answer = hookRegistrarFor(agentId, dreamStoreFor(agentId)).note(note)
                    // 记下了就得有闹钟去兑现它。
                    if (answer.startsWith("记下了")) runCatching { hookScheduler.schedule() }
                    answer
                }
            } else {
                null
            },
            // 健康数据：没接上就不给她这个工具，她也就不会假装读得到。
            healthQuery = { metric, date -> healthQueryText(metric, date) },
            // 每轮把今天的数据给她，她才能主动关心。
            healthContext = { health.contextText() },
            // 日历：没授权就不给工具，工具不在清单里她就不会假装看得到。
            calendarQuery = { scope -> calendarQueryText(scope) },
            // 每轮把日程给她，她才能主动提「你待会儿有会」。
            scheduleContext = { scheduleContextText() },
            // 音乐控制：她能放歌，也能停。
            mediaControl = { action -> mediaControlText(action) },
            // 点歌：她说歌名，她自己搜、自己挑、自己播。
            playSong = { query -> songs.playSong(query).say() },
            searchSong = { query -> songs.find(query).let {
                if (it.isEmpty()) "没搜到「$query」"
                else "搜到这些：\n${dev.lily.device.SongPicker.describeWithLinks(it)}"
            } },
            webSearch = webSearch,
            readUrl = readUrl,
            styleSamples = samples.selected(),
            // 她说完话收一条进候选池，供下个会话用——收进她自己的池子。
            styleSampleCollector = { user, reply -> samples.collect(user, reply) },
            // 她在放什么歌——只有用户提到时才提，别每轮都报歌名。
            nowPlayingContext = {
                val now = media.nowPlaying()
                if (now == null) {
                    ""
                } else {
                    dev.lily.app.device.DeviceNarrator.nowPlayingSection(now.title, now.artist, now.playing)
                }
            },
        )
    }

    /**
     * 现在能不能发图。
     *
     * 生图是整包里唯一可以单独指定的一项：不因为 DeepSeek 没有生图接口就关掉，
     * 只看「发图」那套有没有可用的 Key。自定义模式同理。
     */
    private fun imageCapabilityAvailable(current: AppSettings): Boolean =
        current.image.enabled && imageApiKey(current).isNotBlank()

    /** 把 agent 的日程查询翻译成一句能直接读的答案。 */
    private suspend fun calendarQueryText(scope: String): String {
        val today = java.time.LocalDate.now()
        val date = when (scope.lowercase()) {
            "tomorrow" -> today.plusDays(1)
            "week" -> today
            else -> today
        }
        val schedule = calendar.read(date)
        return dev.lily.app.device.DeviceNarrator.scheduleAnswer(scope.lowercase(), schedule)
    }

    /** 每轮注入的日程小节。 */
    private suspend fun scheduleContextText(): String {
        val schedule = calendar.read(java.time.LocalDate.now())
        return dev.lily.app.device.DeviceNarrator.scheduleSection(schedule)
    }

    /** 把 agent 的音乐指令执行掉，并回报结果。 */
    private fun mediaControlText(action: String): String {
        // 问「现在在放什么」不用执行任何操作，读一下就行。
        if (action.trim().equals("now", ignoreCase = true)) {
            val now = media.nowPlaying()
            return if (now == null) {
                "现在没有在放歌。"
            } else {
                val who = now.artist.ifBlank { "不知道是谁" }
                "现在放的是「${now.title}」（$who）"
            }
        }
        val act = when (action.trim().lowercase()) {
            "play" -> dev.lily.app.device.MediaAction.PLAY
            "pause" -> dev.lily.app.device.MediaAction.PAUSE
            "toggle" -> dev.lily.app.device.MediaAction.TOGGLE
            "next" -> dev.lily.app.device.MediaAction.NEXT
            "previous", "prev" -> dev.lily.app.device.MediaAction.PREVIOUS
            "stop" -> dev.lily.app.device.MediaAction.STOP
            else -> return "不认识这个指令：$action"
        }
        val ok = media.command(act)
        return if (ok) {
            val title = media.currentTitle()
            if (title.isBlank()) "已经${act.label}了。" else "已经${act.label}了，现在放的是「$title」。"
        } else {
            "没能控制音乐，可能手机上没有正在放音的应用。"
        }
    }

    /** 把 agent 的健康查询翻译成一句能直接读的答案。 */
    private suspend fun healthQueryText(metric: String, date: String?): String {
        val day = date?.takeIf { it.isNotBlank() } ?: dev.lily.app.health.HealthService.today()
        val snapshot = health.read(day)
        if (snapshot.isEmpty) return "没有读到 $day 的健康数据。"
        val wanted = when (metric.lowercase()) {
            "steps", "步数" -> setOf("Steps")
            "sleep", "睡眠" -> setOf("Sleep", "SleepStages")
            "heart_rate", "心率" -> setOf("HeartRates", "RestingHeartRate")
            "blood_pressure", "血压" -> setOf("BloodPressure")
            "weight", "体重" -> setOf("Weight")
            "calories", "消耗" -> setOf("Calories")
            "all", "全部" -> emptySet()
            else -> setOf(metric)
        }
        val lines = snapshot.metrics
            .filter { wanted.isEmpty() || it::class.simpleName.orEmpty() in wanted }
            .mapNotNull { dev.lily.health.HealthNarrator.describe(it) }
        return if (lines.isEmpty()) {
            "没有读到 $day 的「$metric」数据。"
        } else {
            lines.joinToString("；")
        }
    }

    /** 默认角色的会话外壳；彻底删除后可丢弃重建，让记忆索引与缓存一起换新。 */
    private var primaryConversation: Conversation? = null

    private val otherConversations = mutableMapOf<String, Conversation>()

    @Synchronized
    internal fun conversation(id: String): Conversation? = when {
        id == AgentDirectory.PRIMARY_ID ->
            primaryConversation ?: Conversation(id).also { primaryConversation = it }
        agentDirectory.find(id) != null -> otherConversations.getOrPut(id) { Conversation(id) }
        else -> null
    }

    /** 发送那一下的「呼」。短音走 SoundPool，按下就响。 */
    internal val chatSounds by lazy { dev.lily.app.ChatSounds(app) }

    /** 群列表。成员关系落 group-chats.json；群消息一屋一文件，跟私聊同一套聊天记录。 */
    internal val groupChats by lazy { dev.lily.app.chat.GroupChatStore.create(app) }

    private val groupRooms = mutableMapOf<String, dev.lily.app.chat.GroupRoom>()

    /** 群聊记录文件：一个群一个，跟私聊一起放在 files/chat 下。 */
    private fun groupHistoryFile(id: String) = File(File(app.filesDir, "chat"), "group-$id.json")

    /** 一间群聊。群被解散或不存在就返回 null，界面自然退回列表。 */
    @Synchronized
    internal fun groupRoom(id: String): dev.lily.app.chat.GroupRoom? {
        if (groupChats.find(id) == null) return null
        return groupRooms.getOrPut(id) {
            dev.lily.app.chat.GroupRoom(
                group = { groupChats.find(id) },
                nameOf = ::agentName,
                ask = { agentId, prompt -> conversation(agentId)?.sayInGroup(prompt) },
                scope = scope,
                stickerFile = { id -> stickers.stickers.value.firstOrNull { it.id == id }?.file },
                stickerNote = { stickerCatalogNote() },
                historyFile = groupHistoryFile(id),
                zone = { dev.lily.app.life.CharacterTime.zone(settings.current.life) },
            )
        }
    }

    /** 她从所有群里退掉；因此散掉的群，聊天记录也跟着删。 */
    private fun forgetAgentInGroups(agentId: String) {
        val before = groupChats.groups.value.map { it.id }.toSet()
        groupChats.forgetAgent(agentId)
        val remaining = groupChats.groups.value.map { it.id }.toSet()
        groupRooms.entries.filter { it.key in before && it.key !in remaining }.forEach { entry ->
            entry.value.clear()
            groupRooms.remove(entry.key)
        }
    }

    /** 界面上显示的名字：平时用她的昵称，没设就用应用名。 */
    internal fun agentName(id: String): String = when (id) {
        AgentDirectory.PRIMARY_ID -> settings.current.persona.nameOr(app.getString(R.string.app_name))
        else -> agentDirectory.find(id)?.persona?.nameOr(app.getString(R.string.app_name)).orEmpty()
    }

    /** 这个人还在不在。删进最近删除、或已经彻底删掉，都算不在 —— 通知不该把她拉出来。 */
    internal fun isAgentAvailable(id: String): Boolean {
        if (id == AgentDirectory.PRIMARY_ID) return agentDirectory.primaryState().deletedAt == null
        // 档案已经不在了（彻底删除）或进了最近删除，都算不可用。
        return agentDirectory.find(id)?.let { it.deletedAt == null } ?: false
    }

    /** 删除的第一段：移入「最近删除」，只打时间戳，一个字节都不删。 */
    internal fun trashAgent(id: String): Boolean = agentDirectory.trash(id)

    /** 从「最近删除」捞回来。 */
    internal fun restoreAgent(id: String): Boolean = agentDirectory.restore(id)

    /** 拉黑 / 解除：不隐藏她，只断她的主动消息、来电与推送。 */
    internal fun setAgentBlocked(id: String, blocked: Boolean): Boolean =
        agentDirectory.setBlocked(id, blocked)

    /**
     * 删除的第二段：物理意义上清空她的一切 ——
     * 索引、会话记录、相册与画像、记忆与向量、关系、梦境、通话记录。
     * 先摘索引 —— 索引写不进去就什么都不删，避免"人没了记录还在"。
     */
    @Synchronized
    internal fun purgeAgent(id: String): Boolean {
        if (id == AgentDirectory.PRIMARY_ID) return purgePrimary()
        if (!agentDirectory.remove(id)) return false
        otherConversations.remove(id)
        // 她的示例池也跟着走：人没了，语气也不该留着。
        styleSampleStores.remove(id)
        // 记着要问的那件事也不留：人没了，没人去问。
        hookStores.remove(id)
        dreamStores.remove(id)
        runCatching { File(app.filesDir, "agents/$id").deleteRecursively() }
        runCatching { File(externalRoot, "agents/$id").deleteRecursively() }
        // 万一以后聊天记录挪出 agents/ 目录，这里兜底一起删。
        runCatching { chatHistoryFile(id).delete() }
        runCatching { File(app.filesDir, "memory-vectors/$id.bin").delete() }
        forgetAgentInGroups(id)
        return true
    }

    /**
     * 默认角色也可以被彻底删掉：她的会话、相册、记忆、头像都清，
     * 设定回到出厂 —— 否则"删了"只是从列表里藏起来，她还会被再次创建出来。
     */
    @Synchronized
    private fun purgePrimary(): Boolean {
        // 默认角色的数据不在 agents/primary：记忆、照片、生成图、通话、做梦都在各自的根目录。
        runCatching { memoryDir.deleteRecursively() }
        runCatching { File(app.filesDir, "agents/${AgentDirectory.PRIMARY_ID}").deleteRecursively() }
        runCatching { File(externalRoot, "agents/${AgentDirectory.PRIMARY_ID}").deleteRecursively() }
        runCatching { File(app.filesDir, "memory-vectors/${AgentDirectory.PRIMARY_ID}.bin").delete() }
        styleSampleStores.remove(AgentDirectory.PRIMARY_ID)
        hookStores.remove(AgentDirectory.PRIMARY_ID)
        dreamStores.remove(AgentDirectory.PRIMARY_ID)
        runCatching { File(app.filesDir, "photos").deleteRecursively() }
        runCatching { File(app.filesDir, "images").deleteRecursively() }
        runCatching { File(app.filesDir, "calls").deleteRecursively() }
        runCatching { File(externalRoot, "dream").deleteRecursively() }
        runCatching { File(app.filesDir, "portrait").deleteRecursively() }
        // 动态（含配图）、生活图库、语音录音与动态收藏也属于她。
        runCatching { File(externalRoot, "feed").deleteRecursively() }
        runCatching { File(externalRoot, "scenery").deleteRecursively() }
        runCatching { File(app.filesDir, "audio").deleteRecursively() }
        runCatching { File(app.filesDir, "saved_posts.json").delete() }
        // 聊天记录也不留：主角色的历史不在 agents/ 目录下，要单独删。
        runCatching { chatHistoryFile(AgentDirectory.PRIMARY_ID).delete() }
        forgetAgentInGroups(AgentDirectory.PRIMARY_ID)

        // 磁盘清完还要清内存：消息行、关系、头像、发图配额与 Agent 缓存；
        // 会话外壳一并丢弃，下次取用时按空记忆重建，不会挂着她删之前的记录。
        session.resetConversation()
        portrait.reset()
        chatImageStore.reset()
        chatImages.reset()
        scenery.reset()
        feedStore.reset()
        savedPosts.reset()
        cachedAgent = null
        primaryConversation = null
        scope.launch(Dispatchers.IO) { runCatching { relationship.reset() } }

        // 设定回到出厂，她以空白档案重新出现，而不是带着旧记忆「重生」。
        runCatching { settings.save(settings.current.copy(persona = AppSettings().persona)) }
        return agentDirectory.clearPrimary()
    }

    /** 启动时清掉已经过了保留期的她。 */
    internal fun purgeExpiredAgents(keepDays: Int) {
        val keep = keepDays * 24L * 60L * 60L * 1000L
        agentDirectory.expiredIds(keep).forEach { runCatching { purgeAgent(it) } }
    }

    @Synchronized
    internal fun activeCallAgentId(): String? =
        if (primaryCall.isInitialized() && call.state.value.active) AgentDirectory.PRIMARY_ID
        else otherConversations.values.firstOrNull { it.hasActiveCall() }?.id

    internal fun isVoiceUsedByAnotherAgent(voice: String, currentId: String): Boolean =
        (currentId != AgentDirectory.PRIMARY_ID && settings.current.persona.voice == voice) ||
            agentDirectory.agents.value.any { it.id != currentId && it.persona.voice == voice }

    internal inner class Conversation(val id: String) {
        val isPrimary = id == AgentDirectory.PRIMARY_ID
        private val files = File(app.filesDir, "agents/$id")
        private val external = File(externalRoot, "agents/$id")
        private fun current(): AppSettings {
            val shared = settings.current
            return if (isPrimary) {
                // 主角色也能单独定发图与背景；没定过就跟随全局默认。
                val primary = agentDirectory.primaryState()
                shared.copy(
                    image = shared.image.copy(
                        enabled = primary.imagesEnabled ?: shared.image.enabled,
                    ),
                    appearance = primary.chatBackground?.let { local ->
                        shared.appearance.copy(background = local)
                    } ?: shared.appearance,
                )
            } else {
                checkNotNull(agentDirectory.find(id)).effectiveSettings(shared)
            }
        }

        val effectiveSettings by lazy {
            if (isPrimary) {
                combine(settings.settings, agentDirectory.primary) { shared, primary ->
                    shared.copy(
                        image = shared.image.copy(
                            enabled = primary.imagesEnabled ?: shared.image.enabled,
                        ),
                        appearance = primary.chatBackground?.let { local ->
                            shared.appearance.copy(background = local)
                        } ?: shared.appearance,
                    )
                }.stateIn(scope, SharingStarted.Eagerly, current())
            } else {
                combine(settings.settings, agentDirectory.agents) { shared, agents ->
                    agents.first { it.id == id }.effectiveSettings(shared)
                }.stateIn(scope, SharingStarted.Eagerly, current())
            }
        }

        /**
         * 允许她发图吗。
         *
         * null 表示「跟随全局默认」——三态开关（开 / 关 / 跟随），
         * 这样全局改一次默认不会把所有角色单独定过的都抹掉。
         */
        fun imagesEnabledOverride(): Boolean? {
            val profile = agentDirectory.find(id)
            return if (isPrimary) agentDirectory.primaryState().imagesEnabled
            else profile?.imagesEnabled
        }

        /** 设置这个角色能不能发图；null 表示回到跟随默认。 */
        fun setImagesEnabled(enabled: Boolean?): Boolean =
            agentDirectory.setImagesEnabled(id, enabled)

        /** 群聊里借她一句话；她的发布/来电/私聊记录都不受影响。 */
        internal suspend fun sayInGroup(prompt: String): String? = session.sayOnce(prompt)

        fun saveSettings(value: AppSettings): Boolean {
            if (!isPrimary) return agentDirectory.update(id, value)
            val global = settings.current
            return settings.save(global.copy(
                persona = value.persona,
                emojiStyle = value.emojiStyle,
                life = value.life,
                // 语速两套朗读引擎共用：只改速度，供应商与两边的 Key/音色都保留。
                tts = global.tts.withSpeed(value.tts.speed),
            ))
        }

        fun saveRelation(relation: RelationSettings): Boolean {
            val saved = if (isPrimary) {
                settings.save(settings.current.copy(relation = relation))
            } else {
                agentDirectory.updateRelation(id, relation)
            }
            if (saved) {
                proactiveScheduler.schedule()
                // 开关一开，答应过的事也该有人去问。
                runCatching { hookScheduler.schedule() }
            }
            return saved
        }

        val portrait by lazy {
            if (isPrimary) this@AppGraph.portrait else dev.lily.app.portrait.PortraitStore(File(files, "portrait"))
        }
        val photos by lazy {
            if (isPrimary) this@AppGraph.photos else dev.lily.app.media.PhotoStore(File(files, "photos"))
        }
        val scenery by lazy {
            if (isPrimary) this@AppGraph.scenery else dev.lily.app.media.SceneryStore(File(external, "scenery"))
        }

        val memory by lazy {
            if (isPrimary) this@AppGraph.memory else FileMemoryStore(File(external, "memory"))
        }
        val memorySearch by lazy {
            HybridMemoryStore(
                notes = memory,
                index = PersistentVectorIndex(File(app.filesDir, "memory-vectors/$id.bin")),
                settings = { settings.current.memoryEmbedding },
                scope = scope,
                embed = { config, inputs ->
                    embeddingClient.embed(checkNotNull(config.requestUrl), config.model.trim(), config.apiKey, inputs)
                },
            )
        }
        val relationship by lazy {
            if (isPrimary) this@AppGraph.relationship else RelationshipStore(memory, scope)
        }
        val dreamStore by lazy {
            dreamStoreFor(id)
        }
        private val dreamScheduler by lazy { DreamScheduler(app, id, dreamStore::config) }
        val dream by lazy {
            if (isPrimary) this@AppGraph.dream else DreamEngine(
                memory = memory,
                settings = ::current,
                llm = llm,
                store = dreamStore,
                rules = RuleStore(memory),
                scope = scope,
                appName = app.getString(R.string.app_name),
                onSchedule = dreamScheduler::schedule,
            )
        }
        val proactive by lazy {
            if (isPrimary) this@AppGraph.proactive else ProactiveEngine(
                store = relationship,
                settings = ::current,
                session = session,
                notify = { text -> notifier.showProactive(text, agentId = id, agentName = current().persona.nameOr(app.getString(R.string.app_name))) },
                llm = llm,
                scope = scope,
                uiVisible = uiVisible,
                appName = app.getString(R.string.app_name),
                decisionFile = File(files, "proactive/last-decision.json"),
                myBirthday = { myProfile.state.value.birthday },
                // 和主 Agent 一样：发图关着就不给她这个工具。
                sendImage = if (current().image.enabled) {
                    { description, selfie -> chatImages.generateAndPost(description, selfie) }
                } else {
                    null
                },
                postDynamic = { text -> postDynamic(text) },
                // 她记着要回头问的事：到期了就兑现。
                hooks = hookStoreFor(id),
                hookContext = { hook -> dreamStore.contextText(hook.anchorLineId) },
            )
        }

        private val sentinel by lazy { newSentinel(session) }
        private var cached: Pair<AppSettings, Agent>? = null

        @Synchronized
        private fun agent(): Agent? {
            val current = current()
            if (!current.configured) return null
            val key = current.copy(memoryEmbedding = MemoryEmbeddingSettings())
            cached?.let { (previous, agent) -> if (previous == key) return agent }
            return newAgent(current, session, memorySearch, relationship, sentinel, tools = null, agentId = id, primary = false).also {
                cached = key to it
            }
        }

        val session: AgentSession by lazy {
            if (isPrimary) {
                this@AppGraph.session
            } else {
                newSession(::agent, { sentinel }, File(File(files, "chat"), "history.json")).apply {
                    renderReply = { text, itemId -> voice.onReply(text, itemId) }
                    onUtterance = { role, text, source ->
                        dream.record(role, text, source)
                        relationship.record(role, text)
                        // 明确要图时先开始生成，和模型回复并行，缩短等待；被删/被拉黑的人不再发图。
                        if (role == "user" && isAgentAvailable(id)) chatImages.prefetch(text)
                    }
                    onReply = { text, reply -> if (this@AppGraph.isAgentAvailable(id)) chatImages.afterReply(text, reply) }
                    onRecall = { text ->
                        val current = agent()
                        if (current is LilyAgent) scope.launch(Dispatchers.IO) { runCatching { current.forget(text) } }
                        dreamStore.forget("user", text)
                    }
                    onEdit = { old, new ->
                        val current = agent()
                        if (current is LilyAgent) scope.launch(Dispatchers.IO) { runCatching { current.reviseUser(old, new) } }
                    }
                    scope.launch(Dispatchers.IO) {
                        runCatching { relationship.load() }
                        runCatching { dreamStore.cleanup() }
                    }
                }
            }
        }

        val callLogs by lazy {
            if (isPrimary) this@AppGraph.callLogs else dev.lily.app.voice.CallLogStore(File(files, "calls"))
        }
        private val localCall = lazy {
            CallController(app, session, ::current, scope, relationship, callLogs,
                canStart = { activeCallAgentId() == null })
                .also { watchCall(id, it) }
        }
        val call get() = if (isPrimary) this@AppGraph.call else localCall.value
        fun hasActiveCall(): Boolean = localCall.isInitialized() && localCall.value.state.value.active

        /** 拉黑或已进最近删除的人，不再主动找上来。默认角色走同一套判断。 */
        private fun silenced(): Boolean {
            val profile = this@AppGraph.agentDirectory.find(id)
            if (profile != null) return profile.blocked || profile.deletedAt != null
            if (id == AgentDirectory.PRIMARY_ID) {
                val state = this@AppGraph.agentDirectory.primaryState()
                return state.blocked || state.deletedAt != null
            }
            return false
        }

        fun ringIncoming() {
            if (silenced()) return
            if (call.ringIncoming()) openCall.value = id
        }

        val voice by lazy {
            if (isPrimary) this@AppGraph.voice
            else VoiceMessages(app, session, ::current, scope, { call }, { openCall.value = id }, File(files, "audio"))
        }
        val chatImages by lazy {
            if (isPrimary) this@AppGraph.chatImages
            else newChatImages(session, ::current, portrait, dev.lily.app.image.ChatImageStore(File(files, "images")), scenery)
        }
    }

    internal fun checkProactiveAgents() {
        // 到点该回应的动态也在这趟里补：她刷到别人动态不必等下一次打开 App。
        feedReactions.processDue()
        // 被拉黑的人都先摘出去：她的主动消息不该在拉黑之后还发进来。
        val spoken = agentDirectory.agents.value.filter { it.deletedAt == null && !it.blocked }
        val primary = agentDirectory.primaryState()
        if (settings.current.relation.proactive && primary.deletedAt == null && !primary.blocked) proactive.check()
        spoken.filter { it.relation.proactive }.forEach { added ->
            conversation(added.id)?.proactive?.check()
        }
    }

    /**
     * 看门狗的一趟：只问到期该问的事。
     *
     * 跟主动开口分开：她答应了要问，就不能等到下一轮主动开口那么久。
     *
     * 闹钟在这趟做完之后才重排：这一趟可能把钩子问掉了，也可能把它挪到了
     * 更晚——重排时看到的是「问完之后的账」，不是「正要问的账」。
     */
    internal fun checkHooks() {
        val primary = agentDirectory.primaryState()
        val engines = mutableListOf<dev.lily.app.relationship.ProactiveEngine>()
        if (primary.deletedAt == null && !primary.blocked) engines += proactive
        agentDirectory.agents.value
            .filter { it.deletedAt == null && !it.blocked }
            .forEach { added -> conversation(added.id)?.proactive?.let { engines += it } }
        if (engines.isEmpty()) {
            runCatching { hookScheduler.schedule() }
            return
        }
        // 每个角色做完各自的那一趟就重排一次闹钟：重排时读到的是「问完之后的账」。
        // schedule() 本身是幂等的（先取消再定），多个角色都排也不打架。
        engines.forEach { engine ->
            engine.checkHooks { runCatching { hookScheduler.schedule() } }
        }
    }

    /**
     * 最近一条钩子什么时候到期；没有挂着的钩子就是 null。
     *
     * 到期的时间可能已经过去了（刚打开 App、或上一趟没问成）。这时不能定在「现在」：
     * 闹钟会立刻响、立刻又定在「现在」，一直空转。所以过期的一律按
     * [HookStore.RETRY_DELAY_MS] 之后算——想马上试的那一次由 [rearmSchedules] 直接叫，
     * 不靠闹钟。
     *
     * 主动开关关着的角色不算：她不开口，答应了的事也先不问。
     */
    private fun nextHookDueAt(): Long? {
        val now = System.currentTimeMillis()
        val primary = agentDirectory.primaryState()
        val mine = if (primary.deletedAt == null && !primary.blocked && settings.current.relation.proactive) {
            hookStoreFor(AgentDirectory.PRIMARY_ID).pending().map { it.effectiveDueAt() }
        } else {
            emptyList()
        }
        val others = agentDirectory.agents.value
            .filter { it.deletedAt == null && !it.blocked && it.relation.proactive }
            .flatMap { hookStoreFor(it.id).pending().map { hook -> hook.effectiveDueAt() } }
        val earliest = (mine + others).minOrNull() ?: return null
        return if (earliest > now) earliest else now + dev.lily.app.relationship.HookStore.RETRY_DELAY_MS
    }

    /** 有没有已经到期、还没问的钩子。 */
    private fun hasOverdueHook(): Boolean {
        val now = System.currentTimeMillis()
        val primary = agentDirectory.primaryState()
        val mine = primary.deletedAt == null && !primary.blocked &&
            hookStoreFor(AgentDirectory.PRIMARY_ID).due(now).isNotEmpty()
        val others = agentDirectory.agents.value
            .filter { it.deletedAt == null && !it.blocked }
            .any { hookStoreFor(it.id).due(now).isNotEmpty() }
        return mine || others
    }

    private fun runDueDreams() {
        dream.runIfDue()
        agentDirectory.agents.value
            .filter { it.deletedAt == null && !it.blocked }
            .forEach { added -> conversation(added.id)?.dream?.runIfDue() }
    }

    /** 系统改时区 / 改时间后，按新的本地时间重排墙钟闹钟（23:30 做梦、主动检查、钩子看门狗）。 */
    fun rearmSchedules() {
        runCatching { dream.schedule() }
        agentDirectory.agents.value.forEach { added -> runCatching { conversation(added.id)?.dream?.schedule() } }
        runCatching { proactiveScheduler.schedule() }
        runCatching { hookScheduler.schedule() }
        runCatching { scheduleNextFeedReaction() }
        // 打开 App 时已经有到期没问的钩子（上回被杀在半路、或刚过点）：现在就试一次。
        // 闹钟那边对过期的一律推后，不然会空转；这第一下得由这里直接叫。
        if (hasOverdueHook()) checkHooks()
    }

    fun start() {
        startup = scope.async(Dispatchers.IO) { prepareSkills() }
        session.renderReply = voice::onReply
        session.onUtterance = { role, text, source ->
            dream.record(role, text, source)
            relationship.record(role, text)
            if (role == "user" && isAgentAvailable(AgentDirectory.PRIMARY_ID)) chatImages.prefetch(text)
        }
        // 撤回：原话不再进模型历史，也不再进夜间做梦的日志。
        session.onRecall = { text ->
            val current = agent()
            if (current is LilyAgent) scope.launch(Dispatchers.IO) { runCatching { current.forget(text) } }
            dreamStore.forget("user", text)
        }
        // 编辑：模型历史里那句也换成新正文，下一轮不会看见两个版本。
        session.onEdit = { old, new ->
            val current = agent()
            if (current is LilyAgent) scope.launch(Dispatchers.IO) { runCatching { current.reviseUser(old, new) } }
        }
        // 发图：优先复用聊天里的旧图，其次生成，最后图库兜底；她已经被删就不再贴。
        session.onReply = { userText, replyText ->
            if (isAgentAvailable(AgentDirectory.PRIMARY_ID)) chatImages.afterReply(userText, replyText)
        }
        scope.launch(Dispatchers.IO) { runCatching { relationship.load() } }
        // 动态落库后若有未抽取的帖子（离线、模型失败、进程被杀），启动时补一遍。
        feedMemory.extractPending()
        // 她该回应的用户动态（到点没回应的）也补一遍。
        feedReactions.processDue()
        scheduleNextFeedReaction()
        scope.launch(Dispatchers.IO) { voice.audio.cleanup() }
        scope.launch(Dispatchers.IO) { dreamStore.cleanup() }
        // 生成的图片沿用同一套「按数量/体积/时间」清理策略。
        scope.launch(Dispatchers.IO) { chatImageStore.cleanup() }
        rearmSchedules()
        ContextCompat.registerReceiver(
            app,
            idleReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_POWER_CONNECTED)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        notifier.createChannels()
        OverlayController(session, accessibilityDevice, title = { settings.current.persona.nameOr(app.getString(R.string.app_name)) }, uiVisible = uiVisible).start(scope)
        runCatching { callCapsule.start(scope) }
        scope.launch(Dispatchers.Main.immediate) {
            session.busy.collect { busy -> if (busy) AgentService.start(app) }
        }
        scope.launch(Dispatchers.Main.immediate) { session.approval.collect(notifier::showApproval) }
        scope.launch(Dispatchers.Main.immediate) { session.question.collect(notifier::showQuestion) }
    }

    private suspend fun prepareSkills() {
        try {
            val info = app.packageManager.getPackageInfo(app.packageName, 0)
            val version = "${BuildConfig.VERSION_CODE}-${info.lastUpdateTime}"
            if (BundledSkills.extract(app.assets, bundledSkillsDir, version)) Log.i(TAG, "skills: bundled skills extracted ($version)")
            skillsDir.mkdirs()
            memoryDir.mkdirs()
        } catch (e: IOException) {
            Log.w(TAG, "skills: cannot extract bundled skills: ${e.message}")
        }
        val result = skills.reload()
        logSkillProblems(result.skills.size, result.problems)
    }

    fun logSkillProblems(count: Int, problems: List<dev.lily.api.SkillProblem>) {
        Log.i(TAG, "reload-skills: $count skills, ${problems.size} problems")
        problems.forEach { p -> Log.w(TAG, "reload-skills: problem ${p.source}${p.line?.let { ":$it" }.orEmpty()} ${p.message}") }
    }

    companion object {
        const val TAG = "Lily"
    }
}
