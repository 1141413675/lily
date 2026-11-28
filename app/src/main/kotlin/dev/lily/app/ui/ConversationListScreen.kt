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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForwardIos
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.portrait.PortraitStore
import dev.lily.app.session.AgentSession
import dev.lily.app.session.ChatItem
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

@Composable
internal fun ConversationListScreen(
    graph: AppGraph,
    conversations: List<ConversationListEntry>,
    onCreateAgent: (String) -> Boolean,
    onOpenConversation: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    var createDialog by rememberSaveable { mutableStateOf(false) }
    var agentNameDraft by rememberSaveable { mutableStateOf("") }
    // 群聊入口：先进群列表，再进群本身；这块的返回只回对话列表。
    var groupHub by rememberSaveable { mutableStateOf(false) }
    val groups by graph.groupChats.groups.collectAsStateWithLifecycle()
    if (groupHub) {
        GroupHub(graph, onBack = { groupHub = false })
        return
    }
    Column(Modifier.fillMaxSize().background(palette.surface)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = Space.page, top = Space.xl, end = Space.lg, bottom = Space.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.nav_chat),
                style = MaterialTheme.typography.titleLarge,
                color = palette.ink,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            IconButton(onClick = {
                agentNameDraft = ""
                createDialog = true
            }) {
                Icon(Icons.Outlined.Add, contentDescription = "添加好友", tint = palette.ink, modifier = Modifier.size(IconSize.xl))
            }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item {
                GroupEntryRow(
                    count = groups.size,
                    memberIds = groups.firstOrNull()?.memberIds.orEmpty(),
                    onClick = { groupHub = true },
                )
            }
            items(conversations, key = { it.id }) { entry ->
                ConversationRow(graph, entry) { onOpenConversation(entry.id) }
            }
        }
    }
    if (createDialog) {
        CreateAgentDialog(
            name = agentNameDraft,
            onNameChange = { agentNameDraft = it },
            onDismiss = { createDialog = false },
            onCreate = { name ->
                createDialog && onCreateAgent(name).also { created -> if (created) createDialog = false }
            },
        )
    }
}

@Composable
private fun ConversationRow(
    graph: AppGraph,
    entry: ConversationListEntry,
    onOpen: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val items by entry.session.items.collectAsStateWithLifecycle()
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
                is ChatItem.UserSticker -> context.getString(R.string.chat_list_sticker_preview)
                is ChatItem.UserVoice, is ChatItem.AssistantVoice -> context.getString(R.string.chat_list_voice_preview)
                is ChatItem.UserFeedShare -> context.getString(R.string.chat_list_shared_post_preview)
                is ChatItem.CallRecord, is ChatItem.Progress, is ChatItem.Error, is ChatItem.Question -> null
            }
        } ?: context.getString(R.string.chat_list_empty_preview)
    }

    Column {
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp)
                .semantics { role = Role.Button }
                .pressClickable(pressedScale = 0.98f, onClick = onOpen, onLongClick = { menu = true })
                .padding(horizontal = Space.page, vertical = Space.lg),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PortraitAvatar(graph, size = 52.dp, store = entry.portrait)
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
            modifier = Modifier.padding(start = Space.page + 52.dp + Space.lg, end = Space.page),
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
                    graph.agentDirectory.trash(entry.id)
                },
                onDismiss = { menu = false },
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

@Composable
private fun CreateAgentDialog(
    name: String,
    onNameChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onCreate: (String) -> Boolean,
) {
    var saveFailed by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val trimmed = name.trim()
    val tooLong = trimmed.length > PersonaSettings.MAX_NAME
    val canCreate = trimmed.isNotEmpty() && !tooLong
    val error = when {
        tooLong -> "名称最多 ${PersonaSettings.MAX_NAME} 个字符"
        saveFailed -> "创建失败，请重试"
        else -> null
    }
    val submit = { if (canCreate) saveFailed = !onCreate(trimmed) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("添加好友") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    onNameChange(it.replace('\n', ' ').replace('\r', ' '))
                    saveFailed = false
                },
                label = { Text("角色名称") },
                singleLine = true,
                isError = error != null,
                supportingText = if (error != null) ({ Text(error) }) else null,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
            )
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
        },
        confirmButton = {
            TextButton(onClick = submit, enabled = canCreate) { Text("创建") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 对话列表顶部的「群聊」入口，跟单聊排在一起，位置和微信一致。 */
@Composable
private fun GroupEntryRow(count: Int, memberIds: List<String>, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = Space.page, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(palette.surface2),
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
        Text("›", color = palette.ink2, fontSize = 18.sp)
    }
}
