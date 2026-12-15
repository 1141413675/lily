package dev.lily.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.draw.clip
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.rememberAsyncImagePainter
import dev.lily.app.R
import dev.lily.app.media.MusicShareLauncher
import dev.lily.app.session.ChatItem
import dev.lily.app.session.copyableText
import dev.lily.app.session.quoteText
import dev.lily.app.session.reactionOrNull
import dev.lily.app.voice.AudioPlayer
import java.io.File

@Composable
internal fun VoiceBubble(
    id: Long,
    path: String,
    durationMs: Int,
    mine: Boolean,
    player: AudioPlayer,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    val playingId by player.playingId.collectAsState()
    val played by VoicePlayed.ids.collectAsState()
    val playing = playingId == id
    val ready = path.isNotBlank()
    val seconds = maxOf(1, durationMs / 1000)
    val unplayed = !mine && ready && id !in played
    // 设计稿：最短 96dp，长语音按秒数加宽，46″ 时 168dp 封顶。
    val minWidth = (96 + minOf(seconds, 45) * 1.6f).dp.coerceAtMost(168.dp)
    // 与 Surface 同一套圆角；裁剪放在点击手势之前，水波纹才不会在矩形外层闪一下灰块。
    // RoundedCornerShape 四角顺序：左上、右上、右下、左下。
    // 我方气泡靠右，小角在右下（朝自己）；她的气泡靠左，小角在左下（朝头像）。
    val shape = if (mine) RoundedCornerShape(Radius.bubble, Radius.bubble, Radius.bubbleTail, Radius.bubble)
    else RoundedCornerShape(Radius.bubble, Radius.bubble, Radius.bubble, Radius.bubbleTail)
    Box(Modifier.clip(shape).then(modifier)) {
        Surface(
            color = if (mine) palette.bubbleUser else palette.bubbleAgent,
            contentColor = if (mine) palette.bubbleUserInk else palette.bubbleAgentInk,
            shape = shape,
            // 最小宽度必须设在可见气泡上：之前设在外层 Box，长语音时外层比 Surface 宽，
            // 我方 Surface 在靠右的外层框里仍按内容靠左画，右边缘就无法和其他气泡对齐。
            modifier = Modifier.widthIn(min = minWidth),
        ) {
            if (!ready) {
                // 合成中与「正在输入」保持同一形态：只显示三个点，不提前出现播放键和声纹。
                PulsingDots(
                    modifier = Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadVoiceY),
                    color = if (mine) palette.bubbleUserInk else palette.ink2,
                    dotSize = 6.dp,
                    gap = 4.dp,
                    description = stringResource(R.string.voice_generating),
                )
            } else {
                Row(
                    Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        if (playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = stringResource(if (playing) R.string.voice_stop else R.string.voice_play),
                        modifier = Modifier.size(IconSize.sm),
                    )
                    Spacer(Modifier.width(Space.sm))
                    VoiceBars(
                        playing = playing,
                        dimmed = unplayed,
                        // 设计稿波形用 currentColor：我的黑气泡上必须是反色白，
                        // 不能沿用角色气泡的深灰/墨色，否则播放时会融进黑底。
                        color = when {
                            mine -> palette.bubbleUserInk
                            playing -> palette.ink
                            else -> palette.ink2
                        },
                        barCount = 7,
                        width = 26.dp,
                        height = 16.dp,
                    )
                    Spacer(Modifier.width(Space.sm))
                    VoiceStatus(ready = true, seconds = seconds, playing = playing)
                }
            }
        }
    }
}

/**
 * 语音气泡里的状态：好了显示秒数，还在合成就显示三个依次呼吸的点。
 * 声纹只在用户点击播放时跳动；合成中的动态由这三个点表达。
 */
@Composable
internal fun VoiceStatus(ready: Boolean, seconds: Int, playing: Boolean) {
    if (ready) {
        Text(
            stringResource(R.string.voice_seconds, seconds),
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
        )
    } else {
        PulsingDots(
            // 跟随气泡内容色：我的深灰气泡上是白色，她的浅灰气泡上是深灰。
            color = LocalContentColor.current,
            dotSize = 5.dp,
            gap = 3.dp,
            description = stringResource(R.string.voice_generating),
        )
    }
}

/** 表情：96–112dp 方形、无底色、不套文字气泡（设计稿规定）。 */
/** 聊天里的转发动态：像社交应用私信中的帖子卡，而不是把正文再装进普通文字气泡。 */
@Composable
internal fun FeedShareBubble(
    item: ChatItem.UserFeedShare,
    avatar: (@Composable () -> Unit)?,
    onOpenImage: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    // §5：卡片走 LilyCard（不描边分层）。
    LilyCard(modifier = Modifier.width(252.dp).then(modifier)) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                avatar?.let { Box(Modifier.size(SizeTokens.avatarHeader)) { it() } }
                Column(Modifier.padding(start = if (avatar == null) 0.dp else Space.sm)) {
                    Text(
                        item.authorName,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(stringResource(R.string.ui_auto_753ccc8e2e), style = MaterialTheme.typography.labelSmall, color = palette.ink2)
                }
            }
            item.images.firstOrNull()?.let { path ->
                // 交给 Coil：按显示尺寸解码并复用缓存，不再在组合期同步解整张原图。
                val painter = rememberAsyncImagePainter(model = File(path))
                val painterState by painter.state.collectAsState()
                val failed = painterState is AsyncImagePainter.State.Error
                Box(
                    Modifier.fillMaxWidth().aspectRatio(4f / 3f)
                        .background(palette.surface2)
                        .clickable(enabled = !failed) { onOpenImage(path) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (failed) {
                        Icon(Icons.Outlined.Image, null, tint = palette.ink2)
                    } else {
                        Image(painter, "动态图片", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    }
                    if (item.images.size > 1) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = CircleShape,
                            modifier = Modifier.align(Alignment.TopEnd).padding(Space.sm),
                        ) {
                            Text(
                                "+${item.images.size - 1}",
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
            if (item.text.isNotBlank()) {
                Text(
                    item.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = Space.lg, vertical = 9.dp),
                )
            }
        }
    }
}

@Composable
internal fun StickerBubble(path: String, modifier: Modifier = Modifier) {
    SubcomposeAsyncImage(
        model = File(path),
        contentDescription = "表情",
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(SizeTokens.sticker).then(modifier),
        // 加载中什么都不画，露出气泡底色；文件没了才写字。
        loading = {},
        error = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.ui_auto_8e4e2b2fef), style = CaptionTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

/** 照片：最长边 240dp、最高 300dp、等比裁切；点开看大图由外层的统一手势负责。 */
@Composable
internal fun ImageBubble(path: String, modifier: Modifier = Modifier) {
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsState()
    if (painterState is AsyncImagePainter.State.Error) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(Radius.lg), modifier = modifier) {
            Text(stringResource(R.string.ui_auto_0a7d88a554), Modifier.padding(horizontal = Space.lg, vertical = 9.dp), style = CaptionTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    // 解码完才有真实宽高比；之前先按 4:3 占位，尺寸变化交给 animateContentSize，避免气泡先缩后涨。
    val intrinsic = painter.intrinsicSize
    // 还没解码出来时 intrinsicSize 是 Size.Unspecified，直接读 width 会抛 IllegalStateException。
    val known = intrinsic.isSpecified && intrinsic.width > 0f && intrinsic.height > 0f
    val maxW = 240f
    val maxH = 300f
    val ratio = if (known) intrinsic.width / intrinsic.height else 4f / 3f
    val width: Dp
    val height: Dp
    if (ratio >= maxW / maxH) {
        width = maxW.dp
        height = (maxW / ratio).dp
    } else {
        height = maxH.dp
        width = (maxH * ratio).dp
    }
    Box(
        Modifier.animateContentSize(sizeTween())
            .size(width, height)
            // 解码是异步的，先铺一层底色，避免出现一瞬间的透明空块。
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clip(RoundedCornerShape(Radius.lg))
            .then(modifier),
    ) {
        Image(
            painter,
            contentDescription = "照片",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
internal fun NoticeCard(title: String, body: String, error: Boolean) {
    val palette = LocalLilyPalette.current
    // 错误卡的颜色成对取自 token：暗色下是深红底 + 浅粉字，正文始终可读。
    val container = if (error) palette.dangerSoft else MaterialTheme.colorScheme.secondaryContainer
    val content = if (error) palette.onDangerSoft else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(Radius.bubble)) {
        Column(Modifier.fillMaxWidth().padding(Space.xl), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = content)
            Text(chatRichText(body), style = MaterialTheme.typography.bodyMedium, color = content)
        }
    }
}

/** Basic emphasis and lists from model replies, rendered as text rather than raw Markdown markers. */
