package dev.lily.app.ui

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

/** 内部路由。底栏只展示聊天 / 动态 / 我的；小家属于角色，从该角色聊天页进入。 */
enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    CHAT(R.string.nav_chat, Icons.AutoMirrored.Outlined.Chat),
    FEED(R.string.nav_feed, Icons.Outlined.DynamicFeed),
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
    var tab by rememberSaveable { mutableStateOf(Tab.CHAT) }
    var conversationId by rememberSaveable { mutableStateOf<String?>(null) }
    /** 聊天页右上「···」进入的聊天信息页；只对当前打开的对话有效。 */
    var chatInfoOpen by rememberSaveable { mutableStateOf(false) }
    /** 新角色：创建页是否打开。 */
    var creatingAgent by rememberSaveable { mutableStateOf(false) }
    /** 角色主页：为哪个角色打开。 */
    var roleHomeFor by rememberSaveable { mutableStateOf<String?>(null) }
    /** 3D 小家：为哪个角色打开；只从该角色的聊天页进入，各角色独立一套。 */
    var homeRoomFor by rememberSaveable { mutableStateOf<String?>(null) }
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
    // 二级页（记忆/模型/人设等）打开时收起底栏。
    var settingsSubpage by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<Pair<AppGraph.Conversation, ViewingImage>?>(null) }
    val conversation = conversationId?.let(graph::conversation)
    val editor = editorId?.let(graph::conversation)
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
        tab, conversationId, editorId, editorPage, roleHomeFor, homeRoomFor,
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
            conversation != null -> if (roleHomeFor != null || homeRoomFor != null) 2 else 1
            else -> 0
        }
        val next = if (depth >= pageDepth) 1 else -1
        pageDirection = next
        pageDepth = depth
        pageIn.animateTo(1f, if (next > 0) enterSpec else exitSpec)
    }

    // 每次启动清一次「最近删除」里过了保留期的角色；调用是幂等的，没有到期的就什么都不做。
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { graph.purgeExpiredAgents(TRASH_KEEP_DAYS) } }

    fun openContent(next: Tab) {
        conversationId = null
        editorId = null
        editorBack = null
        homeRoomFor = null
        memoryFocus = null
        tab = next
    }

    fun openConversation(id: String) {
        tab = Tab.CHAT
        conversationId = id
        editorId = null
        editorBack = null
        homeRoomFor = null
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
    if (creatingAgent) {
        val appName = stringResource(R.string.app_name)
        val primaryProfile by graph.agentDirectory.primary.collectAsStateWithLifecycle()
        val directory by graph.agentDirectory.agents.collectAsStateWithLifecycle()
        val existingNames = buildList {
            add(primaryProfile.persona.nameOr(appName))
            directory.filter { it.deletedAt == null }.forEach { add(it.persona.nameOr(appName)) }
        }
        CreateAgentScreen(
            graph = graph,
            existingNames = existingNames,
            onBack = { creatingAgent = false },
            onCreate = { persona, avatar ->
                val created = graph.agentDirectory.create(persona)
                if (created != null) {
                    if (avatar != null) graph.conversation(created.id)?.portrait?.saveAvatar(avatar)
                    creatingAgent = false
                    // 建完直接进聊天，不再落到设置长页。
                    openConversation(created.id)
                }
                created != null
            },
        )
        return
    }
    Box(Modifier.fillMaxSize()) {
        Scaffold(
            bottomBar = {
                // 单独对话和二级页收起底栏。
                // 底栏用 180/140ms 淡入淡出 + 8dp 滑落，键盘弹起时内容不再瞬间跳一格。
                AnimatedVisibility(
                    visible = conversation == null && editor == null && !keyboardOpen &&
                        !(tab == Tab.FEED && feedEditing) && !(tab == Tab.ME && settingsSubpage),
                    enter = fadeIn(enterTween()) + slideInVertically(slideTween()) { it / 3 },
                    exit = fadeOut(exitTween()) + slideOutVertically(exitSlideTween()) { it / 3 },
                ) {
                    BottomBar(current = tab, onSelect = ::openContent, chatUnread = chatUnread)
                }
            },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()) {
                val shift = with(density) { pageDirection * (1f - pageIn.value) * 12.dp.toPx() }
                Box(
                    Modifier.fillMaxSize().graphicsLayer {
                        alpha = pageIn.value
                        translationX = shift
                    },
                ) {
                    val screenKey = when {
                        editor != null && editorPage == AgentEditorPage.PERSONA -> "agent-editor-${editor.id}"
                        editor != null -> "agent-${editor.id}-${editorPage.name}"
                        homeRoomFor != null -> "home3d-$homeRoomFor"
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
                                    focusPermalink = memoryFocus.takeIf { tab == Tab.FEED && editor.isPrimary },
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
                                if (homeRoomFor != null) {
                                    HomeRoomPage(
                                        roleId = homeRoomFor!!,
                                        onBack = { homeRoomFor = null },
                                    )
                                } else if (roleHomeFor != null) {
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
                                    onBack = { openContent(Tab.CHAT) },
                                    onOpenSettings = { openContent(Tab.ME) },
                                    onOpenAgentSettings = { openEditor(conversation.id) },
                                    onOpenCompanionship = { openEditor(conversation.id, AgentEditorPage.COMPANIONSHIP) },
                                    onOpenHome = { roleHomeFor = conversation.id },
                                    onOpenHomeRoom = { homeRoomFor = conversation.id },
                                    onVoiceCall = { openVoiceCall(conversation.id) },
                                    onVideoCall = { openVideoCall(conversation.id) },
                                    onOpenChatInfo = { chatInfoOpen = true },
                                    onViewImage = { image -> viewing = image?.let { conversation to it } },
                                )
                                }
                            } else {
                                val primarySettings by graph.settings.settings.collectAsStateWithLifecycle()
                                val addedAgents by graph.agentDirectory.agents.collectAsStateWithLifecycle()
                                val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
                                val appName = stringResource(R.string.app_name)
                                val roster = buildList {
                                    // 默认角色也会被删、被拉黑，列表里角色和别人一样要讲道理。
                                    if (primaryState.deletedAt == null) {
                                        graph.conversation(AgentDirectory.PRIMARY_ID)?.let { primary ->
                                            add(ConversationListEntry(
                                                primary.id, primaryState.persona.nameOr(appName), primary.portrait, primary.session,
                                                starred = primaryState.starred,
                                            ))
                                        }
                                    }
                                    addedAgents.filter { it.deletedAt == null }.forEach { profile ->
                                        val role = checkNotNull(graph.conversation(profile.id))
                                        add(ConversationListEntry(
                                            role.id, profile.persona.nameOr(appName), role.portrait, role.session,
                                            starred = profile.starred,
                                        ))
                                    }
                                }
                                // 收藏的排在最前面，其余保持原来的顺序。
                                .let { list -> list.sortedByDescending { it.starred } }
                                ConversationListScreen(
                                    graph,
                                    conversations = roster,
                                    onStartCreate = { creatingAgent = true },
                                    onOpenConversation = ::openConversation,
                                )
                            }
                            Tab.FEED -> FeedScreen(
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
                            )
                            Tab.ME -> SettingsScreen(
                                graph,
                                onSubpageChange = { settingsSubpage = it },
                            )
                        }
                    }
                }
            }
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
                TextButton(onClick = { Persistence.retryAll() }) { Text("重试") }
                TextButton(onClick = { Persistence.dismiss(issue.key) }) { Text("关闭") }
            }
        }
    }
}

/** 3D 小家整页：每个角色按自己的 roleId 创建独立的房间 ViewModel。 */
@Composable
private fun HomeRoomPage(roleId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // 显式传 scope——这里不是通过 ViewModelProvider 拿的 ViewModel，viewModelScope 不存在。
    val viewModel = remember(roleId) {
        dev.lily.app.home.HomeRoomViewModel(
            roleId = roleId,
            store = dev.lily.app.home.HomeRoomStore(context.filesDir),
            scope = scope,
        )
    }
    DisposableEffect(roleId) {
        onDispose { viewModel.onClearedRoom() }
    }
    BackHandler(onBack = onBack)
    Home3dScreen(viewModel = viewModel, onBack = onBack, embeddedInLilyRoot = false)
}

/** 聊天、动态、我的共用主导航：只有图标，选中态是图标下方的 4dp 墨点。 */
@Composable
internal fun BottomBar(current: Tab, onSelect: (Tab) -> Unit, chatUnread: Boolean = false) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.fillMaxWidth().background(palette.surface).navigationBarsPadding(),
    ) {
        HorizontalDivider(color = palette.line)
        Row(
            Modifier.fillMaxWidth().height(SizeTokens.navHeight).selectableGroup(),
        ) {
            val itemSize = Modifier.weight(1f).fillMaxHeight()
            BarItem(
                icon = Tab.CHAT.icon,
                label = stringResource(Tab.CHAT.label),
                modifier = itemSize,
                isSelected = current == Tab.CHAT,
                showDot = chatUnread,
                onClick = { onSelect(Tab.CHAT) },
            )
            BarItem(
                icon = Tab.FEED.icon,
                label = stringResource(Tab.FEED.label),
                modifier = itemSize,
                isSelected = current == Tab.FEED,
                onClick = { onSelect(Tab.FEED) },
            )
            BarItem(
                icon = Tab.ME.icon,
                label = stringResource(Tab.ME.label),
                modifier = itemSize,
                isSelected = current == Tab.ME,
                onClick = { onSelect(Tab.ME) },
            )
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
    Box(
        modifier.semantics {
            contentDescription = label
            role = Role.Tab
            selected = isSelected
        }.pressClick(pressedScale = 0.96f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box {
                Icon(
                    icon,
                    contentDescription = null,
                    tint = if (isSelected) palette.ink else palette.ink3,
                    modifier = Modifier.size(IconSize.nav),
                )
                if (showDot) {
                    // 未读：图标右上角 8dp 红点。
                    Box(
                        Modifier.align(Alignment.TopEnd)
                            .offset(x = 3.dp, y = (-3).dp)
                            .size(SizeTokens.unreadDot)
                            .background(palette.danger, CircleShape),
                    )
                }
            }
            Box(
                Modifier.size(4.dp).background(if (isSelected) palette.ink else Color.Transparent, CircleShape),
            )
        }
    }
}

/** 「最近删除」的保留期：15 天。到期由启动时的清理真正删除。 */
private const val TRASH_KEEP_DAYS = 15
