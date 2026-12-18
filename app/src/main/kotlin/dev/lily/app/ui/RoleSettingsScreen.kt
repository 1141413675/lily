package dev.lily.app.ui
import dev.lily.app.generateAppearanceRefs
import dev.lily.app.appearanceRefCostLabel

import androidx.activity.compose.BackHandler
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import dev.lily.app.persona.Voices
import dev.lily.app.portrait.AppearanceRefsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/**
 * 角色设置：角色局部设置的总入口。
 *
 * 人设、声音、口头禅、背景都属于单个角色，不放在「我的」；破坏性操作留在人设页里。
 * 主页上放不下的照片、动态和外貌参考图也收在这里。
 */
@Composable
internal fun RoleSettingsScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
    onOpenPersona: () -> Unit,
    onOpenVoice: () -> Unit,
    onOpenCatchphrases: () -> Unit,
    onOpenBackground: () -> Unit,
    onOpenCompanionship: () -> Unit,
    onOpenPhotos: () -> Unit,
    onOpenPosts: () -> Unit,
    onOpenAppearanceRefs: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val conversation = remember(conversationId) { graph.conversation(conversationId) }
    val settings by remember(conversationId, conversation) {
        conversation?.effectiveSettings ?: graph.conversation(AgentDirectory.PRIMARY_ID)!!.effectiveSettings
    }.collectAsStateWithLifecycle()
    val profile = settings.persona
    val name = profile.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    val relationship = conversation?.relationship?.state?.collectAsStateWithLifecycle()?.value
    val catchphraseStore = remember(conversationId) { graph.catchphrasesFor(conversationId) }
    val catchphrases by catchphraseStore.entries.collectAsStateWithLifecycle()
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val herPosts = remember(posts) { posts.filter { it.author == FeedStore.AUTHOR_HER } }
    val album = remember(posts, conversation) { roleAlbum(conversation, posts) }
    val refsStore = conversation?.appearanceRefs ?: graph.appearanceRefs
    val refs by refsStore.refs.collectAsStateWithLifecycle()
    val voiceLabel = remember(profile.voice) {
        Voices.of(profile.voice.trim())?.label?.substringBeforeLast(" ").orEmpty().ifBlank { "默认" }
    }

    LilySubpage(title = "角色设置", onBack = onBack) {
        LilySection {
            LilyCard(Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().padding(Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xl),
                ) {
                    PortraitAvatar(graph, SizeTokens.avatarProfile, store = conversation?.portrait ?: graph.portrait)
                    Column(Modifier.weight(1f)) {
                        Text(
                            name,
                            color = palette.ink,
                            fontSize = TypeScale.headline.size,
                            lineHeight = TypeScale.headline.line,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            profile.bio.trim().ifBlank { "还没写一句话" },
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }

        LilySection {
            LilyList {
                LilyRow("人设", onClick = onOpenPersona)
                LilyRow("声音", value = voiceLabel, onClick = onOpenVoice)
                LilyRow("口头禅", value = "${catchphrases.count { it.enabled }} 句", onClick = onOpenCatchphrases)
                LilyRow("背景", onClick = onOpenBackground)
            }
        }

        LilySection {
            LilyList {
                LilyRow(
                    "陪伴",
                    value = relationship?.let { "第 ${it.daysKnown(LocalDate.now())} 天" },
                    onClick = onOpenCompanionship,
                )
            }
        }

        LilySection("回音的相册") {
            LilyList {
                LilyRow("照片", value = "${album.size} 张", onClick = onOpenPhotos)
                LilyRow("回音的动态", value = "${herPosts.size} 条", onClick = onOpenPosts)
                LilyRow("外貌参考图", value = "${refs.size} 张", onClick = onOpenAppearanceRefs)
            }
        }
        Spacer(Modifier.height(Space.group))
    }
}

/** 回音的照片：自己生成的图 + 回音动态里的配图。用户在聊天里发给回音的图不属于回音。 */
private fun roleAlbum(
    conversation: AppGraph.Conversation?,
    posts: List<FeedStore.Post>,
): List<String> {
    val generated = conversation?.imageStore?.listGenerated().orEmpty()
        .map { it to File(it).lastModified() }
    val fromFeed = posts.filter { it.author == FeedStore.AUTHOR_HER }
        .sortedByDescending { it.at }
        .flatMap { post -> post.images.map { it to post.at } }
    return (generated + fromFeed)
        .distinctBy { it.first }
        .filter { File(it.first).isFile }
        .sortedByDescending { it.second }
        .map { it.first }
}

/** 照片墙：三列网格。 */
@Composable
internal fun RolePhotosScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
) {
    val conversation = remember(conversationId) { graph.conversation(conversationId) }
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val album = remember(posts, conversation) { roleAlbum(conversation, posts) }
    var viewing by remember { mutableStateOf<String?>(null) }

    LilySubpage(title = "照片", onBack = onBack, scroll = false) {
        if (album.isEmpty()) {
            LilyEmptyState(stringResource(R.string.home_photos_empty), Modifier.fillMaxWidth().padding(vertical = Space.xxl))
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(album, key = { it }) { path ->
                    RoleThumb(path, Modifier.fillMaxWidth().aspectRatio(1f), onClick = { viewing = path })
                }
            }
        }
    }
    viewing?.let { path -> RolePhotoViewer(path, onBack = { viewing = null }) }
}

/** 回音的动态：只读浏览。 */
@Composable
internal fun RolePostsScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    val settings by remember(conversationId) {
        graph.conversation(conversationId)?.effectiveSettings
            ?: graph.conversation(AgentDirectory.PRIMARY_ID)!!.effectiveSettings
    }.collectAsStateWithLifecycle()
    val name = settings.persona.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    val posts by graph.feedStore.posts.collectAsStateWithLifecycle()
    val herPosts = remember(posts) { posts.filter { it.author == FeedStore.AUTHOR_HER } }

    LilySubpage(title = "回音的动态", onBack = onBack, scroll = false) {
        if (herPosts.isEmpty()) {
            LilyEmptyState(stringResource(R.string.home_posts_empty), Modifier.fillMaxWidth().padding(vertical = Space.xxl))
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = Space.page,
                    vertical = Space.lg,
                ),
                verticalArrangement = Arrangement.spacedBy(Space.lg),
            ) {
                items(herPosts, key = { it.id }) { post ->
                    LilyCard(Modifier.fillMaxWidth()) {
                        Column(
                            Modifier.fillMaxWidth().padding(Space.xl),
                            verticalArrangement = Arrangement.spacedBy(Space.sm),
                        ) {
                            Text(
                                post.text,
                                color = palette.ink,
                                fontSize = TypeScale.body.size,
                                lineHeight = TypeScale.body.line,
                            )
                            // 配图统一进「照片」，这里不再摊开一遍。
                            if (post.images.isNotEmpty()) {
                                Text(
                                    "配 ${post.images.size} 张照片",
                                    color = palette.ink3,
                                    fontSize = TypeScale.caption.size,
                                    lineHeight = TypeScale.caption.line,
                                )
                            }
                            Text(
                                "$name · ${stringResource(R.string.home_post_likes, post.likes)}" +
                                    if (post.comments.isNotEmpty()) {
                                        " · ${stringResource(R.string.home_post_comments, post.comments.size)}"
                                    } else {
                                        ""
                                    },
                                color = palette.ink3,
                                fontSize = TypeScale.caption.size,
                                lineHeight = TypeScale.caption.line,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 外貌参考图：锁住回音长相的照片，属于角色资料。 */
@Composable
internal fun RoleAppearanceRefsScreen(
    graph: AppGraph,
    conversationId: String,
    onBack: () -> Unit,
) {
    val conversation = remember(conversationId) { graph.conversation(conversationId) }
    val settings by remember(conversationId, conversation) {
        conversation?.effectiveSettings ?: graph.conversation(AgentDirectory.PRIMARY_ID)!!.effectiveSettings
    }.collectAsStateWithLifecycle()
    val profile = settings.persona
    val refsStore = conversation?.appearanceRefs ?: graph.appearanceRefs
    val name = profile.nickname.trim().ifBlank { stringResource(R.string.app_name) }
    var viewing by remember { mutableStateOf<String?>(null) }

    LilySubpage(title = "外貌参考图", onBack = onBack) {
        LilySection {
            AppearanceRefsBlock(
                store = refsStore,
                costLabel = remember(settings) { graph.appearanceRefCostLabel() },
                onGenerate = { progress -> graph.generateAppearanceRefs(refsStore, name, profile.appearance, progress) },
                onOpen = { viewing = it },
            )
        }
        Spacer(Modifier.height(Space.group))
    }
    viewing?.let { path -> RolePhotoViewer(path, onBack = { viewing = null }) }
}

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
 * 外貌参考图：没有参考图时可以由模型生成一套标准参考图，生成前告知张数与花费；
 * 生成一次就固定下来，只有用户主动点才会重来。用户也可以自己上传覆盖或删除。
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

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.lg)) {
        Text(
            if (refs.isEmpty()) {
                "还没有参考图，生图时用头像锁脸。"
            } else {
                "现在用这 ${refs.size} 张锁脸：五官和脸型来自它们，发型、衣服、场景照常换。"
            },
            color = palette.ink2,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            items(refs, key = { it.path }) { ref ->
                Box(Modifier.size(84.dp)) {
                    RoleThumb(
                        ref.path,
                        Modifier.fillMaxSize().clip(RoundedCornerShape(Radius.md)),
                        onClick = { onOpen(ref.path) },
                    )
                    // 删除按钮压在右上角，热区仍按统一触控尺寸给。
                    Box(
                        Modifier.align(Alignment.TopEnd).size(SizeTokens.touchTarget),
                        contentAlignment = Alignment.TopEnd,
                    ) {
                        LilyIconButton(
                            icon = Icons.Outlined.Close,
                            contentDescription = "删除这张参考图",
                            tone = IconButtonTone.SECONDARY,
                            iconSize = IconSize.sm,
                            onClick = { store.remove(ref.path) },
                        )
                    }
                }
            }
            // 入口一直保留：到上限时不隐藏，点一下明确告诉用户怎么换。
            item {
                val full = refs.size >= AppearanceRefsStore.MAX
                Box(
                    Modifier.size(84.dp)
                        .clip(RoundedCornerShape(Radius.md))
                        .border(SizeTokens.hairline, palette.line2, RoundedCornerShape(Radius.md)),
                    contentAlignment = Alignment.Center,
                ) {
                    LilyIconButton(
                        icon = Icons.Outlined.Add,
                        contentDescription = "添加参考图",
                        enabled = !busy,
                        onClick = {
                            if (full) {
                                message = "最多 ${AppearanceRefsStore.MAX} 张，想换请先删一张。"
                            } else {
                                picker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            }
                        },
                    )
                }
            }
        }
        Text(
            "这是角色的照片，不是你自己的；最多 ${AppearanceRefsStore.MAX} 张，只存在这台手机上。",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
        )
        // 没有参考图时给一个主动入口；有参考图时也能主动重来，但不会在生图时自动重算。
        LilyGhostButton(
            onClick = { confirming = true },
            text = if (refs.isEmpty()) "生成标准参考图" else "重新生成参考图",
            enabled = !generating && !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        if (generating) {
            progress?.let { (done, total) ->
                Text(
                    "正在生成 $done/$total…",
                    color = palette.ink2,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                )
            }
        } else {
            Text(
                if (refs.isEmpty()) {
                    "一次生成 $refCount 张（正脸特写、半身、全身、侧脸）" +
                        (costLabel?.let { "，预计花费 $it" } ?: "，费用以账单为准") + "。"
                } else {
                    "不满意可以重新生成一套" +
                        (costLabel?.let { "，预计花费 $it" } ?: "") + "；生成完会替换现在这组。"
                },
                color = palette.ink2,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }
        message?.let {
            Text(it, color = palette.ink2, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
        }
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.ui_auto_7727926c0a)) },
            text = {
                Text(
                    "会生成 $refCount 张：正脸特写、半身、全身、侧脸。" +
                        (costLabel?.let { "预计花费 $it。" } ?: "") +
                        (if (refs.isEmpty()) "" else "生成完会替换现在这组参考图。") +
                        "生成一次就固定下来，之后的生图都用它们锁脸。",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    launchGenerate()
                }) { Text(stringResource(R.string.ui_auto_4aa2306395)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.ui_auto_4d0b4688c7)) }
            },
        )
    }
}

/** 角色页里的一张图。 */
@Composable
private fun RoleThumb(path: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    // 缩略图只为几十 dp 的格子服务，交给 Coil 按显示尺寸解码，不读整张原图。
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsStateWithLifecycle()
    Box(
        modifier
            .clip(RoundedCornerShape(Radius.xs))
            .background(LocalLilyPalette.current.surface2)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
    ) {
        if (painterState !is AsyncImagePainter.State.Error) {
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/** 点开一张照片看大图。 */
@Composable
private fun RolePhotoViewer(path: String, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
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
            Image(
                painter = painter,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
