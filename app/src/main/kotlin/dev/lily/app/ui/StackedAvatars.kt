package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lily.app.AppGraph

/**
 * 群头像：最多三张头像向右下错开 10dp 叠在一起，每张带 2dp 底色环；
 * 超过三人时最后多一格写「+N」。一眼看出这是个群，而不是一个人。
 */
@Composable
internal fun StackedAvatars(
    graph: AppGraph,
    memberIds: List<String>,
    modifier: Modifier = Modifier,
    size: Dp = SizeTokens.avatarRow,
) {
    val palette = LocalLilyPalette.current
    val shown = memberIds.take(3)
    val extra = memberIds.size - shown.size
    val step = 10.dp
    if (shown.isEmpty()) {
        Box(
            modifier.size(size).clip(CircleShape).background(palette.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.ui_auto_2a867dcff6), color = palette.ink2, fontSize = TypeScale.label.size, lineHeight = TypeScale.label.line)
        }
        return
    }
    val slots = shown.size + if (extra > 0) 1 else 0
    Box(modifier.size(width = size + step * (slots - 1), height = size)) {
        shown.forEachIndexed { index, id ->
            val store = graph.conversation(id)?.portrait
            Box(
                Modifier
                    .offset(x = step * index)
                    .size(size)
                    .clip(CircleShape)
                    .background(palette.bg)
                    .padding(2.dp)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                if (store != null) {
                    PortraitAvatar(graph, size - 4.dp, Modifier.clip(CircleShape), store = store)
                } else {
                    Box(Modifier.size(size - 4.dp).clip(CircleShape).background(palette.surface2))
                }
            }
        }
        if (extra > 0) {
            Box(
                Modifier
                    .offset(x = step * shown.size)
                    .size(size)
                    .clip(CircleShape)
                    .background(palette.bg)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(palette.surface3),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "+$extra",
                    color = palette.ink2,
                    fontSize = TypeScale.label.size,
                    lineHeight = TypeScale.label.line,
                )
            }
        }
    }
}
