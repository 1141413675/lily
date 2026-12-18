package dev.lily.app
import dev.lily.app.session.noteFeed
import dev.lily.app.session.postAssistantImage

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
import dev.lily.api.ChatMessage
import dev.lily.api.ModelRole
import dev.lily.api.MemoryStore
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
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.AgentProfile
import dev.lily.app.relationship.ProactiveScheduler
import dev.lily.app.relationship.RelationshipPrompt
import dev.lily.app.relationship.RelationshipStore
import dev.lily.app.safety.SafetyStore
import dev.lily.app.session.AgentSession
import dev.lily.app.session.SessionTexts
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.settings.SettingsStore
import dev.lily.app.settings.VendorCapability
import dev.lily.app.settings.runtime
import dev.lily.app.trace.RecordingDevice
import dev.lily.app.trace.TraceWriter
import dev.lily.app.voice.CallController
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
import kotlinx.coroutines.withContext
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
class AppGraph(
    context: Context,
    baseLlm: LlmClientFactory = LlmClients.default,
    /** 测试可注入不带 Keystore 的偏好存储；生产始终用 [SettingsStore.create]。 */
    settingsOverride: dev.lily.app.settings.SettingsStore? = null,
) {
    internal val app: Context = context.applicationContext

    /** Process-wide scope; the session runs agent work here. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val externalRoot: File = app.getExternalFilesDir(null) ?: File(app.filesDir, "external")
    val memoryDir = File(externalRoot, "memory")
    val skillsDir = File(externalRoot, "skills")
    val tracesDir = File(externalRoot, "traces")
    val bundledSkillsDir = File(app.filesDir, "bundled-skills")
    val mcpFile = File(externalRoot, "mcp.json")
    val settings: SettingsStore by lazy { settingsOverride ?: SettingsStore.create(app) }
    /**
     * 所有角色（含主角色）的档案。主角色只是 id=primary 的那一条；
     * 升级时把旧版本住在全局设置里的回音读成档案，之后只认这一份。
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
    internal val llm: LlmClientFactory = LlmClientFactory { config ->
        dev.lily.app.usage.UsageRecordingClient(baseLlm.create(config)) { model, input, output, cached ->
            usageStore.record(model, input, output, cached)
        }
    }

    /**
     * 主角色那一份子容器。
     *
     * 主角色档案始终存在；取不到说明档案层已经不可恢复，按原行为直接抛错。
     */
    private fun primary(): Conversation = checkNotNull(conversation(AgentDirectory.PRIMARY_ID))

    /** 主角色的记忆库；和 [Conversation.memory] 是同一个实例，不另开一份。 */
    val memory: MemoryStore get() = primary().memory

    /**
     * 健康数据。
     *
     * 采集在本机、存在本机（§用户选择：只留本机）。给模型看的是聚合后的句子，
     * 原始记录不出这台设备。
     */
    val health by lazy { dev.lily.app.health.HealthService(app) }

    /**
     * 少样本示例库：回音过去说过的话。
     *
     * 存在本机。回音每次说完话都会收一条进候选池，
     * 下个会话挑几条当示范——这是让语气变稳最省事的一招。
     *
     * **每个角色一份**：小安的示范里混进 Momo 的口气，回音的语气就会跑偏。
     * 所以池子按角色分开存（`<files>/agents/<id>/style-samples.json`），
     * 删掉一个角色，他的示例也跟着一起没。
     */
    internal val styleSampleStores = java.util.concurrent.ConcurrentHashMap<String, dev.lily.app.style.StyleSampleStore>()

    /**
     * 这个角色的少样本池。同一个 id 永远是同一个实例——
     * 页面上看到的和说话时收集的得是同一份数据。
     */
    internal fun styleSamplesFor(agentId: String): dev.lily.app.style.StyleSampleStore =
        styleSampleStores.computeIfAbsent(agentId) { id ->
            if (id == AgentDirectory.PRIMARY_ID) migrateLegacyStyleSamples()
            dev.lily.app.style.StyleSampleStore(File(app.filesDir, "agents/$id/style-samples.json"))
        }

    private val catchphraseStores = java.util.concurrent.ConcurrentHashMap<String, dev.lily.app.style.CatchphraseStore>()

    /** 这个角色用户自定义的口头禅；同一个 id 永远是同一个实例。 */
    internal fun catchphrasesFor(agentId: String): dev.lily.app.style.CatchphraseStore =
        catchphraseStores.computeIfAbsent(agentId) { id ->
            dev.lily.app.style.CatchphraseStore(File(app.filesDir, "agents/$id/catchphrases.json"))
        }

    /**
     * 老版本把所有角色的示例混在一个文件里（`<files>/style-samples.json`）。
     *
     * 那份数据没法再拆回各人身上，就整体交给默认角色——
     * 至少不丢，也不至于让别的角色学到不属于回音的口气。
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
     * 钩子登记簿：回音记着要回头问用户的事。
     *
     * **每个角色一份**（`<files>/agents/<id>/hooks.json`）：谁记的只有谁能兑现，
     * 删掉一个角色，回音记着的那件事也跟着一起没。
     */
    internal val hookStores = java.util.concurrent.ConcurrentHashMap<String, dev.lily.app.relationship.HookStore>()

    /** 这个角色的钩子登记簿；同一个 id 永远是同一个实例。 */
    internal fun hookStoreFor(agentId: String): dev.lily.app.relationship.HookStore =
        hookStores.computeIfAbsent(agentId) { id ->
            dev.lily.app.relationship.HookStore(dev.lily.app.relationship.HookStore.fileFor(app.filesDir, id))
        }

    /**
     * 名字 → 角色 id。
     *
     * 回音把一件事交给别人时只能喊名字——回音认识的人就那么几个。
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
     * 原话要拿回音自己的对话日志核对——只有回音能翻自己的记录。
     */
    internal fun hookRegistrarFor(agentId: String, dream: DreamStore): dev.lily.app.relationship.HookRegistrar =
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

    internal val embeddingClient by lazy { EmbeddingClient() }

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

    internal val device by lazy { RecordingDevice(accessibilityDevice, traces::saveScreenshot) }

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

    val sentinel get() = primary().sentinel

    /** 主角色的会话；和 [Conversation.session] 是同一个实例。 */
    val session: AgentSession get() = primary().session

    /** 聊天记录文件：主角色放 files/chat，其余角色跟着各自的 agents 目录走。 */
    private fun chatHistoryFile(id: String) = File(File(app.filesDir, "chat"), "$id.json")

    internal fun newSentinel(session: AgentSession) = PolicySentinel(
        approvals = session,
        audit = AuditSink { record ->
            traces.record(record)
            safetyStore.record(record)
        },
        selfPackage = app.packageName,
    )

    internal fun newSession(
        agent: () -> Agent?,
        sentinel: () -> PolicySentinel,
        historyFile: File,
        experience: ExperienceLog? = null,
        heart: HeartConversationListener? = null,
        seedMemory: ((List<ChatMessage>) -> Unit)? = null,
        rememberAssistant: ((String) -> Unit)? = null,
        rememberToolStatus: ((String) -> Unit)? = null,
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
            seedMemory = seedMemory,
            rememberAssistant = rememberAssistant,
            rememberToolStatus = rememberToolStatus,
        )

    /** 通话页的语音层：录音、识别、朗读；只调用 [AgentSession.submit]，不改变 agent 行为。 */
    val callLogs get() = primary().callLogs

    val call get() = primary().call

    /**
     * 正在通话的那个会话；没有通话就是 null。
     *
     * App 内的小气泡和 App 外的胶囊都盯着它。它跟着每个角色的通话状态走，
     * 所以挂断的瞬间两边一起消失，不用谁去通知谁。
     */
    internal val activeCall = MutableStateFlow<Conversation?>(null)
    private val watchedCalls = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    internal fun watchCall(agentId: String, controller: CallController) {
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
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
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
    val voice get() = primary().voice

    /** 带上发起来电的角色 ID，避免切换会话时打开错的人。 */
    val openCall = MutableStateFlow<String?>(null)

    /** 通知带上发出消息的角色 ID，由导航消费。 */
    val openChat = MutableStateFlow<String?>(null)

    /** 关系档案：现有 Markdown 记忆里的 `relationship/profile.md`，不新开存储。 */
    val relationship get() = primary().relationship

    /** 表情素材库：`<files>/stickers`，只存本机。删除前按聊天记录引用数决定是否保留文件。 */
    val stickers by lazy {
        dev.lily.app.media.StickerStore(File(externalRoot, "stickers")) { path ->
            dev.lily.app.session.StickerReferences.count(app.filesDir, path)
        }
    }

    /** 聊天照片：主角色那一份；别的角色各用自己的目录。 */
    val photos get() = primary().photos

    /** 生活分享图库：用户自建、按地点标签，回音按聊天上下文挑图。 */
    val scenery get() = primary().scenery

    /** 回音主动发图：生成图只落应用私有目录 `<files>/images`；复用与图库只引用原文件。 */
    val chatImageStore get() = primary().imageStore

    /** 方舟图片生成；无 Key、网络或额度失败都返回 null，由发图逻辑静默降级。 */
    internal val imageGenerator by lazy { dev.lily.app.image.ImageGenerator() }

    /** 生图请求里的终端用户标识：本机生成一次、哈希后发出去，不读设备标识。 */
    internal val imageIdentity by lazy {
        dev.lily.app.image.ImageIdentityStore(File(app.filesDir, "image/safety-id.txt"))
    }

    /** 发图：只在角色调用 `send_image` 工具时生成；不按关键词自动补图。 */
    val chatImages get() = primary().chatImages

    internal fun newChatImages(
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
    val portrait get() = primary().portrait

    /** 角色外貌参考图：主角色那一份；生图时优先用它们锁脸，没有才用头像。 */
    val appearanceRefs get() = primary().appearanceRefs

    /** 用户本人档案：`<files>/profile/me.json`，不碰回音的人设键。 */
    val myProfile by lazy { dev.lily.app.profile.MyProfileStore(File(app.filesDir, "profile/me.json")) }

    /** 用户自己的头像：`<files>/profile/avatar`，与回音的 [portrait] 分开。 */
    val myAvatar by lazy { dev.lily.app.portrait.PortraitStore(File(app.filesDir, "profile/avatar")) }

    /** 克隆音色的本地索引：只存云端 uri 与名称，样本不落盘。 */
    val clones by lazy { dev.lily.app.voice.ClonedVoiceStore(File(app.filesDir, "voices")) }

    /** 回音自己的动态：`<files>/feed`，只存本机；生成见 [feed]。 */
    val feedStore by lazy { dev.lily.app.feed.FeedStore(File(externalRoot, "feed")) }

    /** 动态是整台设备的，但由主角色来写：读回音那一份设置。 */
    private fun primaryRole(): RoleSettings = primary().current()

    /** 动态生成：只负责回音发的那一条和回音自己指定的配图；时间按本机时区。 */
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
                // 只抽记忆、告诉回音一声；赞不赞、评不评由回音决定。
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
     * 动态页上的手动互动：回音调用工具时才看、才点赞、才评论、才回复评论。
     *
     * 系统不再定时替回音来做这些事，也不替回音决定说什么。
     */
    val feedReactions by lazy {
        dev.lily.app.feed.FeedReactions(store = feedStore)
    }

    /**
     * 用户发动态 / 评论时告诉回音一声，像好友动态提醒：只让回音知道，不触发回复。
     * 看不看、赞不赞、回不回，仍由回音在对话里自己决定。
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

    /** 用户评论动态：落库后只告诉回音一声，回不回、跟到哪儿都由回音判断。 */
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
    val proactive get() = primary().proactive

    /**
     * 回音发一条动态。
     *
     * 走 [FeedEngine.shouldPost] 的同一套频率规则：每天不超过 3 条、间隔至少 4 小时。
     * 工具调用也必须守规矩，否则回音能一口气连发一串。
     */
    /** 做梦（记忆整理）：文件在 `<files>/dream`，规则写进记忆的 `rules/` 下。 */
    val dreamStore by lazy { DreamStore(File(externalRoot, "dream")) }

    /**
     * 这个角色的对话日志。
     *
     * **每个角色一份**：回音只翻得动自己那份对话记录——别人的记录回音不该看。
     * 默认角色在根目录，别的新角色各自一个文件夹。
     */
    internal val dreamStores = java.util.concurrent.ConcurrentHashMap<String, DreamStore>()

    internal fun dreamStoreFor(agentId: String): DreamStore = dreamStores.computeIfAbsent(agentId) { id ->
        if (id == AgentDirectory.PRIMARY_ID) dreamStore
        else DreamStore(File(externalRoot, "agents/$id/dream"), defaultConfig = DreamConfig(enabled = false))
    }

    val rules by lazy { RuleStore(memory) }

    private val dreamScheduler by lazy { DreamScheduler(app) { dreamStore.config() } }

    val dream get() = primary().dream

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

    /** 回音可用表情的精简目录；按当前这句话挑相关的几组，空库返回空串，不占提示词。 */
    internal fun stickerCatalogNote(query: String = ""): String = stickers.catalogNote(query)

    internal suspend fun calendarQueryText(scope: String): String {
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
    internal suspend fun scheduleContextText(): String {
        val schedule = calendar.read(java.time.LocalDate.now())
        return dev.lily.app.device.DeviceNarrator.scheduleSection(schedule)
    }

    /** 把 agent 的音乐指令执行掉，并回报结果。 */
    internal fun mediaControlText(action: String): String {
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
    internal suspend fun healthQueryText(metric: String, date: String?): String {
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
    internal val conversations = mutableMapOf<String, Conversation>()

    @Synchronized
    internal fun conversation(id: String): Conversation? =
        if (id != AgentDirectory.PRIMARY_ID && agentDirectory.find(id) == null) null
        else conversations.getOrPut(id) { Conversation(this, id) }

    /**
     * 导入 / 恢复前调用：取消所有还在防抖中的落盘，把内存里的消息清空。
     *
     * 磁盘上的历史不动——失败回滚后 [refreshAfterRestore] 还会从盘上重新读回来。
     * 先做这一步，避免旧会话在恢复完成后又把旧快照写回文件。
     */
    @Synchronized
    internal fun quiesceForRestore() {
        conversations.values.forEach { runCatching { it.discardInMemory() } }
    }

    /**
     * 导入 / 恢复完成后重建内存态：会话、角色索引、设置、群聊、MCP 与各类缓存。
     *
     * 丢掉会话对象后，下次取用时 [ChatThread] 会从恢复后的聊天记录重新加载，
     * 对话上下文快照（`chat/<id>.memory.json`）也一起换新——不会出现
     * 「界面有记录，但回音看不见」。
     */
    @Synchronized
    internal fun refreshAfterRestore() {
        conversations.values.forEach { runCatching { it.discardInMemory() } }
        conversations.clear()
        runCatching { agentDirectory.reload() }
        runCatching { settings.reload() }
        runCatching { mcpSettings.reload() }
        runCatching {
            stickers.reload()
            // 恢复的是旧备份（没有内置表情）时补一批；备份里已带标记就跳过。
            stickers.seedBundled(app.assets)
        }
        runCatching { feedStore.reload() }
        runCatching { savedPosts.reload() }
        runCatching { usageStore.reload() }
        styleSampleStores.clear()
        hookStores.clear()
        dreamStores.clear()
        activeCall.value = null
    }

    /** 发送那一下的「呼」。短音走 SoundPool，按下就响。 */
    internal val chatSounds by lazy { dev.lily.app.ChatSounds(app) }

    /** 界面上显示的名字：平时用回音的昵称，没设就用应用名。 */
    internal fun agentName(id: String): String =
        agentDirectory.find(id)?.persona?.nameOr(app.getString(R.string.app_name)).orEmpty()

    /** 这个人还在不在。删进最近删除、或已经彻底删掉，都算不在 —— 通知不该把回音拉出来。 */
    internal fun isAgentAvailable(id: String): Boolean =
        agentDirectory.find(id)?.deletedAt == null

    /** 删除的第一段：移入「最近删除」，只打时间戳，一个字节都不删。 */
    @Synchronized
    internal fun activeCallAgentId(): String? =
        conversations.values.firstOrNull { it.hasActiveCall() }?.id

    internal fun isVoiceUsedByAnotherAgent(voice: String, currentId: String): Boolean =
        agentDirectory.profiles.value.any { it.id != currentId && it.persona.voice == voice }

    /**
     * 每个角色的子容器：设置、记忆、关系、梦境、主动开口、通话与发图。
     *
     * 实现已搬到 [dev.lily.app.session.Conversation]；保留嵌套类型名是为了让
     * [AppGraph.conversation] 的返回类型与界面里的 `AppGraph.Conversation` 引用不变。
     */
    internal class Conversation internal constructor(
        graph: AppGraph,
        id: String,
    ) : dev.lily.app.session.Conversation(graph, id)

    fun start() {
        startup = scope.async(Dispatchers.IO) { prepareSkills() }
        // 会话回调由 Conversation 装配；先把模型目录刷新一遍（失败静默回退内置表），
        // 再建主角色会话，这样上下文窗口/思考能力一启动就是真实值。
        scope.launch(Dispatchers.IO) {
            runCatching { purgeLegacyMultiRole() }
            // 内置表情先落到本机，提示词里的目录才有东西可选；已有的 id 不会覆盖。
            runCatching { stickers.seedBundled(app.assets) }
            refreshModelDirectory()
            runCatching { session }
            // 打开 App 就补一次：深夜闹钟在国产系统上不一定叫得醒，但他每天都在开这个 App。
            // 一天只会有一次（lastDreamDate 保证），没聊过的日子不会白白用掉名额。
            runCatching { runDueDreams() }
            // 动态落库后若有未抽取的帖子（离线、模型失败、进程被杀），启动时补一遍。
            runCatching { feedMemory.extractPending() }
            // 重排闹钟会为每个角色建 Conversation / DreamEngine 并读一遍角色目录；
            // 放在 IO 里，避免 Application.onCreate 的主线程被角色数量放大。
            runCatching { rearmSchedules() }

            // 会话构造要读聊天历史、记忆索引与角色档案，不能压在 Application.onCreate 的主线程上。
            // 这里已经在 IO；拿到实例后再切回主线程挂 UI/服务回调。
            val s = runCatching { session }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main.immediate) {
                OverlayController(
                    s,
                    accessibilityDevice,
                    title = { agentName(AgentDirectory.PRIMARY_ID) },
                    uiVisible = uiVisible,
                ).start(scope)
                runCatching { callCapsule.start(scope) }
                scope.launch(Dispatchers.Main.immediate) {
                    s.busy.collect { busy -> if (busy) AgentService.start(app) }
                }
                scope.launch(Dispatchers.Main.immediate) { s.approval.collect(notifier::showApproval) }
                scope.launch(Dispatchers.Main.immediate) { s.question.collect(notifier::showQuestion) }
            }
        }
        scope.launch(Dispatchers.IO) { voice.audio.cleanup() }
        scope.launch(Dispatchers.IO) { dreamStore.cleanup() }
        // 生成的图片沿用同一套「按数量/体积/时间」清理策略。
        scope.launch(Dispatchers.IO) { chatImageStore.cleanup() }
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
        logSkillProblems(result.skills.count { it.enabled }, result.problems)
    }

    fun logSkillProblems(count: Int, problems: List<dev.lily.api.SkillProblem>) {
        Log.i(TAG, "reload-skills: $count skills, ${problems.size} problems")
        problems.forEach { p -> Log.w(TAG, "reload-skills: problem ${p.source}${p.line?.let { ":$it" }.orEmpty()} ${p.message}") }
    }

    companion object {
        const val TAG = "Lily"
    }
}
