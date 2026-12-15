package dev.lily.app.ui
import dev.lily.app.purgeExpiredAgents
import dev.lily.app.restoreAgent
import dev.lily.app.trashAgent
import dev.lily.app.setAgentBlocked
import dev.lily.app.session.removeItem

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Chat
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Spa
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.chat.Unread
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.storage.Persistence
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn

/** 内部路由。底栏只展示聊天 / 动态 / 我的；小家属于角色，从该角色聊天页进入。 */
enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    TODAY(R.string.nav_today, Icons.Outlined.WbSunny),
    CHAT(R.string.nav_chat, Icons.AutoMirrored.Outlined.Chat),
    LIFE(R.string.nav_life, Icons.Outlined.Spa),
    ME(R.string.nav_me, Icons.Outlined.Person),
}

private enum class AgentEditorPage {
    PERSONA, VOICE, VOICE_CLONE, VOICE_RECORD, COMPANIONSHIP, RELATION, MEMORY, DREAM, CALL_RECORDS,
    ROLE_SETTINGS, ROLE_PHOTOS, ROLE_POSTS, ROLE_REFS, BACKGROUND, CATCHPHRASES,
    MY_PERSONAS, MY_PERSONA_EDIT,
}

@Composable
fun LilyRoot(graph: AppGraph) {
    // 聊天列表是主页面，单独保存会话详情的导航和草稿。
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var conversationId by rememberSaveable { mutableStateOf<String?>(null) }
    /** 聊天页右上「···」进入的聊天信息页；只对当前打开的对话有效。 */
    var chatInfoOpen by rememberSaveable { mutableStateOf(false) }
    /** 新角色：创建页是否打开。 */
    /** 角色主页：为哪个角色打开。 */
    var roleHomeFor by rememberSaveable { mutableStateOf<String?>(null) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorPage by rememberSaveable { mutableStateOf(AgentEditorPage.PERSONA) }
    /** 二级页之间的返回目标；null 表示返回就离开编辑态。 */
    var editorBack by rememberSaveable { mutableStateOf<AgentEditorPage?>(null) }
    /** 我的人设编辑：新建时为 true，personaId 也就没意义。 */
    var myPersonaEditNew by rememberSaveable { mutableStateOf(false) }
    var myPersonaEditId by rememberSaveable { mutableStateOf<String?>(null) }
    var callId by rememberSaveable { mutableStateOf<String?>(null) }
    var startOutgoing by rememberSaveable { mutableStateOf(false) }
    // 视频通话：接通后自动打开「给她看」的镜头；结束或收起时清掉。
    var callVideo by rememberSaveable { mutableStateOf(false) }
    // 动态 ↔ 记忆互相跳转时，把要打开的那一条带到设置里的记忆页。
    var feedFocus by rememberSaveable { mutableStateOf<String?>(null) }
    var memoryFocus by rememberSaveable { mutableStateOf<String?>(null) }
    // 发布动态时铺满内容区并收起底栏，避免写到一半切走。
    var feedEditing by remember { mutableStateOf(false) }
    var lifeFeed by rememberSaveable { mutableStateOf(false) }
    var lifeHealth by rememberSaveable { mutableStateOf(false) }
    var lifeDevice by rememberSaveable { mutableStateOf(false) }
    var lifeMcp by rememberSaveable { mutableStateOf(false) }
    var lifeSkills by rememberSaveable { mutableStateOf(false) }
    // 二级页（记忆/模型/人设等）打开时收起底栏。
    var settingsSubpage by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<AppGraph.Conversation, ViewingImage>?>(null) }
    val conversation = conversationId?.let(graph::conversation)
    val editor = editorId?.let(graph::conversation)
    val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    // 底栏聊天 tab 的未读红点：打开着的对话已经标过已读，不算在内。
    val chatUnread = rememberChatUnread(graph)
    // 打开着的对话不算未读：进来先清一次，期间角色再说的话也随到随标。
    LaunchedEffect(conversationId) {
        val id = conversationId ?: return@LaunchedEffect
        graph.conversation(id)?.session?.items?.collect { Unread.markRead(id, it) }
    }
    val context = LocalContext.current
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // 切页时保留各屏的滚动位置与输入草稿。
    val stateHolder = rememberSaveableStateHolder()
    // 页面转场统一节奏：淡入 + 轻微横移；进入从右侧 12dp 进来，返回从左侧 12dp 退回去。
    // 用页面身份做 key：换页时 pageIn 直接重建为 0，新页第一帧就是透明，
    // 不会先画一帧完整内容再 snapTo(0) 造成闪白。
    val pageKeys = listOf(
        tab, conversationId, editorId, editorPage, roleHomeFor,
    )
    val pageIn = remember(pageKeys) { Animatable(0f) }
    val density = LocalDensity.current
    val enterSpec = enterTween()
    val exitSpec = exitTween()
    var pageDirection by remember { mutableStateOf(1) }
    var pageDepth by remember { mutableStateOf(0) }
    LaunchedEffect(pageKeys) {
        val depth = when {
            editor != null -> when (editorPage) {
                AgentEditorPage.PERSONA, AgentEditorPage.COMPANIONSHIP -> 1
                AgentEditorPage.DREAM, AgentEditorPage.MY_PERSONA_EDIT -> 3
                else -> 2
            }
            conversation != null -> if (roleHomeFor != null) 2 else 1
            else -> 0
        }
        val next = if (depth >= pageDepth) 1 else -1
        pageDirection = next
        pageDepth = depth
        pageIn.animateTo(1f, if (next > 0) enterSpec else exitSpec)
    }

    // 单角色：聊天 tab 直接进她，不再经过只有一行的会话列表。
    LaunchedEffect(tab, primaryState.deletedAt) {
        if (tab == Tab.CHAT && conversationId == null && primaryState.deletedAt == null) {
            conversationId = AgentDirectory.PRIMARY_ID
        }
    }

    // 每次启动清一次「最近删除」里过了保留期的角色；调用是幂等的，没有到期的就什么都不做。
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { graph.purgeExpiredAgents(TRASH_KEEP_DAYS) } }

    fun openContent(next: Tab) {
        conversationId = null
        lifeFeed = false
        lifeHealth = false
        lifeDevice = false
        lifeMcp = false
        lifeSkills = false
        editorId = null
        editorBack = null
        memoryFocus = null
        tab = next
    }

    fun openConversation(id: String) {
        tab = Tab.CHAT
        conversationId = id
        editorId = null
        editorBack = null
        memoryFocus = null
        chatInfoOpen = false
    }

    fun openEditor(id: String, page: AgentEditorPage = AgentEditorPage.PERSONA, from: AgentEditorPage? = null) {
        editorBack = from
        editorPage = page
        editorId = id
    }

    /** 二级页返回：有父页就回父页，没有就离开编辑态。 */
    fun closeEditorPage() {
        val back = editorBack
        if (back != null) {
            editorBack = null
            editorPage = back
        } else {
            editorId = null
        }
    }

    fun openVoiceCall(id: String) {
        val active = graph.activeCallAgentId()
        startOutgoing = active == null
        callVideo = false
        callId = active ?: id
    }

    /** 视频通话：和语音同一条呼出路径，接通后自动开镜头。 */
    fun openVideoCall(id: String) {
        val active = graph.activeCallAgentId()
        startOutgoing = active == null
        callVideo = true
        callId = active ?: id
    }

    // 来电或通知只打开已有的会话，避免从旧通知重新拨号。
    LaunchedEffect(Unit) {
        graph.openCall.collect { id ->
            if (id != null) {
                if (graph.conversation(id)?.call?.state?.value?.active == true) {
                    startOutgoing = false
                    callVideo = false
                    callId = id
                }
                graph.openCall.compareAndSet(id, null)
            }
        }
    }
    LaunchedEffect(Unit) {
        graph.openChat.collect { id ->
            if (id != null) {
                if (graph.conversation(id) != null) openConversation(id)
                graph.openChat.compareAndSet(id, null)
            }
        }
    }
    // 通话结束或最小化后回到对应会话。
    val calling = callId?.let(graph::conversation)
    if (calling != null) {
        CallScreen(
            graph = graph,
            conversation = calling,
            startOutgoing = startOutgoing,
            startWithCamera = callVideo,
            onOutgoingHandled = { startOutgoing = false },
            onMinimize = {
                callVideo = false
                callId = null
                openConversation(calling.id)
            },
            onOpenSettings = {
                calling.call.endCall()
                startOutgoing = false
                callVideo = false
                callId = null
                openContent(Tab.ME)
            },
            onOpenChat = {
                calling.call.endCall()
                startOutgoing = false
                callVideo = false
                callId = null
                openConversation(calling.id)
            },
            onEnd = {
                startOutgoing = false
                callVideo = false
                callId = null
                openConversation(calling.id)
            },
        )
        return
    }
    Box(Modifier.fillMaxSize()) {
        Scaffold(
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                // 平板、横屏、折叠屏展开时不再把一页拉满整屏：正文收在一条阅读宽度里居中，
                // 手机（宽度不到断点）走的还是原来的整屏，观感一点不变。
                val pageWidth = if (maxWidth >= LayoutBreakpoints.wide) LayoutBreakpoints.page else maxWidth
                val shift = with(density) { pageDirection * (1f - pageIn.value) * 12.dp.toPx() }
                Box(
                    Modifier.width(pageWidth).fillMaxHeight().align(Alignment.TopCenter).graphicsLayer {
                        alpha = pageIn.value
                        translationX = shift
                    },
                ) {
                    val screenKey = when {
                        editor != null && editorPage == AgentEditorPage.PERSONA -> "agent-editor-${editor.id}"
                        editor != null -> "agent-${editor.id}-${editorPage.name}"
                        conversation?.isPrimary == true -> Tab.CHAT.name
                        conversation != null -> "chat-${conversation.id}"
                        tab == Tab.CHAT -> "chat-list"
                        else -> tab.name
                    }
                    stateHolder.SaveableStateProvider(screenKey) {
                        if (editor != null) {
                            val settings by editor.effectiveSettings.collectAsStateWithLifecycle()
                            when (editorPage) {
                                AgentEditorPage.PERSONA -> PersonaScreen(
                                    graph = graph,
                                    settings = settings,
                                    portraitStore = editor.portrait,
                                    sceneryStore = editor.scenery,
                                    onSaveSettings = editor::saveSettings,
                                    onBack = ::closeEditorPage,
                                    isPrimary = editor.isPrimary,
                                    onOpenVoiceClone = {
                                        openEditor(editor.id, AgentEditorPage.VOICE_CLONE, from = AgentEditorPage.PERSONA)
                                    },
                                )
                                AgentEditorPage.VOICE -> VoiceScreen(
                                    graph = graph,
                                    settings = settings,
                                    onSaveSettings = editor::saveSettings,
                                    onBack = ::closeEditorPage,
                                    onOpenClone = {
                                        openEditor(editor.id, AgentEditorPage.VOICE_CLONE, from = AgentEditorPage.VOICE)
                                    },
                                )
                                AgentEditorPage.VOICE_CLONE -> VoiceCloneScreen(
                                    graph = graph,
                                    settings = settings,
                                    onSaveSettings = editor::saveSettings,
                                    isVoiceUsedElsewhere = { graph.isVoiceUsedByAnotherAgent(it, editor.id) },
                                    onBack = ::closeEditorPage,
                                    onOpenRecord = {
                                        openEditor(editor.id, AgentEditorPage.VOICE_RECORD, from = AgentEditorPage.VOICE_CLONE)
                                    },
                                )
                                AgentEditorPage.VOICE_RECORD -> VoiceCloneRecordScreen(
                                    graph = graph,
                                    settings = settings,
                                    onBack = ::closeEditorPage,
                                    onDone = ::closeEditorPage,
                                )
                                AgentEditorPage.COMPANIONSHIP -> CompanionshipScreen(
                                    graph = graph,
                                    conversation = editor,
                                    onBack = ::closeEditorPage,
                                    onOpenRelationship = {
                                        openEditor(editor.id, AgentEditorPage.RELATION, from = AgentEditorPage.COMPANIONSHIP)
                                    },
                                    onOpenMemory = {
                                        openEditor(editor.id, AgentEditorPage.MEMORY, from = AgentEditorPage.COMPANIONSHIP)
                                    },
                                    onOpenCallRecords = {
                                        openEditor(editor.id, AgentEditorPage.CALL_RECORDS, from = AgentEditorPage.COMPANIONSHIP)
                                    },
                                    onOpenDream = {
                                        openEditor(editor.id, AgentEditorPage.DREAM, from = AgentEditorPage.COMPANIONSHIP)
                                    },
                                )
                                AgentEditorPage.RELATION -> RelationshipScreen(
                                    conversation = editor,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.MEMORY -> MemoryScreen(
                                    conversation = editor,
                                    focusPermalink = memoryFocus.takeIf { editor.isPrimary },
                                    onFocusConsumed = { memoryFocus = null },
                                    onBack = {
                                        memoryFocus = null
                                        closeEditorPage()
                                    },
                                )
                                AgentEditorPage.DREAM -> DreamScreen(
                                    conversation = editor,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.CALL_RECORDS -> CallRecordsScreen(
                                    conversation = editor,
                                    onBack = ::closeEditorPage,
                                    onCallBack = { openVoiceCall(editor.id) },
                                )
                                AgentEditorPage.ROLE_SETTINGS -> RoleSettingsScreen(
                                    graph = graph,
                                    conversationId = editor.id,
                                    onBack = ::closeEditorPage,
                                    onOpenPersona = {
                                        openEditor(editor.id, AgentEditorPage.PERSONA, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenVoice = {
                                        openEditor(editor.id, AgentEditorPage.VOICE, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenCatchphrases = {
                                        openEditor(editor.id, AgentEditorPage.CATCHPHRASES, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenBackground = {
                                        openEditor(editor.id, AgentEditorPage.BACKGROUND, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenCompanionship = {
                                        openEditor(editor.id, AgentEditorPage.COMPANIONSHIP, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenPhotos = {
                                        openEditor(editor.id, AgentEditorPage.ROLE_PHOTOS, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenPosts = {
                                        openEditor(editor.id, AgentEditorPage.ROLE_POSTS, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                    onOpenAppearanceRefs = {
                                        openEditor(editor.id, AgentEditorPage.ROLE_REFS, from = AgentEditorPage.ROLE_SETTINGS)
                                    },
                                )
                                AgentEditorPage.ROLE_PHOTOS -> RolePhotosScreen(
                                    graph = graph,
                                    conversationId = editor.id,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.ROLE_POSTS -> RolePostsScreen(
                                    graph = graph,
                                    conversationId = editor.id,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.ROLE_REFS -> RoleAppearanceRefsScreen(
                                    graph = graph,
                                    conversationId = editor.id,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.BACKGROUND -> AgentBackgroundScreen(
                                    graph = graph,
                                    conversationId = editor.id,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.CATCHPHRASES -> CatchphraseScreen(
                                    graph = graph,
                                    conversationId = editor.id,
                                    onBack = ::closeEditorPage,
                                )
                                AgentEditorPage.MY_PERSONAS -> MyPersonasScreen(
                                    graph = graph,
                                    onBack = ::closeEditorPage,
                                    onOpenEdit = { id ->
                                        myPersonaEditNew = id == null
                                        myPersonaEditId = id
                                        openEditor(editor.id, AgentEditorPage.MY_PERSONA_EDIT, from = AgentEditorPage.MY_PERSONAS)
                                    },
                                )
                                AgentEditorPage.MY_PERSONA_EDIT -> MyPersonaEditScreen(
                                    personaId = myPersonaEditId.takeUnless { myPersonaEditNew },
                                    onBack = ::closeEditorPage,
                                )
                            }
                        } else when (tab) {
                            Tab.CHAT -> if (conversation != null) {
                                if (roleHomeFor != null) {
                                    RoleHomeScreen(
                                        graph,
                                        conversationId = roleHomeFor!!,
                                        onBack = { roleHomeFor = null },
                                        onOpenCompanionship = { openEditor(roleHomeFor!!, AgentEditorPage.COMPANIONSHIP) },
                                        onOpenMemory = { openEditor(roleHomeFor!!, AgentEditorPage.MEMORY) },
                                        onOpenCallRecords = { openEditor(roleHomeFor!!, AgentEditorPage.CALL_RECORDS) },
                                        onOpenDream = { openEditor(roleHomeFor!!, AgentEditorPage.DREAM) },
                                        onOpenRoleSettings = { openEditor(roleHomeFor!!, AgentEditorPage.ROLE_SETTINGS) },
                                        onOpenPosts = { openEditor(roleHomeFor!!, AgentEditorPage.ROLE_POSTS) },
                                    )
                                } else if (chatInfoOpen) {
                                    ChatInfoScreen(
                                        graph,
                                        conversation = conversation,
                                        onBack = { chatInfoOpen = false },
                                        // 只看和只改分开：主页留在聊天信息这一层之上，返回回到聊天信息。
                                        onOpenHome = { roleHomeFor = conversation.id },
                                        onOpenRoleSettings = { openEditor(conversation.id, AgentEditorPage.ROLE_SETTINGS) },
                                        onOpenCompanionship = { openEditor(conversation.id, AgentEditorPage.COMPANIONSHIP) },
                                        onOpenMemory = { openEditor(conversation.id, AgentEditorPage.MEMORY) },
                                        onOpenAppearance = { openEditor(conversation.id, AgentEditorPage.BACKGROUND) },
                                        onOpenCatchphrases = { openEditor(conversation.id, AgentEditorPage.CATCHPHRASES) },
                                        onOpenMyPersonas = { openEditor(conversation.id, AgentEditorPage.MY_PERSONAS) },
                                        onDeleted = {
                                            chatInfoOpen = false
                                            openContent(Tab.CHAT)
                                        },
                                    )
                                } else {
                                ChatScreen(
                                    graph,
                                    conversation = conversation,
                                    // 聊天是全屏页；给一个明确的返回落点，避免只能靠系统返回退出 App。
                                    onBack = { openContent(Tab.TODAY) },
                                    onOpenSettings = { openContent(Tab.ME) },
                                    onOpenAgentSettings = { openEditor(conversation.id) },
                                    onOpenCompanionship = { openEditor(conversation.id, AgentEditorPage.COMPANIONSHIP) },
                                    onOpenHome = { roleHomeFor = conversation.id },
                                    onVoiceCall = { openVoiceCall(conversation.id) },
                                    onVideoCall = { openVideoCall(conversation.id) },
                                    onOpenChatInfo = { chatInfoOpen = true },
                                    onViewImage = { image -> viewing = image?.let { conversation to it } },
                                )
                                }
                            } else {
                                val appName = stringResource(R.string.app_name)
                                val roster = buildList {
                                    if (primaryState.deletedAt == null) {
                                        graph.conversation(AgentDirectory.PRIMARY_ID)?.let { primary ->
                                            add(ConversationListEntry(
                                                primary.id, primaryState.persona.nameOr(appName), primary.portrait, primary.session,
                                                starred = primaryState.starred,
                                            ))
                                        }
                                    }
                                }
                                ConversationListScreen(
                                    graph,
                                    conversations = roster,
                                    onOpenConversation = ::openConversation,
                                )
                            }
                            Tab.TODAY -> TodayScreen(
                                graph = graph,
                                onOpenChat = { openConversation(AgentDirectory.PRIMARY_ID) },
                                onOpenHome = {
                                    if (graph.isAgentAvailable(AgentDirectory.PRIMARY_ID)) {
                                        openConversation(AgentDirectory.PRIMARY_ID)
                                        roleHomeFor = AgentDirectory.PRIMARY_ID
                                    }
                                },
                                onOpenFeed = { tab = Tab.LIFE; lifeFeed = true },
                                onOpenHealth = { tab = Tab.LIFE; lifeHealth = true },
                                onOpenCalls = { openEditor(AgentDirectory.PRIMARY_ID, AgentEditorPage.CALL_RECORDS) },
                            )
                            Tab.LIFE -> when {
                                lifeFeed -> FeedScreen(
                                    graph,
                                    focusPostId = feedFocus,
                                    onFocusConsumed = { feedFocus = null },
                                    onEditingChange = { feedEditing = it },
                                    onOpenMemory = { permalink ->
                                        if (graph.isAgentAvailable(AgentDirectory.PRIMARY_ID)) {
                                            memoryFocus = permalink
                                            openEditor(AgentDirectory.PRIMARY_ID, AgentEditorPage.MEMORY)
                                        }
                                    },
                                    onOpenChat = {
                                        if (graph.isAgentAvailable(AgentDirectory.PRIMARY_ID)) {
                                            openConversation(AgentDirectory.PRIMARY_ID)
                                        } else {
                                            openContent(Tab.CHAT)
                                        }
                                    },
                                    onBack = { lifeFeed = false },
                                )
                                lifeHealth -> HealthScreen(graph, onBack = { lifeHealth = false })
                                lifeDevice -> DeviceSettingsScreen(graph, onBack = { lifeDevice = false })
                                lifeMcp -> McpScreen(graph, onBack = { lifeMcp = false })
                                lifeSkills -> SkillsScreen(graph, onBack = { lifeSkills = false })
                                else -> LifeScreen(
                                    graph = graph,
                                    onOpenFeed = { lifeFeed = true },
                                    onOpenHome = {
                                        if (graph.isAgentAvailable(AgentDirectory.PRIMARY_ID)) {
                                            openConversation(AgentDirectory.PRIMARY_ID)
                                            roleHomeFor = AgentDirectory.PRIMARY_ID
                                        }
                                    },
                                    onOpenMemory = { openEditor(AgentDirectory.PRIMARY_ID, AgentEditorPage.MEMORY) },
                                    onOpenRelationship = { openEditor(AgentDirectory.PRIMARY_ID, AgentEditorPage.RELATION) },
                                    onOpenHealth = { lifeHealth = true },
                                    onOpenCalls = { openEditor(AgentDirectory.PRIMARY_ID, AgentEditorPage.CALL_RECORDS) },
                                    onOpenDream = { openEditor(AgentDirectory.PRIMARY_ID, AgentEditorPage.DREAM) },
                                    onOpenDevice = { lifeDevice = true },
                                    onOpenMcp = { lifeMcp = true },
                                    onOpenSkills = { lifeSkills = true },
                                    onOpenSettings = { openContent(Tab.ME) },
                                )
                            }
                            Tab.ME -> SettingsScreen(
                                graph,
                                onSubpageChange = { settingsSubpage = it },
                            )
                        }
                    }
                }
            }
        }
        // 底栏浮在内容之上，不再占 Scaffold 的 bottomBar 位：
        // 占位的话内容会被硬切在栏上方，半透明的面背后永远是空白，就透不出东西。
        AnimatedVisibility(
            visible = conversation == null && editor == null && !keyboardOpen &&
                !(tab == Tab.LIFE && (lifeFeed || lifeHealth || lifeDevice || lifeMcp || lifeSkills)) &&
                !(tab == Tab.LIFE && feedEditing) && !(tab == Tab.ME && settingsSubpage),
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(enterTween()) + slideInVertically(slideTween()) { it / 3 },
            exit = fadeOut(exitTween()) + slideOutVertically(exitSlideTween()) { it / 3 },
        ) {
            BottomBar(current = tab, onSelect = ::openContent, chatUnread = chatUnread)
        }
        // 通话收起后在别的页面逛：右上角一个小气泡，点一下回通话页。
        val activeCall by graph.activeCall.collectAsStateWithLifecycle()
        activeCall?.let { calling ->
            MinimizedCallBubble(
                graph = graph,
                conversation = calling,
                onReturn = { openVoiceCall(calling.id) },
                modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
            )
        }
        viewing?.let { (owner, img) ->
            ImageViewer(
                path = img.file,
                onClose = { viewing = null },
                onSave = {
                    val ok = saveToGallery(context, img.file)
                    Toast.makeText(context, if (ok) "已保存到相册" else "保存失败", Toast.LENGTH_SHORT).show()
                },
                onDelete = {
                    owner.session.removeItem(img.id)
                    // 角色分享的图来自图库，删消息不删图库里的原图。
                    if (img.mine) owner.photos.delete(img.file)
                    viewing = null
                },
            )
        }
        // 落盘失败统一提示：任何 store 写不进去都会走到这里，避免「以为存好了」。
        PersistenceBanner(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

/** 全局的落盘失败提示：显示最近一条，可重试或关闭。 */
@Composable
private fun PersistenceBanner(modifier: Modifier = Modifier) {
    val issues by Persistence.issues.collectAsStateWithLifecycle()
    val latest = issues.lastOrNull()
    AnimatedVisibility(
        visible = latest != null,
        modifier = modifier,
        enter = fadeIn(enterTween()) + slideInVertically(slideTween()) { it / 3 },
        exit = fadeOut(exitTween()) + slideOutVertically(exitSlideTween()) { it / 3 },
    ) {
        val issue = latest ?: return@AnimatedVisibility
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
            tonalElevation = 3.dp,
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (issues.size > 1) "${issue.label}失败（还有 ${issues.size - 1} 项）" else "${issue.label}失败",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    issue.detail?.let { detail ->
                        Text(detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
                TextButton(onClick = { Persistence.retryAll() }) { Text(stringResource(R.string.ui_auto_e2d53a6d3a)) }
                TextButton(onClick = { Persistence.dismiss(issue.key) }) { Text(stringResource(R.string.ui_auto_6c14bd7f6f)) }
            }
        }
    }
}

/** 聊天、动态、我的共用主导航：图标加一行文字，选中态由颜色表达。 */
@Composable
internal fun BottomBar(current: Tab, onSelect: (Tab) -> Unit, chatUnread: Boolean = false) {
    val palette = LocalLilyPalette.current
    // 分层靠色阶，不靠透明。这套界面底色就是白（或近黑）的文字列表，
    // 半透明后面没有图也没有色块可透，只会得到「更灰的白 + 一圈描边」，观感是脏不是高级；
    // 真模糊纯 Compose 也做不到（Modifier.blur 模糊的是自己），得每帧离屏重绘，滚动掉帧。
    // 所以底栏比页面底色高一档，加一条顶线，层级照样读得出来。
    val glass = palette.surface2
    // 底色铺满整宽（两侧不留色差），三个入口跟正文一样收在阅读宽度里居中。
    Box(Modifier.fillMaxWidth().background(glass), contentAlignment = Alignment.TopCenter) {
        Column(
            // 这台机器上 navigationBarsPadding 拿不到手势条高度；
            // 没有文字以后图标自己就居中在 56dp 里，底下再留太多会把整条栏的重心顶高，所以只补 8dp 余量。
            Modifier.widthIn(max = LayoutBreakpoints.page).fillMaxWidth()
                .background(glass).navigationBarsPadding().padding(bottom = 8.dp),
        ) {
            HorizontalDivider(thickness = 1.dp, color = palette.line.copy(alpha = 0.7f))
            Row(
                Modifier.fillMaxWidth().height(SizeTokens.navHeight).selectableGroup(),
            ) {
                val itemSize = Modifier.weight(1f).fillMaxHeight()
                Tab.entries.forEach { tab ->
                    BarItem(
                        icon = tab.icon,
                        label = stringResource(tab.label),
                        modifier = itemSize,
                        isSelected = current == tab,
                        showDot = tab == Tab.CHAT && chatUnread,
                        onClick = { onSelect(tab) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BarItem(
    icon: ImageVector,
    label: String,
    modifier: Modifier,
    isSelected: Boolean,
    onClick: () -> Unit,
    showDot: Boolean = false,
) {
    val palette = LocalLilyPalette.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = pressTween(),
        label = "barPress",
    )
    // 按下态只落在胶囊上，不铺满整个 item。
    // 默认 ripple 会从按下点扩散到填满整块可见矩形：底栏是浅灰的，那一块就成了直角灰方块，
    // 也就是看上去的「黑块」。导航栏按 M3 也只在图标底下那一层做 state layer。
    val pillColor = when {
        pressed && isSelected -> palette.ink.copy(alpha = 0.16f)
        pressed -> palette.ink.copy(alpha = 0.10f)
        isSelected -> palette.ink.copy(alpha = 0.08f)
        else -> Color.Transparent
    }
    Box(
        modifier.semantics {
            contentDescription = label
            role = Role.Tab
            selected = isSelected
        }.graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = source,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // M3 导航栏的形态：图标在上、标签常显，选中那枚垫 64×32 的胶囊。
        // 标签不是装饰——三个入口里「动态」的图标是两个叠方块，没字认不出来。
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
            // 选中的那枚垫一层浅胶囊：三个入口都在同一块浅底上，
            // 只靠 ink/ink3 的灰阶差，扫一眼分不出选中的是哪个。
            Box(
                Modifier.size(width = 64.dp, height = 32.dp)
                    .clip(CircleShape)
                    .background(pillColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (isSelected) palette.ink else palette.ink3,
                    modifier = Modifier.size(IconSize.nav),
                )
            }
                if (showDot) {
                    // 未读：贴在图标右上角。胶囊有 64dp 宽，不能拿它当参照，
                    // 否则红点会飘到整块胶囊的外沿上。
                    Box(
                        Modifier.align(Alignment.Center)
                            .offset(x = 11.dp, y = (-11).dp)
                            .size(SizeTokens.unreadDot)
                            .background(palette.danger, CircleShape),
                    )
                }
            }
            Text(
                label,
                color = if (isSelected) palette.ink else palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }
    }
}

/** 「最近删除」的保留期：15 天。到期由启动时的清理真正删除。 */
private const val TRASH_KEEP_DAYS = 15
