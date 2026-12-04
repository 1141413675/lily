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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
    onCall: () -> Unit,
    name: String,
    /** 在场只说「在 / 有点远 / 还没连上」，不把处理过程写成状态读数。 */
    presence: String = "在",
    /** 长按通话键：让角色打过来，用来展示来电界面。 */
    onIncoming: () -> Unit = {},
    /** 左上角返回会话列表。 */
    onBack: (() -> Unit)? = null,
    /** 点头像或名字：进角色的主页。 */
    onOpenHome: (() -> Unit)? = null,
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
    /** 心率主形态；只在这里出现一次，不并存别的形式。 */
    heart: (@Composable () -> Unit)? = null,
) {
    val palette = LocalLilyPalette.current
    Surface(color = palette.surface) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = SizeTokens.rowSingle).padding(horizontal = Space.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack, modifier = Modifier.size(SizeTokens.touchTarget)) {
                    Icon(
                        Icons.AutoMirrored.Outlined.ArrowBack,
                        contentDescription = stringResource(R.string.back),
                        tint = palette.ink2,
                        modifier = Modifier.size(IconSize.lg),
                    )
                }
            }
            // 头像与名字共用一个 ≥48dp 的点击区：点进去看角色的主页，不是只给 28dp 头像加点击。
            Row(
                Modifier.weight(1f).heightIn(min = SizeTokens.touchTarget)
                    .then(if (onOpenHome != null) Modifier.clickable(onClick = onOpenHome) else Modifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                avatar()
                Column(Modifier.padding(horizontal = Space.sm)) {
                    Text(
                        name,
                        fontSize = TypeScale.headline.size,
                        lineHeight = TypeScale.headline.line,
                        fontWeight = FontWeight.Medium,
                        color = palette.ink,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 1.dp)) {
                        // 在线点只表示角色在，不用于「正在输入」；状态必须有文字。
                        if (presence == "在") {
                            Box(Modifier.size(6.dp).clip(CircleShape).background(palette.online))
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(presence, style = MaterialTheme.typography.labelMedium, color = palette.ink2, maxLines = 1)
                    }
                }
            }
            heart?.let {
                Box(Modifier.padding(horizontal = Space.xs), contentAlignment = Alignment.Center) { it() }
            }
            HeaderCircleButton(Icons.Outlined.Call, stringResource(R.string.call_start), onCall, palette.accent, palette.accentSoft, onLongPress = onIncoming)
            if (onOpenInfo != null) {
                IconButton(
                    onClick = onOpenInfo,
                    modifier = Modifier.size(SizeTokens.touchTarget),
                ) {
                    Icon(
                        Icons.Outlined.MoreHoriz,
                        contentDescription = "聊天信息",
                        tint = palette.ink2,
                        modifier = Modifier.size(IconSize.xl),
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
                            tint = palette.ink2,
                            modifier = Modifier.size(IconSize.xl),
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

/** 顶栏圆形操作按钮：淡紫底 + 品牌紫图标，描边退场。 */
@Composable
private fun HeaderCircleButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    tint: Color,
    container: Color,
    onLongPress: (() -> Unit)? = null,
) {
    Surface(shape = CircleShape, color = container) {
        Box(
            Modifier.size(SizeTokens.touchTarget).pointerInput(onClick, onLongPress) {
                detectTapGestures(onTap = { onClick() }, onLongPress = { onLongPress?.invoke() })
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, description, tint = tint, modifier = Modifier.size(IconSize.md))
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
                shadowElevation = Elevation.card,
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
    Surface(color = MaterialTheme.colorScheme.surfaceContainerLow, shape = RoundedCornerShape(Radius.lg),
        shadowElevation = Elevation.card) {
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
    val appear = remember { MutableTransitionState(false).apply { targetState = true } }
    // 撤回、表情、引用变化时高度平滑过渡，不突然跳一格。
    val body: @Composable () -> Unit = {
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
            ) { mod -> StickerBubble(item.file, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
        }
        is ChatItem.UserImage -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
            MessageActions(
                mine = true,
                itemId = item.id,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onClick = { onOpenImage(item.file) },
            ) { mod -> ImageBubble(item.file, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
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
            MessageActions(
                mine = true,
                itemId = item.id,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(true, item.quoteText())) } },
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onClick = { if (item.file.isNotBlank()) player.toggle(item.id, File(item.file)) },
            ) { mod -> VoiceBubble(item.id, item.file, item.durationMs, mine = true, player, mod) }
            if (item.reaction != null) ReactionPill(item.reaction, Alignment.End)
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
                hasReaction = item.reaction != null,
                onReply = onReply?.let { cb -> { cb(ChatItem.Quote(false, item.quoteText())) } },
                onReact = onReact,
                onForward = onForward?.let { cb -> { cb(item) } },
                onDelete = onDelete?.let { cb -> { cb(item) } },
                onRegenerate = onRegenerate,
                onClick = { if (item.file.isNotBlank()) player.toggle(item.id, File(item.file)) },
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
        is ChatItem.CallRecord -> Unit // 旧条目不在聊天流显示；通话记录统一在通话记录页。
        is ChatItem.Progress -> Unit // handled by ProcessCard
    }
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
 * 对方正在输入：三个依次呼吸的点，代替生硬的「处理中」。
 *
 * 全 app 只有这一套点。等超过十秒就在旁边多一个「停」——久等不候时给用户一个反悔的机会。
 *
 * 点只此一套：语音气泡正在合成声音时，微信式的「正在输入」已经让位，
 * 两套点同时出现会让人以为有两件事在发生。
 */
@Composable
internal fun TypingBubble(onStop: (() -> Unit)? = null) {
    val palette = LocalLilyPalette.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
        Surface(
            color = palette.bubbleAgent,
            shape = RoundedCornerShape(
                topStart = Radius.bubble, topEnd = Radius.bubble,
                bottomEnd = Radius.bubble, bottomStart = Radius.bubbleTail,
            ),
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
    var menu by remember { mutableStateOf(false) }
    var confirmRecall by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val openMenu = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        menu = true
    }
    val gesture = if (onClick != null) {
        Modifier.combinedClickable(onClick = onClick, onLongClick = openMenu)
    } else {
        Modifier.pointerInput(itemId) {
            detectTapGestures(onLongPress = { openMenu() })
        }
    }
    Box(
        modifier.fillMaxWidth(),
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
            )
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
) {
    val context = LocalContext.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(Radius.md),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
    ) {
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
                        style = MaterialTheme.typography.labelSmall,
                        color = LocalLilyPalette.current.ink2,
                        modifier = Modifier.clip(RoundedCornerShape(Radius.sm))
                            .clickable { onReact(null); onDismiss() }
                            .padding(horizontal = Space.sm, vertical = 4.dp),
                    )
                }
            }
            HorizontalDivider(
                Modifier.padding(vertical = Space.xs),
                color = LocalLilyPalette.current.line.copy(alpha = 0.6f),
            )
        }
        if (text != null) {
            MenuAction(Icons.Outlined.ContentCopy, "复制") {
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("消息", text))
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

@Composable
private fun MenuAction(icon: ImageVector, label: String, danger: Boolean = false, onClick: () -> Unit) {
    val tint = if (danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.widthIn(min = 168.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = Space.xl, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IconSize.md))
        Text(label, style = MaterialTheme.typography.bodySmall, color = tint)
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

/** 微信式语音气泡：只显示秒数与播放状态；点一下播放/停止，长按走统一菜单。 */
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
    val playing = playingId == id
    val ready = path.isNotBlank()
    val seconds = maxOf(1, durationMs / 1000)
    val width = (112f + minOf(seconds, 60) * 2.2f).coerceAtMost(250f).dp
    Surface(
        color = if (mine) palette.bubbleUser else palette.bubbleAgent,
        contentColor = if (mine) palette.bubbleUserInk else palette.bubbleAgentInk,
        // §10：两侧用同一样式——主圆角 22dp，只留一个 8dp 尾角，尾角都在下侧、
        // 落在靠近对方的那一边，靠「气泡靠哪边」区分谁说的。
        // 之前我的在右下、角色的在左上，上下反着，两条根本不是同一种东西。
        shape = if (mine) RoundedCornerShape(Radius.voiceBubble, Radius.voiceBubble, Radius.voiceBubble, Radius.voiceTail)
        else RoundedCornerShape(Radius.voiceBubble, Radius.voiceTail, Radius.voiceBubble, Radius.voiceBubble),
        modifier = Modifier.width(width).then(modifier),
    ) {
        Row(
            Modifier.padding(horizontal = SizeTokens.bubblePadX, vertical = SizeTokens.bubblePadY),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 图标永远在秒数左边、声波永远朝右：角色的和我的长得一模一样，
            // 只靠气泡靠哪边、尾角在哪边来区分。早先两侧各用各的方向，
            // 我那条的图标被甩到屏幕最右、声波朝屏幕外指，像坏了。
            VoiceWaveform(
                playing = playing,
                color = if (playing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                description = stringResource(if (playing) R.string.voice_stop else R.string.voice_play),
            )
            Spacer(Modifier.weight(1f))
            VoiceStatus(ready = ready, seconds = seconds, playing = playing)
        }
    }
}

/**
 * 语音气泡里的状态：好了显示秒数，还在合成就只给三个依次呼吸的点。
 *
 * 不写「在准备声音…」——那是把过程写成句子，屏幕自己会动就够了。
 */
@Composable
internal fun VoiceStatus(ready: Boolean, seconds: Int, playing: Boolean) {
    if (ready) {
        Text(
            stringResource(R.string.voice_seconds, seconds),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (playing) FontWeight.SemiBold else FontWeight.Normal,
        )
    } else {
        PulsingDots(
            color = LocalLilyPalette.current.ink2,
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
                Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = 9.dp),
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
                    modifier = Modifier.padding(horizontal = Space.md, vertical = 9.dp),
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
    val container = if (error) palette.errorContainer else MaterialTheme.colorScheme.secondaryContainer
    val content = if (error) palette.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer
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
