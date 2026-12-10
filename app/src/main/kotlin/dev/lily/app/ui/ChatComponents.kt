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
internal fun ChatHeader(
    name: String,
    /** 在场只说「在 / 有点远 / 还没连上」，不把处理过程写成状态读数。 */
    presence: String = "在",
    /** 左上角返回会话列表。 */
    onBack: (() -> Unit)? = null,
    /** 点头像或名字：进角色的主页。 */
    onOpenHome: (() -> Unit)? = null,
    /** 右上角入口：进入当前角色自己的 3D 小家。 */
    onOpenHomeRoom: (() -> Unit)? = null,
    onOpenAgentSettings: (() -> Unit)? = null,
    onOpenCompanionship: (() -> Unit)? = null,
    /** 点「···」直接进聊天信息页；给了这一项就不再弹菜单。 */
    onOpenInfo: (() -> Unit)? = null,
    /** 头像统一走相册头像；没选图时退回原来的浅色圆形占位。 */
    avatar: @Composable () -> Unit = {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(SizeTokens.avatarHeader)) {
            Box(contentAlignment = Alignment.Center) { Icon(Icons.Outlined.AutoAwesome, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(IconSize.sm)) }
        }
    },
) {
    val palette = LocalLilyPalette.current
    Surface(color = palette.surface) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = SizeTokens.topBar),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.width(SizeTokens.topBar), contentAlignment = Alignment.Center) {
                if (onBack != null) {
                    IconButton(onClick = onBack, modifier = Modifier.size(SizeTokens.touchTarget)) {
                        Icon(
                            Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = palette.ink,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                }
            }
            // 居中：头像 + 名字 + 「在线」。整块可点，进去看角色主页。
            Row(
                Modifier.weight(1f).heightIn(min = SizeTokens.touchTarget)
                    .then(if (onOpenHome != null) Modifier.clickable(onClick = onOpenHome) else Modifier),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                avatar()
                Spacer(Modifier.width(Space.sm))
                Column {
                    Text(
                        name,
                        fontSize = TypeScale.headline.size,
                        lineHeight = TypeScale.headline.line,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (presence == "在") "在线" else presence,
                        fontSize = TypeScale.label.size,
                        lineHeight = TypeScale.label.line,
                        color = palette.ink3,
                        maxLines = 1,
                    )
                }
            }
            Row(
                Modifier.widthIn(min = SizeTokens.touchTarget),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onOpenHomeRoom != null) {
                    IconButton(
                        onClick = onOpenHomeRoom,
                        modifier = Modifier.size(SizeTokens.touchTarget),
                    ) {
                        Icon(
                            Icons.Outlined.Home,
                            contentDescription = "小家",
                            tint = palette.ink,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                }
                if (onOpenInfo != null) {
                    IconButton(
                        onClick = onOpenInfo,
                        modifier = Modifier.size(SizeTokens.touchTarget),
                    ) {
                        Icon(
                            Icons.Outlined.MoreHoriz,
                            contentDescription = "聊天信息",
                            tint = palette.ink,
                            modifier = Modifier.size(IconSize.lg),
                        )
                    }
                } else if (onOpenAgentSettings != null || onOpenCompanionship != null) {
                    var menuOpen by remember { mutableStateOf(false) }
                    Box {
                        IconButton(
                            onClick = { menuOpen = true },
                            modifier = Modifier.size(SizeTokens.touchTarget),
                        ) {
                            Icon(
                                Icons.Outlined.MoreHoriz,
                                contentDescription = "更多选项",
                                tint = palette.ink,
                                modifier = Modifier.size(IconSize.lg),
                            )
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            shape = RoundedCornerShape(Radius.md),
                            containerColor = palette.surface,
                        ) {
                            if (onOpenAgentSettings != null) {
                                DropdownMenuItem(
                                    text = { Text("更多设置") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(IconSize.lg))
                                    },
                                    onClick = {
                                        menuOpen = false
                                        onOpenAgentSettings()
                                    },
                                )
                            }
                            if (onOpenCompanionship != null) {
                                DropdownMenuItem(
                                    text = { Text("陪伴与回忆") },
                                    leadingIcon = {
                                        Icon(Icons.Outlined.FavoriteBorder, contentDescription = null, modifier = Modifier.size(IconSize.lg))
                                    },
                                    onClick = {
                                        menuOpen = false
                                        onOpenCompanionship()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatWelcome(lastSaid: String? = null, onImage: Boolean = false, onExample: (String) -> Unit) {
    // 背景图模式下标题与提示直接压在图上会失真，垫一层近乎不透明的表面保证正文对比度。
    if (onImage) {
        Surface(
            shape = RoundedCornerShape(Radius.bubble),
            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Box(Modifier.padding(14.dp)) { WelcomeBody(0.dp, lastSaid, onExample) }
        }
    } else {
        WelcomeBody(26.dp, lastSaid, onExample)
    }
}

@Composable
private fun WelcomeBody(topPadding: Dp, lastSaid: String?, onExample: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(top = topPadding), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Text("我在。", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text("想说什么就说，不想说也没关系。", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!lastSaid.isNullOrBlank()) {
            Surface(
                onClick = { onExample(lastSaid) },
                shape = RoundedCornerShape(Radius.lg),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(Space.lg)) {
                    Text("上次你说", style = MaterialTheme.typography.labelSmall, color = LocalLilyPalette.current.ink2)
                    Text(
                        "「$lastSaid」",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = Space.xs),
                    )
                    Text(
                        "接着往下说",
                        style = CaptionTextStyle,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(Space.lg))
        Suggestion("今天有点累", "今天有点累，不太想说话。", onExample)
        Suggestion("在干嘛呢", "在干嘛呢？", onExample)
        Text("不想打字，就按住说话。", modifier = Modifier.padding(top = Space.sm),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** 空状态只给两行可点的小字，不做卡片、不加箭头。 */
@Composable
private fun Suggestion(text: String, prompt: String, onExample: (String) -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clip(RoundedCornerShape(Radius.sm)).clickable { onExample(prompt) }
            .padding(vertical = Space.xs, horizontal = 2.dp),
    )
}

@Composable
internal fun ProcessCard(entries: List<ChatItem.Progress>) {
    var expanded by rememberSaveable(entries.first().id) { mutableStateOf(false) }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(Radius.lg)) {
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(Space.lg), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.ListAlt, null, modifier = Modifier.size(IconSize.md), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("刚才做的事 · ${entries.size} 条", Modifier.weight(1f).padding(horizontal = Space.sm), style = MaterialTheme.typography.labelMedium)
                Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    if (expanded) "收起" else "展开", modifier = Modifier.size(IconSize.lg))
            }
            if (expanded) Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                entries.forEach { Text(it.text, style = MaterialTheme.typography.bodySmall,
                    color = if (it.ok == false) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

@Composable
internal fun ChatMessage(
    item: ChatItem,
    player: AudioPlayer,
    onOpenImage: (String) -> Unit = {},
    /** 转发动态卡上的原作者头像。 */
    shareAvatar: (@Composable () -> Unit)? = null,
    /** 角色消息左侧的头像：设计稿里她的每条消息都带 28dp 头像。 */
    avatar: (@Composable () -> Unit)? = null,
    /** 我已经回过这条，气泡下方显示已读双勾。 */
    seen: Boolean = false,
    /** 对方的名字，用在引用块里。 */
    peerName: String = "对方",
    onReply: ((ChatItem.Quote) -> Unit)? = null,
    onReact: ((String?) -> Unit)? = null,
    /** 仅自己发的文字消息可撤回。 */
    onRecall: (() -> Unit)? = null,
    /** 改自己发出去的文字。 */
    onEdit: ((ChatItem.User) -> Unit)? = null,
    /** 重发一条没送出去的消息。 */
    onRetry: ((ChatItem.User) -> Unit)? = null,
    /** 重发一条没送出去的表情。 */
    onRetrySticker: ((ChatItem.UserSticker) -> Unit)? = null,
    /** 图片、语音等非文字输入失败时，按 rowId 整批重试。 */
    onRetryRow: ((Long) -> Unit)? = null,
    /** 重新生成角色的这条回复。 */
    onRegenerate: (() -> Unit)? = null,
    /** 转发到另一个角色的会话。 */
    onForward: ((ChatItem) -> Unit)? = null,
    /** 只从本机删掉这一条。 */
    onDelete: ((ChatItem) -> Unit)? = null,
    /** 一组里的最后一条才带 6dp 尾角；同组中间四条角一致。 */
    groupEnd: Boolean = true,
    /** 只有真正新到的那条才做入场；历史消息跟随页面转场，不逐条再动一次。 */
    animateEnter: Boolean = true,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val appear = remember(item.id) { MutableTransitionState(false).apply { targetState = true } }
    // 撤回、表情、引用变化时高度平滑过渡，不突然跳一格。
    val content: @Composable () -> Unit = {
    Box(Modifier.fillMaxWidth().animateContentSize(sizeTween())) {
    if (item is ChatItem.User && item.recalled) {
        RecalledNotice()
    } else when (item) {
        is ChatItem.User -> {
            val music = rememberMusicShare(item.text)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            MessageActions(
                mine = true,
                itemId = item.id,
                copyText = item.copyableText(),
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onRecall = onRecall,
                onEdit = if (item.recalled) null else onEdit?.let { edit -> { edit(item) } },
                onClick = music?.let { share -> { MusicShareLauncher.open(context, share) } },
            ) { mod ->
                if (music != null) {
                    Column(modifier = mod) {
                        item.quote?.let { QuoteBlock(it, peerName, palette.bubbleUserInk.copy(alpha = 0.12f)) }
                        MusicShareBubble(music)
                    }
                } else {
                    Surface(color = palette.bubbleUser, contentColor = palette.bubbleUserInk,
                        shape = RoundedCornerShape(
                            topStart = Radius.bubble,
                            topEnd = Radius.bubble,
                            bottomEnd = if (groupEnd) Radius.bubbleTail else Radius.bubble,
                            bottomStart = Radius.bubble,
                        ),
                        modifier = mod) {
                        Column(Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY)) {
                            item.quote?.let { QuoteBlock(it, peerName, palette.bubbleUserInk.copy(alpha = 0.12f)) }
                            Text(item.text, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
            if (item.failed) {
                FailedRow(onRetry?.let { retry -> { retry(item) } })
            } else if (item.edited) {
                Text(
                    "已编辑",
                    style = CaptionTextStyle,
                    color = palette.ink2,
                    modifier = Modifier.padding(top = Space.imageGap, end = Space.xs),
                )
            }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
            if (seen) {
                Row(Modifier.padding(top = Space.imageGap, end = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Outlined.DoneAll,
                        contentDescription = "已读",
                        tint = palette.ink2,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
            }
        }
        is ChatItem.UserSticker -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            MessageActions(
                mine = true,
                itemId = item.id,
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
            ) { mod ->
                Column {
                    item.quote?.let { QuoteBlock(it, peerName, palette.bubbleUserInk.copy(alpha = 0.12f)) }
                    StickerBubble(item.file, mod)
                }
            }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
            if (item.failed) FailedRow(onRetrySticker?.let { retry -> { retry(item) } })
        }
        is ChatItem.UserImage -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            item.quote?.let { QuoteBlock(it, peerName, palette.bubbleUserInk.copy(alpha = 0.12f)) }
            MessageActions(
                mine = true,
                itemId = item.id,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onClick = { onOpenImage(item.file) },
            ) { mod -> ImageBubble(item.file, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
            if (item.failed) FailedRow(onRetryRow?.let { retry -> { retry(item.id) } })
        }
        is ChatItem.UserFeedShare -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            MessageActions(
                mine = true,
                itemId = item.id,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
            ) { mod -> FeedShareBubble(item, shareAvatar, onOpenImage, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
        }
        is ChatItem.AssistantImage -> Column(Modifier.fillMaxWidth()) {
            MessageActions(
                mine = false,
                itemId = item.id,
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(false, item.quoteText())) } },
                onReact = onReact,
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onClick = { onOpenImage(item.file) },
            ) { mod -> ImageBubble(item.file, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.Start)
        }
        is ChatItem.AssistantSticker -> Column(Modifier.fillMaxWidth()) {
            MessageActions(
                mine = false,
                itemId = item.id,
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(false, item.quoteText())) } },
                onReact = onReact,
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
            ) { mod -> StickerBubble(item.file, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.Start)
        }
        is ChatItem.Assistant -> {
            val music = rememberMusicShare(item.text)
            Column(Modifier.fillMaxWidth()) {
            MessageActions(
                mine = false,
                itemId = item.id,
                copyText = item.copyableText(),
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(false, item.quoteText())) } },
                onReact = onReact,
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onRegenerate = onRegenerate,
                onClick = music?.let { share -> { MusicShareLauncher.open(context, share) } },
            ) { mod ->
                if (music != null) {
                    MusicShareBubble(music, modifier = mod)
                } else {
                    Surface(color = palette.bubbleAgent, contentColor = palette.bubbleAgentInk,
                        shape = RoundedCornerShape(
                            topStart = Radius.bubble,
                            topEnd = Radius.bubble,
                            bottomEnd = Radius.bubble,
                            bottomStart = if (groupEnd) Radius.bubbleTail else Radius.bubble,
                        ),
                        modifier = mod) {
                        Text(chatRichText(item.text), Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.Start)
            }
        }
        is ChatItem.UserVoice -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            item.quote?.let { QuoteBlock(it, peerName, palette.bubbleUserInk.copy(alpha = 0.12f)) }
            MessageActions(
                mine = true,
                itemId = item.id,
                transcript = item.transcript.takeIf { it.isNotBlank() },
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onClick = {
                    if (item.file.isNotBlank()) {
                        VoicePlayed.mark(item.id)
                        player.toggle(item.id, File(item.file))
                    }
                },
            ) { mod -> VoiceBubble(item.id, item.file, item.durationMs, mine = true, player, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
            if (item.failed || item.transcriptionError != null) {
                FailedRow(onRetryRow?.let { retry -> { retry(item.id) } })
            }
        }
        is ChatItem.AssistantVoice -> Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            item.songLyrics?.let { lyrics ->
                Surface(color = palette.bubbleAgent, contentColor = palette.bubbleAgentInk,
                    shape = RoundedCornerShape(Radius.bubble),
                    modifier = Modifier.fillMaxWidth(SizeTokens.bubbleMaxWidth).wrapContentWidth(Alignment.Start)) {
                    Column(Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY)) {
                        Text("唱两句给你听", style = CaptionTextStyle, color = MaterialTheme.colorScheme.primary)
                        Text(chatRichText(lyrics), Modifier.padding(top = Space.xs), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            MessageActions(
                mine = false,
                itemId = item.id,
                transcript = item.spokenText?.takeIf { it.isNotBlank() },
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(false, item.quoteText())) } },
                onReact = onReact,
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onRegenerate = onRegenerate,
                onClick = {
                    if (item.file.isNotBlank()) {
                        VoicePlayed.mark(item.id)
                        player.toggle(item.id, File(item.file))
                    }
                },
            ) { mod -> VoiceBubble(item.id, item.file, item.durationMs, mine = false, player, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.Start)
        }
        is ChatItem.Question -> NoticeCard(if (item.takeover) "你来弄一下" else "再多说一点", item.text, false)
        // 没有可重试气泡的失败（比如语音、工具调用）只留一句人话；文字失败在气泡下给重试。
        is ChatItem.Error -> Text(
            item.text,
            style = MaterialTheme.typography.labelMedium,
            color = palette.danger,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(vertical = Space.xs),
        )
        is ChatItem.CallRecord -> CallRecordNotice(item)
        is ChatItem.Progress -> Unit // handled by ProcessCard
    }
    }
    }
    val body: @Composable () -> Unit = {
        val av = avatar
        val isAssistant = item is ChatItem.Assistant || item is ChatItem.AssistantVoice ||
            item is ChatItem.AssistantImage || item is ChatItem.AssistantSticker
        if (av != null && isAssistant) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                av()
                Spacer(Modifier.width(Space.sm))
                Box(Modifier.weight(1f)) { content() }
            }
        } else {
            content()
        }
    }
    if (animateEnter) {
        AnimatedVisibility(
            visibleState = appear,
            enter = fadeIn(enterTween()) + slideInVertically(slideTween()) { it / 6 },
            modifier = Modifier.fillMaxWidth(),
        ) { body() }
    } else {
        Box(Modifier.fillMaxWidth()) { body() }
    }
}

/** 居中日期：只有日期变化或长间隔才出现，不画通栏分隔线。 */
@Composable
internal fun DayDivider(label: String = "今天") {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = LocalLilyPalette.current.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = Space.group),
    )
}

/**
 * 对方正在输入：三个依次呼吸的点。
 *
 * 当前聊天页不再额外追加这一行；语音合成中的占位直接复用同一套点。
 * 保留组件供其他对话场景使用。
 */
@Composable
internal fun TypingBubble(
    onStop: (() -> Unit)? = null,
    avatar: (@Composable () -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (avatar != null) {
            avatar()
            Spacer(Modifier.width(Space.sm))
        }
        Surface(
            color = palette.bubbleAgent,
            shape = RoundedCornerShape(
                topStart = Radius.bubble, topEnd = Radius.bubble,
                bottomEnd = Radius.bubble, bottomStart = Radius.bubbleTail,
            ),
            // 与语音气泡同宽：等待语音合成时不会先缩成一个小点气泡再跳宽。
            modifier = Modifier.widthIn(min = 96.dp),
        ) {
            PulsingDots(
                modifier = Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadVoiceY),
                color = palette.ink2,
                description = "正在输入",
            )
        }
        if (onStop != null) {
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = onStop,
                modifier = Modifier.size(SizeTokens.touchTarget),
                contentPadding = PaddingValues(0.dp),
            ) { Text("停", style = MaterialTheme.typography.labelMedium, color = palette.ink2) }
        }
    }
}

/** 微信式通话事件：只显示方向、结果和时长，不把通话正文带进聊天。 */
@Composable
private fun CallRecordNotice(item: ChatItem.CallRecord) {
    val palette = LocalLilyPalette.current
    val outcome = when (item.outcome) {
        dev.lily.app.session.CallOutcome.CONNECTED -> {
            val duration = callRecordDuration(item.durationMs)
            if (item.incoming) "来电 · $duration" else "呼出 · $duration"
        }
        dev.lily.app.session.CallOutcome.MISSED -> if (item.incoming) "未接来电" else "对方未接听"
        dev.lily.app.session.CallOutcome.CANCELED -> if (item.incoming) "已拒接" else "已取消"
        dev.lily.app.session.CallOutcome.FAILED -> "通话未完成"
    }
    Row(
        Modifier.fillMaxWidth().padding(vertical = Space.xs),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            Icons.Outlined.Call,
            contentDescription = null,
            tint = palette.ink3,
            modifier = Modifier.size(IconSize.sm),
        )
        Text(
            outcome,
            style = TypeScale.caption.let { TextStyle(fontSize = it.size, lineHeight = it.line) },
            color = palette.ink3,
            modifier = Modifier.padding(start = Space.sm),
        )
    }
}

private fun callRecordDuration(durationMs: Long): String {
    val seconds = (durationMs / 1_000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

/** 撤回后的原位提示：只留一行灰字，不显示气泡、反应和已读。 */
@Composable
internal fun RecalledNotice() {
    Text(
        stringResource(R.string.chat_recalled),
        style = CaptionTextStyle,
        color = LocalLilyPalette.current.ink2,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(vertical = Space.imageGap),
    )
}

/** 没送出去：气泡下面一行红字，右侧一个可点的重试。 */
@Composable
internal fun FailedRow(onRetry: (() -> Unit)?) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth().padding(top = Space.imageGap, end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.End,
    ) {
        Icon(
            Icons.Outlined.ErrorOutline,
            contentDescription = null,
            tint = palette.danger,
            modifier = Modifier.size(13.dp),
        )
        Text(
            "没发出去",
            style = CaptionTextStyle,
            color = palette.danger,
            modifier = Modifier.padding(start = Space.imageGap),
        )
        if (onRetry != null) {
            Text(
                "重试",
                style = MaterialTheme.typography.labelMedium,
                color = palette.accent,
                modifier = Modifier
                    .tapTarget()
                    .clip(RoundedCornerShape(Radius.sm))
                    .clickable(onClick = onRetry)
                    .padding(start = Space.sm, end = Space.xs)
                    .wrapContentHeight(Alignment.CenterVertically),
            )
        }
    }
}

/**
 * 统一的长按菜单外壳：气泡、图片、语音、表情、动态卡都从这里长按出菜单。
 *
 * 有 [onClick] 的气泡（语音播放、看大图）用 combinedClickable，短按和长按互不抢；
 * 其余用 pointerInput 只认长按。
 */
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
    onForward: (() -> Unit)? = null,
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
                    onForward = onForward,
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
    onForward: (() -> Unit)?,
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
            MenuAction(Icons.Outlined.ContentCopy, "复制") {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("消息", text))
                onDismiss()
            }
        }
        onTranscript?.let { toggle ->
            MenuAction(Icons.Outlined.Notes, if (transcriptShown) "收起文字" else "转文字") {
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
        onForward?.let { forward ->
            MenuAction(Icons.Outlined.Share, "转发") {
                forward()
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
@Composable
internal fun QuoteBlock(quote: ChatItem.Quote, peerName: String, tint: Color) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 5.dp)
            .clip(RoundedCornerShape(Radius.sm)).background(tint).padding(horizontal = Space.sm, vertical = 6.dp),
    ) {
        Box(Modifier.width(2.dp).height(30.dp).background(LocalLilyPalette.current.ink3.copy(alpha = 0.6f)))
        Column(Modifier.padding(start = 7.dp)) {
            Text(
                if (quote.fromMe) "你" else peerName,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                quote.text.replace('\n', ' '),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 贴在气泡下面的小反应，点一下不会误触。 */
@Composable
internal fun ReactionPill(emoji: String, alignment: Alignment.Horizontal) {
    val scale = remember { Animatable(0.8f) }
    val spec = enterTween()
    LaunchedEffect(emoji) {
        scale.animateTo(1f, spec)
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier.padding(top = Space.imageGap)
                .graphicsLayer { scaleX = scale.value; scaleY = scale.value },
        ) {
            Text(emoji, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = Space.imageGap))
        }
    }
}

/**
 * 语音气泡：播放/暂停图标 + 音柱 + 秒数，按内容收缩，最短 96dp。
 *
 * 没播过的音柱整排压淡。聊天页里不带未读红点——红点只属于会话列表。
 */
@Composable
private fun VoiceBubble(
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
private fun FeedShareBubble(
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
                    Text("动态", style = MaterialTheme.typography.labelSmall, color = palette.ink2)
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
private fun StickerBubble(path: String, modifier: Modifier = Modifier) {
    SubcomposeAsyncImage(
        model = File(path),
        contentDescription = "表情",
        contentScale = ContentScale.Fit,
        modifier = Modifier.size(SizeTokens.sticker).then(modifier),
        // 加载中什么都不画，露出气泡底色；文件没了才写字。
        loading = {},
        error = {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("表情已删除", style = CaptionTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
}

/** 照片：最长边 240dp、最高 300dp、等比裁切；点开看大图由外层的统一手势负责。 */
@Composable
private fun ImageBubble(path: String, modifier: Modifier = Modifier) {
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsState()
    if (painterState is AsyncImagePainter.State.Error) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(Radius.lg), modifier = modifier) {
            Text("图片已删除", Modifier.padding(horizontal = Space.lg, vertical = 9.dp), style = CaptionTextStyle,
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
private fun NoticeCard(title: String, body: String, error: Boolean) {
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
internal fun chatRichText(raw: String) = buildAnnotatedString {
    val text = raw.replace(Regex("(?m)^#{1,6}\\s+"), "").replace(Regex("(?m)^[-*]\\s+"), "• ")
    var position = 0
    Regex("\\*\\*(.+?)\\*\\*").findAll(text).forEach { match ->
        append(text.substring(position, match.range.first))
        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(match.groupValues[1]) }
        position = match.range.last + 1
    }
    append(text.substring(position))
}
