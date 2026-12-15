package dev.lily.app.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.AutoStories
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.rememberAsyncImagePainter
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.feed.FeedStore
import dev.lily.app.session.AgentSession
import dev.lily.app.session.ChatItem
import dev.lily.app.feed.FeedPublisher
import dev.lily.app.feed.UriAttachmentSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
internal fun FeedPostCard(
    graph: AppGraph,
    post: FeedStore.Post,
    herName: String,
    myName: String,
    saved: Boolean,
    onLike: (String) -> Unit,
    commentsOpen: Boolean,
    onCommentsOpenChange: (Boolean) -> Unit,
    onComposerBounds: (Rect) -> Unit,
    onComment: (String, String?, (Boolean) -> Unit) -> Unit,
    onShare: () -> Unit,
    onToggleSave: () -> Unit,
    onDelete: () -> Unit,
    onOpenMemory: (String) -> Unit,
    onViewImage: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val mine = post.author == FeedStore.AUTHOR_ME
    var draft by remember(post.id) { mutableStateOf("") }
    var sendingComment by remember(post.id) { mutableStateOf(false) }
    var commentError by remember(post.id) { mutableStateOf(false) }
    // 点某条评论后进入回复态：输入框显示 @对方，发送时把这条评论的顶层 id 作为父级。
    var replyTo by remember(post.id) { mutableStateOf<FeedStore.Comment?>(null) }
    LaunchedEffect(commentsOpen) {
        if (!commentsOpen) {
            draft = ""
            replyTo = null
            commentError = false
        }
    }
    var menu by remember(post.id) { mutableStateOf(false) }
    // 正文超过三行才出现「更多」；展开后不再折叠。
    var textExpanded by remember(post.id) { mutableStateOf(false) }
    var textOverflows by remember(post.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.page)) {
        // 账号头：头像、名字、时间小字，自己的帖子右侧留更多操作。
        Row(
            Modifier.fillMaxWidth().padding(top = Space.xl, bottom = Space.lg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 谁发的就用谁的头像和昵称：我用自己的（「我的」页设置），角色用角色自己的。
            PortraitAvatar(graph, SizeTokens.avatarFeed, store = if (mine) graph.myAvatar else graph.portrait)
            Column(Modifier.weight(1f).padding(start = Space.lg)) {
                Text(
                    if (mine) myName else herName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (mine) "仅${herName}可见 · ${feedTime(post.at)}" else feedTime(post.at),
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink3,
                )
            }
            if (mine) {
                Box {
                    LilyIconButton(
                        icon = Icons.Outlined.MoreHoriz,
                        contentDescription = "更多",
                        onClick = { menu = true },
                        tone = IconButtonTone.GHOST,
                        iconSize = IconSize.md,
                    )
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.ui_auto_ad4ec5d79e), color = MaterialTheme.colorScheme.error) },
                            onClick = { menu = false; onDelete() },
                        )
                    }
                }
            }
        }
        // 先图后文（设计稿顺序）：图片整行 4:3，正文在图片下方。
        if (post.images.isNotEmpty()) {
            PostImages(post.images, onViewImage)
        }
        // 三行折叠只作用于正文，评论区不受影响；超过三行给一个「更多」。
        if (post.text.isNotBlank()) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Text(
                    // 正文不再重复昵称：昵称只在卡片头部出现一次。
                    post.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink,
                    maxLines = if (textExpanded) Int.MAX_VALUE else 3,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    onTextLayout = { if (!textExpanded) textOverflows = it.hasVisualOverflow },
                )
                if (textOverflows && !textExpanded) {
                    Text(
                        "更多",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink2,
                        modifier = Modifier
                            .pressClick(pressedScale = 0.96f) { textExpanded = true }
                            .padding(vertical = Space.xs),
                    )
                }
            }
        }
        // 操作行：点赞、评论、分享靠左，收藏靠右。点赞红、收藏金，数字跟在图标后面。
        Row(
            Modifier.fillMaxWidth().padding(top = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Space.xl),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 自己的动态和角色的动态都可以点赞，再点一次取消。
                FeedIconAction(
                    if (post.liked) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    if (post.liked) "取消点赞" else "点赞",
                    if (post.liked) palette.like else palette.ink2,
                    count = post.likes,
                    onClick = { onLike(post.id) },
                )
                FeedIconAction(
                    Icons.Outlined.ChatBubbleOutline,
                    "评论",
                    palette.ink2,
                    count = post.comments.size,
                    onClick = { onCommentsOpenChange(!commentsOpen) },
                )
                FeedIconAction(Icons.Outlined.Share, "发给$herName", palette.ink2, onClick = onShare)
                if (post.memoryIds.isNotEmpty()) {
                    FeedIconAction(
                        Icons.Outlined.AutoStories,
                        "记在记忆里",
                        palette.ink2,
                        count = post.memoryIds.size,
                        onClick = { onOpenMemory(post.memoryIds.first()) },
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            FeedIconAction(
                if (saved) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                if (saved) "取消收藏" else "收藏",
                if (saved) palette.gold else palette.ink2,
                onClick = onToggleSave,
            )
        }
        if (mine && post.likedByHer) {
            Text(
                "${herName}赞过",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink3,
                modifier = Modifier.padding(top = Space.xs),
            )
        }
        // 评论区：浅底区块，默认只露最近两条顶层评论，点评论图标看全部并输入；回复缩进挂在父评论下。
        val roots = post.comments.filter { root ->
            root.parentId == null || post.comments.none { it.id == root.parentId }
        }
        val shownRoots = if (commentsOpen) roots else roots.takeLast(2)
        if (shownRoots.isNotEmpty() || commentsOpen) {
            Column(
                Modifier.fillMaxWidth()
                    .padding(top = Space.lg)
                    .clip(RoundedCornerShape(Radius.md))
                    .background(palette.surface2)
                    .padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                shownRoots.forEach { root ->
                    FeedCommentRow(
                        comment = root,
                        parent = null,
                        replying = replyTo?.id == root.id,
                        onClick = { replyTo = root; onCommentsOpenChange(true) },
                    )
                    post.comments.filter { it.parentId == root.id }.forEach { reply ->
                        Box(
                            Modifier.padding(start = Space.lg)
                                .drawBehind {
                                    drawLine(
                                        color = palette.line2,
                                        start = Offset(0f, 0f),
                                        end = Offset(0f, size.height),
                                        strokeWidth = SizeTokens.hairline.toPx(),
                                    )
                                }
                                .padding(start = Space.lg),
                        ) {
                            FeedCommentRow(
                                comment = reply,
                                parent = root,
                                replying = replyTo?.id == reply.id,
                                onClick = { replyTo = reply; onCommentsOpenChange(true) },
                            )
                        }
                    }
                }
                if (commentsOpen) {
                    val target = replyTo
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Space.sm),
                        modifier = Modifier.padding(top = Space.xs)
                            .onGloballyPositioned { onComposerBounds(it.boundsInRoot()) },
                    ) {
                        PortraitAvatar(graph, SizeTokens.avatarSm, store = graph.myAvatar)
                        LilyTextField(
                            value = draft,
                            onValueChange = {
                                if (it.length <= 120) {
                                    draft = it
                                    commentError = false
                                }
                            },
                            enabled = !sendingComment,
                            placeholder = { Text(stringResource(R.string.ui_auto_4f721ff9d0), style = MaterialTheme.typography.bodySmall) },
                            // 回复态把 @对方 放进输入框，发送时用被点评论的顶层 id 作为父级。
                            prefix = if (target != null) {
                                { Text(stringResource(R.string.feed_at_user, target.who) + " ", style = MaterialTheme.typography.bodySmall, color = palette.ink2) }
                            } else {
                                null
                            },
                            singleLine = true,
                            // 输入框做成圆形药丸，和头像并排时不显得是表单。
                            shape = CircleShape,
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        if (target != null) {
                            LilyIconButton(
                                icon = Icons.Outlined.Close,
                                contentDescription = "取消回复",
                                onClick = { replyTo = null },
                                enabled = !sendingComment,
                                iconSize = IconSize.md,
                            )
                        }
                        LilyIconButton(
                            icon = Icons.AutoMirrored.Outlined.Send,
                            contentDescription = if (sendingComment) "发送中" else "发送",
                            onClick = {
                                sendingComment = true
                                commentError = false
                                onComment(draft.trim(), target?.let { it.parentId ?: it.id }) { saved ->
                                    sendingComment = false
                                    if (saved) {
                                        draft = ""
                                        replyTo = null
                                    } else {
                                        commentError = true
                                    }
                                }
                            },
                            tone = IconButtonTone.PRIMARY,
                            enabled = draft.isNotBlank() && !sendingComment,
                            iconSize = IconSize.md,
                        )
                    }
                    if (commentError) {
                        InlineError("没能保存评论，请重试。", Modifier.padding(top = Space.xs))
                    }
                }
            }
        }
        if (mine && !post.memoryChecked) {
            Text(
                "我在记着…",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink3,
                modifier = Modifier.padding(top = Space.sm),
            )
        }
    }
}

/**
 * 一条评论或一级回复：整行 32dp 热区，点它就回复这条。
 * 回复挂在父评论下面、缩进一级，并写明「回复 谁」。
 */
@Composable
internal fun FeedCommentRow(
    comment: FeedStore.Comment,
    parent: FeedStore.Comment?,
    replying: Boolean,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 32.dp)
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (replying) palette.accentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = Space.xs, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.ink)) { append(comment.who) }
                if (parent != null) {
                    withStyle(SpanStyle(color = palette.ink3)) { append(" 回复 ") }
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = palette.ink)) { append(parent.who) }
                }
                append(" ")
                append(comment.text)
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.ink,
        )
    }
}

/** 动态卡片上的小动作：图标 + 文案，最小热区 44。 */
@Composable
internal fun FeedAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier.heightIn(min = SizeTokens.touchTarget)
            .clip(RoundedCornerShape(Radius.sm))
            .clickable(onClick = onClick)
            .padding(end = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IconSize.lg))
        Text(label, Modifier.padding(start = Space.xs), style = MaterialTheme.typography.bodySmall, color = tint)
    }
}

/** 动态操作行里的单图标按钮：图标 20、可选计数，热区高 48。 */
@Composable
internal fun FeedIconAction(
    icon: ImageVector,
    label: String,
    tint: Color,
    count: Int = 0,
    onClick: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.heightIn(min = SizeTokens.touchTarget)
            .clip(RoundedCornerShape(Radius.sm))
            .pressClick(pressedScale = 0.94f, onClick = onClick)
            .padding(end = if (count > 0) Space.xs else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(IconSize.lg))
        if (count > 0) {
            Text(
                count.toString(),
                Modifier.padding(start = Space.xs),
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink3,
            )
        }
    }
}

/**
 * 单图 4:3 居中裁切；两张并排与九宫格仍用 1:1 居中裁切。
 * 点开看原图的行为不变。
 */
@Composable
internal fun PostImages(images: List<String>, onOpen: (String) -> Unit) {
    when {
        images.size == 1 -> FeedThumb(
            images.first(),
            Modifier.fillMaxWidth().aspectRatio(4f / 3f),
            onOpen,
            radius = Radius.md,
        )
        // 两张各占一半，按 1:1 居中裁。
        images.size == 2 -> Row(horizontalArrangement = Arrangement.spacedBy(Space.imageGap)) {
            images.forEach { path ->
                FeedThumb(path, Modifier.weight(1f).aspectRatio(1f), onOpen, radius = Radius.sm)
            }
        }
        else -> Column(verticalArrangement = Arrangement.spacedBy(Space.imageGap)) {
            images.chunked(3).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Space.imageGap)) {
                    row.forEach { path ->
                        FeedThumb(path, Modifier.weight(1f).aspectRatio(1f), onOpen, radius = Radius.sm)
                    }
                    repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
internal fun FeedThumb(
    path: String,
    modifier: Modifier,
    onOpen: (String) -> Unit,
    radius: androidx.compose.ui.unit.Dp = Radius.sm,
) {
    // 缩略图交给 Coil 按实际显示尺寸解码：九宫格不再把九张原图整张读进内存。
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsStateWithLifecycle()
    val failed = painterState is AsyncImagePainter.State.Error
    val palette = LocalLilyPalette.current
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .clip(shape)
            .background(palette.surface2)
            // 大图只压 0.985，按下去有回应但不晃眼。
            .pressClick(pressedScale = 0.985f) { onOpen(path) },
        contentAlignment = Alignment.Center,
    ) {
        if (failed) {
            Icon(Icons.Outlined.Image, contentDescription = null, tint = palette.ink2)
        } else {
            Image(
                painter,
                contentDescription = "动态图片",
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 发布态：底部弹层，文字 + 最多 9 图；相册选择后先留在内存，发布时才落盘。 */
