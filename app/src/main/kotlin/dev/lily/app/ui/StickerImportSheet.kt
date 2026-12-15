package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.SubcomposeAsyncImage
import dev.lily.app.media.StickerStore
import java.io.File

/** 待导入的一张表情：图片已经落到缓存，名字和含义等用户填。 */
internal data class PendingSticker(
    val file: File,
    val animated: Boolean,
    val name: String,
    val meaning: String = "",
)

/**
 * 导入表情：一张一张来。
 *
 * 选完先看预览，每张单独起名、单独写含义，确认后才进素材库；
 * 含义会跟着表情一起给角色看，所以「什么时候用它」要写在这一行。
 */
@Composable
internal fun StickerImportSheet(
    pending: List<PendingSticker>,
    onChange: (index: Int, name: String, meaning: String) -> Unit,
    onRemove: (index: Int) -> Unit,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySheet(onDismiss = onDismiss, title = "导入表情") {
        Text(
            "一张一张标注：名字是它的叫法，含义是它适合什么时候用。",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            modifier = Modifier.padding(bottom = Space.lg),
        )
        pending.forEachIndexed { index, item ->
            Row(
                Modifier.fillMaxWidth().padding(bottom = Space.lg),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(Space.lg),
            ) {
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(Radius.md)).background(palette.surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    SubcomposeAsyncImage(
                        model = item.file,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().padding(Space.xs),
                        loading = {},
                        error = {},
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                    LilyTextField(
                        value = item.name,
                        onValueChange = { onChange(index, it.take(10), item.meaning) },
                        placeholder = { Text(stringResource(R.string.ui_auto_364bd1bf05), color = palette.ink3, fontSize = TypeScale.body.size) },
                        singleLine = true,
                        textStyle = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    LilyTextField(
                        value = item.meaning,
                        onValueChange = { onChange(index, item.name, it.take(StickerStore.MAX_MEANING)) },
                        placeholder = { Text(stringResource(R.string.ui_auto_b7ef8493bc), color = palette.ink3, fontSize = TypeScale.caption.size) },
                        singleLine = true,
                        textStyle = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                LilyIconButton(
                    icon = Icons.Outlined.Close,
                    contentDescription = "不要这张",
                    onClick = { onRemove(index) },
                )
            }
        }
        Spacer(Modifier.height(Space.sm))
        LilyButton(
            onClick = onConfirm,
            text = "导入 ${pending.size} 张",
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** 表情格子：浅底、圆角、图片等比放入，无文字气泡。 */
@Composable
internal fun StickerThumb(path: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Box(
        modifier.clip(RoundedCornerShape(Radius.md)).background(palette.surface2),
        contentAlignment = Alignment.Center,
    ) {
        SubcomposeAsyncImage(
            model = File(path),
            contentDescription = "表情",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().padding(Space.sm),
            loading = {},
            error = {
                Text(stringResource(R.string.ui_auto_8e4e2b2fef), color = palette.ink3, fontSize = TypeScale.label.size)
            },
        )
    }
}

/** 表情名 + 含义的一行说明，管理页和编辑弹窗共用。 */
@Composable
internal fun StickerCaption(name: String, meaning: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Column(modifier) {
        Text(
            name,
            color = palette.ink,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            fontWeight = FontWeight.Medium,
        )
        if (meaning.isNotBlank()) {
            Text(
                meaning,
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }
    }
}
