package dev.lily.app.ui
import androidx.compose.ui.res.stringResource

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImagePainter
import coil3.compose.SubcomposeAsyncImage
import coil3.compose.rememberAsyncImagePainter
import dev.lily.app.R
import dev.lily.app.media.StickerStore
import java.io.File

/** 输入区下方会展开的面板；同时只会开一个。 */
enum class ComposerTray { NONE, STICKERS, ATTACH }

/**
 * 表情面板：像微信一样贴着输入框下方展开，按分组翻页。
 *
 * 分组多时用顶部横滑标签切换，一屏只铺当前组；6 列比聊天气泡（104dp）小一档，
 * 一屏能多看到几个。标签只作为整理信息留在管理页。
 */
@Composable
internal fun StickerTray(
    groups: List<StickerStore.Group>,
    stickers: List<StickerStore.Sticker>,
    onSend: (StickerStore.Sticker) -> Unit,
    onAdd: () -> Unit,
    onManage: () -> Unit,
) {
    var selectedTopId by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedSubId by rememberSaveable { mutableStateOf<String?>(null) }
    // 顶级组：默认组、9 个官方大组、用户自建组；大组本身不挂表情，网格用它的子组。
    val visible = groups.filter { group ->
        group.parentId == null && (
            stickers.any { it.groupId == group.id } ||
                groups.any { sub -> sub.parentId == group.id && stickers.any { it.groupId == sub.id } }
            )
    }
    val current = visible.firstOrNull { it.id == selectedTopId } ?: visible.firstOrNull()
    val subGroups = current?.let { top ->
        groups.filter { sub -> sub.parentId == top.id && stickers.any { it.groupId == sub.id } }
    }.orEmpty()
    val currentSub = subGroups.firstOrNull { it.id == selectedSubId } ?: subGroups.firstOrNull()
    val shown = when {
        current == null -> emptyList()
        subGroups.isNotEmpty() -> stickers.filter { it.groupId == currentSub?.id }
        else -> stickers.filter { it.groupId == current.id }
    }
    val palette = LocalLilyPalette.current
    Surface(modifier = Modifier.fillMaxWidth().navigationBarsPadding(), color = palette.surface) {
        Column(Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.sm)) {
            if (stickers.isEmpty()) {
                Text(
                    "还没有表情。点左下角的加号，一张一张导入。",
                    color = palette.ink3,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                    modifier = Modifier.padding(vertical = Space.xl),
                )
            } else {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    visible.forEach { group ->
                        LilyChip(
                            selected = group.id == current?.id,
                            onClick = {
                                selectedTopId = group.id
                                selectedSubId = null
                            },
                            label = group.name,
                        )
                    }
                }
                // 官方大组下再横滑一层子组；自建组没有子组，直接显示自己的网格。
                if (subGroups.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs),
                    ) {
                        subGroups.forEach { sub ->
                            LilyChip(
                                selected = sub.id == currentSub?.id,
                                onClick = { selectedSubId = sub.id },
                                label = sub.name,
                            )
                        }
                    }
                }
                if (current != null) {
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(6),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).padding(top = Space.xs),
                        horizontalArrangement = Arrangement.spacedBy(Space.xs),
                        verticalArrangement = Arrangement.spacedBy(Space.xs),
                    ) {
                        items(shown, key = { it.id }) { s ->
                            StickerTile(s.file, Modifier.fillMaxWidth().aspectRatio(1f)) { onSend(s) }
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LilyIconButton(
                    icon = Icons.Outlined.Add,
                    contentDescription = "导入表情",
                    onClick = onAdd,
                )
                Spacer(Modifier.weight(1f))
                LilyIconButton(
                    icon = Icons.Outlined.Tune,
                    contentDescription = "表情管理",
                    onClick = onManage,
                )
            }
        }
    }
}

/** 加号面板：语音、视频、相册、拍照、表情。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AttachTray(
    onVoiceCall: () -> Unit,
    onVideoCall: () -> Unit,
    onGallery: () -> Unit,
    onCamera: () -> Unit,
    onStickers: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Surface(modifier = Modifier.fillMaxWidth().navigationBarsPadding(), color = palette.surface) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = Space.lg, vertical = Space.lg),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            TrayAction(Icons.Outlined.Call, "语音", onVoiceCall)
            TrayAction(Icons.Outlined.Videocam, "视频", onVideoCall)
            TrayAction(Icons.Outlined.PhotoLibrary, "图片", onGallery)
            TrayAction(Icons.Outlined.PhotoCamera, "拍摄", onCamera)
            TrayAction(Icons.Outlined.Mood, "表情", onStickers)
        }
    }
}

@Composable
private fun TrayAction(icon: ImageVector, title: String, onClick: () -> Unit) {
    val palette = LocalLilyPalette.current
    Column(
        Modifier.clip(RoundedCornerShape(Radius.md)).clickable(onClick = onClick)
            .padding(vertical = Space.xs),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(Radius.md))
                .background(palette.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = title, tint = palette.ink, modifier = Modifier.size(IconSize.xl))
        }
        Text(
            title,
            color = palette.ink2,
            fontSize = TypeScale.label.size,
            lineHeight = TypeScale.label.line,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

/** 表情素材库（设计稿 08 / 表情库）：导入、按分组展示、看用量、改分组标签、删除。 */
@Composable
internal fun StickerLibraryScreen(
    store: StickerStore,
    groups: List<StickerStore.Group>,
    stickers: List<StickerStore.Sticker>,
    onBack: () -> Unit,
    onImport: () -> Unit,
) {
    var editing by remember { mutableStateOf<StickerStore.Sticker?>(null) }
    var deleting by remember { mutableStateOf<StickerStore.Sticker?>(null) }
    var groupDialog by remember { mutableStateOf(false) }
    var creatingGroup by remember { mutableStateOf(false) }
    var renamingGroup by remember { mutableStateOf<StickerStore.Group?>(null) }

    Column(Modifier.fillMaxSize()) {
        LilyTopBar(
            title = "表情管理",
            onBack = onBack,
            wide = true,
            action = {
                LilyIconButton(
                    icon = Icons.Outlined.Folder,
                    contentDescription = "分组",
                    onClick = { groupDialog = true },
                )
                LilyIconButton(
                    icon = Icons.Outlined.Check,
                    contentDescription = "完成",
                    onClick = onBack,
                )
            },
        )
        // 4 列纯网格，按分组分段，无卡片、无说明；最后一个格子是「＋」导入。
        LazyVerticalGrid(
            columns = GridCells.Fixed(4),
            modifier = Modifier.fillMaxWidth().weight(1f),
            contentPadding = PaddingValues(start = Space.xl, end = Space.xl, top = Space.lg, bottom = Space.lg),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            groups.forEach { group ->
                val groupStickers = stickers.filter { it.groupId == group.id }
                if (groupStickers.isEmpty()) return@forEach
                item(key = "group-${group.id}", span = { GridItemSpan(maxLineSpan) }) {
                    Text(
                        store.groupLabel(group),
                        color = LocalLilyPalette.current.ink3,
                        fontSize = TypeScale.label.size,
                        lineHeight = TypeScale.label.line,
                    )
                }
                items(groupStickers, key = { it.id }) { s ->
                    StickerTile(s.file, Modifier.fillMaxWidth().aspectRatio(1f)) { editing = s }
                }
            }
            item {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(1f)
                        .clip(RoundedCornerShape(Radius.md))
                        .border(SizeTokens.hairline, LocalLilyPalette.current.line2, RoundedCornerShape(Radius.md))
                        .clickable(onClick = onImport),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Add,
                        "导入表情",
                        tint = LocalLilyPalette.current.ink2,
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
        }
        Text(
            "点一张可以改名字、含义、分组和标签；删除只影响本机表情库，不涉及聊天记录。",
            color = LocalLilyPalette.current.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            modifier = Modifier.padding(horizontal = Space.xl, vertical = Space.sm),
        )
    }
    editing?.let { s ->
        StickerEditDialog(
            sticker = s,
            groups = store.selectableGroups(),
            groupLabel = store::groupLabel,
            onGroup = { store.setGroup(s.id, it); editing = store.stickers.value.firstOrNull { st -> st.id == s.id } },
            onTags = { store.setTags(s.id, it); editing = store.stickers.value.firstOrNull { st -> st.id == s.id } },
            onUpdate = { name, meaning ->
                store.update(s.id, name, meaning)
                editing = store.stickers.value.firstOrNull { st -> st.id == s.id }
            },
            onDelete = { editing = null; deleting = s },
            onDismiss = { editing = null },
        )
    }
    deleting?.let { s ->
        // 删除前先按聊天记录算出真实引用数；有引用时只摘索引，旧消息里的表情仍能显示。
        val refs = remember(s.id) { store.referenceCount(s.id) }
        ConfirmDangerDialog(
            title = "删掉这个表情？",
            text = if (refs > 0) {
                "聊天记录里有 $refs 条消息用过这个表情。删除后它不再出现在表情面板，" +
                    "但这 $refs 条旧消息里的表情会保留，聊天记录一条不少。"
            } else {
                "只从本机表情库删除，聊天记录里没有用到它，不受影响。"
            },
            confirmLabel = "删除",
            onConfirm = { store.remove(s.id) },
            onDismiss = { deleting = null },
        )
    }
    if (groupDialog) {
        LilyDialogFrame(
            title = "表情分组",
            onDismiss = { groupDialog = false },
            confirm = { TextButton(onClick = { groupDialog = false; creatingGroup = true }) { Text(stringResource(R.string.ui_auto_fa4ff6b10e)) } },
            dismiss = { TextButton(onClick = { groupDialog = false }) { Text(stringResource(R.string.ui_auto_6c14bd7f6f)) } },
        ) {
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                store.editableGroups().forEach { group ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(group.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { groupDialog = false; renamingGroup = group }) { Text(stringResource(R.string.ui_auto_4d91317639)) }
                    }
                }
            }
            Text(
                "官方分组按 Unicode 标准固定，不能改名；删除表情不会删掉分组，表情可以在编辑里换组。",
                style = CaptionTextStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (creatingGroup) {
        LilyInputDialog(
            title = "新建分组",
            initial = "",
            hint = "按场景起名，比如 安抚、晚安",
            maxLength = StickerStore.MAX_GROUP_NAME,
            confirmLabel = "建好",
            validate = { raw ->
                val name = raw.trim()
                when {
                    name.isEmpty() -> "分组名不能为空"
                    groups.any { it.name == name } -> "已经有同名分组了"
                    else -> null
                }
            },
            onDismiss = { creatingGroup = false; groupDialog = true },
            onConfirm = { store.createGroup(it); creatingGroup = false; groupDialog = true },
        )
    }
    renamingGroup?.let { group ->
        LilyInputDialog(
            title = "改分组名",
            initial = group.name,
            hint = "最多 ${StickerStore.MAX_GROUP_NAME} 个字",
            maxLength = StickerStore.MAX_GROUP_NAME,
            confirmLabel = "改好",
            validate = { raw ->
                val name = raw.trim()
                when {
                    name.isEmpty() -> "分组名不能为空"
                    name != group.name && groups.any { it.name == name } -> "已经有同名分组了"
                    else -> null
                }
            },
            onDismiss = { renamingGroup = null; groupDialog = true },
            onConfirm = { store.renameGroup(group.id, it); renamingGroup = null; groupDialog = true },
        )
    }
}

@Composable
private fun StickerEditDialog(
    sticker: StickerStore.Sticker,
    groups: List<StickerStore.Group>,
    groupLabel: (StickerStore.Group) -> String,
    onGroup: (String) -> Unit,
    onTags: (List<String>) -> Unit,
    onUpdate: (name: String, meaning: String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    var name by remember(sticker.id) { mutableStateOf(sticker.name) }
    var meaning by remember(sticker.id) { mutableStateOf(sticker.meaning) }
    var tags by remember(sticker.id) { mutableStateOf(sticker.tags) }
    val options = (StickerStore.PRESET_TAGS + StickerStore.UNSORTED).distinct()
    LilyDialogFrame(
        title = "编辑表情",
        onDismiss = { onUpdate(name, meaning); onDismiss() },
        confirm = {
            TextButton(onClick = { onUpdate(name, meaning); onDismiss() }) { Text(stringResource(R.string.ui_auto_33246f6a5e)) }
        },
        dismiss = {
            TextButton(onClick = onDelete) {
                Text(stringResource(R.string.ui_auto_3755f56f2f), color = palette.danger)
            }
        },
    ) {
        LilyTextField(
            value = name,
            onValueChange = { name = it.take(10) },
            placeholder = { Text(stringResource(R.string.ui_auto_364bd1bf05), color = palette.ink3) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth(),
        )
        LilyTextField(
            value = meaning,
            onValueChange = { meaning = it.take(StickerStore.MAX_MEANING) },
            placeholder = { Text(stringResource(R.string.ui_auto_b7ef8493bc), color = palette.ink3) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "已发送 ${sticker.uses} 次 · ${if (sticker.animated) "动图" else "静图"}",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
        )
        Text(stringResource(R.string.ui_auto_97d8a6c05b), color = palette.ink2, fontSize = TypeScale.label.size, lineHeight = TypeScale.label.line)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            groups.forEach { group ->
                LilyChip(
                    selected = sticker.groupId == group.id,
                    onClick = { onGroup(group.id) },
                    label = groupLabel(group),
                )
            }
        }
        Text(stringResource(R.string.ui_auto_ae0a7afece), color = palette.ink2, fontSize = TypeScale.label.size, lineHeight = TypeScale.label.line)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            options.forEach { t ->
                LilyChip(
                    selected = t in tags,
                    onClick = {
                        val next = if (t in tags) tags - t else tags + t
                        tags = next.ifEmpty { listOf(StickerStore.UNSORTED) }
                        onTags(tags)
                    },
                    label = t,
                )
            }
        }
    }
}

/** 表情格子：浅底、圆角、图片等比放入，无文字气泡。 */
@Composable
private fun StickerTile(path: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        // 表情本身没有底板，和微信一样直接放在页面上。
        modifier.clip(RoundedCornerShape(Radius.md)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SubcomposeAsyncImage(
            model = File(path),
            contentDescription = "表情",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().padding(Space.sm),
            loading = {},
            error = {
                Text(stringResource(R.string.ui_auto_8e4e2b2fef), style = CaptionTextStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
            },
        )
    }
}

/** 看图浮层：大图 + 关闭 / 保存到相册 / 删除（设计稿 viewer，全屏覆盖含底栏）。 */
@Composable
internal fun ImageViewer(path: String, onClose: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit) {
    val painter = rememberAsyncImagePainter(model = File(path))
    val painterState by painter.state.collectAsState()
    // 删除不可恢复：先确认再删。
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler(onBack = onClose)
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.96f)).clickable(onClick = onClose)) {
        Column(Modifier.statusBarsPadding().fillMaxSize().padding(start = Space.xl, end = Space.xl, top = Space.xl)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ui_auto_be8da62ea1), style = MaterialTheme.typography.titleSmall, color = Color.White, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.ui_auto_6c14bd7f6f), style = MaterialTheme.typography.labelMedium, color = Color.White,
                    modifier = Modifier.clickable(onClick = onClose))
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (painterState is AsyncImagePainter.State.Error) {
                    Text(stringResource(R.string.ui_auto_0a7d88a554), style = MaterialTheme.typography.bodyMedium, color = Color.White)
                } else {
                    Image(painter, contentDescription = "大图", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
                }
            }
            Row(
                Modifier.navigationBarsPadding().fillMaxWidth().padding(top = Space.lg, bottom = Space.xl),
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                OutlinedButton(
                    onClick = onSave,
                    modifier = Modifier.weight(1f).heightIn(min = SizeTokens.touchTarget),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color.White.copy(alpha = 0.07f),
                        contentColor = Color.White.copy(alpha = 0.9f),
                    ),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.18f)),
                    contentPadding = PaddingValues(horizontal = Space.sm),
                ) { Text(stringResource(R.string.ui_auto_f32a9c43f6), style = MaterialTheme.typography.labelSmall) }
                OutlinedButton(
                    onClick = { confirmDelete = true },
                    modifier = Modifier.weight(1f).heightIn(min = SizeTokens.touchTarget),
                    shape = RoundedCornerShape(Radius.sm),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = Color.White.copy(alpha = 0.07f),
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.4f)),
                    contentPadding = PaddingValues(horizontal = Space.sm),
                ) { Text(stringResource(R.string.ui_auto_3755f56f2f), style = MaterialTheme.typography.labelSmall) }
            }
        }
    }
    if (confirmDelete) {
        ConfirmDangerDialog(
            title = "删掉这张图？",
            text = "删掉就找不回来了，聊天记录里的这张图也会失效。",
            onConfirm = onDelete,
            onDismiss = { confirmDelete = false },
        )
    }
}

/** 把照片写进 Lily 的系统相册；不需要存储权限（minSdk 30）。 */
internal fun saveToGallery(context: Context, path: String): Boolean {
    val file = File(path)
    if (!file.isFile) return false
    val mime = when (file.extension.lowercase()) {
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        else -> "image/jpeg"
    }
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
        put(MediaStore.Images.Media.MIME_TYPE, mime)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + context.getString(R.string.app_name))
        }
    }
    val resolver = context.contentResolver
    val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return false
    return try {
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: return false
        true
    } catch (e: Exception) {
        false
    }
}

/** 输入区左边的两个小入口：表情、图片。视觉 34dp，热区补到 44dp。 */
@Composable
internal fun TrayButton(icon: ImageVector, label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(SizeTokens.touchTarget),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(Space.lg))
                .background(if (active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .pressClick(pressedScale = 0.90f, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(IconSize.lg))
        }
    }
}
