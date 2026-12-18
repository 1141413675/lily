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

/**
 * 动态页：两个人各自发，按时间倒序。
 * 用户动态发布后自动抽记忆；看不看、赞不赞、评不评，由角色在对话里自己决定。
 * 卡片上显示「已记入记忆 · N 条」，可跳去记忆。
 */
class FeedViewModel(private val graph: AppGraph, private val context: Context) : ViewModel() {

    enum class PublishResult { SAVED, ATTACHMENT_FAILED, STORE_FAILED, EMPTY }

    fun extractPending() = graph.feedMemory.extractPending()

    fun retryLoad(onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            onComplete(withContext(Dispatchers.IO) { graph.feedStore.retryLoad() })
        }
    }

    fun toggleLike(id: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            onComplete(withContext(Dispatchers.IO) { graph.feedStore.toggleLike(id) })
        }
    }

    fun delete(id: String, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            onComplete(withContext(Dispatchers.IO) { graph.feedStore.delete(id) })
        }
    }

    /** 发布事务交给 [FeedPublisher]：复制附件、落库、失败清理都在那里，这里只映射结果。 */
    fun publish(text: String, uris: List<Uri>, onComplete: (PublishResult) -> Unit) {
        viewModelScope.launch {
            val publisher = graph.feedPublisher
            val result = withContext(Dispatchers.IO) {
                publisher.publishMine(text, uris.map { UriAttachmentSource(context, it) })
            }
            onComplete(
                when (result) {
                    is FeedPublisher.Result.Saved -> PublishResult.SAVED
                    FeedPublisher.Result.AttachmentFailed -> PublishResult.ATTACHMENT_FAILED
                    FeedPublisher.Result.StoreFailed -> PublishResult.STORE_FAILED
                    FeedPublisher.Result.Empty -> PublishResult.EMPTY
                },
            )
        }
    }

    /** 评论落库；角色看不看、回不回，由回音在对话里自己决定，系统只把这条动态告诉回音。 */
    fun comment(post: FeedStore.Post, text: String, parentId: String?, onComplete: (Boolean) -> Unit) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) {
                graph.commentOnFeed(post.id, text, parentId)
            }
            onComplete(updated != null)
        }
    }

    /** 确认收件人后，把动态以帖子卡片发进聊天；模型只收到对应的文字上下文。 */
    fun shareToHer(post: FeedStore.Post, authorName: String): AgentSession.Submit {
        val mine = post.author == FeedStore.AUTHOR_ME
        val body = post.text.trim().ifBlank {
            if (post.images.isNotEmpty()) "一组照片" else "一条动态"
        }
        val imageContext = if (post.images.isEmpty()) "" else "（动态里有 ${post.images.size} 张图片）"
        return graph.session.submit(
            "我分享了${authorName}的一条动态给你：$body$imageContext",
            display = { id ->
                ChatItem.UserFeedShare(
                    id = id,
                    postId = post.id,
                    authorName = authorName,
                    authorIsMe = mine,
                    text = post.text.trim(),
                    images = post.images,
                    at = post.at,
                )
            },
        )
    }

    /** 「收藏」：只落本机收藏文件，不通知角色、不进记忆。 */
    fun toggleSaved(post: FeedStore.Post, herName: String) = graph.savedPosts.toggle(post, herName)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(
    graph: AppGraph,
    focusPostId: String? = null,
    onFocusConsumed: () -> Unit = {},
    onEditingChange: (Boolean) -> Unit = {},
    onOpenMemory: (String) -> Unit = {},
    onOpenChat: () -> Unit = {},
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val vm = viewModel { FeedViewModel(graph, context.applicationContext) }
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val loadFailed by graph.feedStore.loadFailed.collectAsStateWithLifecycle()
    val herProfile by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val profile by graph.myProfile.state.collectAsStateWithLifecycle()
    val saved by graph.savedPosts.items.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    val herName = herProfile.persona.nameOr(stringResource(R.string.app_name))
    val myName = profile.nickname.trim().ifBlank { "你" }
    var composing by remember { mutableStateOf(false) }
    var savedOpen by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<FeedStore.Post?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf(false) }
    var sharing by remember { mutableStateOf<FeedStore.Post?>(null) }
    var shareError by remember { mutableStateOf<String?>(null) }
    var feedError by remember { mutableStateOf<String?>(null) }
    var retryingLoad by remember { mutableStateOf(false) }
    // 评论输入由页面统一管理，点输入区以外（包括另一条动态）就取消这次未发送的评论。
    var commentingPostId by remember { mutableStateOf<String?>(null) }
    var commentComposerBounds by remember { mutableStateOf<Rect?>(null) }
    var feedOriginInRoot by remember { mutableStateOf(Offset.Zero) }
    val listState = rememberLazyListState()
    val refreshState = rememberPullToRefreshState()
    val refreshScope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    // 已经出现过、已经播过淡入的帖子 id。跟着页面状态一起保存：切走再回来不重播卡片淡入，
    // 只保留页面级转场那一次；之后真正新增的帖子 id 不在集合里，仍会正常淡入。
    var seenPostIds by rememberSaveable(
        stateSaver = listSaver<Set<String>, String>(
            save = { it.toList() },
            restore = { it.toSet() },
        ),
    ) { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(posts) {
        val ids = posts.mapTo(seenPostIds.toMutableSet()) { it.id }
        if (ids != seenPostIds) seenPostIds = ids
    }
    // 动态都是本机的，没有远端可拉。下拉做的是真实的事：补做还没跑完的记忆抽取；
    // 320ms 只是让手势有落点，避免指示器一闪而过。
    val refresh: () -> Unit = {
        if (!refreshing) {
            refreshing = true
            refreshScope.launch {
                vm.extractPending()
                delay(320)
                refreshing = false
            }
        }
    }

    LaunchedEffect(loadFailed) {
        if (!loadFailed) {
            vm.extractPending()
        }
    }
    // 编辑态与收藏页都铺满内容区并把底栏收起；离开页面时恢复。
    LaunchedEffect(composing, savedOpen) { onEditingChange(composing || savedOpen) }
    DisposableEffect(Unit) { onDispose { onEditingChange(false) } }
    LaunchedEffect(focusPostId, posts.size) {
        if (focusPostId == null) return@LaunchedEffect
        val index = posts.indexOfFirst { it.id == focusPostId }
        if (index >= 0) listState.animateScrollToItem(index)
        onFocusConsumed()
    }

    Box(
        Modifier.fillMaxSize()
            .background(palette.bg)
            .onGloballyPositioned { feedOriginInRoot = it.boundsInRoot().topLeft }
            .pointerInput(commentingPostId, commentComposerBounds, feedOriginInRoot) {
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    val active = commentingPostId
                    if (active != null) {
                        val point = feedOriginInRoot + down.position
                        if (commentComposerBounds?.contains(point) != true) {
                            commentingPostId = null
                            commentComposerBounds = null
                            focusManager.clearFocus()
                            keyboard?.hide()
                        }
                    }
                }
            },
    ) {
        Column(Modifier.fillMaxSize()) {
            // 一级页用大标题（display 28）：和二级页的 22 拉开层级。
            LilyPageHeader(
                title = "动态",
                onBack = onBack,
                action = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LilyIconButton(
                            icon = Icons.Outlined.PhotoCamera,
                            contentDescription = "发布动态",
                            onClick = { composing = true },
                            tone = IconButtonTone.GHOST,
                            enabled = !loadFailed,
                        )
                        LilyIconButton(
                            icon = Icons.Outlined.BookmarkBorder,
                            contentDescription = "收藏",
                            onClick = { savedOpen = true },
                            tone = IconButtonTone.GHOST,
                        )
                    }
                },
            )
            feedError?.let { InlineError(it, Modifier.padding(horizontal = Space.page, vertical = Space.sm)) }
            if (loadFailed) {
                LilyErrorState(
                    text = "暂时读不到动态记录。",
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.xxl),
                    onRetry = {
                        if (!retryingLoad) {
                            retryingLoad = true
                            vm.retryLoad { retryingLoad = false }
                        }
                    },
                )
            } else if (posts.isEmpty()) {
                LilyEmptyState(
                    text = "这里还没有动态。",
                    detail = "发一条，或者等${herName}先发。",
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = Space.page, vertical = Space.xxl),
                    icon = Icons.Outlined.AutoStories,
                    actionLabel = "发一条",
                    onAction = { composing = true },
                )
            } else {
                PullToRefreshBox(
                    isRefreshing = refreshing,
                    onRefresh = refresh,
                    state = refreshState,
                    modifier = Modifier.fillMaxSize(),
                    indicator = {
                        // 单色主色指示器：不用 M3 默认的胶囊底，避免在纯白/纯黑底上多出一块灰。
                        PullToRefreshDefaults.Indicator(
                            state = refreshState,
                            isRefreshing = refreshing,
                            modifier = Modifier.align(Alignment.TopCenter),
                            containerColor = palette.surface,
                            color = palette.accent,
                        )
                    },
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        // 底栏是浮层，内容要滚到它上面为止：留出整条导航高度，最后一条动态才不会被压住。
                        contentPadding = PaddingValues(top = Space.sm, bottom = SizeTokens.navHeight + 56.dp),
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        itemsIndexed(posts, key = { _, post -> post.id }) { index, post ->
                            FeedAppear(animate = post.id !in seenPostIds) {
                                FeedPostCard(
                                    graph = graph,
                                    post = post,
                                    herName = herName,
                                    myName = myName,
                                    saved = saved.any { it.id == post.id },
                                    onLike = { id ->
                                        vm.toggleLike(id) { ok ->
                                            feedError = if (ok) null else "没能保存点赞，请重试。"
                                        }
                                    },
                                    commentsOpen = commentingPostId == post.id,
                                    onCommentsOpenChange = { open ->
                                        commentingPostId = if (open) post.id else null
                                        if (!open) {
                                            commentComposerBounds = null
                                            focusManager.clearFocus()
                                            keyboard?.hide()
                                        }
                                    },
                                    onComposerBounds = { commentComposerBounds = it },
                                    onComment = { text, parentId, complete -> vm.comment(post, text, parentId, complete) },
                                    onShare = { shareError = null; sharing = post },
                                    onToggleSave = { vm.toggleSaved(post, herName) },
                                    onDelete = { deleteError = false; pendingDelete = post },
                                    onOpenMemory = onOpenMemory,
                                    onViewImage = { viewing = it },
                                )
                            }
                            // 帖子是长内容流，边界是功能性的：块间距 21 + 一条 1dp 细线，
                            // 只在两条动态之间出现；卡片内部不再画线，也不加卡片外框。
                            if (index < posts.lastIndex) {
                                Column(Modifier.fillMaxWidth()) {
                                    Spacer(Modifier.height(Space.xl))
                                    HorizontalDivider(thickness = SizeTokens.hairline, color = palette.line)
                                    Spacer(Modifier.height(Space.xl))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (composing) {
            FeedEditor(
                onCancel = { composing = false },
                onPublish = vm::publish,
                onSaved = { composing = false },
            )
        }
        if (savedOpen) {
            SavedPostsScreen(
                items = saved,
                onBack = { savedOpen = false },
                onRemove = graph.savedPosts::remove,
                onOpenImage = { viewing = it },
            )
        }
        sharing?.let { post ->
            val authorName = if (post.author == FeedStore.AUTHOR_ME) myName else herName
            FeedShareSheet(
                graph = graph,
                post = post,
                herName = herName,
                error = shareError,
                onDismiss = { sharing = null },
                onSend = {
                    when (vm.shareToHer(post, authorName)) {
                        AgentSession.Submit.Busy -> shareError = "聊天正在处理上一条消息，请稍后再试。"
                        AgentSession.Submit.Empty -> shareError = "没有可分享的内容。"
                        else -> {
                            sharing = null
                            onOpenChat()
                        }
                    }
                },
            )
        }
        viewing?.let { path ->
            FeedImageViewer(path) { viewing = null }
        }
        pendingDelete?.let { post ->
            ConfirmDangerDialog(
                title = "删掉这条？",
                text = "删掉以后就看不到了。已经记下的事还在。",
                confirmLabel = if (deleting) "删除中…" else "删除",
                confirmEnabled = !deleting,
                dismissOnConfirm = false,
                error = if (deleteError) "没能删除这条动态，请重试。" else null,
                onConfirm = {
                    deleting = true
                    deleteError = false
                    vm.delete(post.id) { ok ->
                        deleting = false
                        if (ok) pendingDelete = null else deleteError = true
                    }
                },
                onDismiss = { if (!deleting) pendingDelete = null },
            )
        }
    }
}

/** 分享前先选收件人；目前只有角色，选中后才允许发送。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedShareSheet(
    graph: AppGraph,
    post: FeedStore.Post,
    herName: String,
    error: String?,
    onDismiss: () -> Unit,
    onSend: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    var selected by remember(post.id) { mutableStateOf(true) }
    LilyModalSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(start = Space.page, end = Space.page, top = Space.lg, bottom = Space.page),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "分享给",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                LilyIconButton(
                    icon = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "发送",
                    onClick = onSend,
                    tone = IconButtonTone.PRIMARY,
                    enabled = selected,
                    iconSize = IconSize.md,
                )
            }
            // 选人：头像网格里可以多选；现在只有角色一个收件人，选中后加墨色环和勾选角标。
            Row(
                Modifier.fillMaxWidth().padding(top = Space.lg),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.width(SizeTokens.avatarProfile + Space.sm)
                        .clip(RoundedCornerShape(Radius.md))
                        .clickable { selected = !selected }
                        .padding(vertical = Space.xs),
                ) {
                    Box {
                        PortraitAvatar(graph, SizeTokens.avatarProfile)
                        if (selected) {
                            Box(Modifier.matchParentSize().border(2.dp, palette.accent, CircleShape))
                            Box(
                                Modifier.align(Alignment.BottomEnd).size(22.dp)
                                    .clip(CircleShape).background(palette.accent),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = palette.accentInk,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    }
                    Text(
                        herName,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = Space.xs),
                    )
                }
            }
            error?.let { InlineError(it, Modifier.padding(top = Space.sm)) }
        }
    }
}

/**
 * 列表项首次出现时轻轻淡入。
 * 只做 180ms 透明度，不再叠位移：页面转场已经有一次上移，两者相加会变成双重动画。
 *
 * [animate] 只在这一项第一次组合时生效（记住首次值）：同一页面存活期间后续状态变化不会打断动画；
 * 从别的标签返回时 animate=false，直接显示，避免整页卡片重播淡入被当成刷新。
 */
@Composable
private fun FeedAppear(animate: Boolean, content: @Composable () -> Unit) {
    val play = remember { animate }
    if (!play) {
        content()
        return
    }
    // 用 graphicsLayer 做透明度，而不是 AnimatedVisibility：后者的布局会让
    // 列表在首帧重新锚定，整屏内容先下沉再弹回，看起来像下拉刷新。
    val appearAlpha = remember { Animatable(0f) }
    val spec = enterTween()
    LaunchedEffect(Unit) { appearAlpha.animateTo(1f, spec) }
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer { alpha = appearAlpha.value },
    ) { content() }
}

internal fun feedTime(at: Long): String {
    val zoned = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val today = zoned.toLocalDate() == LocalDate.now()
    val pattern = if (today) "'今天' HH:mm" else "MM-dd HH:mm"
    return zoned.format(DateTimeFormatter.ofPattern(pattern))
}
