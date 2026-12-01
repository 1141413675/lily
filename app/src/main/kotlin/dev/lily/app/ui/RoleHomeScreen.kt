package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImagePainter
import coil3.compose.rememberAsyncImagePainter
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.feed.FeedStore
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.PersonaSettings
import java.io.File

/**
 * 角色主页：她的空间，不是表单。
 *
 * 展示态只有文字和最多四枚铅笔：头部（基本资料）、简介、关于她、生活。
 * 点铅笔在主页上弹半屏，保存后原地更新，不跳页；动态与照片保持只读。
 */
@Composable
internal fun RoleHomeScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
    onOpenChat: () -> Unit = {},
) {
    val palette = LocalLilyPalette.current
    val conversation = remember(conversationId) { graph.conversation(conversationId) }
    val isPrimary = conversationId == AgentDirectory.PRIMARY_ID
    val settings by (conversation?.effectiveSettings ?: graph.settings.settings)
        .collectAsStateWithLifecycle()
    val profile = settings.persona
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    // 主页也让人看到关系走到哪一步；只读，改关系仍在「陪伴与回忆 → 关系」里。
    val relationship = conversation?.relationship?.state?.collectAsStateWithLifecycle()?.value
    val photos = remember(conversation) {
        conversation?.photos?.list().orEmpty()
    }

    // 动态目前是全局的一条流（主角色的）；这里只取她发的那些。
    val herPosts = remember(posts) { posts.filter { it.author == FeedStore.AUTHOR_HER } }

    var tab by remember { mutableStateOf(if (isPrimary) HomeTab.POSTS else HomeTab.PROFILE) }
    var memoryCount by remember { mutableStateOf(0) }
    LaunchedEffect(conversationId) {
        memoryCount = runCatching {
            graph.conversation(conversationId)?.memory?.list()?.size ?: 0
        }.getOrDefault(0)
    }
    var viewingPhoto by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<HomeEditSheet?>(null) }

    // 小屏把头部收一档，避免三个数字和标签条被挤到屏幕外。
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp <= 640
    val avatarSize = if (compact) 72.dp else 88.dp
    val haloSize = if (compact) 124.dp else 148.dp

    val name = profile.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    val secondLine = buildList {
        add(profile.gender.label)
        profile.ageAt()?.let { add("$it 岁") }
        profile.hometown.trim().takeIf { it.isNotEmpty() }?.let(::add)
    }.joinToString(" · ")

    // 内容区不自带滚动：下面三个标签页里有两个是 LazyList，
    // 套在 verticalScroll 里会拿到无限高度约束——Compose 直接崩。
    SettingsSubpage(
        title = "主页",
        onBack = onBack,
        scroll = false,
        action = {
            IconButton(onClick = { sheet = HomeEditSheet.BASIC }, modifier = Modifier.size(SizeTokens.touchTarget)) {
                Icon(
                    Icons.Outlined.Edit,
                    contentDescription = "编辑基本资料",
                    tint = palette.ink3,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        },
    ) {
        // ── 头部：淡光环 + 头像 + 名字 + 三个数字 ──
        Column(
            Modifier.fillMaxWidth().padding(vertical = Space.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(haloSize), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(haloSize).clip(CircleShape)
                        .background(palette.accent.copy(alpha = 0.08f))
                        .border(1.5.dp, palette.accent.copy(alpha = 0.18f), CircleShape),
                )
                PortraitAvatar(graph, avatarSize, store = conversation?.portrait ?: graph.portrait)
            }
            Spacer(Modifier.height(Space.md))
            Text(
                name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
            )
            if (secondLine.isNotEmpty()) {
                Spacer(Modifier.height(Space.xs))
                Text(
                    secondLine,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                )
            }
            relationship?.let { relation ->
                Spacer(Modifier.height(Space.xs))
                Text(
                    buildString {
                        append("相识 ")
                        append(relation.daysKnown(java.time.LocalDate.now()))
                        append(" 天 · ")
                        append(dev.lily.app.relationship.RelationshipTiers.name(relation.tier))
                        append(" · ")
                        append(relation.interactions)
                        append(" 次说话")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }
            // 只在双方时区不同时出现：她那边现在几点。
            dev.lily.app.life.CharacterTime.clockLine(settings.life)?.let { clock ->
                Text(
                    clock,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }
            Spacer(Modifier.height(Space.lg))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                // 非主角色没有自己的动态流，隐藏动态数字，避免把主角色的动态当成她的。
                if (isPrimary) HomeStat(herPosts.size.toString(), stringResource(R.string.home_stat_posts))
                HomeStat(photos.size.toString(), stringResource(R.string.home_stat_photos))
                HomeStat(memoryCount.toString(), stringResource(R.string.home_stat_memories))
            }
        }

        HomeTabBar(
            current = tab,
            showPosts = isPrimary,
            onPick = { tab = it },
        )

        when (tab) {
            HomeTab.POSTS -> if (isPrimary) {
                HomePosts(herPosts, name, Modifier.weight(1f))
            } else {
                HomeProfileBlocks(profile, onEdit = { sheet = it }, modifier = Modifier.weight(1f))
            }
            HomeTab.PHOTOS -> HomePhotos(photos, onOpen = { viewingPhoto = it }, modifier = Modifier.weight(1f))
            HomeTab.PROFILE -> HomeProfileBlocks(profile, onEdit = { sheet = it }, modifier = Modifier.weight(1f))
        }
    }

    sheet?.let { target ->
        PersonaEditSheet(
            target = target,
            persona = profile,
            graph = graph,
            portraitStore = conversation?.portrait ?: graph.portrait,
            onDismiss = { sheet = null },
            onSave = { next ->
                val ok = conversation?.saveSettings(settings.copy(persona = next)) ?: false
                if (ok) sheet = null
                ok
            },
        )
    }

    viewingPhoto?.let { path ->
        HomePhotoViewer(path, onBack = { viewingPhoto = null })
    }
}

private enum class HomeTab { POSTS, PHOTOS, PROFILE }

/** 顶部的三个数字。 */
@Composable
private fun HomeStat(value: String, label: String) {
    val palette = LocalLilyPalette.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.SemiBold,
            color = palette.ink,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = palette.ink2,
        )
    }
}

/** 标签条：选中靠 2dp 下划线表达，不用整条底色。 */
@Composable
private fun HomeTabBar(current: HomeTab, showPosts: Boolean, onPick: (HomeTab) -> Unit) {
    val palette = LocalLilyPalette.current
    val tabs = HomeTab.entries.filter { showPosts || it != HomeTab.POSTS }
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.page)) {
        tabs.forEach { tab ->
            val selected = tab == current
            Box(
                Modifier.weight(1f).height(SizeTokens.touchTarget)
                    .clickable { onPick(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier.width(IntrinsicSize.Min),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = stringResource(
                            when (tab) {
                                HomeTab.POSTS -> R.string.home_tab_posts
                                HomeTab.PHOTOS -> R.string.home_tab_photos
                                HomeTab.PROFILE -> R.string.home_tab_profile
                            },
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) palette.ink else palette.ink2,
                    )
                    Spacer(Modifier.height(Space.xs))
                    Box(
                        Modifier.fillMaxWidth().height(2.dp)
                            .background(if (selected) palette.accent else Color.Transparent),
                    )
                }
            }
        }
    }
}

/** 资料标签：简介 / 关于她 / 生活三块，每块一枚铅笔。 */
@Composable
private fun HomeProfileBlocks(
    profile: PersonaSettings,
    onEdit: (HomeEditSheet) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    Column(
        modifier.fillMaxWidth()
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(horizontal = Space.page, vertical = Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.block),
    ) {
        HomeSection(title = "简介", onEdit = { onEdit(HomeEditSheet.BIO) }) {
            if (profile.bio.isBlank()) {
                Text("还没写", style = MaterialTheme.typography.bodyLarge, color = palette.ink3)
            } else {
                Text(
                    profile.bio,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        HomeSection(title = "关于她", onEdit = { onEdit(HomeEditSheet.ABOUT) }) {
            val rows = listOf(
                "外貌" to profile.appearance,
                "性格" to profile.personality,
                "说话" to profile.speechStyle,
                "背景" to profile.background,
            ).filter { it.second.isNotBlank() }
            if (rows.isEmpty()) {
                Text("还没写", style = MaterialTheme.typography.bodyLarge, color = palette.ink3)
            } else {
                rows.forEach { (label, value) -> HomeFieldRow(label, value) }
            }
        }

        HomeSection(title = "生活", onEdit = { onEdit(HomeEditSheet.LIFE) }) {
            val rows = listOf(
                "学历" to profile.education,
                "感情" to profile.relationshipStatus,
                "生活" to profile.lifestyle,
            ).filter { it.second.isNotBlank() }
            if (rows.isEmpty()) {
                Text("还没写", style = MaterialTheme.typography.bodyLarge, color = palette.ink3)
            } else {
                rows.forEach { (label, value) -> HomeFieldRow(label, value) }
            }
        }
    }
}

@Composable
private fun HomeSection(
    title: String,
    onEdit: () -> Unit,
    content: @Composable () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        // 整行可点：只把点击押在 20dp 的铅笔上，手指稍微偏一点就没反应。
        Row(
            Modifier.fillMaxWidth().heightIn(min = SizeTokens.touchTarget)
                .clickable(onClick = onEdit),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
                modifier = Modifier.weight(1f),
            )
            Box(Modifier.size(SizeTokens.touchTarget), contentAlignment = Alignment.Center) {
                Icon(
                    Icons.Outlined.Edit,
                    contentDescription = "编辑$title",
                    tint = palette.ink3,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        }
        // 展示的文字本身也接住点击，点内容一样能进编辑；不新增可见按钮。
        Column(
            Modifier.fillMaxWidth().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onEdit,
            ),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            content()
        }
    }
}

@Composable
private fun HomeFieldRow(label: String, value: String) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = SizeTokens.rowSingle),
        horizontalArrangement = Arrangement.spacedBy(Space.lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
            modifier = Modifier.width(56.dp),
        )
        Text(
            value,
            style = MaterialTheme.typography.bodyLarge,
            color = palette.ink,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 动态列表：只读浏览。 */
@Composable
private fun HomePosts(posts: List<FeedStore.Post>, herName: String, modifier: Modifier = Modifier) {
    if (posts.isEmpty()) {
        HomeEmpty(stringResource(R.string.home_posts_empty))
        return
    }
    LazyColumn(
        modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            horizontal = Space.page,
            vertical = Space.md,
        ),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        items(posts, key = { it.id }) { post ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(Radius.lg))
                    .background(LocalLilyPalette.current.surfaceLow)
                    .padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text(
                    post.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = LocalLilyPalette.current.ink,
                )
                if (post.images.isNotEmpty()) {
                    HomePostImages(post.images)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Text(
                        stringResource(R.string.home_post_likes, post.likes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalLilyPalette.current.ink2,
                    )
                    if (post.comments.isNotEmpty()) {
                        Text(
                            stringResource(R.string.home_post_comments, post.comments.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = LocalLilyPalette.current.ink2,
                        )
                    }
                }
            }
        }
    }
}

/** 动态里的图片：一张大图或多张横排。 */
@Composable
private fun HomePostImages(images: List<String>) {
    if (images.size == 1) {
        HomeThumb(images.first(), Modifier.fillMaxWidth().aspectRatio(4f / 3f))
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            images.take(3).forEach { path ->
                HomeThumb(path, Modifier.weight(1f).aspectRatio(1f))
            }
        }
    }
}

/** 照片墙：三列网格。 */
@Composable
private fun HomePhotos(photos: List<String>, onOpen: (String) -> Unit, modifier: Modifier = Modifier) {
    if (photos.isEmpty()) {
        HomeEmpty(stringResource(R.string.home_photos_empty))
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier.fillMaxWidth(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items(photos, key = { it }) { path ->
            HomeThumb(path, Modifier.fillMaxWidth().aspectRatio(1f), onClick = { onOpen(path) })
        }
    }
}

/** 主页里的一张图。 */
@Composable
private fun HomeThumb(path: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    // 缩略图只为几十 dp 的格子服务，交给 Coil 按显示尺寸解码，不读整张原图。
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsStateWithLifecycle()
    Box(
        modifier
            .clip(RoundedCornerShape(4.dp))
            .background(LocalLilyPalette.current.surface2)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        if (painterState !is AsyncImagePainter.State.Error) {
            androidx.compose.foundation.Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 主页的空态。 */
@Composable
private fun HomeEmpty(text: String) {
    LilyEmptyState(text, Modifier.fillMaxWidth().padding(vertical = Space.block))
}

/** 点开一张照片看大图。 */
@Composable
private fun HomePhotoViewer(path: String, onBack: () -> Unit) {
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsStateWithLifecycle()
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.92f))
            .clickable(onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        if (painterState !is AsyncImagePainter.State.Error) {
            androidx.compose.foundation.Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
