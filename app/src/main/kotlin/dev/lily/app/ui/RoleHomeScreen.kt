package dev.lily.app.ui

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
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
import dev.lily.app.portrait.AppearanceRefsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    val settings by remember(conversationId, conversation) {
        conversation?.effectiveSettings ?: graph.conversation(AgentDirectory.PRIMARY_ID)!!.effectiveSettings
    }.collectAsStateWithLifecycle()
    val profile = settings.persona
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    // 主页也让人看到关系走到哪一步；只读，改关系仍在「陪伴与回忆 → 关系」里。
    val relationship = conversation?.relationship?.state?.collectAsStateWithLifecycle()?.value
    // 她的照片：她自己生成的图 + 她动态里的配图。
    // 用户在聊天里发给她的图不属于她，不进这个相册。
    val album = remember(posts, conversation) {
        val generated = conversation?.imageStore?.listGenerated().orEmpty()
            .map { it to File(it).lastModified() }
        val fromFeed = posts.filter { it.author == FeedStore.AUTHOR_HER }
            .sortedByDescending { it.at }
            .flatMap { post -> post.images.map { it to post.at } }
        (generated + fromFeed)
            .distinctBy { it.first }
            .filter { File(it.first).isFile }
            .sortedByDescending { it.second }
            .map { it.first }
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
    val refsStore = conversation?.appearanceRefs ?: graph.appearanceRefs
    var sheet by remember { mutableStateOf<HomeEditSheet?>(null) }

    // 小屏把头部收一档，避免三个数字和标签条被挤到屏幕外。
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp <= 640
    val avatarSize = if (compact) 72.dp else 88.dp
    val haloSize = if (compact) 124.dp else 148.dp

    val name = profile.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    // 标准参考图只按人设文字生成；用户主动点才跑一次，之后一直复用同一组图。
    val generateRefs: suspend ((Int, Int) -> Unit) -> Int = { progress ->
        graph.generateAppearanceRefs(refsStore, name, profile.appearance, progress)
    }
    val refCost = remember(settings) { graph.appearanceRefCostLabel() }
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
            Spacer(Modifier.height(Space.md))
            // 数量只保留一行摘要：下面的标签条才是入口，不再用一排大数字重复一遍。
            Text(
                buildList {
                    if (isPrimary) add("${herPosts.size} 条动态")
                    add("${album.size} 张照片")
                    add("记得 $memoryCount 件事")
                }.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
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
                HomeProfileBlocks(
                    profile, refsStore,
                    costLabel = refCost, onGenerateRefs = generateRefs,
                    onEdit = { sheet = it }, onOpenRef = { viewingPhoto = it }, modifier = Modifier.weight(1f),
                )
            }
            HomeTab.PHOTOS -> HomePhotos(album, onOpen = { viewingPhoto = it }, modifier = Modifier.weight(1f))
            HomeTab.PROFILE -> HomeProfileBlocks(
                profile, refsStore,
                costLabel = refCost, onGenerateRefs = generateRefs,
                onEdit = { sheet = it }, onOpenRef = { viewingPhoto = it }, modifier = Modifier.weight(1f),
            )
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

private const val MAX_REF_EDGE = 1280

/**
 * 把相册里的一张图收进参考图：按长边 1280 缩放后压成 JPEG，再交给 store 复制入库。
 * 任何一步失败都返回 false，不影响同批其余几张。
 */
private fun importReferenceImage(
    context: android.content.Context,
    uri: android.net.Uri,
    store: AppearanceRefsStore,
): Boolean = runCatching {
    val tmp = File(context.cacheDir, "appearance-${System.currentTimeMillis()}-${uri.hashCode()}.jpg")
    try {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val long = maxOf(info.size.width, info.size.height).coerceAtLeast(1)
            if (long > MAX_REF_EDGE) {
                val scale = MAX_REF_EDGE.toFloat() / long
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
            }
        }
        tmp.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
        store.add(tmp)
    } finally {
        tmp.delete()
    }
}.getOrDefault(false)

/**
 * 外貌参考图：锁住她长相的照片，属于角色资料。
 *
 * 没有参考图时可以由模型生成一套标准参考图（正脸/半身/全身/侧脸），生成前告知张数与花费；
 * 生成一次就固定下来，只有用户主动点才会重来，避免每次生图都重算导致自引用漂移。
 * 用户也可以自己上传覆盖或删除。只锁五官与脸型，发型、衣服、场景照常换。
 */
@Composable
private fun AppearanceRefsBlock(
    store: AppearanceRefsStore,
    costLabel: String?,
    onGenerate: suspend ((done: Int, total: Int) -> Unit) -> Int,
    onOpen: (String) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val refs by store.refs.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    var generating by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var message by remember { mutableStateOf<String?>(null) }

    val refCount = dev.lily.app.image.AppearanceRefPrompts.shots.size

    fun launchGenerate() {
        if (generating) return
        val hadRefs = refs.isNotEmpty()
        generating = true
        message = null
        scope.launch {
            val saved = try {
                onGenerate { done, total -> progress = done to total }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                0
            } finally {
                progress = null
                generating = false
            }
            message = when {
                saved > 0 && !hadRefs -> "已生成 $saved 张，之后的生图用它们锁脸。"
                saved > 0 -> "已重新生成 $saved 张。"
                else -> "这次没生成成功，先保留原来的参考图。"
            }
        }
    }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(AppearanceRefsStore.MAX),
    ) { uris ->
        if (uris.isEmpty() || busy) return@rememberLauncherForActivityResult
        busy = true
        message = null
        scope.launch {
            // 一次可多选，但仍受总数上限：放不下的后面几张直接跳过，并告诉用户。
            val added = withContext(Dispatchers.IO) {
                var count = 0
                for (uri in uris) {
                    if (store.remaining <= 0) break
                    if (importReferenceImage(context, uri, store)) count++
                }
                count
            }
            busy = false
            message = when {
                added == 0 -> "这些图没能读进来，换几张试试。"
                added < uris.size -> "只收下了前 $added 张：最多 ${AppearanceRefsStore.MAX} 张。"
                else -> "已添加 $added 张。"
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.md)) {
        Text("外貌参考图", style = MaterialTheme.typography.titleSmall, color = palette.ink)
        Text(
            if (refs.isEmpty()) {
                "还没有参考图，生图时用头像锁脸。"
            } else {
                "现在用这 ${refs.size} 张锁脸：五官和脸型来自它们，发型、衣服、场景照常换。"
            },
            style = MaterialTheme.typography.bodySmall,
            color = palette.ink2,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(refs, key = { it.path }) { ref ->
                Box(Modifier.size(84.dp)) {
                    HomeThumb(
                        ref.path,
                        Modifier.fillMaxSize().clip(RoundedCornerShape(Radius.md)),
                        onClick = { onOpen(ref.path) },
                    )
                    // 删除按钮压在右上角，热区仍按统一触控尺寸给。
                    Box(
                        Modifier.align(Alignment.TopEnd).size(SizeTokens.touchTarget),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        Box(
                            Modifier.size(26.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.45f))
                                .clickable { store.remove(ref.path) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text("×", style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        }
                    }
                }
            }
            // 入口一直保留：到上限时不隐藏，点一下明确告诉用户怎么换。
            item {
                val full = refs.size >= AppearanceRefsStore.MAX
                Box(
                    Modifier.size(84.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .border(SizeTokens.hairline, palette.line2, RoundedCornerShape(Radius.md))
                        .clickable(enabled = !busy) {
                            if (full) {
                                message = "最多 ${AppearanceRefsStore.MAX} 张，想换请先删一张。"
                            } else {
                                picker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (busy) "…" else "+",
                        style = MaterialTheme.typography.titleLarge,
                        color = if (full) palette.ink3 else palette.ink2,
                    )
                }
            }
        }
        Text(
            "这是角色的照片，不是你自己的；最多 ${AppearanceRefsStore.MAX} 张，只存在这台手机上。",
            style = MaterialTheme.typography.bodySmall,
            color = palette.ink3,
        )
        // 没有参考图时给一个主动入口；有参考图时也能主动重来，但不会在生图时自动重算。
        TextButton(
            onClick = { confirming = true },
            enabled = !generating && !busy,
            modifier = Modifier.heightIn(min = SizeTokens.touchTarget),
        ) {
            Text(if (refs.isEmpty()) "生成标准参考图" else "重新生成参考图")
        }
        if (generating) {
            progress?.let { (done, total) ->
                Text(
                    "正在生成 $done/$total…",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.ink2,
                )
            }
        } else {
            Text(
                if (refs.isEmpty()) {
                    "一次生成 $$refCount 张（正脸特写、半身、全身、侧脸）" +
                        (costLabel?.let { "，预计花费 $it" } ?: "，费用以账单为准") + "。"
                } else {
                    "不满意可以重新生成一套" +
                        (costLabel?.let { "，预计花费 $it" } ?: "") + "；生成完会替换现在这组。"
                },
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
            )
        }
        message?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = palette.ink2)
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("生成标准参考图") },
            text = {
                Text(
                    "会生成 $$refCount 张：正脸特写、半身、全身、侧脸。" +
                        (costLabel?.let { "预计花费 $it。" } ?: "") +
                        (if (refs.isEmpty()) "" else "生成完会替换现在这组参考图。") +
                        "生成一次就固定下来，之后的生图都用它们锁脸。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    launchGenerate()
                }) { Text("生成") }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text("取消") }
            },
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

/** 资料标签：简介 / 外貌参考图 / 关于 / 生活，前两块各有自己的编辑入口。 */
@Composable
private fun HomeProfileBlocks(
    profile: PersonaSettings,
    refsStore: AppearanceRefsStore,
    costLabel: String?,
    onGenerateRefs: suspend ((Int, Int) -> Unit) -> Int,
    onEdit: (HomeEditSheet) -> Unit,
    onOpenRef: (String) -> Unit,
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

        AppearanceRefsBlock(refsStore, costLabel, onGenerateRefs, onOpen = onOpenRef)

        // 不写第三人称：有名字就用名字，没有就省略主语。
        val aboutTitle = profile.nickname.trim().let { if (it.isEmpty()) "关于" else "关于$it" }
        HomeSection(title = aboutTitle, onEdit = { onEdit(HomeEditSheet.ABOUT) }) {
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
                // 配图统一进「照片」相册，这里不再摊开一遍，避免同一张图出现两次。
                if (post.images.isNotEmpty()) {
                    Text(
                        "配 ${post.images.size} 张照片",
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalLilyPalette.current.ink2,
                    )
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
