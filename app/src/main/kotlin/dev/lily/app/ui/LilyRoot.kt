package dev.lily.app.ui
import dev.lily.app.purgeExpiredAgents
import dev.lily.app.settings.SettingsSubpage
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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.Brush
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

/** 内部路由。底栏四个页签：今天 / 聊天 / 生活 / 我的；小家属于角色，从该角色聊天页进入。 */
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
    // 视频通话：接通后自动打开「给回音看」的镜头；结束或收起时清掉。
    var callVideo by rememberSaveable { mutableStateOf(false) }
    // 动态 ↔ 记忆互相跳转时，把要打开的那一条带到设置里的记忆页。
    var feedFocus by rememberSaveable { mutableStateOf<String?>(null) }
    var memoryFocus by rememberSaveable { mutableStateOf<String?>(null) }
    // 发布动态时铺满内容区并收起底栏，避免写到一半切走。
    var feedEditing by remember { mutableStateOf(false) }
    var lifeFeed by rememberSaveable { mutableStateOf(false) }
    var lifeHealth by rememberSaveable { mutableStateOf(false) }
    // 二级页（记忆/模型/人设等）打开时收起底栏。
    var settingsSubpage by remember { mutableStateOf(false) }
    var meInitialSubpage by remember { mutableStateOf<SettingsSubpage?>(null) }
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
    val rippleField = rememberRippleFieldState()
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // 切页时保留各屏的滚动位置与输入草稿。
    val stateHolder = rememberSaveableStateHolder()
    // 底栏四个页签是同一层级：彼此之间直接换内容，不播放换页动画、也不发声。
    // 只有进入二级页（角色主页、聊天信息、编辑页）才走淡入 + 轻微横移。
    val pageLevel = when {
        editorId != null -> "editor:${editorId}:${editorPage.name}"
        roleHomeFor != null -> "role:${roleHomeFor}"
        tab == Tab.CHAT && chatInfoOpen -> "chat-info"
        else -> "bar:${tab.name}"
    }
    val pageKeys = listOf(pageLevel)
    val density = LocalDensity.current
    val barLevelPrev = remember { arrayOfNulls<String>(1) }
    // 用页面身份做 key：换页时 pageIn 重建；同为页签则直接给 1，首帧就是完整内容。
    val pageIn = remember(pageKeys) {
        val prev = barLevelPrev[0]
        val sameLevel = prev != null && prev.startsWith("bar:") && pageLevel.startsWith("bar:")
        barLevelPrev[0] = pageLevel
        if (sameLevel) Animatable(1f) else Animatable(0f)
    }
    val pageSpec = exitTween()
    LaunchedEffect(pageKeys) {
        if (pageIn.value < 1f) {
            graph.chatSounds.sweep()
            pageIn.animateTo(1f, pageSpec)
        }
    }

    // 单角色：聊天 tab 直接进回音，不再经过只有一行的会话列表。
    LaunchedEffect(tab, primaryState.deletedAt) {
        if (tab == Tab.CHAT && conversationId == null && primaryState.deletedAt == null) {
            conversationId = AgentDirectory.PRIMARY_ID
        }
    }

    // 每次启动清一次「最近删除」里过了保留期的角色；调用是幂等的，没有到期的就什么都不做。
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { graph.purgeExpiredAgents(TRASH_KEEP_DAYS) } }

    fun openContent(next: Tab) {
        // 已经在聊天页又点聊天：保持当前会话，不重建页面。
        conversationId = if (next == Tab.CHAT) conversationId else null
        lifeFeed = false
        lifeHealth = false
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
    CompositionLocalProvider(
        LocalRippleField provides rippleField,
        LocalUiSounds provides graph.chatSounds,
    ) {
    Box(
        Modifier.fillMaxSize().rippleTouches(rippleField, onDown = { graph.chatSounds.touch() }),
    ) {
        TechBackdrop(Modifier.matchParentSize(), ripples = rippleField)
        Scaffold(
            containerColor = Color.Transparent,
        ) { padding ->
            BoxWithConstraints(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                // 平板、横屏、折叠屏展开时不再把一页拉满整屏：正文收在一条阅读宽度里居中，
                // 手机（宽度不到断点）走的还是原来的整屏，观感一点不变。
                val pageWidth = if (maxWidth >= LayoutBreakpoints.wide) LayoutBreakpoints.page else maxWidth
                val shift = with(density) { -(1f - pageIn.value) * 26.dp.toPx() }
                val pageScale = 0.982f + 0.018f * pageIn.value
                Box(
                    Modifier.width(pageWidth).fillMaxHeight().align(Alignment.TopCenter).graphicsLayer {
                        alpha = pageIn.value
                        translationX = shift
                        scaleX = pageScale
                        scaleY = pageScale
                        transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0.5f, 0.42f)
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
                                    // 聊天和四个页签同级：顶栏不给返回箭头，返回交给系统。
                                    onBack = null,
                                    onOpenSettings = { openContent(Tab.ME) },
                                    onConfigureModel = {
                                        meInitialSubpage = SettingsSubpage.Models
                                        openContent(Tab.ME)
                                    },
                                    onOpenAgentSettings = { openEditor(conversation.id) },
                                    onOpenCompanionship = { openEditor(conversation.id, AgentEditorPage.COMPANIONSHIP) },
                                    onOpenHome = { roleHomeFor = conversation.id },
                                    onVoiceCall = { openVoiceCall(conversation.id) },
                                    onVideoCall = { openVideoCall(conversation.id) },
                                    onOpenChatInfo = { chatInfoOpen = true },
                                    onViewImage = { image -> viewing = image?.let { conversation to it } },
                                    bottomBarReserve = true,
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
                                onOpenModels = {
                                    meInitialSubpage = SettingsSubpage.Models
                                    openContent(Tab.ME)
                                },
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
                                )
                            }
                            Tab.ME -> SettingsScreen(
                                graph,
                                onSubpageChange = { settingsSubpage = it },
                                initialSubpage = meInitialSubpage,
                                onInitialConsumed = { meInitialSubpage = null },
                            )
                        }
                    }
                }
            }
        }
        // 底栏浮在内容之上，不再占 Scaffold 的 bottomBar 位：
        // 占位的话内容会被硬切在栏上方，半透明的面背后永远是空白，就透不出东西。
        AnimatedVisibility(
            visible = editor == null && !keyboardOpen && !chatInfoOpen &&
                !(conversation != null && roleHomeFor != null) &&
                !(tab == Tab.LIFE && (lifeFeed || lifeHealth)) &&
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

/** 聊天、今天、生活、我的共用主导航：图标加一行文字，选中态由颜色表达。 */
@Composable
internal fun BottomBar(
    current: Tab,
    onSelect: (Tab) -> Unit,
    chatUnread: Boolean = false,
) {
    val palette = LocalLilyPalette.current
    // 悬浮胶囊：从页面底边浮起来，和内容之间留一条呼吸；阴影很轻，不做玻璃拟物的脏边。
    val shape = RoundedCornerShape(Radius.sheet)
    Box(
        Modifier.fillMaxWidth()
            // 悬浮底栏下面垫一层渐隐，滚动内容从栏后经过时不会留下半截文字。
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color.Transparent,
                        palette.surface.copy(alpha = 0.45f),
                        palette.surface.copy(alpha = 0.72f),
                    ),
                ),
            )
            .padding(top = Space.xxl)
            .navigationBarsPadding()
            .padding(horizontal = Space.xl, vertical = Space.sm),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.widthIn(max = LayoutBreakpoints.page).fillMaxWidth()
                .shadow(
                    elevation = if (palette.isDark) 12.dp else 18.dp,
                    shape = shape,
                    ambientColor = palette.ink.copy(alpha = if (palette.isDark) 0.30f else 0.10f),
                    spotColor = palette.accent.copy(alpha = if (palette.isDark) 0.20f else 0.12f),
                )
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            palette.surface.copy(alpha = 0.94f),
                            palette.surface.copy(alpha = 0.80f),
                        ),
                    ),
                )
                .border(
                    SizeTokens.hairline,
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (palette.isDark) 0.14f else 0.85f),
                            palette.line.copy(alpha = 0.55f),
                        ),
                    ),
                    shape,
                ),
        ) {
            val tabs = Tab.entries
            val selectedIndex = tabs.indexOf(current).coerceAtLeast(0)
            // 折叠式底栏：只有当前页展开成「图标 + 文字」的胶囊，其余收成图标。
            BoxWithConstraints(Modifier.fillMaxWidth().height(60.dp)) {
                // 选中格会分到更大的宽度，胶囊才有地方撑开；相邻格随之收窄，只留图标位置。
                val slider by animateFloatAsState(
                    targetValue = selectedIndex.toFloat(),
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 380f),
                    label = "navSlide",
                )
                val weights = tabs.indices.map { index ->
                    1f + 0.6f * (1f - kotlin.math.abs(slider - index)).coerceAtLeast(0f)
                }
                val totalWeight = weights.sum().coerceAtLeast(0.001f)
                val widths = weights.map { maxWidth * (it / totalWeight) }
                var before = 0.dp
                for (index in 0 until selectedIndex) before += widths[index]
                val pillInset = 8.dp
                val pillWidth = (widths[selectedIndex] - pillInset * 2).coerceAtLeast(56.dp)
                val pillX = (before + pillInset).coerceAtMost(maxWidth - pillWidth - pillInset)
                Box(
                    Modifier
                        .offset(x = pillX, y = 10.dp)
                        .align(Alignment.TopStart)
                        .size(width = pillWidth, height = 40.dp)
                        .shadow(
                            elevation = 2.dp,
                            shape = CircleShape,
                            ambientColor = palette.ink.copy(alpha = if (palette.isDark) 0.28f else 0.05f),
                            spotColor = palette.ink.copy(alpha = if (palette.isDark) 0.24f else 0.06f),
                        )
                        .clip(CircleShape)
                        .background(if (palette.isDark) palette.surface3 else palette.surface2)
                        .border(SizeTokens.hairline, palette.line.copy(alpha = 0.6f), CircleShape),
                )
                Row(
                    Modifier.fillMaxSize().selectableGroup(),
                ) {
                    tabs.forEachIndexed { index, tab ->
                        BarItem(
                            icon = tab.icon,
                            label = stringResource(tab.label),
                            modifier = Modifier.weight(weights[index]).fillMaxHeight(),
                            isSelected = current == tab,
                            showDot = tab == Tab.CHAT && chatUnread,
                            onClick = { onSelect(tab) },
                        )
                    }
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
    val pillAlpha by animateFloatAsState(
        targetValue = if (pressed) 1f else 0f,
        animationSpec = tween(180),
        label = "navPill",
    )
    val iconTint by animateColorAsState(
        targetValue = if (isSelected) palette.accentOnSoft else palette.ink3,
        animationSpec = tween(180),
        label = "navIcon",
    )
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(IconSize.nav),
                )
                if (showDot) {
                    Box(
                        Modifier.align(Alignment.Center)
                            .offset(x = 10.dp, y = (-10).dp)
                            .size(SizeTokens.unreadDot)
                            .background(palette.danger, CircleShape),
                    )
                }
            }
            // 只有当前页带文字，其余页折叠成纯图标；宽度变化做水平展开，不是直接跳变。
            AnimatedVisibility(
                visible = isSelected,
                enter = fadeIn(tween(if (LocalMotionEnabled.current) 180 else 0)) +
                    expandHorizontally(spring(dampingRatio = 0.85f, stiffness = 500f)),
                exit = fadeOut(tween(if (LocalMotionEnabled.current) 110 else 0)) +
                    shrinkHorizontally(tween(if (LocalMotionEnabled.current) 140 else 0)),
            ) {
                Text(
                    label,
                    color = iconTint,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 「最近删除」的保留期：15 天。到期由启动时的清理真正删除。 */
private const val TRASH_KEEP_DAYS = 15
