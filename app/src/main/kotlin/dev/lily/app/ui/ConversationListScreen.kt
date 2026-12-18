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
import androidx.compose.material.icons.outlined.Groups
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
    onOpenConversation: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val readAt by Unread.readAt.collectAsStateWithLifecycle()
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
    Column(Modifier.fillMaxSize().background(palette.surface)) {
        LilyPageHeader(
            title = stringResource(R.string.nav_chat),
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
                            text = "回音现在不在。",
                            detail = "去「我的 → 最近删除」可以把角色恢复回来。",
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = Space.page, vertical = Space.xxl),
                            icon = Icons.Outlined.Add,
                        )
                    }
                }
            }
        }
    }
}

/**
 * 底栏「聊天」上的未读红点：任一处对话或群有未读就亮。
 *
 * 消息和已读标记都是 Flow，角色或群里一说话红点就跟着变。
 */
@Composable
internal fun rememberChatUnread(graph: AppGraph): Boolean {
    val primary by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val session = remember(primary) {
        if (primary.deletedAt == null) graph.conversation(dev.lily.app.persona.AgentDirectory.PRIMARY_ID)?.session else null
    }
    return produceState(false, session) {
        val target = session ?: run { value = false; return@produceState }
        combine(Unread.readAt, target.items) { readAt, items ->
            Unread.count(items, readAt[dev.lily.app.persona.AgentDirectory.PRIMARY_ID] ?: 0L) > 0
        }.collect { value = it }
    }.value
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
                // 名字那一行右侧留时间：会话列表最要紧的定位信息就是「哪条最新」，
                // 只靠预览文字猜不出来。时间拿不到（旧数据 at = 0）时整块不画，不留空位。
                val stamp = remember(items) {
                    items.asReversed().firstNotNullOfOrNull { item -> item.at.takeIf { it > 0L } }
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = entry.name,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.ink,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (stamp != null) {
                        Text(
                            text = conversationTime(stamp),
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.ink3,
                        )
                    }
                }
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

/**
 * 会话行右上角的时间：今天给时刻，昨天给「昨天」，今年给月日，跨年才带年份。
 * 越长的时间越占横向空间，所以只在必要时加位。
 */
private fun conversationTime(at: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val time = java.time.Instant.ofEpochMilli(at).atZone(zone)
    val today = java.time.ZonedDateTime.now(zone).toLocalDate()
    return when {
        time.toLocalDate() == today ->
            time.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        time.toLocalDate() == today.minusDays(1) -> "昨天"
        time.year == today.year -> "${time.monthValue}月${time.dayOfMonth}日"
        else -> "${time.year}/${time.monthValue}/${time.dayOfMonth}"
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

/**
 * 未读：8dp 红点，不显示数字。未读是状态，用危险色表达。
 */
@Composable
internal fun UnreadBadge(count: Int) {
    if (count <= 0) return
    val palette = LocalLilyPalette.current
    Box(
        Modifier.size(SizeTokens.unreadDot)
            .clip(CircleShape).background(palette.danger)
            .semantics { contentDescription = "$count 条未读" },
    )
}
