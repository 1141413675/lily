package dev.lily.app.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import dev.lily.app.session.ChatSearch
import dev.lily.app.session.ChatSearchHit

/** 一处对话里的命中，连名字一起带出来，结果列表才知道该标谁说的。 */
private data class ChatSearchGroup(
    val entry: ConversationListEntry,
    val hits: List<ChatSearchHit>,
)

/**
 * 搜索聊天记录：按关键词找历史消息，结果按对话分组。
 *
 * 只搜文字与语音转写的正文；点一条回到那处对话（不再额外造一套定位滚动）。
 */
@Composable
internal fun ChatSearchScreen(
    entries: List<ConversationListEntry>,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val groups = remember(entries, query) {
        if (query.isBlank()) {
            emptyList()
        } else {
            entries.mapNotNull { entry ->
                val hits = ChatSearch.search(entry.session.items.value, query)
                if (hits.isEmpty()) null else ChatSearchGroup(entry, hits)
            }
        }
    }

    SettingsSubpage("搜索聊天记录", onBack, scroll = false) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.replace('\n', ' ') },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            placeholder = { Text("搜一句话、一个词") },
            textStyle = MaterialTheme.typography.bodyLarge,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )

        when {
            query.isBlank() -> Text(
                "聊天里的文字和语音转写都能搜到。",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier.padding(top = Space.md),
            )

            groups.isEmpty() -> Text(
                "没找到包含「$query」的消息。",
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
                modifier = Modifier.padding(top = Space.md),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                groups.forEach { group ->
                    item(key = "head-${group.entry.id}") {
                        Text(
                            group.entry.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
                            modifier = Modifier.padding(top = Space.sm),
                        )
                    }
                    items(group.hits, key = { "${group.entry.id}-${it.itemId}" }) { hit ->
                        ChatSearchRow(
                            hit = hit,
                            speaker = if (hit.mine) "我" else group.entry.name,
                            onClick = { onOpen(group.entry.id) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChatSearchRow(hit: ChatSearchHit, speaker: String, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth()
            .pressClickable(pressedScale = 0.98f, onClick = onClick)
            .padding(vertical = Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            speaker,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(Modifier.weight(1f)) {
            Text(
                hit.snippet,
                style = MaterialTheme.typography.bodyLarge,
                color = palette.ink,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
