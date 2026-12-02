package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.chat.Unread
import dev.lily.app.portrait.PortraitStore
import dev.lily.app.session.AgentSession
import dev.lily.app.session.ChatItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.sp

internal data class ConversationListEntry(
    val id: String,
    val name: String,
    val portrait: PortraitStore,
    val session: AgentSession,
    /** 收藏：排在最前面，并留一个记号。 */
    val starred: Boolean = false,
)

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationListScreen(
    graph: AppGraph,
    conversations: List<ConversationListEntry>,
    onStartCreate: () -> Unit,
    onOpenConversation: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val readAt by Unread.readAt.collectAsStateWithLifecycle()
    // 群聊入口：先进群列表，再进群本身；这块的返回只回对话列表。
    var groupHub by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    val groups by graph.groupChats.groups.collectAsStateWithLifecycle()
    // 群聊也进未读：汇总所有群。群消息和已读标记都是 Flow，成员一说话角标就跟着变。
    val groupUnread by produceState(0, groups) {
        val rooms = groups.mapNotNull { graph.groupRoom(it.id) }
        if (rooms.isEmpty()) {
            value = 0
            return@produceState
        }
        combine(Unread.readAt, combine(rooms.map { it.items }) { it }) { readAt, lists ->
            rooms.indices.sumOf { index ->
                Unread.count(lists[index], readAt[Unread.groupKey(groups[index].id)] ?: 0L)
            }
        }.collect { value = it }
    }
    val refreshState = rememberPullToRefreshState()
    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    // 会话都是本机数据，没有远端可拉。下拉做的是真实的事：重读磁盘上的已读标记，
    // 让红点与落盘状态对齐；320ms 只是让手势有落点，避免指示器一闪而过。
    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            refreshScope.launch {
                Unread.reload()
                delay(320)
                refreshing = false
            }
        }
    }
    if (groupHub) {
        GroupHub(graph, onBack = { groupHub = false })
        return
    }
    if (searching) {
        ChatSearchScreen(
            entries = conversations,
            onBack = { searching = false },
            onOpen = { id ->
                searching = false
                onOpenConversation(id)
            },
        )
        return
    }
    Column(Modifier.fillMaxSize().background(palette.surface)) {
        LilyPageHeader(
            title = stringResource(R.string.nav_chat),
            action = {
                IconButton(onClick = { searching = true }, modifier = Modifier.size(SizeTokens.touchTarget)) {
                    Icon(
                        Icons.Outlined.Search,
                        contentDescription = "搜索聊天记录",
                        tint = palette.ink,
                        modifier = Modifier.size(IconSize.lg),
                    )
                }
                IconButton(onClick = onStartCreate, modifier = Modifier.size(SizeTokens.touchTarget)) {
                    Icon(Icons.Outlined.Add, contentDescription = "添加角色", tint = palette.ink, modifier = Modifier.size(IconSize.lg))
                }
            },
        )
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = refresh,
            state = refreshState,
            modifier = Modifier.fillMaxWidth().weight(1f),
            indicator = {
                // 单色主色指示器：不用 M3 默认的胶囊底，避免在纯白/纯黑底上多出一块灰。
                PullToRefreshDefaults.Indicator(
                    state = refreshState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = palette.surface,
                    color = palette.accent,
                )
            },
        ) {
            LazyColumn(Modifier.fillMaxSize()) {
                item {
                    GroupEntryRow(
                        count = groups.size,
                        memberIds = groups.firstOrNull()?.memberIds.orEmpty(),
                        unread = groupUnread,
                        onClick = { groupHub = true },
                    )
                }
                items(conversations, key = { it.id }) { entry ->
                    ConversationRow(
                        graph = graph,
                        entry = entry,
                        lastReadId = readAt[entry.id] ?: 0L,
                    ) { onOpenConversation(entry.id) }
                }
                if (conversations.isEmpty()) {
                    item {
                        LilyEmptyState(
                            text = "还没有私聊。",
                            detail = "添加一个角色，对话会出现在这里。",
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = Space.page, vertical = Space.block),
                            icon = Icons.Outlined.Add,
                            actionLabel = "添加角色",
                            onAction = onStartCreate,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationRow(
    graph: AppGraph,
    entry: ConversationListEntry,
    lastReadId: Long,
    onOpen: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val items by entry.session.items.collectAsStateWithLifecycle()
    val unread = Unread.count(items, lastReadId)
    val preview = remember(items, context) {
        items.asReversed().firstNotNullOfOrNull { item ->
            when (item) {
                is ChatItem.User -> if (item.recalled) {
                    context.getString(R.string.chat_list_recalled_preview)
                } else {
                    item.text.takeIf { it.isNotBlank() }
                }
                is ChatItem.Assistant -> item.text.takeIf { it.isNotBlank() }
                is ChatItem.UserImage, is ChatItem.AssistantImage -> context.getString(R.string.chat_list_image_preview)
                is ChatItem.UserSticker, is ChatItem.AssistantSticker -> context.getString(R.string.chat_list_sticker_preview)
                is ChatItem.UserVoice, is ChatItem.AssistantVoice -> context.getString(R.string.chat_list_voice_preview)
                is ChatItem.UserFeedShare -> context.getString(R.string.chat_list_shared_post_preview)
                is ChatItem.CallRecord, is ChatItem.Progress, is ChatItem.Error, is ChatItem.Question -> null
            }
        } ?: context.getString(R.string.chat_list_empty_preview)
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = SizeTokens.rowConversation)
                .semantics { role = Role.Button }
                .pressClickable(pressedScale = 0.98f, onClick = onOpen, onLongClick = { menu = true })
                .padding(horizontal = Space.page, vertical = Space.lg),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PortraitAvatar(graph, size = SizeTokens.avatarRow, store = entry.portrait)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.ink,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = preview,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (unread > 0) {
                Box(
                    Modifier.size(8.dp).clip(CircleShape).background(palette.danger)
                        .semantics { contentDescription = "$unread 条未读" },
                )
            }
            if (entry.starred) {
                Icon(
                    imageVector = Icons.Outlined.Star,
                    contentDescription = stringResource(R.string.chat_list_starred),
                    tint = palette.accent,
                    modifier = Modifier.size(IconSize.md),
                )
            }
            Icon(
                imageVector = Icons.AutoMirrored.Outlined.ArrowForwardIos,
                contentDescription = null,
                tint = palette.ink2,
                modifier = Modifier.size(IconSize.sm),
            )
        }
        HorizontalDivider(
            modifier = Modifier.padding(start = Space.page + SizeTokens.avatarRow + Space.lg, end = Space.page),
            color = palette.line,
        )
        if (menu) {
            // 长按出来的菜单：收藏与删除放在一处，不用再往二级页里翻。
            ConversationRowMenu(
                starred = entry.starred,
                onStar = {
                    menu = false
                    graph.agentDirectory.setStarred(entry.id, !entry.starred)
                },
                onDelete = {
                    menu = false
                    confirmDelete = true
                },
                onDismiss = { menu = false },
            )
        }
        if (confirmDelete) {
            ConfirmDangerDialog(
                title = "删除「${entry.name}」？",
                text = "会先放进「最近删除」，15 天内还能恢复。",
                confirmLabel = "删除",
                onConfirm = { graph.agentDirectory.trash(entry.id) },
                onDismiss = { confirmDelete = false },
            )
        }
    }
}

/** 长按会话弹出的菜单：收藏 / 删除。 */
@Composable
private fun ConversationRowMenu(
    starred: Boolean,
    onStar: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(if (starred) R.string.chat_list_unstar else R.string.chat_list_star)) },
            onClick = onStar,
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.chat_list_delete), color = palette.danger) },
            onClick = onDelete,
        )
    }
}

/** 对话列表顶部的「群聊」入口，跟单聊排在一起，位置和微信一致。 */
@Composable
private fun GroupEntryRow(count: Int, memberIds: List<String>, unread: Int, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().pressClickable(pressedScale = 0.98f, onClick = onClick)
            .padding(horizontal = Space.page, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(SizeTokens.avatarRow).clip(CircleShape).background(palette.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Text("群", color = palette.ink2, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line)
        }
        Spacer(Modifier.width(Space.lg))
        Column(Modifier.weight(1f)) {
            Text("群聊", color = palette.ink, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line)
            Text(
                if (count == 0) "还没建群" else "$count 个群",
                color = palette.ink2,
                fontSize = TypeScale.bodySmall.size,
                lineHeight = TypeScale.bodySmall.line,
            )
        }
        if (unread > 0) {
            UnreadBadge(unread)
            Spacer(Modifier.width(Space.sm))
        }
        Icon(
            Icons.Outlined.ChevronRight,
            contentDescription = null,
            tint = palette.ink2,
            modifier = Modifier.size(IconSize.md),
        )
    }
}

/**
 * 群聊未读数：红底小白字，跟私聊的红点同一个颜色。
 * 群里一条消息可能好几个人接话，只给一个点看不出积了几条。
 */
@Composable
internal fun UnreadBadge(count: Int) {
    if (count <= 0) return
    val palette = LocalLilyPalette.current
    Box(
        Modifier.size(if (count > 9) SizeTokens.badgeWide else SizeTokens.badge)
            .clip(CircleShape).background(palette.danger)
            .semantics { contentDescription = "$count 条未读" },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = if (count > 99) "99+" else count.toString(),
            color = Color.White,
            fontSize = TypeScale.micro.size,
            lineHeight = TypeScale.micro.line,
            fontWeight = FontWeight.Medium,
        )
    }
}
