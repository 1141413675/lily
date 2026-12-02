package dev.lily.app.ui

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.rememberAsyncImagePainter
import dev.lily.app.media.MusicShare
import dev.lily.app.media.MusicShareLoader
import dev.lily.app.media.MusicShareParser
import java.io.File

/** 整个 App 共用一份封面缓存，避免每条消息各建一个加载器。 */
private object MusicShareArtwork {
    @Volatile
    private var loader: MusicShareLoader? = null

    fun of(context: Context): MusicShareLoader =
        loader ?: synchronized(this) {
            loader ?: MusicShareLoader(context.applicationContext).also { loader = it }
        }
}

/**
 * 这段文字如果是音乐分享，就在加载详情后返回卡片数据；否则返回 null，按普通文字显示。
 *
 * 先用文案里的歌名歌手垫底，卡片立刻能画出来；封面到了再补。
 */
@Composable
internal fun rememberMusicShare(text: String): MusicShare? {
    val context = LocalContext.current
    val detected = remember(text) { MusicShareParser.detect(text) } ?: return null
    val share by produceState(detected, detected) {
        value = MusicShareArtwork.of(context).load(detected)
    }
    return share
}

/** 分享卡：封面、歌名、歌手、来源；整张卡可点，跳回平台自己的 App。 */
@Composable
internal fun MusicShareBubble(
    share: MusicShare,
    modifier: Modifier = Modifier,
    /** 整张卡的点击动作。聊天流里交给外层长按菜单一起处理；群聊里直接传打开动作。 */
    onClick: (() -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    LilyCard(
        modifier = Modifier.width(252.dp).then(modifier),
    ) {
        Column(
            Modifier.fillMaxWidth().then(
                if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
            ),
        ) {
            if (share.caption.isNotBlank()) {
                Text(
                    share.caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = Space.md, end = Space.md, top = Space.md),
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(Space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(56.dp).clip(RoundedCornerShape(Radius.sm)).background(palette.surface2),
                    contentAlignment = Alignment.Center,
                ) {
                    if (share.coverFile.isNotBlank() && File(share.coverFile).isFile) {
                        Image(
                            rememberAsyncImagePainter(model = File(share.coverFile)),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            Icons.Outlined.MusicNote,
                            contentDescription = null,
                            tint = palette.ink2,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                }
                Column(Modifier.weight(1f).padding(start = Space.md)) {
                    Text(
                        share.title.ifBlank { "分享的音乐" },
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (share.artist.isNotBlank()) {
                        Text(
                            share.artist,
                            style = CaptionTextStyle,
                            color = palette.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                    Text(
                        share.platform.label,
                        style = CaptionTextStyle,
                        color = palette.ink2,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Spacer(Modifier.width(Space.xs))
                Icon(
                    Icons.Outlined.PlayArrow,
                    contentDescription = "打开${share.platform.label}",
                    tint = palette.accent,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        }
    }
}
