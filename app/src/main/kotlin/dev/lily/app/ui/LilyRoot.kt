package dev.lily.app.ui

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

/** 内部路由。底栏只展示动态 / 聊天 / 我的，聊天固定在正中。 */
enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    FEED(R.string.nav_feed, Icons.Outlined.DynamicFeed),
    CHAT(R.string.nav_chat, Icons.AutoMirrored.Outlined.Chat),
    ME(R.string.nav_me, Icons.Outlined.Person),
}

private enum class AgentEditorPage { PERSONA, VOICE_CLONE, COMPANIONSHIP, RELATION, MEMORY, DREAM, CALL_RECORDS }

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
    /** 角色专属聊天背景页：为哪个角色打开。 */
    var agentBackgroundFor by rememberSaveable { mutableStateOf<String?>(null) }
    /** 角色专属的语气示例页：为哪个角色打开。 */
    var styleSamplesFor by rememberSaveable { mutableStateOf<String?>(null) }
    var editorId by rememberSaveable { mutableStateOf<String?>(null) }
    var editorPage by rememberSaveable { mutableStateOf(AgentEditorPage.PERSONA) }
    var dreamBackPage by rememberSaveable { mutableStateOf(AgentEditorPage.COMPANIONSHIP) }
    var callId by rememberSaveable { mutableStateOf<String?>(null) }
    var startOutgoing by rememberSaveable { mutableStateOf(false) }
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
    val pageIn = remember { Animatable(0f) }
    val density = LocalDensity.current
    val enterSpec = enterTween()
    val exitSpec = exitTween()
    var pageDirection by remember { mutableStateOf(1) }
    var pageDepth by remember { mutableStateOf(0) }
    LaunchedEffect(tab, conversationId, editorId, editorPage, roleHomeFor, agentBackgroundFor, styleSamplesFor) {
        val depth = when {
            editor != null -> when (editorPage) {
                AgentEditorPage.PERSONA, AgentEditorPage.COMPANIONSHIP -> 1
                AgentEditorPage.VOICE_CLONE, AgentEditorPage.RELATION,
                AgentEditorPage.MEMORY, AgentEditorPage.CALL_RECORDS,
                -> 2
                AgentEditorPage.DREAM -> 3
            }
            conversation != null -> if (roleHomeFor != null || agentBackgroundFor != null || styleSamplesFor != null) 2 else 1
            else -> 0
        }
        val next = if (depth >= pageDepth) 1 else -1
        pageDirection = next
        pageDepth = depth
        pageIn.snapTo(0f)
        pageIn.animateTo(1f, if (next > 0) enterSpec else exitSpec)
    }

    // 每次启动清一次「最近删除」里过了保留期的角色；调用是幂等的，没有到期的就什么都不做。
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { graph.purgeExpiredAgents(TRASH_KEEP_DAYS) } }

    fun openContent(next: Tab) {
        conversationId = null
        editorId = null
        memoryFocus = null
        styleSamplesFor = null
        tab = next
    }

    fun openConversation(id: String) {
        tab = Tab.CHAT
        conversationId = id
        editorId = null
        memoryFocus = null
        chatInfoOpen = false
        styleSamplesFor = null
    }

    fun openEditor(id: String, page: AgentEditorPage = AgentEditorPage.PERSONA) {
        editorPage = page
        editorId = id
    }

    fun openDream(from: AgentEditorPage) {
        dreamBackPage = from
        editorPage = AgentEditorPage.DREAM
    }

    fun openVoiceCall(id: String) {
        val active = graph.activeCallAgentId()
        startOutgoing = active == null
        callId = active ?: id
    }

    // 来电或通知只打开已有的会话，避免从旧通知重新拨号。
    LaunchedEffect(Unit) {
        graph.openCall.collect { id ->
            if (id != null) {
                if (graph.conversation(id)?.call?.state?.value?.active == true) {
                    startOutgoing = false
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
            onOutgoingHandled = { startOutgoing = false },
            onMinimize = {
                callId = null
                openConversation(calling.id)
            },
            onOpenSettings = {
                calling.call.endCall()
                startOutgoing = false
                callId = null
                openContent(Tab.ME)
            },
            onOpenChat = {
                calling.call.endCall()
                startOutgoing = false
                callId = null
                openConversation(calling.id)
            },
            onEnd = {
                startOutgoing = false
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
                    BottomBar(current = tab, onSelect = ::openContent)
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
                                    onBack = { editorId = null },
                                    isPrimary = editor.isPrimary,
                                    onOpenVoiceClone = { editorPage = AgentEditorPage.VOICE_CLONE },
                                )
                                AgentEditorPage.VOICE_CLONE -> VoiceCloneScreen(
                                    graph = graph,
                                    settings = settings,
                                    onSaveSettings = editor::saveSettings,
                                    isVoiceUsedElsewhere = { graph.isVoiceUsedByAnotherAgent(it, editor.id) },
                                    onBack = { editorPage = AgentEditorPage.PERSONA },
                                )
                                AgentEditorPage.COMPANIONSHIP -> CompanionshipScreen(
                                    graph = graph,
                                    conversation = editor,
                                    onBack = { editorId = null },
                                    onOpenRelationship = { editorPage = AgentEditorPage.RELATION },
                                    onOpenMemory = { editorPage = AgentEditorPage.MEMORY },
                                    onOpenCallRecords = { editorPage = AgentEditorPage.CALL_RECORDS },
                                    onOpenDream = { openDream(AgentEditorPage.COMPANIONSHIP) },
                                )
                                AgentEditorPage.RELATION -> RelationshipScreen(
                                    conversation = editor,
                                    onBack = { editorPage = AgentEditorPage.COMPANIONSHIP },
                                )
                                AgentEditorPage.MEMORY -> MemoryScreen(
                                    conversation = editor,
                                    focusPermalink = memoryFocus.takeIf { tab == Tab.FEED && editor.isPrimary },
                                    onFocusConsumed = { memoryFocus = null },
                                    onBack = {
                                        memoryFocus = null
                                        if (tab == Tab.FEED) editorId = null
                                        else editorPage = AgentEditorPage.COMPANIONSHIP
                                    },
                                    onOpenDream = { openDream(AgentEditorPage.MEMORY) },
                                )
                                AgentEditorPage.DREAM -> DreamScreen(
                                    conversation = editor,
                                    onBack = { editorPage = dreamBackPage },
                                )
                                AgentEditorPage.CALL_RECORDS -> CallRecordsScreen(
                                    conversation = editor,
                                    onBack = { editorPage = AgentEditorPage.COMPANIONSHIP },
                                    onCallBack = { openVoiceCall(editor.id) },
                                )
                            }
                        } else when (tab) {
                            Tab.CHAT -> if (conversation != null) {
                                if (roleHomeFor != null) {
                                    RoleHomeScreen(
                                        graph,
                                        conversationId = roleHomeFor!!,
                                        onBack = { roleHomeFor = null },
                                        onOpenChat = { roleHomeFor = null },
                                    )
                                } else if (agentBackgroundFor != null) {
                                    AgentBackgroundScreen(
                                        graph,
                                        conversationId = agentBackgroundFor!!,
                                        onBack = { agentBackgroundFor = null },
                                    )
                                } else if (styleSamplesFor != null) {
                                    // 语气示例按角色分开：这一页只管这一个角色的池子。
                                    graph.conversation(styleSamplesFor!!)?.let { role ->
                                        StyleSamplesScreen(
                                            graph,
                                            conversation = role,
                                            onBack = { styleSamplesFor = null },
                                        )
                                    }
                                } else if (chatInfoOpen) {
                                    ChatInfoScreen(
                                        graph,
                                        conversation = conversation,
                                        onBack = { chatInfoOpen = false },
                                        // 只看和只改分开：主页留在聊天信息这一层之上，返回回到聊天信息。
                                        onOpenHome = { roleHomeFor = conversation.id },
                                        onOpenRoleSettings = { openEditor(conversation.id) },
                                        onOpenCompanionship = {
                                            chatInfoOpen = false
                                            openEditor(conversation.id, AgentEditorPage.COMPANIONSHIP)
                                        },
                                        onOpenAppearance = {
                                            chatInfoOpen = false
                                            agentBackgroundFor = conversation.id
                                        },
                                        onOpenStyleSamples = {
                                            chatInfoOpen = false
                                            styleSamplesFor = conversation.id
                                        },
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
                                    onCall = { openVoiceCall(conversation.id) },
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

/** 动态、聊天列表和我的共用主导航的选中态。 */
@Composable
internal fun BottomBar(current: Tab, onSelect: (Tab) -> Unit) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.fillMaxWidth().background(palette.surface).navigationBarsPadding(),
    ) {
        HorizontalDivider(color = palette.line)
        Row(
            Modifier.fillMaxWidth().height(SizeTokens.navHeight).padding(horizontal = Space.lg).selectableGroup(),
        ) {
            val itemSize = Modifier.weight(1f).fillMaxHeight()
            val feedSelected = current == Tab.FEED
            val chatSelected = current == Tab.CHAT
            val meSelected = current == Tab.ME
            BarItem(
                icon = if (feedSelected) Icons.Filled.DynamicFeed else Tab.FEED.icon,
                label = stringResource(Tab.FEED.label),
                modifier = itemSize,
                isSelected = feedSelected,
                onClick = { onSelect(Tab.FEED) },
            )
            BarItem(
                icon = if (chatSelected) Icons.AutoMirrored.Filled.Chat else Tab.CHAT.icon,
                label = stringResource(Tab.CHAT.label),
                modifier = itemSize,
                isSelected = chatSelected,
                onClick = { onSelect(Tab.CHAT) },
            )
            BarItem(
                icon = if (meSelected) Icons.Filled.Person else Tab.ME.icon,
                label = stringResource(Tab.ME.label),
                modifier = itemSize,
                isSelected = meSelected,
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
        Icon(
            icon,
            contentDescription = null,
            tint = if (isSelected) palette.ink else palette.ink2,
            modifier = Modifier.size(IconSize.nav),
        )
        if (isSelected) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp)
                    .size(width = 14.dp, height = 2.dp).background(palette.accent, CircleShape),
            )
        }
    }
}

/** 「最近删除」的保留期：15 天。到期由启动时的清理真正删除。 */
private const val TRASH_KEEP_DAYS = 15
