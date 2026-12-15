package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.activity.compose.BackHandler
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
import dev.lily.app.session.ChatItem
import dev.lily.app.session.ChatSearch
import dev.lily.app.session.ChatSearchHit

/**
 * 搜索聊天记录：只搜当前这一处对话。
 *
 * 入口在聊天信息页里；搜的是文字与语音转写的正文，点一条回到这处对话。
 */
@Composable
internal fun ChatSearchScreen(
    items: List<ChatItem>,
    speakerName: String,
    onBack: () -> Unit,
    onPick: () -> Unit = onBack,
) {
    BackHandler(onBack = onBack)
    val palette = LocalLilyPalette.current
    var query by rememberSaveable { mutableStateOf("") }
    val hits = remember(items, query) {
        if (query.isBlank()) emptyList() else ChatSearch.search(items, query)
    }

    SettingsSubpage("搜索聊天记录", onBack, scroll = false) {
        LilyTextField(
            value = query,
            onValueChange = { query = it.replace('\n', ' ') },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, tint = palette.ink2) },
            placeholder = { Text(stringResource(R.string.ui_auto_b1a52ffd84), color = palette.ink3) },
            textStyle = MaterialTheme.typography.bodyMedium,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        )

        when {
            query.isBlank() -> Text(
                "聊天里的文字和语音转写都能搜到。",
                color = palette.ink2,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                modifier = Modifier.padding(top = Space.lg),
            )

            hits.isEmpty() -> Text(
                "没找到包含「$query」的消息。",
                color = palette.ink2,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                modifier = Modifier.padding(top = Space.lg),
            )

            else -> LazyColumn(
                modifier = Modifier.fillMaxWidth().weight(1f).padding(top = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.lg),
            ) {
                items(hits, key = { it.itemId }) { hit ->
                    ChatSearchRow(
                        hit = hit,
                        speaker = if (hit.mine) "我" else speakerName,
                        onClick = onPick,
                    )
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
            color = palette.ink2,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Column(Modifier.weight(1f)) {
            Text(
                hit.snippet,
                color = palette.ink,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
