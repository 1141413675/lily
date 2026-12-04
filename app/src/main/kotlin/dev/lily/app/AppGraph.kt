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
import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.heart.HeartConversationListener
import dev.lily.app.heart.HeartModule
import dev.lily.app.heart.HeartStore
import dev.lily.app.heart.LlmHeartJudge
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.AgentProfile
import dev.lily.app.memory.HybridMemoryStore
import dev.lily.app.relationship.ProactiveEngine
import dev.lily.app.relationship.ProactiveScheduler
import dev.lily.app.relationship.ProactiveStateStore
import dev.lily.app.relationship.ProactiveWakePlanner
import dev.lily.app.relationship.RelationshipPrompt
import dev.lily.app.relationship.RelationshipStore
import dev.lily.app.safety.SafetyStore
import dev.lily.app.schedule.DayPlanRequest
import dev.lily.app.schedule.DayPlanService
import dev.lily.app.schedule.DayPlanStore
import dev.lily.app.schedule.LlmDayPlanSource
import dev.lily.app.session.AgentSession
import dev.lily.app.session.SessionTexts
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.MemoryEmbeddingSettings
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.settings.SettingsStore
import dev.lily.app.settings.VendorCapability
import dev.lily.app.settings.runtime
import dev.lily.app.trace.RecordingDevice
import dev.lily.app.trace.TraceWriter
import dev.lily.app.voice.CallController
import dev.lily.app.voice.VoiceMessages
import dev.lily.app.wellbeing.OrphanData
import dev.lily.app.wellbeing.UserData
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
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import dev.lily.sentinel.PolicySentinel
import dev.lily.skills.DirectorySkillRepository
import kotlinx.coroutines.CancellationException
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
    /**
     * 所有角色（含主角色）的档案。主角色只是 id=primary 的那一条；
     * 升级时把旧版本住在全局设置里的她读成档案，之后只认这一份。
     */
    internal val agentDirectory by lazy {
        AgentDirectory.create(app) {
            // 旧版本的主角色住在全局设置里。密钥库不可用时（例如单元测试环境）
            // 读不到也不要拖垮整台 App：先用空白档案起来，用户重新填即可。
            runCatching { settings.legacyProfile }
                .getOrElse { AgentProfile(AgentDirectory.PRIMARY_ID, dev.lily.app.persona.PersonaSettings()) }
        }
    }

    /**
     * 用量记账：只存在本机，用来回答「这个 App 花了多少」。
     *
     * 所有模型客户端都从这里过一遍，所以聊天、操作、发动态、做梦、主动开口
     * 一次都不漏。
     */
    val usageStore by lazy { dev.lily.app.usage.UsageStore(File(app.filesDir, "usage.json")) }

    /**
     * 模型能力目录：内置表兜底，配置了方舟 Key 时用 `GET /api/v3/models` 刷新。
     *
     * 构造时先读盘上的缓存，再安装到 [ModelDirectoryRegistry]；
     * 这样所有通过 `settings.runtime.chatModel()` 拿配置的地方都能看到真实能力。
     * 刷新失败/离线只会继续用内置表，不影响任何现有流程。
     */
    val modelDirectory: dev.lily.app.settings.ArkModelDirectory =
        dev.lily.app.settings.ArkModelDirectory(
            cacheFile = File(app.filesDir, "model-directory/ark-models.json"),
            builtin = dev.lily.app.settings.ArkCatalog.toModelInfos(),
        ).also { dev.lily.app.settings.ModelDirectoryRegistry.current = it }

    /** 包一层记用量；记账出问题也不该影响对话。 */
    private val llm: LlmClientFactory = LlmClientFactory { config ->
        dev.lily.app.usage.UsageRecordingClient(baseLlm.create(config)) { model, input, output, cached ->
            usageStore.record(model, input, output, cached)
        }
    }

    /** 主角色的记忆库；和 [Conversation.memory] 是同一个实例，不另开一份。 */
    val memory: MemoryStore get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).memory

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
        return agentDirectory.profiles.value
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

    val notifier by lazy { Notifier(app) { agentName(AgentDirectory.PRIMARY_ID) } }

    val reminderScheduler by lazy { AlarmReminderScheduler(app) }

    /** Services ticked on the 服务 screen; keys live in the encrypted settings file. */
    val mcpSettings: McpSettingsStore by lazy { McpSettingsStore.create(app, settings.secret) }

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
                val chat = RuntimeCapabilities(s).chat()
                dev.lily.app.safety.RefusalStore.Info(
                    provider = android.net.Uri.parse(chat.baseUrl).host ?: chat.baseUrl,
                    model = chat.model,
                    style = agentDirectory.primary.value.persona.expression.label,
                )
            },
        )
    }

    val sentinel get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).sentinel

    /** 主角色的会话；和 [Conversation.session] 是同一个实例。 */
    val session: AgentSession get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).session

    /** 聊天记录文件：主角色放 files/chat，其余角色跟着各自的 agents 目录走。 */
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
        experience: ExperienceLog? = null,
        heart: HeartConversationListener? = null,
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
            experience = experience,
            heart = heart,
        )

    /** 通话页的语音层：录音、识别、朗读；只调用 [AgentSession.submit]，不改变 agent 行为。 */
    val callLogs get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).callLogs

    val call get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).call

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
                            since = state.since,
                            muted = state.muted,
                        )
                    }
                }
            }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * 消息层的语音：聊天里的语音消息与语音回复。音频落在 `<files>/audio`，聊天行只存路径。
     */
    val voice get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).voice

    /** 带上发起来电的角色 ID，避免切换会话时打开错的人。 */
    val openCall = MutableStateFlow<String?>(null)

    /** 通知带上发出消息的角色 ID，由导航消费。 */
    val openChat = MutableStateFlow<String?>(null)

    /** 关系档案：现有 Markdown 记忆里的 `relationship/profile.md`，不新开存储。 */
    val relationship get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).relationship

    /** 表情素材库：`<files>/stickers`，只存本机。 */
    val stickers by lazy { dev.lily.app.media.StickerStore(File(externalRoot, "stickers")) }

    /** 聊天照片：主角色那一份；别的角色各用自己的目录。 */
    val photos get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).photos

    /** 生活分享图库：用户自建、按地点标签，她按聊天上下文挑图。 */
    val scenery get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).scenery

    /** 她主动发图：生成图只落应用私有目录 `<files>/images`；复用与图库只引用原文件。 */
    val chatImageStore get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).imageStore

    /** 方舟图片生成；无 Key、网络或额度失败都返回 null，由发图逻辑静默降级。 */
    private val imageGenerator by lazy { dev.lily.app.image.ImageGenerator() }

    /** 生图请求里的终端用户标识：本机生成一次、哈希后发出去，不读设备标识。 */
    private val imageIdentity by lazy {
        dev.lily.app.image.ImageIdentityStore(File(app.filesDir, "image/safety-id.txt"))
    }

    /**
     * 按「发图」页的设置生成一张图。聊天发图与动态配图共用这一条链路。
     *
     * 生图用哪家由「发图」页决定；只有**发图厂商就是聊天厂商**时，
     * 才沿用聊天那家的 Key——否则会把别家的 Key 发到不认的接口上。
     *
     * 聊天默认 1K：手机屏幕上与 2K 看不出差别，单张成本低四成以上；
     * 动态配图仍按画面需要传高清像素。
     */
    private suspend fun generateImage(
        prompt: String,
        references: List<File>,
        size: String = "1K",
    ): ByteArray? {
        val image = RuntimeCapabilities(settings.current).of(VendorCapability.IMAGE)
        // 整包里这家本来能生图、但用户没选模型：按「未配置」报出来，不悄悄用包里的默认顶上。
        if (image.model.isBlank()) {
            val reason = if (settings.current.usesVendorPack &&
                !settings.current.unified.vendor.supportsImage
            ) {
                "未配置生图模型：当前服务方没有生图能力，请在统一接入面板单独配置生图"
            } else {
                "未配置生图模型，请先在统一接入面板选择生图模型"
            }
            throw dev.lily.app.image.ImageGenerationException("", reason)
        }
        if (!image.available) {
            val reason = when {
                image.apiKey.isBlank() -> "未配置生图密钥"
                image.baseUrl.isBlank() -> "未配置生图服务地址"
                else -> "生图能力未配置"
            }
            throw dev.lily.app.image.ImageGenerationException(image.model, reason)
        }
        // 生成链路的失败统一抛 ImageGenerationException，带上实际模型与供应商返回片段；
        // 不在这里吞成 null，调用方才能区分「未配置」与「调用失败」。
        val result = imageGenerator.generate(
            baseUrl = image.baseUrl,
            apiKey = image.apiKey,
            model = image.model,
            prompt = prompt,
            references = references,
            size = size,
            safetyIdentifier = imageIdentity.value(),
        ) ?: throw dev.lily.app.image.ImageGenerationException(image.model, "接口没有返回图片数据")
        // 接口返回的 usage 接进本机用量账，生图成本也能按月统计。
        usageStore.recordImage(
            model = image.model,
            generatedImages = result.usage.generatedImages,
            inputImages = result.usage.inputImages,
            outputTokens = result.usage.outputTokens,
        )
        return result.bytes
    }

    /** 一套标准参考图共几张。 */
    val appearanceRefCount: Int get() = dev.lily.app.image.AppearanceRefPrompts.shots.size

    /** 生成一套标准参考图的预计花费；价格表里没有当前生图模型时返回 null。 */
    fun appearanceRefCostLabel(): String? {
        val model = RuntimeCapabilities(settings.current).of(VendorCapability.IMAGE).model
        val perImage = dev.lily.app.settings.ArkCatalog.byId(model)?.perImage ?: return null
        return "约 ¥%.2f".format(perImage * appearanceRefCount)
    }

    /**
     * 生成一套标准参考图（正脸特写 / 半身 / 全身 / 侧脸），直接写进角色的外貌参考图。
     *
     * 只按人设文字生成，不拿已有参考图当参考——用上一轮参考图再生成会自引用漂移，
     * 越生成越不像。四张全部成功才替换旧的一组；只成一部分时保留旧图，避免越换越少。
     * 返回最终保存的张数，0 表示这次没有改动。
     */
    suspend fun generateAppearanceRefs(
        store: dev.lily.app.portrait.AppearanceRefsStore,
        name: String,
        appearance: String,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Int {
        val shots = dev.lily.app.image.AppearanceRefPrompts.shots
        val dir = File(app.cacheDir, "refgen")
        dir.mkdirs()
        val created = mutableListOf<File>()
        shots.forEachIndexed { index, shot ->
            val bytes = try {
                generateImage(
                    prompt = dev.lily.app.image.AppearanceRefPrompts.prompt(shot, name, appearance),
                    references = emptyList(),
                    // 参考图会被反复用，给一档更清晰的尺寸；成本在生成前已告知用户。
                    size = "2K",
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 参考图生成失败按张计入结果；四张不全就保留旧的一组。
                null
            }
            if (bytes != null) {
                val file = File(dir, "ref-${shot.name.lowercase()}-${System.currentTimeMillis()}.jpg")
                if (runCatching { file.writeBytes(bytes) }.isSuccess && file.length() > 0) {
                    created += file
                }
            }
            onProgress(index + 1, shots.size)
        }
        val complete = created.size == shots.size
        val saved = if (complete || store.refs.value.isEmpty()) {
            if (complete) store.refs.value.forEach { store.remove(it.path) }
            created.forEach { store.add(it) }
            store.refs.value.size
        } else {
            0
        }
        created.forEach { runCatching { it.delete() } }
        return saved
    }

    /** 发图：只在角色调用 `send_image` 工具时生成；不按关键词自动补图。 */
    val chatImages get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).chatImages

    private fun newChatImages(
        session: AgentSession,
        settings: () -> RoleSettings,
        portrait: dev.lily.app.portrait.PortraitStore,
        appearanceRefs: dev.lily.app.portrait.AppearanceRefsStore,
        images: dev.lily.app.image.ChatImageStore,
        experience: ExperienceLog? = null,
    ) = dev.lily.app.image.ChatImages(
            settings = settings,
            items = { session.items.value },
            portraitFile = { portrait.displayFile() },
            appearanceRefs = { appearanceRefs.files() },
            store = images,
            post = { session.postAssistantImage(it) },
            generate = { prompt, references -> generateImage(prompt, references) },
            promptFor = { selfie, context, referenceCount ->
                val current = settings()
                dev.lily.app.image.ImagePrompt.build(
                    selfie,
                    context,
                    current.persona.nameOr(app.getString(R.string.app_name)),
                    current.life,
                    referenceCount = referenceCount,
                )
            },
            experience = experience,
        )

    /** 头像：主角色那一份；别的角色各用自己的目录。 */
    val portrait get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).portrait

    /** 角色外貌参考图：主角色那一份；生图时优先用它们锁脸，没有才用头像。 */
    val appearanceRefs get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).appearanceRefs

    /** 用户本人档案：`<files>/profile/me.json`，不碰她的人设键。 */
    val myProfile by lazy { dev.lily.app.profile.MyProfileStore(File(app.filesDir, "profile/me.json")) }

    /** 用户自己的头像：`<files>/profile/avatar`，与她的 [portrait] 分开。 */
    val myAvatar by lazy { dev.lily.app.portrait.PortraitStore(File(app.filesDir, "profile/avatar")) }

    /** 克隆音色的本地索引：只存云端 uri 与名称，样本不落盘。 */
    val clones by lazy { dev.lily.app.voice.ClonedVoiceStore(File(app.filesDir, "voices")) }

    /** 她自己的动态：`<files>/feed`，只存本机；生成见 [feed]。 */
    val feedStore by lazy { dev.lily.app.feed.FeedStore(File(externalRoot, "feed")) }

    /** 动态是整台设备的，但由主角色来写：读她那一份设置。 */
    private fun primaryRole(): RoleSettings = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).current()

    /** 动态生成：只负责她发的那一条和她自己指定的配图；时间按本机时区。 */
    val feed by lazy {
        dev.lily.app.feed.FeedEngine(
            store = feedStore,
            settings = ::primaryRole,
            appName = app.getString(R.string.app_name),
            // 外貌参考图优先；没有才用头像当身份锚点。
            portraitFile = { portrait.displayFile() },
            appearanceRefs = { appearanceRefs.files() },
            generate = { prompt, references, size -> generateImage(prompt, references, size) },
        )
    }

    /** 动态配图：`<files>/feed/images`，复制落盘，原图不动。 */
    val feedPhotos by lazy { dev.lily.app.media.PhotoStore(File(externalRoot, "feed/images")) }

    /** 动态收藏：本机单独一个文件，不动动态库与记忆。 */
    val savedPosts by lazy { dev.lily.app.feed.SavedPostsStore(File(app.filesDir, "saved_posts.json")) }

    /** 发一条用户动态：附件复制、落库、失败清理都在这里，界面只管调用与展示结果。 */
    val feedPublisher by lazy {
        dev.lily.app.feed.FeedPublisher(
            store = feedStore,
            photos = feedPhotos,
            onPublished = { post ->
                // 只抽记忆、告诉她一声；赞不赞、评不评由她决定。
                feedMemory.extract(post.id)
                notifyFeedPost(post)
            },
        )
    }

    /** 动态 → 记忆自动抽取；情绪只更新关系心情。 */
    val feedMemory by lazy {
        dev.lily.app.feed.FeedMemory(
            store = feedStore,
            memory = memory,
            settings = ::primaryRole,
            llm = llm,
            scope = scope,
            onMood = { mood, basis -> relationship.setMood(mood, basis, System.currentTimeMillis()) },
        )
    }

    /**
     * 动态页上的手动互动：她调用工具时才看、才点赞、才评论、才回复评论。
     *
     * 系统不再定时替她来做这些事，也不替她决定说什么。
     */
    val feedReactions by lazy {
        dev.lily.app.feed.FeedReactions(store = feedStore)
    }

    /**
     * 用户发动态 / 评论时告诉她一声，像好友动态提醒：只让她知道，不触发回复。
     * 看不看、赞不赞、回不回，仍由她在对话里自己决定。
     */
    private fun notifyFeed(note: String) {
        conversation(AgentDirectory.PRIMARY_ID)?.session?.noteFeed(note)
    }

    private fun notifyFeedPost(post: dev.lily.app.feed.FeedStore.Post) {
        val body = post.text.trim().ifBlank { "一条没有文字的动态" }
        val images = if (post.images.isEmpty()) "" else "（配图 ${post.images.size} 张）"
        notifyFeed(
            "[动态通知] 用户刚发了一条动态（${post.id}）：$body$images。" +
                "可以用 feed_read 看看；要不要点赞、评论，由你决定。",
        )
    }

    /** 用户评论动态：落库后只告诉她一声，回不回、跟到哪儿都由她判断。 */
    internal fun commentOnFeed(postId: String, text: String, parentId: String?): dev.lily.app.feed.FeedStore.Post? {
        val updated = feedStore.addComment(postId, "你", text, System.currentTimeMillis(), parentId)
            ?: return null
        val comment = updated.comments.lastOrNull() ?: return updated
        val where = if (updated.author == dev.lily.app.feed.FeedStore.AUTHOR_HER) "你的动态" else "动态"
        notifyFeed(
            "[动态通知] 用户在${where}（${updated.id}）下评论了（评论 ${comment.id}）：「${comment.text}」。" +
                "想回就用 feed_reply；要不要回、跟到哪儿，由你决定。",
        )
        return updated
    }

    val proactiveScheduler by lazy {
        ProactiveScheduler(app, nextAt = {
            val now = System.currentTimeMillis()
            agentDirectory.profiles.value
                .asSequence()
                .filter { it.deletedAt == null && !it.blocked && it.relation.proactive }
                .mapNotNull { profile -> conversation(profile.id)?.nextProactiveReviewAt(now) }
                .minOrNull()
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
    val proactive get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).proactive

    /**
     * 她发一条动态。
     *
     * 走 [FeedEngine.shouldPost] 的同一套频率规则：每天不超过 3 条、间隔至少 4 小时。
     * 工具调用也必须守规矩，否则她能一口气连发一串。
     */
    internal suspend fun postDynamic(
        text: String,
        photoKind: String? = null,
        photoDescription: String? = null,
        explicit: Boolean = false,
        agentId: String = AgentDirectory.PRIMARY_ID,
    ): String {
        val experience = conversation(agentId)?.experience
        val session = conversation(agentId)?.session
        val body = text.trim()
        if (body.isEmpty()) {
            recordDynamic(experience, null, EventOutcome.FAILED, "内容为空", null, explicit)
            session?.postFailure("动态没有发出去：内容是空的。")
            return "要发的内容是空的，没发出去。"
        }
        val rawKind = photoKind?.trim().orEmpty()
        val description = photoDescription?.trim().orEmpty()
        val spec = when {
            rawKind.isEmpty() && description.isEmpty() -> null
            rawKind.isEmpty() -> {
                recordDynamic(experience, null, EventOutcome.FAILED, "只给了画面描述，没给配图类型", body, explicit)
                session?.postFailure("动态没有发出去：配了图就要给 photo_kind。")
                return "配了图就要给 photo_kind（selfie / candid / scene），这次没发出去。"
            }
            description.isEmpty() -> {
                recordDynamic(experience, null, EventOutcome.FAILED, "配图缺少画面描述", body, explicit)
                session?.postFailure("动态没有发出去：配图缺少 photo_description。")
                return "配了图就要给 photo_description，这次没发出去。"
            }
            else -> {
                val kind = dev.lily.app.image.FeedPhotoKind.of(rawKind)
                if (kind == null) {
                    recordDynamic(experience, null, EventOutcome.FAILED, "不认识的配图类型：$rawKind", body, explicit)
                    session?.postFailure("动态没有发出去：配图类型「$rawKind」不认识。")
                    return "配图类型只认 selfie / candid / scene，这次没发出去。"
                }
                dev.lily.app.feed.FeedEngine.PhotoSpec(kind, description)
            }
        }
        val at = System.currentTimeMillis()
        return when (val result = feed.post(body, spec, explicit, at)) {
            is dev.lily.app.feed.FeedEngine.PostResult.Saved -> {
                recordDynamic(
                    experience = experience,
                    postId = result.post.id,
                    outcome = EventOutcome.SUCCESS,
                    reason = null,
                    body = body,
                    explicit = explicit,
                    photoKind = result.photo?.kind?.name?.lowercase(),
                )
                buildString {
                    append(if (result.photo == null) "动态已经发出去了。" else "动态和配图已经发出去了。")
                    result.photo?.note?.let { append("配图改成了场景图：").append(it).append("。") }
                }
            }
            is dev.lily.app.feed.FeedEngine.PostResult.Rejected -> {
                recordDynamic(experience, null, EventOutcome.BLOCKED, result.reason, body, explicit)
                session?.postFailure("动态没有发出去：${result.reason}。")
                if (explicit) "今天已经发到上限了，明天再发。" else "今天已经发得够多了，过一会儿再说。"
            }
            is dev.lily.app.feed.FeedEngine.PostResult.Failed -> {
                recordDynamic(experience, null, EventOutcome.FAILED, result.reason, body, explicit)
                session?.postFailure("动态没有发出去：${result.reason}。")
                "动态没有发出去：${result.reason}。"
            }
        }
    }

    /** 动态读不出来时，除了把原因给模型，也在聊天里留一行可见结果。 */
    private fun feedRead(agentId: String, limit: Int): String {
        val text = feedReactions.read(limit)
        if (feedStore.loadFailed.value) conversation(agentId)?.session?.postFailure(text)
        return text
    }

    /** 动态互动工具的公共出口：用这个角色自己的名字落库；失败同时写进聊天，不静默吞掉。 */
    private fun feedAction(
        agentId: String,
        action: (name: String, experience: ExperienceLog?) -> dev.lily.app.feed.FeedReactions.Result,
    ): String {
        val conv = conversation(agentId)
        val fallback = app.getString(R.string.app_name)
        val name = conv?.current()?.persona?.nameOr(fallback)?.takeIf { it.isNotBlank() } ?: fallback
        val result = action(name, conv?.experience)
        if (!result.ok) conv?.session?.postFailure(result.message)
        return result.message
    }

    /** 发动态出口的事件：成功带动态 id，失败/被拦都写原因。 */
    private fun recordDynamic(
        experience: ExperienceLog?,
        postId: String?,
        outcome: String,
        reason: String?,
        body: String?,
        explicit: Boolean,
        photoKind: String? = null,
    ) {
        val log = experience ?: return
        val what = body?.trim()?.take(120).orEmpty()
        val summary = when (outcome) {
            EventOutcome.SUCCESS -> if (what.isBlank()) "发了一条动态" else "发了一条动态：$what"
            else -> "这次没发动态：${reason ?: "未知原因"}"
        }
        log.record(
            actor = EventActor.SELF,
            channel = EventChannel.FEED,
            action = EventAction.POST_DYNAMIC,
            target = postId,
            summary = summary,
            outcome = outcome,
            reason = reason,
            artifacts = listOfNotNull(postId),
            meta = buildMap {
                put("explicit", explicit.toString())
                photoKind?.let { put("photoKind", it) }
            },
        )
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

    val dream get() = checkNotNull(conversation(AgentDirectory.PRIMARY_ID)).dream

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

    /** 主角色的 agent；和其它角色走同一段装配，只是 id 是 primary。 */
    fun agent(): Agent? = conversation(AgentDirectory.PRIMARY_ID)?.agent()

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
        current: RoleSettings,
        session: AgentSession,
        memory: MemoryStore,
        relationship: RelationshipStore,
        sentinel: PolicySentinel,
        tools: McpToolProvider?,
        agentId: String,
        /** 她自己的作息与今天安排；每轮注入。 */
        lifeContext: suspend () -> String = { "" },
        /** 会话级上下文：改设定重建 Agent 时原样传回来，历史不丢。 */
        chatMemory: dev.lily.agent.ChatMemory = dev.lily.agent.ChatMemory(),
        /** 睡着时被这条消息叫醒；醒着返回 null。 */
        wakeUp: suspend () -> dev.lily.agent.WakeUp? = { null },
    ): Agent {
        // 少样本池是这个角色自己的：她的示范里只有她说过的话。
        val samples = styleSamplesFor(agentId)
        // 联网与读链接跟着整包走；没接这一项就不给工具，她也就不会假装查得到。
        val runtime = RuntimeCapabilities(current.base, current.persona)
        val webCapability = dev.lily.app.web.WebCapabilityFactory.of(runtime)
        val webSearch: (suspend (String) -> String)? =
            if (webCapability == null || !runtime.of(VendorCapability.WEB_SEARCH).available) {
                null
            } else {
                { query: String -> webCapability.search(query) }
            }
        val readUrl: (suspend (String) -> String)? =
            if (webCapability == null || !runtime.of(VendorCapability.READ_URL).available) {
                null
            } else {
                { url: String -> webCapability.read(url) }
            }
        // 发图工具与提示词里的能力说明共用一个判据：开关开着且运行时真的能生图。
        val canSendImage = current.canSendImage
        return LilyAgent(
            chat = llm.create(
                runtime.chatModel(ModelRole.CHAT).copy(
                    // 按人设长度收紧硬上限：偏短句 350、偏细腻 700；正常回复远低于上限，只挡超长输出。
                    maxTokens = if (current.persona.length == dev.lily.app.persona.Length.SHORT) 350 else 700,
                ),
            ),
            // 操作模型只用来读屏、点按钮：温度按用途压到 0，不跟聊天那个可调值走。
            operator = llm.create(runtime.operatorModel().copy(temperature = ModelTuning.OPERATOR)),
            device = device,
            memory = memory,
            skills = skills,
            sentinel = sentinel,
            users = session,
            reminders = reminderScheduler,
            // 只有主角色能替用户操作手机：这是能力边界，不是身份分支。
            config = current.agentConfig().copy(phoneTasks = agentId == AgentDirectory.PRIMARY_ID),
            persona = dev.lily.app.persona.PersonaPrompt.rewrite(
                dev.lily.agent.Prompts.DEFAULT_PERSONA,
                current.persona,
                current.emojiStyle,
                // 没设昵称时用当前应用名，改 app_name 后重新构建 Agent 即生效。
                fallbackName = app.getString(R.string.app_name),
                replyMode = current.replyMode,
                life = current.life,
                canSendImage = canSendImage,
                // 动态互动工具在每台装了动态页的设备上都会挂上。
                canUseFeed = true,
            ),
            idFactory = runIds::next,
            lastInteraction = { relationship.state.value.previousContactAt.takeIf { it > 0 } },
            // 时间按这个角色对应的城市算；她的作息、问候都以这条为唯一来源。
            zone = { dev.lily.app.life.CharacterTime.zone(current.life) },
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
            lifeContext = lifeContext,
            safetyAudit = { safetyStore.record(it) },
            refusal = refusals,
            externalTools = tools,
            // 「她的身体」：设备给不了、或没配置生图模型与密钥，就不给她这个工具。
            // 提示词里的发图能力说明也只按同一个判据注入；工具不在时她不会宣称能发。
            sendImage = if (canSendImage) {
                val images = checkNotNull(conversation(agentId)).chatImages
                { description, selfie -> images.generateAndPost(description, selfie) }
            } else {
                null
            },
            postDynamic = { text, photo ->
                postDynamic(
                    text,
                    photoKind = photo?.kind,
                    photoDescription = photo?.description,
                    explicit = true,
                    agentId = agentId,
                )
            },
            feedRead = { limit -> feedRead(agentId, limit) },
            feedLike = { postId -> feedAction(agentId) { _, exp -> feedReactions.like(postId, exp) } },
            feedComment = { postId, text ->
                feedAction(agentId) { name, exp -> feedReactions.comment(postId, text, name, exp) }
            },
            feedReply = { postId, commentId, text ->
                feedAction(agentId) { name, exp -> feedReactions.reply(postId, commentId, text, name, exp) }
            },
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
            // 同一会话固定缓存键：长人设、长记忆都在前缀里，稳定键更容易命中缓存。
            cacheKey = "agent:$agentId",
            chatMemory = chatMemory,
            wakeUp = wakeUp,
        )
    }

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

    /** 所有会话，主角色也在里面；主角色只是 id=primary。 */
    private val conversations = mutableMapOf<String, Conversation>()

    @Synchronized
    internal fun conversation(id: String): Conversation? =
        if (id != AgentDirectory.PRIMARY_ID && agentDirectory.find(id) == null) null
        else conversations.getOrPut(id) { Conversation(id) }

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
                // 群里的时区按**正在说话的那个人**取；每个人有自己的城市。
                zone = { agentId -> dev.lily.app.life.CharacterTime.zone(
                    conversation(agentId)?.profile()?.life
                        ?: agentDirectory.primary.value.life,
                ) },
                // 群聊也是聊天出口：谁说了什么，记进谁自己的经历事件流。
                recordReply = { agentId, text, sticker ->
                    conversation(agentId)?.experience?.record(
                        actor = EventActor.SELF,
                        channel = EventChannel.CHAT,
                        action = EventAction.SEND_MESSAGE,
                        target = "group",
                        summary = text.ifBlank { "发了一个表情" },
                        artifacts = listOfNotNull(sticker),
                        meta = mapOf("scope" to "group", "groupId" to id),
                    )
                },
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
    internal fun agentName(id: String): String =
        agentDirectory.find(id)?.persona?.nameOr(app.getString(R.string.app_name)).orEmpty()

    /** 这个人还在不在。删进最近删除、或已经彻底删掉，都算不在 —— 通知不该把她拉出来。 */
    internal fun isAgentAvailable(id: String): Boolean =
        agentDirectory.find(id)?.deletedAt == null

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
        val old = conversations.remove(id)
        if (id == AgentDirectory.PRIMARY_ID) {
            // 主角色不能从索引里摘掉：档案回到出厂，数据全清。
            if (!agentDirectory.resetPrimary()) return false
        } else if (!agentDirectory.remove(id)) {
            return false
        }
        // 她的示例池也跟着走：人没了，语气也不该留着。
        styleSampleStores.remove(id)
        // 记着要问的那件事也不留：人没了，没人去问。
        hookStores.remove(id)
        dreamStores.remove(id)
        // 数据按清单里的每角色位置清：主角色在根目录，其余在 agents/<id>，技能与配置不在其中。
        UserData.rolePaths(id, app.filesDir, externalRoot).forEach { runCatching { it.deleteRecursively() } }
        if (id == AgentDirectory.PRIMARY_ID) {
            // 动态（含配图）与收藏也属于她；这是整台设备唯一的一条流。
            runCatching { File(externalRoot, "feed").deleteRecursively() }
            runCatching { File(app.filesDir, "saved_posts.json").delete() }
            feedStore.reset()
            savedPosts.reset()
        }
        forgetAgentInGroups(id)

        // 会话外壳丢弃：内存里的消息行、关系、头像、发图配额与 Agent 缓存一起换新，
        // 下次取用时按空档案重建，不会挂着她删之前的记录。
        runCatching { old?.session?.resetConversation() }
        scope.launch(Dispatchers.IO) { runCatching { old?.relationship?.reset() } }
        return true
    }

    /** 启动时清掉已经过了保留期的她，再按引用关系清一次孤儿目录。 */
    internal fun purgeExpiredAgents(keepDays: Int) {
        val keep = keepDays * 24L * 60L * 60L * 1000L
        agentDirectory.expiredIds(keep).forEach { runCatching { purgeAgent(it) } }
        // 档案读不出来（列表为空）时清扫函数会自行跳过，避免把所有人删光。
        val known = agentDirectory.profiles.value.map { it.id }.toSet()
        runCatching { OrphanData.sweepRoleDirs(app.filesDir, externalRoot, known) }
    }

    @Synchronized
    internal fun activeCallAgentId(): String? =
        conversations.values.firstOrNull { it.hasActiveCall() }?.id

    internal fun isVoiceUsedByAnotherAgent(voice: String, currentId: String): Boolean =
        agentDirectory.profiles.value.any { it.id != currentId && it.persona.voice == voice }

    internal inner class Conversation(val id: String) {
        /** 只用于界面分组：动态只有主角色那一条流。装配逻辑不看它。 */
        val isPrimary get() = id == AgentDirectory.PRIMARY_ID
        private val storage = RoleStorage(id)

        /** 这个角色当前那一份档案；主角色也是普通一条。 */
        fun profile(): AgentProfile = agentDirectory.find(id)
            ?: AgentProfile(id = id, persona = dev.lily.app.persona.PersonaSettings())

        /** 这一刻生效的设置：全局基础设施 + 这个角色自己的档案。 */
        fun current(): RoleSettings = RoleSettings(settings.current, profile())

        val effectiveSettings: StateFlow<RoleSettings> by lazy {
            combine(settings.settings, agentDirectory.profiles) { shared, profiles ->
                RoleSettings(shared, profiles.firstOrNull { it.id == id } ?: profile())
            }.stateIn(scope, SharingStarted.Eagerly, current())
        }

        /**
         * 允许她发图吗。
         *
         * null 表示「跟随全局默认」——三态开关（开 / 关 / 跟随），
         * 这样全局改一次默认不会把所有角色单独定过的都抹掉。
         */
        fun imagesEnabledOverride(): Boolean? = agentDirectory.find(id)?.imagesEnabled

        /** 设置这个角色能不能发图；null 表示回到跟随默认。 */
        fun setImagesEnabled(enabled: Boolean?): Boolean =
            agentDirectory.setImagesEnabled(id, enabled)

        /** 群聊里借她一句话；她的发布/来电/私聊记录都不受影响。 */
        internal suspend fun sayInGroup(prompt: String): String? = session.sayOnce(prompt)

        /** 保存这个角色自己的设定；整台设备的基础设施不动。 */
        fun saveSettings(value: RoleSettings): Boolean = agentDirectory.update(id) {
            it.copy(
                persona = value.persona.copy(nickname = value.persona.nickname.trim()),
                life = value.life,
                emojiStyle = value.emojiStyle,
                speechSpeed = value.speechSpeed,
            )
        }

        fun saveRelation(relation: RelationSettings): Boolean {
            val saved = agentDirectory.updateRelation(id, relation)
            if (saved) {
                proactiveScheduler.schedule()
                // 开关一开，答应过的事也该有人去问。
                runCatching { hookScheduler.schedule() }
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
                index = PersistentVectorIndex(File(app.filesDir, "memory-vectors/$id.bin")),
                settings = { settings.current.memoryEmbedding },
                scope = scope,
                embed = { config, inputs ->
                    embeddingClient.embed(checkNotNull(config.requestUrl), config.model.trim(), config.apiKey, inputs)
                },
            )
        }
        val relationship by lazy { RelationshipStore(memory, scope) }
        val dreamStore by lazy {
            dreamStoreFor(id)
        }
        private val dreamScheduler by lazy { DreamScheduler(app, id, dreamStore::config) }
        val dream by lazy {
            DreamEngine(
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
            ProactiveEngine(
                store = relationship,
                settings = ::current,
                session = session,
                notify = { text ->
                    notifier.showProactive(
                        text,
                        agentId = id,
                        agentName = profile().persona.nameOr(app.getString(R.string.app_name)),
                    )
                },
                llm = llm,
                scope = scope,
                uiVisible = uiVisible,
                appName = app.getString(R.string.app_name),
                decisionFile = File(storage.files, "proactive/last-decision.json"),
                myBirthday = { myProfile.state.value.birthday },
                // 与聊天里同一个判据：能生图才给她这个工具，主动开口的措辞也跟着它走。
                sendImage = if (current().canSendImage) {
                    { description, selfie -> chatImages.generateAndPost(description, selfie) }
                } else {
                    null
                },
                postDynamic = { text, photo ->
                    postDynamic(text, photo?.kind, photo?.description, agentId = id)
                },
                // 她记着要回头问的事：到期了就兑现。
                hooks = hookStoreFor(id),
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

        val sentinel by lazy { newSentinel(session) }
        /** 会话级的模型上下文：Agent 重建时继续用这一份，不会当场失忆。 */
        private val chatMemory = dev.lily.agent.ChatMemory()
        private var cached: Pair<Pair<RoleSettings, McpSelection>, Agent>? = null
        /** 这个会话自己的外部工具连接；勾选的服务变了才重建。 */
        private var mcp: Pair<McpSelection, McpToolProvider?>? = null

        @Synchronized
        private fun mcpProvider(selection: McpSelection): McpToolProvider? {
            mcp?.let { (s, provider) -> if (s == selection) return provider }
            mcp?.second?.close()
            val config = mcpConfig(selection)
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
            val selection = mcpSettings.current
            val key = current.copy(base = current.base.copy(memoryEmbedding = MemoryEmbeddingSettings())) to selection
            cached?.let { (previous, agent) -> if (previous == key) return agent }
            return newAgent(
                current,
                session,
                memorySearch,
                relationship,
                sentinel,
                tools = mcpProvider(selection),
                agentId = id,
                lifeContext = { dayPlan.context() },
                chatMemory = chatMemory,
                // 睡着时把「被这条消息叫醒」的处境带进这一轮；醒着就是 null。
                wakeUp = { dayPlan.wakeSignal()?.let { dev.lily.agent.WakeUp(it.sleepAt) } },
            ).also {
                cached = key to it
            }
        }

        /** 角色自己的经历事件流：`<files>/events`（主角色）或 `agents/<id>/events`。 */
        val experience by lazy {
            ExperienceLog(File(storage.files, "events"))
        }

        /**
         * 角色的心率。
         *
         * E 跟角色走：`<files>/heart/state.json`（主角色）或 `agents/<id>/heart/state.json`。
         * 判定复用聊天模型，但走独立的一次小调用；模型不可用时不写。
         */
        val heart: HeartModule by lazy {
            HeartModule(
                scope = scope,
                store = HeartStore(File(storage.files, "heart/state.json")),
                experience = experience,
                judge = LlmHeartJudge(llm, ::current),
                characterName = { current().persona.nameOr(app.getString(R.string.app_name)) },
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
                source = LlmDayPlanSource(llm = llm, settings = ::current),
                experience = experience,
                zone = { dev.lily.app.life.CharacterTime.zone(current().life) },
                request = { date ->
                    val now = current()
                    DayPlanRequest(
                        date = date,
                        name = now.persona.nameOr(app.getString(R.string.app_name)),
                        persona = now.persona,
                        life = now.life,
                    )
                },
            )
        }

        val session: AgentSession by lazy {
            newSession(::agent, { sentinel }, storage.history, experience, heart).apply {
                // 用 lambda 而不是绑定引用：这里的 session 还在懒初始化，
                // 立刻取 voice 会反过来触发 session，形成递归。
                renderReply = { parts, itemId -> voice.onReply(parts, itemId) }
                onUtterance = { role, text, source ->
                    dream.record(role, text, source)
                    relationship.record(role, text)
                    // 用户发来新消息：如果她正在「等一等」，把复查往后顺延，别插进热聊。
                    if (role == "user") {
                        scope.launch(Dispatchers.IO) {
                            if (proactiveState.noteUserMessage()) proactiveScheduler.schedule()
                        }
                    }
                }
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

        val callLogs by lazy {
            dev.lily.app.voice.CallLogStore(File(storage.files, "calls"))
        }
        private val localCall = lazy {
            CallController(app, session, ::current, scope, relationship, callLogs,
                canStart = { activeCallAgentId() == null },
                experience = experience)
                .also { watchCall(id, it) }
        }
        val call get() = localCall.value
        fun hasActiveCall(): Boolean = localCall.isInitialized() && localCall.value.state.value.active

        /** 拉黑或已进最近删除的人，不再主动找上来。 */
        private fun silenced(): Boolean =
            profile().let { it.blocked || it.deletedAt != null }

        fun ringIncoming() {
            if (silenced()) return
            if (call.ringIncoming()) openCall.value = id
        }

        val voice by lazy {
            VoiceMessages(app, session, ::current, scope, { call }, { openCall.value = id }, File(storage.files, "audio"))
        }

        /** 生成图的唯一实例：本角色的目录。 */
        val imageStore by lazy {
            dev.lily.app.image.ChatImageStore(File(storage.files, "images"))
        }
        val chatImages by lazy {
            newChatImages(session, ::current, portrait, appearanceRefs, imageStore, experience)
        }
    }

    /** 一个角色的数据落在哪：主角色沿用升级前的根目录，其余各自一个文件夹。 */
    private inner class RoleStorage(id: String) {
        val files: File = if (id == AgentDirectory.PRIMARY_ID) app.filesDir else File(app.filesDir, "agents/$id")
        val external: File = if (id == AgentDirectory.PRIMARY_ID) externalRoot else File(externalRoot, "agents/$id")
        val history: File = if (id == AgentDirectory.PRIMARY_ID) {
            File(File(app.filesDir, "chat"), "$id.json")
        } else {
            File(File(files, "chat"), "history.json")
        }
    }

    /**
     * 让每个开主动的角色各自看一次情境。
     *
     * [onDone] 在所有人都看完之后调用：闹钟要在那之后重排，
     * 否则重排时读到的还是「检查之前」的处境与频率。
     */
    internal fun checkProactiveAgents(onDone: () -> Unit = {}) {
        // 被拉黑的人都先摘出去：她的主动消息不该在拉黑之后还发进来。
        val engines = agentDirectory.profiles.value
            .filter { it.deletedAt == null && !it.blocked && it.relation.proactive }
            .mapNotNull { profile -> conversation(profile.id)?.proactive }
        if (engines.isEmpty()) {
            onDone()
            return
        }
        val remaining = AtomicInteger(engines.size)
        engines.forEach { engine ->
            engine.check {
                if (remaining.decrementAndGet() == 0) onDone()
            }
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
        val engines = agentDirectory.profiles.value
            .filter { it.deletedAt == null && !it.blocked }
            .mapNotNull { profile -> conversation(profile.id)?.proactive }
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
        val due = agentDirectory.profiles.value
            .filter { it.deletedAt == null && !it.blocked && it.relation.proactive }
            .flatMap { profile -> hookStoreFor(profile.id).pending().map { it.effectiveDueAt() } }
        val earliest = due.minOrNull() ?: return null
        return if (earliest > now) earliest else now + dev.lily.app.relationship.HookStore.RETRY_DELAY_MS
    }

    /** 有没有已经到期、还没问的钩子。 */
    private fun hasOverdueHook(): Boolean {
        val now = System.currentTimeMillis()
        return agentDirectory.profiles.value
            .filter { it.deletedAt == null && !it.blocked }
            .any { hookStoreFor(it.id).due(now).isNotEmpty() }
    }

    private fun runDueDreams() {
        agentDirectory.profiles.value
            .filter { it.deletedAt == null && !it.blocked }
            .forEach { profile -> conversation(profile.id)?.dream?.runIfDue() }
    }

    /** 系统改时区 / 改时间后，按新的本地时间重排墙钟闹钟（23:30 做梦、主动检查、钩子看门狗）。 */
    fun rearmSchedules() {
        agentDirectory.profiles.value.forEach { profile ->
            runCatching { conversation(profile.id)?.dream?.schedule() }
        }
        runCatching { proactiveScheduler.schedule() }
        runCatching { hookScheduler.schedule() }
        // 打开 App 时已经有到期没问的钩子（上回被杀在半路、或刚过点）：现在就试一次。
        // 闹钟那边对过期的一律推后，不然会空转；这第一下得由这里直接叫。
        if (hasOverdueHook()) checkHooks()
    }

    fun start() {
        startup = scope.async(Dispatchers.IO) { prepareSkills() }
        // 会话回调由 Conversation 装配；先把模型目录刷新一遍（失败静默回退内置表），
        // 再建主角色会话，这样上下文窗口/思考能力一启动就是真实值。
        scope.launch(Dispatchers.IO) {
            refreshModelDirectory()
            runCatching { session }
        }
        // 动态落库后若有未抽取的帖子（离线、模型失败、进程被杀），启动时补一遍。
        feedMemory.extractPending()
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
        OverlayController(session, accessibilityDevice, title = { agentName(AgentDirectory.PRIMARY_ID) }, uiVisible = uiVisible).start(scope)
        runCatching { callCapsule.start(scope) }
        scope.launch(Dispatchers.Main.immediate) {
            session.busy.collect { busy -> if (busy) AgentService.start(app) }
        }
        scope.launch(Dispatchers.Main.immediate) { session.approval.collect(notifier::showApproval) }
        scope.launch(Dispatchers.Main.immediate) { session.question.collect(notifier::showQuestion) }
    }

    /**
     * 刷新方舟模型目录；没有 Key、离线、接口失败都只是「这次不刷新」。
     *
     * 刷新成功会让下一轮对话用上真实上下文窗口和真实思考能力。
     */
    private suspend fun refreshModelDirectory() {
        runCatching {
            val runtime = settings.current.runtime
            val chat = runtime.chat()
            // 只刷新方舟目录；其他厂商的 /models 结构不同，别把结果混进方舟表。
            if (chat.apiKey.isBlank() || !chat.baseUrl.contains("volces.com")) return@runCatching
            modelDirectory.refreshIfDue(chat.baseUrl, chat.apiKey)
        }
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
