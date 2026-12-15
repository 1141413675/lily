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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FeedEditor(
    onCancel: () -> Unit,
    onPublish: (String, List<Uri>, (FeedViewModel.PublishResult) -> Unit) -> Unit,
    onSaved: () -> Unit,
) {
    val context = LocalContext.current
    val palette = LocalLilyPalette.current
    var text by rememberSaveable { mutableStateOf("") }
    val uris = remember { mutableStateListOf<Uri>() }
    var publishing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { picked ->
        picked.take(FeedStore.MAX_IMAGES - uris.size).forEach { uris += it }
    }
    val publish: () -> Unit = {
        publishing = true
        error = null
        onPublish(text, uris.toList()) { result ->
            publishing = false
            when (result) {
                FeedViewModel.PublishResult.SAVED -> onSaved()
                FeedViewModel.PublishResult.ATTACHMENT_FAILED -> {
                    error = "有照片无法读取，请移除或重新选择后再发布。"
                }
                FeedViewModel.PublishResult.STORE_FAILED -> {
                    error = "没能保存动态，内容仍在编辑器里。请重试。"
                }
                FeedViewModel.PublishResult.EMPTY -> {
                    error = "写点什么或选张照片再发。"
                }
            }
        }
    }
    BackHandler { if (!publishing) onCancel() }
    LilyModalSheet(
        onDismissRequest = { if (!publishing) onCancel() },
        containerColor = palette.surface,
        contentColor = palette.ink,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding()
                .padding(start = Space.page, end = Space.page, top = Space.lg, bottom = Space.page)
                .verticalScroll(rememberScrollState()),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "发一条动态",
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                LilyIconButton(
                    icon = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = if (publishing) "发布中" else "发布",
                    onClick = publish,
                    tone = IconButtonTone.PRIMARY,
                    enabled = (text.isNotBlank() || uris.isNotEmpty()) && !publishing,
                    iconSize = IconSize.md,
                )
            }
            BasicTextField(
                value = text,
                onValueChange = { if (it.length <= 500) text = it },
                enabled = !publishing,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = palette.ink),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(palette.accent),
                modifier = Modifier.fillMaxWidth().padding(top = Space.lg)
                    .clip(RoundedCornerShape(Radius.md))
                    .background(palette.surface2)
                    .heightIn(min = 96.dp)
                    .padding(Space.lg),
                decorationBox = { inner ->
                    Box {
                        if (text.isEmpty()) {
                            Text(stringResource(R.string.ui_auto_cdbc01bb02), style = MaterialTheme.typography.bodyLarge, color = palette.ink3)
                        }
                        inner()
                    }
                },
            )
            error?.let { InlineError(it, Modifier.padding(top = Space.sm)) }
            Column(
                Modifier.padding(top = Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                // 图片和「添加」共用 72dp 方格，最多 9 张，一行 4 个。
                val cells: List<Uri?> = uris.toList() +
                    if (uris.size < FeedStore.MAX_IMAGES) listOf(null) else emptyList()
                cells.chunked(4).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        row.forEach { uri ->
                            if (uri == null) {
                                Box(
                                    Modifier.size(72.dp)
                                        .clip(RoundedCornerShape(Radius.sm))
                                        .dashedBorder(palette.line2, radius = Radius.sm)
                                        .clickable(enabled = !publishing) { picker.launch("image/*") },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        Icons.Outlined.Add,
                                        contentDescription = "添加图片",
                                        modifier = Modifier.size(IconSize.lg),
                                        tint = palette.ink3,
                                    )
                                }
                            } else {
                                Box(Modifier.size(72.dp).clip(RoundedCornerShape(Radius.sm))) {
                                    UriThumb(uri, Modifier.fillMaxSize())
                                    Box(
                                        Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp)
                                            .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                                            .clickable(enabled = !publishing) { uris.remove(uri) },
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            Icons.Outlined.Close,
                                            contentDescription = "移除图片",
                                            modifier = Modifier.size(IconSize.sm),
                                            tint = Color.White,
                                        )
                                    }
                                }
                            }
                        }
                        repeat(4 - row.size) { Spacer(Modifier.width(72.dp)) }
                    }
                }
            }
            Spacer(Modifier.height(Space.xl))
        }
    }
}

/** 本机收藏页：只读快照，可逐条取消；不向角色发消息、不进记忆。 */
@Composable
internal fun SavedPostsScreen(
    items: List<dev.lily.app.feed.SavedPostsStore.Saved>,
    onBack: () -> Unit,
    onRemove: (String) -> Unit,
    onOpenImage: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    BackHandler(onBack = onBack)
    Surface(color = palette.bg, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            LilyTopBar(title = "收藏", onBack = onBack)
            if (items.isEmpty()) {
                LilyEmptyState(
                    text = "还没有收藏。",
                    detail = "动态里点「收藏」，只存在这台手机上，也不会通知对方。",
                    icon = Icons.Outlined.BookmarkBorder,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(
                        start = Space.page,
                        end = Space.page,
                        top = Space.xl,
                        bottom = SizeTokens.navHeight + 56.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(Space.group),
                ) {
                    items(items, key = { it.id }) { item ->
                        Column(Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    if (item.author == FeedStore.AUTHOR_ME) "你" else item.authorName,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink3,
                                )
                                Text(
                                    "  ·  ${feedTime(item.at)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.ink3,
                                )
                                Spacer(Modifier.weight(1f))
                                FeedAction(Icons.Filled.Bookmark, "取消收藏", palette.gold) { onRemove(item.id) }
                            }
                            if (item.text.isNotBlank()) {
                                Text(
                                    item.text,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = palette.ink,
                                    maxLines = 8,
                                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = Space.sm),
                                )
                            }
                            if (item.images.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().padding(top = Space.lg),
                                    horizontalArrangement = Arrangement.spacedBy(Space.imageGap),
                                ) {
                                    item.images.take(3).forEach { path ->
                                        FeedThumb(path, Modifier.size(96.dp), onOpenImage)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun UriThumb(uri: Uri, modifier: Modifier) {
    // 相册缩略图走 Coil，content:// 也能按显示尺寸解码。
    SubcomposeAsyncImage(
        model = uri,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
        loading = {},
        error = {},
    )
}

@Composable
internal fun FeedImageViewer(path: String, onClose: () -> Unit) {
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsStateWithLifecycle()
    BackHandler(onBack = onClose)
    Box(
        Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.96f)).clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        if (painterState is AsyncImagePainter.State.Error) {
            Text(stringResource(R.string.ui_auto_0a7d88a554), style = MaterialTheme.typography.bodyMedium, color = Color.White)
        } else {
            Image(painter, contentDescription = "大图", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        }
        Text(
            "关闭",
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
            modifier = Modifier.align(Alignment.TopEnd).padding(Space.xl).clickable(onClick = onClose),
        )
    }
}

/** 虚线边框（Compose 没有现成 dashed border）。 */
private fun Modifier.dashedBorder(
    color: Color,
    width: androidx.compose.ui.unit.Dp = 1.dp,
    radius: androidx.compose.ui.unit.Dp = Radius.lg,
): Modifier = drawBehind {
    drawRoundRect(
        color = color,
        cornerRadius = CornerRadius(radius.toPx()),
        style = Stroke(
            width = width.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()), 0f),
        ),
    )
}

/** 今天的动态只显示时分，往前的带上日期。 */
