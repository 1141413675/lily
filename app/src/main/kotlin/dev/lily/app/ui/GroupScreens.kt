package dev.lily.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.EmojiEmotions
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import dev.lily.app.media.MusicShareLauncher
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import android.widget.Toast
import dev.lily.app.session.copyableText
import dev.lily.app.session.quoteText
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import coil3.compose.SubcomposeAsyncImage
import dev.lily.app.AppGraph
import dev.lily.app.chat.GroupChat
import dev.lily.app.chat.Unread
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.session.ChatItem
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween

/**
 * 群聊的三个界面：列表、群内、信息。
 *
 * 出去的路只有一条 —— 从哪进的就退回哪，不做深层的返回栈。
 */
private sealed interface GroupRoute {
    object Index : GroupRoute
    object New : GroupRoute
    data class Room(val id: String) : GroupRoute
    data class Info(val id: String) : GroupRoute
}

@Composable
internal fun GroupHub(graph: AppGraph, onBack: () -> Unit) {
    var route by remember { mutableStateOf<GroupRoute>(GroupRoute.Index) }
    when (val current = route) {
        GroupRoute.Index -> GroupIndexPage(
            graph = graph,
            onBack = onBack,
            onCreate = { route = GroupRoute.New },
            onOpen = { route = GroupRoute.Room(it) },
        )
        GroupRoute.New -> NewGroupPage(
            graph = graph,
            onBack = { route = GroupRoute.Index },
            onCreated = { route = GroupRoute.Room(it) },
        )
        is GroupRoute.Room -> GroupRoomPage(
            graph = graph,
            groupId = current.id,
            onBack = { route = GroupRoute.Index },
            onOpenInfo = { route = GroupRoute.Info(current.id) },
        )
        is GroupRoute.Info -> GroupInfoPage(
            graph = graph,
            groupId = current.id,
            onBack = { route = GroupRoute.Room(current.id) },
            onDissolved = { route = GroupRoute.Index },
        )
    }
}

@Composable
private fun GroupIndexPage(
    graph: AppGraph,
    onBack: () -> Unit,
    onCreate: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val groups by graph.groupChats.groups.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().background(palette.surface)) {
        LilyTopBar(
            title = "群聊",
            onBack = onBack,
            action = {
                TextButton(onClick = onCreate) { Text("新建") }
            },
        )
        if (groups.isEmpty()) {
            LilyEmptyState(
                "还没有群。建一个，把角色拉进来一起聊。",
                Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.block),
                icon = Icons.Outlined.Group,
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                items(groups, key = { it.id }) { group ->
                    GroupRow(graph, group, onClick = { onOpen(group.id) })
                }
            }
        }
    }
}

@Composable
private fun GroupRow(graph: AppGraph, group: GroupChat, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    val room = remember(group.id) { graph.groupRoom(group.id) }
    val noItems = remember { MutableStateFlow<List<ChatItem>>(emptyList()) }
    val items by (room?.items ?: noItems).collectAsStateWithLifecycle()
    val readAt by Unread.readAt.collectAsStateWithLifecycle()
    val unread = Unread.count(items, readAt[Unread.groupKey(group.id)] ?: 0L)
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = Space.page, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GroupAvatars(graph, group.memberIds, SizeTokens.avatarRow)
        Spacer(Modifier.width(Space.lg))
        Column(Modifier.weight(1f)) {
            Text(
                group.displayName(graph::agentName),
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                buildString {
                    append("${group.memberIds.size} 人")
                    if (group.autoNamed) append(" · 默认群名")
                },
                color = palette.ink2,
                fontSize = TypeScale.bodySmall.size,
                lineHeight = TypeScale.bodySmall.line,
            )
        }
        if (unread > 0) {
            UnreadBadge(unread)
            Spacer(Modifier.width(Space.sm))
        }
        Text("›", color = palette.ink2, fontSize = 18.sp)
    }
}

/** 两三个头像错开摞在一起，一眼看出这是个群而不是一个人。 */
@Composable
private fun GroupAvatars(graph: AppGraph, memberIds: List<String>, size: Dp) {
    val palette = LocalLilyPalette.current
    Box(Modifier.size(size)) {
        memberIds.take(2).reversed().forEachIndexed { index, id ->
            val store = graph.conversation(id)?.portrait
            val inner = if (memberIds.size > 1) size * 0.68f else size
            Box(Modifier.offset(x = if (memberIds.size > 1) size * 0.32f * index else 0.dp)) {
                if (store != null) {
                    PortraitAvatar(graph, inner, Modifier.clip(CircleShape), store = store)
                } else {
                    Box(Modifier.size(inner).clip(CircleShape).background(palette.surface2))
                }
            }
        }
    }
}

@Composable
private fun NewGroupPage(graph: AppGraph, onBack: () -> Unit, onCreated: (String) -> Unit) {
    val palette = LocalLilyPalette.current
    val agents by graph.agentDirectory.agents.collectAsStateWithLifecycle()
    val primaryState by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val appName = androidx.compose.ui.res.stringResource(dev.lily.app.R.string.app_name)
    val people = buildList {
        if (primaryState.deletedAt == null) add(AgentDirectory.PRIMARY_ID to graph.agentName(AgentDirectory.PRIMARY_ID))
        agents.filter { it.deletedAt == null }.forEach { add(it.id to it.persona.nameOr(appName)) }
    }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var failed by remember { mutableStateOf(false) }

    SettingsSubpage(title = "新建群聊", onBack = onBack) {
        Text(
            "至少选两个人。群名先按成员名字拼，之后你和管理员都能改。",
            color = palette.ink2,
            fontSize = TypeScale.bodySmall.size,
            lineHeight = TypeScale.bodySmall.line,
            modifier = Modifier.padding(horizontal = Space.page),
        )
        if (people.size < GroupChat.MIN_MEMBERS) {
            Text(
                "现在就一个人，凑不成群。先去「添加角色」再回来。",
                color = palette.ink2,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                modifier = Modifier.padding(horizontal = Space.page, vertical = Space.block),
            )
            return@SettingsSubpage
        }
        people.forEach { (id, name) ->
            val selected = id in chosen
            Row(
                modifier = Modifier.fillMaxWidth()
                    .clickable { chosen = if (selected) chosen - id else chosen + id }
                    .padding(horizontal = Space.page, vertical = Space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                graph.conversation(id)?.portrait?.let { store ->
                    PortraitAvatar(graph, SizeTokens.avatarRow, Modifier.clip(CircleShape), store = store)
                }
                Spacer(Modifier.width(Space.lg))
                Text(name, color = palette.ink, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line, modifier = Modifier.weight(1f))
                LilySwitch(checked = selected, onCheckedChange = { on ->
                    chosen = if (on) chosen + id else chosen - id
                })
            }
        }
        if (failed) {
            Text(
                "建群没成功，再试一次。",
                color = palette.danger,
                fontSize = TypeScale.bodySmall.size,
                lineHeight = TypeScale.bodySmall.line,
                modifier = Modifier.padding(horizontal = Space.page),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xl),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "已选 ${chosen.size} 人",
                color = palette.ink2,
                fontSize = TypeScale.bodySmall.size,
                lineHeight = TypeScale.bodySmall.line,
                modifier = Modifier.weight(1f),
            )
            val enabled = chosen.size >= GroupChat.MIN_MEMBERS
            Box(
                Modifier.clip(RoundedCornerShape(Radius.md))
                    .background(if (enabled) palette.accent else palette.surface2)
                    .clickable(enabled = enabled) {
                        val created = graph.groupChats.create(chosen.toList())
                        if (created != null) onCreated(created.id) else failed = true
                    }
                    .padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY),
            ) {
                Text(
                    "创建群聊",
                    color = if (enabled) palette.accentInk else palette.ink3,
                    fontSize = TypeScale.body.size,
                    lineHeight = TypeScale.body.line,
                )
            }
        }
    }
}

@Composable
private fun GroupRoomPage(graph: AppGraph, groupId: String, onBack: () -> Unit, onOpenInfo: () -> Unit) {
    val palette = LocalLilyPalette.current
    val room = remember(groupId) { graph.groupRoom(groupId) }
    val group = graph.groupChats.find(groupId)
    if (room == null || group == null) {
        onBack()
        return
    }
    val items by room.items.collectAsStateWithLifecycle()
    val busy by room.busy.collectAsStateWithLifecycle()
    val effect by room.effects.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    var draft by rememberSaveable(groupId) { mutableStateOf("") }
    // 回复、编辑、转发都和私聊共用同一套数据与交互。
    var replyTo by remember { mutableStateOf<ChatItem.Quote?>(null) }
    var editing by remember { mutableStateOf<ChatItem.User?>(null) }
    var forwarding by remember { mutableStateOf<ChatItem?>(null) }
    // 群里也用同一个表情库、同一个面板；面板本身不在群聊里另写一套。
    val stickers by graph.stickers.stickers.collectAsStateWithLifecycle()
    var showStickers by rememberSaveable(groupId) { mutableStateOf(false) }
    var libraryOpen by rememberSaveable(groupId) { mutableStateOf(false) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val temp = File(context.cacheDir, "group-sticker-${System.currentTimeMillis()}")
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    temp.outputStream().use { input.copyTo(it) }
                }
                graph.stickers.add(temp, "表情", false)
            }
        }
    }

    // 转发：和私聊一样直接落到对方会话；群里现在只有文字与表情。
    fun forwardItem(item: ChatItem, target: AppGraph.Conversation) {
        when (item) {
            is ChatItem.User -> target.session.postForwardedText(item.text)
            is ChatItem.Assistant -> target.session.postForwardedText(item.text)
            is ChatItem.UserSticker -> target.session.postForwardedSticker(item.file)
            is ChatItem.AssistantSticker -> target.session.postForwardedSticker(item.file)
            else -> return
        }
        Toast.makeText(context, "已转发给${graph.agentName(target.id)}", Toast.LENGTH_SHORT).show()
    }

    if (libraryOpen) {
        StickerLibraryScreen(
            store = graph.stickers,
            stickers = stickers,
            onBack = { libraryOpen = false },
            onImport = { importer.launch("image/*") },
        )
        return
    }

    // 只有真正看着这间群的聊天页才标读：在表情库里翻素材不算看过群里的话。
    LaunchedEffect(items) { Unread.markRead(Unread.groupKey(groupId), items) }

    LaunchedEffect(items.size) {
        if (items.isNotEmpty()) listState.animateScrollToItem(items.lastIndex)
    }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().background(palette.surface).imePadding()) {
        LilyTopBar(
            title = group.displayName(graph::agentName),
            onBack = onBack,
            divider = true,
            action = {
                IconButton(onClick = onOpenInfo, modifier = Modifier.size(SizeTokens.touchTarget)) {
                    Icon(
                        Icons.Outlined.MoreHoriz,
                        contentDescription = "群设置",
                        tint = palette.ink2,
                        modifier = Modifier.size(IconSize.lg),
                    )
                }
            },
        )
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = Space.page, vertical = Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            items(items, key = { it.id }) { item ->
                Box(
                    Modifier.animateItem(
                        fadeInSpec = tween(200),
                        placementSpec = tween(Motion.base),
                    ),
                ) {
                    GroupMessageItem(
                        graph = graph,
                        item = item,
                        onReply = {
                            editing = null
                            replyTo = it
                        },
                        onReact = { id, emoji -> room.react(id, emoji) },
                        onRecall = room::recall,
                        onEdit = { user ->
                            editing = user
                            replyTo = null
                            draft = user.text
                        },
                        onRetry = { user -> room.retry(user.id) },
                        onForward = { forwarding = it },
                        onDelete = { id -> room.removeItem(id) },
                    )
                }
            }
        }
        if (busy) {
            // 群里成员挨个说话，用三个点表示「有人在回」，跟私聊同一套动效。
            PulsingDots(
                modifier = Modifier.padding(start = Space.page, bottom = Space.sm),
                color = palette.ink2,
                dotSize = 5.dp,
                gap = 3.dp,
                description = "正在回应",
            )
        }
        editing?.let {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.page),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "正在编辑",
                    style = CaptionTextStyle,
                    color = palette.ink2,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "取消",
                    style = CaptionTextStyle,
                    color = palette.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable {
                            editing = null
                            draft = ""
                        }
                        .padding(horizontal = Space.sm, vertical = Space.xs),
                )
            }
        }
        replyTo?.let { quote ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.page),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        if (quote.fromMe) "回复你" else "回复群友",
                        style = CaptionTextStyle,
                        color = palette.ink2,
                    )
                    Text(
                        quote.text.replace('\n', ' '),
                        style = CaptionTextStyle,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    "取消",
                    style = CaptionTextStyle,
                    color = palette.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(Radius.sm))
                        .clickable { replyTo = null }
                        .padding(horizontal = Space.sm, vertical = Space.xs),
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(Radius.bubble)).background(palette.surface2)
                    .padding(horizontal = Space.xl, vertical = Space.lg),
            ) {
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = palette.ink,
                        fontSize = TypeScale.body.size,
                        lineHeight = TypeScale.body.line,
                    ),
                    maxLines = 4,
                    decorationBox = { inner ->
                        if (draft.isEmpty()) {
                            Text("在群里说点什么", color = palette.ink2, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line)
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.width(Space.sm))
            IconButton(
                onClick = {
                    // 和私聊一致：面板和键盘不同时占位，否则群里看起来像点了没反应。
                    focus.clearFocus(); keyboard?.hide()
                    showStickers = !showStickers
                },
                modifier = Modifier.size(SizeTokens.touchTarget),
            ) {
                Icon(
                    Icons.Outlined.EmojiEmotions,
                    contentDescription = "表情",
                    tint = if (showStickers) palette.accent else palette.ink2,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
            Spacer(Modifier.width(Space.xs))
            val canSend = draft.isNotBlank() && (editing != null || !busy)
            Box(
                Modifier.clip(CircleShape).background(if (canSend) palette.accent else palette.surface2)
                    .clickable(enabled = canSend) {
                        val currentEdit = editing
                        if (currentEdit != null) {
                            if (room.edit(currentEdit.id, draft)) {
                                draft = ""
                                editing = null
                            }
                        } else if (room.send(draft, replyTo)) {
                            graph.chatSounds.sent()
                            draft = ""
                            replyTo = null
                        }
                    }
                    .padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY),
            ) {
                Text("发送", color = if (canSend) palette.accentInk else palette.ink3, fontSize = TypeScale.bodySmall.size, lineHeight = TypeScale.bodySmall.line)
            }
        }
        if (showStickers) {
            StickerTray(
                stickers = stickers,
                onSend = { sticker ->
                    editing = null
                    replyTo = null
                    room.sendSticker(sticker.file)
                    graph.stickers.bumpUse(sticker.id)
                },
                onAdd = { importer.launch("image/*") },
                onManage = { libraryOpen = true },
            )
        }
    }
        forwarding?.let { pending ->
            ForwardSheet(
                graph = graph,
                excludeId = "",
                onDismiss = { forwarding = null },
                onPick = { target ->
                    forwarding = null
                    forwardItem(pending, target)
                },
            )
        }
        ScreenEffectLayer(effect?.toScreenEffect()) { room.effectShown() }
    }
}

/** 群消息统一入口：长按菜单、回复、编辑、重试都和私聊走同一套。 */
@Composable
private fun GroupMessageItem(
    graph: AppGraph,
    item: ChatItem,
    onReply: (ChatItem.Quote) -> Unit,
    onReact: (Long, String?) -> Unit,
    onRecall: (Long) -> Unit,
    onEdit: (ChatItem.User) -> Unit,
    onRetry: (ChatItem.User) -> Unit,
    onForward: (ChatItem) -> Unit,
    onDelete: (Long) -> Unit,
) {
    when (item) {
        is ChatItem.User -> GroupUserMessage(item, onReply, onRecall, onEdit, onRetry, onForward, onDelete)
        is ChatItem.UserSticker -> GroupUserStickerMessage(item, onReply, onForward, onDelete)
        is ChatItem.Assistant -> GroupAgentMessage(graph, item, onReply, onReact, onForward, onDelete)
        is ChatItem.AssistantSticker -> GroupAgentStickerMessage(graph, item, onReply, onReact, onForward, onDelete)
        else -> Unit
    }
}

/** 我在群里发的文字：右侧气泡，引用块、失败重试、已编辑和反应都在。 */
@Composable
private fun GroupUserMessage(
    item: ChatItem.User,
    onReply: (ChatItem.Quote) -> Unit,
    onRecall: (Long) -> Unit,
    onEdit: (ChatItem.User) -> Unit,
    onRetry: (ChatItem.User) -> Unit,
    onForward: (ChatItem) -> Unit,
    onDelete: (Long) -> Unit,
) {
    if (item.recalled) {
        RecalledNotice()
        return
    }
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val music = rememberMusicShare(item.text)
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        MessageActions(
            mine = true,
            itemId = item.id,
            copyText = item.copyableText(),
            hasReaction = item.reaction != null,
            onReply = { onReply(ChatItem.Quote(true, item.quoteText())) },
            onForward = { onForward(item) },
            onDelete = { onDelete(item.id) },
            onRecall = { onRecall(item.id) },
            onEdit = { onEdit(item) },
            onClick = music?.let { share -> { MusicShareLauncher.open(context, share) } },
        ) { mod ->
            if (music != null) {
                Column(modifier = mod) {
                    item.quote?.let { QuoteBlock(it, "群友", palette.bubbleUserInk.copy(alpha = 0.12f)) }
                    MusicShareBubble(music)
                }
            } else {
                Box(
                    mod.clip(RoundedCornerShape(Radius.bubble)).background(palette.bubbleUser)
                        .padding(horizontal = Space.xl, vertical = Space.md),
                ) {
                    Column {
                        item.quote?.let { QuoteBlock(it, "群友", palette.bubbleUserInk.copy(alpha = 0.12f)) }
                        Text(
                            item.text,
                            color = palette.bubbleUserInk,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                        )
                    }
                }
            }
        }
        if (item.failed) {
            FailedRow(onRetry = { onRetry(item) })
        } else if (item.edited) {
            Text(
                "已编辑",
                style = CaptionTextStyle,
                color = palette.ink3,
                modifier = Modifier.padding(top = Space.imageGap, end = Space.xs),
            )
        }
        item.reaction?.let { ReactionPill(it, Alignment.End) }
    }
}

/** 我在群里发的表情：靠右、无气泡，尺寸与私聊一致。 */
@Composable
private fun GroupUserStickerMessage(
    item: ChatItem.UserSticker,
    onReply: (ChatItem.Quote) -> Unit,
    onForward: (ChatItem) -> Unit,
    onDelete: (Long) -> Unit,
) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        MessageActions(
            mine = true,
            itemId = item.id,
            hasReaction = item.reaction != null,
            onReply = { onReply(ChatItem.Quote(true, item.quoteText())) },
            onForward = { onForward(item) },
            onDelete = { onDelete(item.id) },
        ) { mod -> StickerImage(item.file, mod) }
        item.reaction?.let { ReactionPill(it, Alignment.End) }
    }
}

/** 群里的消息各带各的头像和名字 —— 不然一屏气泡分不清谁在说。 */
@Composable
private fun GroupAgentMessage(
    graph: AppGraph,
    item: ChatItem.Assistant,
    onReply: (ChatItem.Quote) -> Unit,
    onReact: (Long, String?) -> Unit,
    onForward: (ChatItem) -> Unit,
    onDelete: (Long) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val music = rememberMusicShare(item.text)
    Row(Modifier.fillMaxWidth(0.86f), horizontalArrangement = Arrangement.Start) {
        val store = item.from?.let { graph.conversation(it)?.portrait }
        if (store != null) PortraitAvatar(graph, SizeTokens.avatarSm, Modifier.clip(CircleShape), store = store)
        Spacer(Modifier.width(Space.sm))
        Column {
            Text(
                item.from?.let(graph::agentName)?.takeIf { it.isNotBlank() } ?: "某人",
                color = palette.ink2,
                style = CaptionTextStyle,
                modifier = Modifier.padding(bottom = Space.xs),
            )
            MessageActions(
                mine = false,
                itemId = item.id,
                copyText = item.copyableText(),
                hasReaction = item.reaction != null,
                onReply = { onReply(ChatItem.Quote(false, item.quoteText())) },
                onReact = { emoji -> onReact(item.id, emoji) },
                onForward = { onForward(item) },
                onDelete = { onDelete(item.id) },
                onClick = music?.let { share -> { MusicShareLauncher.open(context, share) } },
            ) { mod ->
                if (music != null) {
                    MusicShareBubble(music, modifier = mod)
                } else {
                    Box(
                        mod.clip(RoundedCornerShape(Radius.bubble)).background(palette.bubbleAgent)
                            .padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY),
                    ) {
                        Text(
                            item.text,
                            color = palette.bubbleAgentInk,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                        )
                    }
                }
            }
            item.reaction?.let { ReactionPill(it, Alignment.Start) }
        }
    }
}

/** 群里的表情：跟文字一样带名字和头像，靠左；不套气泡。 */
@Composable
private fun GroupAgentStickerMessage(
    graph: AppGraph,
    item: ChatItem.AssistantSticker,
    onReply: (ChatItem.Quote) -> Unit,
    onReact: (Long, String?) -> Unit,
    onForward: (ChatItem) -> Unit,
    onDelete: (Long) -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(Modifier.fillMaxWidth(0.86f), horizontalArrangement = Arrangement.Start) {
        val store = item.from?.let { graph.conversation(it)?.portrait }
        if (store != null) PortraitAvatar(graph, SizeTokens.avatarSm, Modifier.clip(CircleShape), store = store)
        Spacer(Modifier.width(Space.sm))
        Column {
            Text(
                item.from?.let(graph::agentName)?.takeIf { it.isNotBlank() } ?: "某人",
                color = palette.ink2,
                style = CaptionTextStyle,
                modifier = Modifier.padding(bottom = Space.xs),
            )
            MessageActions(
                mine = false,
                itemId = item.id,
                hasReaction = item.reaction != null,
                onReply = { onReply(ChatItem.Quote(false, item.quoteText())) },
                onReact = { emoji -> onReact(item.id, emoji) },
                onForward = { onForward(item) },
                onDelete = { onDelete(item.id) },
            ) { mod -> StickerImage(item.file, mod) }
            item.reaction?.let { ReactionPill(it, Alignment.Start) }
        }
    }
}

@Composable
private fun StickerImage(file: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    SubcomposeAsyncImage(
        model = File(file),
        contentDescription = "表情",
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(SizeTokens.sticker).then(modifier),
        loading = {},
        error = {
            Box(Modifier.size(SizeTokens.sticker), contentAlignment = Alignment.Center) {
                Text("表情已删除", color = palette.ink3, style = CaptionTextStyle)
            }
        },
    )
}

@Composable
private fun GroupInfoPage(graph: AppGraph, groupId: String, onBack: () -> Unit, onDissolved: () -> Unit) {
    val palette = LocalLilyPalette.current
    val groups by graph.groupChats.groups.collectAsStateWithLifecycle()
    val group = groups.firstOrNull { it.id == groupId }
    if (group == null) {
        onBack()
        return
    }
    var renaming by remember { mutableStateOf(false) }
    var nameDraft by remember { mutableStateOf("") }
    var dissolving by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<String?>(null) }

    SettingsSubpage(title = "群聊信息", onBack = onBack) {
        SettingsGroup("群名") {
            SettingsRow(
                title = group.displayName(graph::agentName),
                description = if (group.autoNamed) "按成员名字拼的，群主和管理员可以改" else "群主和管理员可以改",
                onClick = {
                    nameDraft = group.name.orEmpty()
                    renaming = true
                },
            ) { Text("改", color = palette.accent, fontSize = TypeScale.bodySmall.size, lineHeight = TypeScale.bodySmall.line) }
        }
        SettingsGroup("成员（${group.memberIds.size}）") {
            group.memberIds.forEach { id ->
                val isAdmin = group.admins.contains(id)
                SettingsRow(
                    title = graph.agentName(id),
                    description = when {
                        isAdmin -> "管理员"
                        group.ownerId == id -> "群主"
                        else -> null
                    },
                    onClick = null,
                ) {
                    if (isAdmin) {
                        TextButton(onClick = { graph.groupChats.setAdmin(groupId, id, false) }) {
                            Text("取消管理员", color = palette.ink2, fontSize = TypeScale.bodySmall.size, lineHeight = TypeScale.bodySmall.line)
                        }
                    } else {
                        TextButton(onClick = { graph.groupChats.setAdmin(groupId, id, true) }) {
                            Text("设为管理员", color = palette.accent, fontSize = TypeScale.bodySmall.size, lineHeight = TypeScale.bodySmall.line)
                        }
                    }
                    if (group.memberIds.size > GroupChat.MIN_MEMBERS) {
                        // 移人不可逆：先确认，再移。
                        TextButton(onClick = { removing = id }) {
                            Text("移出", color = palette.danger, fontSize = TypeScale.bodySmall.size, lineHeight = TypeScale.bodySmall.line)
                        }
                    }
                }
            }
        }
        notice?.let {
            Text(
                it,
                color = palette.ink2,
                fontSize = TypeScale.bodySmall.size,
                lineHeight = TypeScale.bodySmall.line,
                modifier = Modifier.padding(horizontal = Space.page, vertical = Space.sm),
            )
        }
        Text(
            "解散群聊",
            color = palette.danger,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            modifier = Modifier.fillMaxWidth()
                .clickable { dissolving = true }
                .padding(horizontal = Space.page, vertical = Space.block),
        )
    }

    removing?.let { memberId ->
        val memberName = group.memberIds.firstOrNull { it == memberId }
            ?.let { graph.agentName(it) }
            ?.takeIf { it.isNotBlank() }
            ?: "这个人"
        ConfirmDangerDialog(
            title = "把${memberName}移出群？",
            text = "移出后对方就看不到这个群了，也没法自己回来。",
            confirmLabel = "移出",
            onConfirm = {
                if (!graph.groupChats.removeMember(groupId, memberId)) {
                    notice = "群至少要留两个人，再移就散了。"
                }
            },
            onDismiss = { removing = null },
        )
    }

    if (renaming) {
        LilyInputDialog(
            title = "改群名",
            initial = nameDraft,
            hint = "最多 ${GroupChat.MAX_NAME} 个字",
            maxLength = GroupChat.MAX_NAME,
            confirmLabel = "改好",
            onValueChange = { nameDraft = it },
            onDismiss = { renaming = false },
            onConfirm = { name ->
                if (graph.groupChats.rename(groupId, name)) renaming = false
            },
            dismiss = {
                TextButton(onClick = {
                    graph.groupChats.resetName(groupId)
                    renaming = false
                }) { Text("用默认名") }
            },
        )
    }
    if (dissolving) {
        ConfirmDangerDialog(
            title = "解散这个群？",
            text = "群里的对话会一起消失，角色各自的私聊不受影响。",
            confirmLabel = "解散",
            onConfirm = {
                graph.groupRoom(groupId)?.clear()
                graph.groupChats.delete(groupId)
                dissolving = false
                onDissolved()
            },
            onDismiss = { dissolving = false },
        )
    }
}
