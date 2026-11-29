package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.feed.FeedStore
import dev.lily.app.persona.AgentDirectory
import java.io.File

/**
 * 角色主页：像社交软件的个人页那样，一眼看完她是谁。
 *
 * 三块：
 * - **动态**：她发过的动态（只读浏览，互动在动态页里做）；
 * - **照片**：聊天里出现过的照片，三列网格；
 * - **资料**：人设、性格、说话方式这些。
 *
 * 顶部按惯例给头像、名字和三个数字——先让人知道「这是谁、有多少东西」，
 * 再往下翻内容。
 */
@Composable
internal fun RoleHomeScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
    onOpenChat: () -> Unit = {},
) {
    val palette = LocalLilyPalette.current
    val isPrimary = conversationId == AgentDirectory.PRIMARY_ID
    val primary by graph.agentDirectory.primary.collectAsStateWithLifecycle()
    val agents by graph.agentDirectory.agents.collectAsStateWithLifecycle()
    val profile = if (isPrimary) {
        graph.settings.current.persona
    } else {
        agents.firstOrNull { it.id == conversationId }?.persona
            ?: graph.settings.current.persona
    }
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val photos = remember(conversationId) {
        graph.conversation(conversationId)?.photos?.list().orEmpty()
    }

    // 动态目前是全局的一条流（主角色的）；这里只取她发的那些。
    val herPosts = remember(posts) { posts.filter { it.author == FeedStore.AUTHOR_HER } }

    var tab by remember { mutableStateOf(HomeTab.POSTS) }
    // 记忆条数要读存储，用状态接住。
    var memoryCount by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(conversationId) {
        memoryCount = runCatching {
            graph.conversation(conversationId)?.memory?.list()?.size ?: 0
        }.getOrDefault(0)
    }
    var viewingPhoto by remember { mutableStateOf<String?>(null) }

    val name = profile.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    val pronoun = profile.gender.pronoun

    // 内容区不自带滚动：下面三个标签页里有两个是 LazyList，
    // 套在 verticalScroll 里会拿到无限高度约束——Compose 直接崩。
    SettingsSubpage(title = name, onBack = onBack, scroll = false) {
        // ── 头部：头像 + 名字 + 三个数字 ──
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PortraitAvatar(graph, 76.dp, store = graph.portrait)
            Spacer(Modifier.height(Space.md))
            Text(
                name,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
            )
            Spacer(Modifier.height(Space.xs))
            Text(
                buildString {
                    append(profile.gender.label)
                    val age = profile.ageAt()
                    if (age != null) append(" · ").append(age).append(" 岁")
                },
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink2,
            )
            if (profile.bio.isNotBlank()) {
                Spacer(Modifier.height(Space.sm))
                Text(
                    profile.bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.ink2,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(Space.lg))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                HomeStat(herPosts.size.toString(), stringResource(R.string.home_stat_posts))
                HomeStat(photos.size.toString(), stringResource(R.string.home_stat_photos))
                HomeStat(memoryCount.toString(), stringResource(R.string.home_stat_memories))
            }
        }

        // ── 三个标签 ──
        HomeTabBar(tab, onPick = { tab = it })

        when (tab) {
            HomeTab.POSTS -> HomePosts(herPosts, name, Modifier.weight(1f))
            HomeTab.PHOTOS -> HomePhotos(photos, onOpen = { viewingPhoto = it }, modifier = Modifier.weight(1f))
            HomeTab.PROFILE -> HomeProfile(profile)
        }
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
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink2,
        )
    }
}

/** 三个标签的切换条。 */
@Composable
private fun HomeTabBar(current: HomeTab, onPick: (HomeTab) -> Unit) {
    val palette = LocalLilyPalette.current
    Row(
        Modifier
            .fillMaxWidth()
            .background(palette.surfaceLow)
            .padding(horizontal = Space.page),
        horizontalArrangement = Arrangement.spacedBy(Space.xl),
    ) {
        HomeTab.entries.forEach { tab ->
            val selected = tab == current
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
                modifier = Modifier
                    .clickable { onPick(tab) }
                    .padding(vertical = Space.md),
            )
        }
    }
}

/** 动态列表：只读浏览。 */
@Composable
private fun HomePosts(posts: List<FeedStore.Post>, herName: String, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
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
                    .background(palette.surfaceLow)
                    .padding(Space.lg),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text(
                    post.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = palette.ink,
                )
                if (post.images.isNotEmpty()) {
                    HomePostImages(post.images)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Space.lg)) {
                    Text(
                        stringResource(R.string.home_post_likes, post.likes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2,
                    )
                    if (post.comments.isNotEmpty()) {
                        Text(
                            stringResource(R.string.home_post_comments, post.comments.size),
                            style = MaterialTheme.typography.bodyMedium,
                            color = palette.ink2,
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
        contentPadding = androidx.compose.foundation.layout.PaddingValues(Space.sm),
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        items(photos, key = { it }) { path ->
            HomeThumb(path, Modifier.fillMaxWidth().aspectRatio(1f), onClick = { onOpen(path) })
        }
    }
}

/** 资料页：人设里那些她自己的字段。 */
@Composable
private fun HomeProfile(profile: dev.lily.app.persona.PersonaSettings) {
    val palette = LocalLilyPalette.current
    val rows = buildList {
        add(stringResource(R.string.home_profile_name) to profile.nickname)
        add(stringResource(R.string.home_profile_gender) to profile.gender.label)
        profile.ageAt()?.let { add(stringResource(R.string.home_profile_age) to "$it 岁") }
        add(stringResource(R.string.home_profile_tone) to profile.tone.label)
        add(stringResource(R.string.home_profile_length) to profile.length.label)
        add(stringResource(R.string.home_profile_expression) to profile.expression.label)
        if (profile.bio.isNotBlank()) add(stringResource(R.string.home_profile_bio) to profile.bio)
    }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.page, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        rows.forEach { (label, value) ->
            if (value.isNotBlank()) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                    Text(
                        label,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.ink2,
                    )
                    Text(
                        value,
                        style = MaterialTheme.typography.bodyLarge,
                        color = palette.ink,
                    )
                }
            }
        }
    }
}

/** 主页里的一张图。 */
@Composable
private fun HomeThumb(path: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    val bitmap = remember(path) {
        runCatching {
            android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        modifier
            .clip(RoundedCornerShape(Radius.sm))
            .background(LocalLilyPalette.current.surface2)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap = bitmap,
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
    Box(
        Modifier.fillMaxWidth().padding(vertical = Space.block),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = LocalLilyPalette.current.ink2,
        )
    }
}

/** 点开一张照片看大图。 */
@Composable
private fun HomePhotoViewer(path: String, onBack: () -> Unit) {
    val bitmap = remember(path) {
        runCatching {
            android.graphics.BitmapFactory.decodeFile(path)?.asImageBitmap()
        }.getOrNull()
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.92f))
            .clickable(onClick = onBack),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            androidx.compose.foundation.Image(
                bitmap = bitmap,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
