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
import androidx.compose.material.icons.automirrored.outlined.Notes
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MessageActions(
    mine: Boolean,
    itemId: Long,
    modifier: Modifier = Modifier,
    copyText: String? = null,
    /** 语音才有的转文字内容；只有它在场时长按菜单才出现「转文字」。 */
    transcript: String? = null,
    hasReaction: Boolean = false,
    onReply: (() -> Unit)? = null,
    onReact: ((String?) -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onRecall: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    bubble: @Composable (Modifier) -> Unit,
) {
    val palette = LocalLilyPalette.current
    var menu by remember { mutableStateOf(false) }
    var showTranscript by remember(itemId) { mutableStateOf(false) }
    var confirmRecall by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val openMenu = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menu = true
    }
    val gesture = if (onClick != null) {
        // 我的深灰气泡用白色波纹，她的浅灰气泡用墨色；两侧按压透明度一致。
        val interactionSource = remember { MutableInteractionSource() }
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = ripple(color = if (mine) palette.bubbleUserInk else palette.ink),
            onClick = onClick,
            onLongClick = openMenu,
        )
    } else {
        Modifier.pointerInput(itemId) {
            detectTapGestures(onLongPress = { openMenu() })
        }
    }
    Column(modifier.fillMaxWidth()) {
        Box(
            Modifier.fillMaxWidth(),
            contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier.fillMaxWidth(SizeTokens.bubbleMaxWidth),
                contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart,
            ) {
                bubble(gesture)
                MessageMenu(
                    expanded = menu,
                    onDismiss = { menu = false },
                    text = copyText,
                    hasReaction = hasReaction,
                    onReply = onReply,
                    onReact = onReact,
                    onDelete = onDelete,
                    onRecall = if (mine && onRecall != null) ({ confirmRecall = true }) else null,
                    onEdit = onEdit,
                    onRegenerate = onRegenerate,
                    onTranscript = transcript?.takeIf { it.isNotBlank() }?.let { { showTranscript = !showTranscript } },
                    transcriptShown = showTranscript,
                )
            }
        }
        if (showTranscript && !transcript.isNullOrBlank()) {
            Surface(
                color = palette.surface2,
                shape = RoundedCornerShape(Radius.md),
                modifier = Modifier.padding(top = Space.xs).align(if (mine) Alignment.End else Alignment.Start),
            ) {
                Text(
                    transcript,
                    color = palette.ink,
                    fontSize = TypeScale.body.size,
                    lineHeight = TypeScale.body.line,
                    modifier = Modifier.padding(horizontal = Space.lg, vertical = Space.sm),
                )
            }
        }
    }
    if (confirmRecall && onRecall != null) {
        ConfirmDangerDialog(
            title = "撤回这条消息？",
            text = "撤回后对方也会看到，而且无法恢复。",
            confirmLabel = "撤回",
            onConfirm = { onRecall.invoke() },
            onDismiss = { confirmRecall = false },
        )
    }
    if (confirmDelete && onDelete != null) {
        ConfirmDangerDialog(
            title = "删掉这条？",
            text = "只从这台手机删掉这一条，已经发生的事不会改变。",
            confirmLabel = "删除",
            onConfirm = { onDelete.invoke() },
            onDismiss = { confirmDelete = false },
        )
    }
}

/** 菜单统一成一张圆角卡：表情一行、分隔线、下面图标+文字的等距操作行。 */
@Composable
private fun MessageMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    text: String?,
    hasReaction: Boolean,
    onReply: (() -> Unit)?,
    onReact: ((String?) -> Unit)?,
    onDelete: (() -> Unit)?,
    onRecall: (() -> Unit)?,
    onEdit: (() -> Unit)? = null,
    onRegenerate: (() -> Unit)? = null,
    onTranscript: (() -> Unit)? = null,
    transcriptShown: Boolean = false,
) {
    val context = LocalContext.current
    val palette = LocalLilyPalette.current
    val shape = RoundedCornerShape(Radius.md)
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = shape,
        containerColor = palette.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Column(Modifier.border(SizeTokens.hairline, palette.line, shape)) {
        if (onReact != null) {
            Row(
                Modifier.padding(horizontal = Space.lg, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                listOf("❤️", "😂", "🥺", "😮", "😢", "👍").forEach { emoji ->
                    Text(
                        emoji,
                        fontSize = 20.sp,
                        modifier = Modifier.clip(CircleShape)
                            .clickable { onReact(emoji); onDismiss() }
                            .padding(horizontal = 6.dp, vertical = Space.xs),
                    )
                }
                if (hasReaction) {
                    Text(
                        "取消",
                        color = palette.ink2,
                        fontSize = TypeScale.label.size,
                        lineHeight = TypeScale.label.line,
                        modifier = Modifier.clip(RoundedCornerShape(Radius.sm))
                            .clickable { onReact(null); onDismiss() }
                            .padding(horizontal = Space.sm, vertical = 4.dp),
                    )
                }
            }
            HorizontalDivider(Modifier.padding(vertical = Space.xs), color = palette.line)
        }
        if (text != null) {
            val copyLabel = stringResource(R.string.clip_copy)
            MenuAction(Icons.Outlined.ContentCopy, "复制") {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText(copyLabel, text))
                onDismiss()
            }
        }
        onTranscript?.let { toggle ->
            MenuAction(Icons.AutoMirrored.Outlined.Notes, if (transcriptShown) "收起文字" else "转文字") {
                toggle()
                onDismiss()
            }
        }
        onReply?.let { reply ->
            MenuAction(Icons.AutoMirrored.Outlined.Reply, "回复") {
                reply()
                onDismiss()
            }
        }
        onRegenerate?.let { regenerate ->
            MenuAction(Icons.Outlined.Refresh, "重新生成") {
                regenerate()
                onDismiss()
            }
        }
        onEdit?.let { edit ->
            MenuAction(Icons.Outlined.Edit, "编辑") {
                edit()
                onDismiss()
            }
        }
        onRecall?.let { recall ->
            MenuAction(Icons.AutoMirrored.Outlined.Undo, "撤回", danger = true) {
                recall()
                onDismiss()
            }
        }
        onDelete?.let { delete ->
            MenuAction(Icons.Outlined.DeleteOutline, "删除", danger = true) {
                delete()
                onDismiss()
            }
        }
        }
    }
}

@Composable
private fun MenuAction(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    val tint = if (danger) palette.danger else palette.ink
    Row(
        Modifier.widthIn(min = 168.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = Space.xl, vertical = Space.lg),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IconSize.lg))
        Text(label, color = tint, fontSize = TypeScale.body.size, lineHeight = TypeScale.body.line)
    }
}

/** 气泡里的引用块：左边一条竖线，上面是说话人，下面是原话摘要。 */
