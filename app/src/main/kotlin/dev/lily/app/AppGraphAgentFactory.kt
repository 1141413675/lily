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
import java.io.File
import java.io.IOException

/** Agent 装配：把角色设置、记忆、关系和工具拼成一个 LilyAgent。 */
internal fun AppGraph.newAgent(
    current: RoleSettings,
    session: AgentSession,
    memory: MemoryStore,
    relationship: RelationshipStore,
    sentinel: PolicySentinel,
    tools: McpToolProvider?,
    agentId: String,
    /** 回音自己的作息与今天安排；每轮注入。 */
    lifeContext: suspend () -> String = { "" },
    /** 会话级上下文：改设定重建 Agent 时原样传回来，历史不丢。 */
    chatMemory: dev.lily.agent.ChatMemory = dev.lily.agent.ChatMemory(),
    /** 睡着时被这条消息叫醒；醒着返回 null。 */
    wakeUp: suspend () -> dev.lily.agent.WakeUp? = { null },
    /** 同一角色的不同窗口（私聊 / 某个群）用不同的缓存前缀键。 */
    cacheKeySuffix: String = "",
    /** 一轮说完后把「用户说了什么 + 回音怎么回」交出去，记进角色级近期经历。 */
    onExchange: (suspend (String, String) -> Unit)? = null,
    /** 回音心里对你留下的印象（情绪记忆聚合）；每轮注入，空串则不占提示词。 */
    heartImpression: () -> String = { "" },
): Agent {
    // 联网与读链接跟着整包走；没接这一项就不给工具，回音也就不会假装查得到。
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
                // 硬上限只防失控，不负责制造短回复（长度由提示词控制）。
                // 用户明确要教程/清单时，偏短句档也要能展开：350 会硬截断，这里给够一次教程的余量。
                // 不做逐轮动态放宽：Agent 按设置缓存复用，按轮改上限要重建客户端或逐请求覆盖，代价更大。
                maxTokens = if (current.persona.length == dev.lily.app.persona.Length.SHORT) 1024 else 1536,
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
            // 中性降级档要在人格段直接生效，不能只靠关系段一句优先级声明。
            neutralTone = current.relation.neutralTone,
            // 语气养成：只注入用户亲手写并启用的口头禅，不再从回复里自动统计。
            catchphrases = catchphrasesFor(agentId).enabled(),
        ),
        idFactory = runIds::next,
        lastInteraction = { relationship.state.value.previousContactAt.takeIf { it > 0 } },
        // 时间按这个角色对应的城市算；回音的作息、问候都以这条为唯一来源。
        zone = { dev.lily.app.life.CharacterTime.zone(current.life) },
        // 易变段：关系状态 + 用户本人档案。用户档案只读 StateFlow，改完下一次回复就生效，
        // 不需要重建 Agent，也不会动到稳定前缀的缓存。
        contextNotes = {
            listOf(
                RelationshipPrompt.section(
                    relationship.state.value,
                    current.relation,
                    now = System.currentTimeMillis(),
                ),
                dev.lily.app.profile.MyProfilePrompt.section(myProfile.state.value),
                // 回音自己记下的「关于他」：工作、地点、作息、喜好、承诺、忌讳。
                // 只从他说过的话里抽，所以这层不会比回音真实听到的多。
                runCatching { conversation(agentId)?.facts?.section() }.getOrNull().orEmpty(),
                // 回音自己写下的日子：昨晚做梦时的日记，最近两天。
                // 跟他那份分开——那是他，这是回音自己过的一天。
                runCatching { conversation(agentId)?.journal?.section() }.getOrNull().orEmpty(),
                // 角色级近况：私聊和每个群都看得到，但只有要点与来源，没有别处的逐字原文。
                runCatching { conversation(agentId)?.recentExperiences?.section() }.getOrNull().orEmpty(),
                // 回音心里对你的印象：由情绪记忆聚合而来，让回音「记得」你曾让回音感到什么。
                heartImpression(),
            ).filter { it.isNotBlank() }.joinToString("\n\n")
        },
        stickerNote = { stickerCatalogNote(it) },
        lifeContext = lifeContext,
        safetyAudit = { safetyStore.record(it) },
        refusal = refusals,
        externalTools = tools,
        // 「回音的身体」：设备给不了、或没配置生图模型与密钥，就不给回音这个工具。
        // 提示词里的发图能力说明也只按同一个判据注入；工具不在时回音不会宣称能发。
        sendImage = if (canSendImage) {
            val images = checkNotNull(conversation(agentId)).chatImages
            { description, selfie -> images.generateAndPost(description, selfie) }
        } else {
            null
        },
        // 专注锁：能力层，不预设角色人格——开不开、锁多久由角色和用户决定。
        focusLock = { action, apps, minutes, returnTo ->
            val svc = dev.lily.hands.LilyAccessibilityService.instance.value
            when {
                action == "stop" -> {
                    dev.lily.hands.FocusGuard.disarm(svc)
                    "已经结束专注。"
                }
                action == "status" -> {
                    val lock = dev.lily.hands.FocusGuard.lock.value
                    if (lock == null) "现在没有在专注。"
                    else "正在专注，还剩 ${(lock.remainingMs() + 59_999) / 60_000} 分钟。"
                }
                svc == null -> "无障碍服务没开着，现在锁不了手机。"
                else -> {
                    val lock = dev.lily.hands.FocusGuard.arm(svc, apps.toSet(), minutes, returnTo)
                    val clock = java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                        .format(java.util.Date(lock.until))
                    "锁好了，到 $clock 结束；允许之外的会自己退回来。"
                }
            }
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
        // 回音记下一件以后要回头问的事：原话要拿回音自己的对话日志核对。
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
        // 健康数据：没接上就不给回音这个工具，回音也就不会假装读得到。
        healthQuery = { metric, date -> healthQueryText(metric, date) },
        // 每轮把今天的数据给回音，回音才能主动关心。
        healthContext = { health.contextText() },
        // 日历：没授权就不给工具，工具不在清单里回音就不会假装看得到。
        calendarQuery = { scope -> calendarQueryText(scope) },
        // 每轮把日程给回音，回音才能主动提「你待会儿有会」。
        scheduleContext = { scheduleContextText() },
        // 音乐控制：回音能放歌，也能停。
        mediaControl = { action -> mediaControlText(action) },
        // 点歌：回音说歌名，回音自己搜、自己挑、自己播。
        playSong = { query -> songs.playSong(query).say() },
        searchSong = { query -> songs.find(query).let {
            if (it.isEmpty()) "没搜到「$query」"
            else "搜到这些：\n${dev.lily.device.SongPicker.describeWithLinks(it)}"
        } },
        webSearch = webSearch,
        readUrl = readUrl,
        // 旧的自动 few-shot 采样已停用：语气只由用户写下的口头禅控制。
        // 回音在放什么歌——只有用户提到时才提，别每轮都报歌名。
        nowPlayingContext = {
            val now = media.nowPlaying()
            if (now == null) {
                ""
            } else {
                dev.lily.app.device.DeviceNarrator.nowPlayingSection(now.title, now.artist, now.playing)
            }
        },
        // 同一会话固定缓存键：长人设、长记忆都在前缀里，稳定键更容易命中缓存。
        cacheKey = "agent:$agentId$cacheKeySuffix",
        chatMemory = chatMemory,
        wakeUp = wakeUp,
        onExchange = onExchange,
    )
}

/** 把 agent 的日程查询翻译成一句能直接读的答案。 */