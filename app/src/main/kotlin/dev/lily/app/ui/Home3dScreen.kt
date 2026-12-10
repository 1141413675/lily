package dev.lily.app.ui

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.webkit.WebResourceResponse
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Rotate90DegreesCw
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warehouse
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.home.HomeCatalog
import dev.lily.app.home.HomeRoomViewModel
import dev.lily.app.home.HomeRoomUiState
import dev.lily.app.home.dispatchHomeBridgeEvent
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * 手游式小家界面：
 * - 3D 房间占满全屏
 * - 底部 Tab 栏（房间/家具/角色/更多）
 * - 浏览/编辑双模式切换
 * - 选中气泡浮层（家具/角色）
 * - Compose 原生 UI，room-src.js 只负责 3D 渲染和命中检测
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Home3dScreen(
    viewModel: HomeRoomViewModel,
    onBack: () -> Unit,
    embeddedInLilyRoot: Boolean = true,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val reduceMotion = !LocalMotionEnabled.current
    val palette = LocalLilyPalette.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Sheet 状态
    var showFurnitureSheet by remember { mutableStateOf(false) }
    var showCharacterSheet by remember { mutableStateOf(false) }
    var showMoreSheet by remember { mutableStateOf(false) }
    var pendingPreset by remember { mutableStateOf<String?>(null) }
    var confirmingAvatarRemoval by remember { mutableStateOf(false) }
    var confirmingReset by remember { mutableStateOf(false) }
    var confirmingRecovery by remember { mutableStateOf(false) }

    // 气泡浮层定位（屏幕坐标，由 room-src.js 发送）
    var bubbleAnchor by remember { mutableStateOf<Pair<Float, Float>?>(null) }

    // VRM 导入/导出 launcher
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            if (input != null) viewModel.importAvatar(input)
        }
    }
    val avatarExporter = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("model/gltf-binary"),
    ) { uri: Uri? ->
        if (uri != null) {
            val output = runCatching { context.contentResolver.openOutputStream(uri, "w") }.getOrNull()
            if (output != null) viewModel.exportAvatar(output)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (embeddedInLilyRoot) "小家" else "小家") },
                navigationIcon = {
                    if (!embeddedInLilyRoot) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.Default.ArrowBack, contentDescription = null)
                        }
                    }
                },
                actions = {
                    // 浏览/编辑模式切换
                    IconButton(onClick = { viewModel.toggleEditMode() }) {
                        Icon(
                            if (state.editMode) Icons.Default.Close else Icons.Default.Edit,
                            contentDescription = if (state.editMode) "退出编辑" else "编辑房间",
                            tint = if (state.editMode) Color(0xFFE53935) else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    if (!embeddedInLilyRoot) {
                        // 独立 Activity 模式：底部 4 tab 的快捷入口移到这里
                        IconButton(onClick = { showFurnitureSheet = true }) {
                            Icon(Icons.Default.Warehouse, contentDescription = "家具")
                        }
                        IconButton(onClick = { showCharacterSheet = true }) {
                            Icon(Icons.Default.Person, contentDescription = "角色")
                        }
                        IconButton(onClick = { showMoreSheet = true }) {
                            Icon(Icons.Default.Settings, contentDescription = "更多")
                        }
                    }
                },
            )
        },
        bottomBar = {
            if (!embeddedInLilyRoot) {
                HomeBottomTab(
                    state = state,
                    onHome = { /* 默认就是房间 */ },
                    onFurniture = { showFurnitureSheet = true },
                    onCharacter = { showCharacterSheet = true },
                    onMore = { showMoreSheet = true },
                )
            }
        },
        floatingActionButton = {
            if (state.canSave) {
                FloatingActionButton(
                    onClick = viewModel::save,
                    containerColor = if (state.saved) Color(0xFF4CAF50) else MaterialTheme.colorScheme.primary,
                ) {
                    Icon(Icons.Default.Save, contentDescription = "保存")
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                state.loading -> LilyEmptyState("正在打开房间…", Modifier.fillMaxSize())
                state.room == null -> {
                    Column(
                        Modifier.fillMaxSize().padding(Space.page),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(state.error ?: "房间暂时无法打开", color = palette.ink2)
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                            LilyTextButton(viewModel::load, text = "重试")
                            LilyTextButton({ confirmingRecovery = true }, text = "重置房间")
                        }
                    }
                }
                else -> {
                    RoomContent(
                        state = state,
                        viewModel = viewModel,
                        reduceMotion = reduceMotion,
                        modifier = Modifier.fillMaxSize(),
                        onBubbleAnchor = { x, y -> bubbleAnchor = x to y },
                        onBubbleCleared = { bubbleAnchor = null },
                    )

                    // 编辑模式指示器（顶部半透明条）
                    if (state.editMode) {
                        Surface(
                            Modifier.align(Alignment.TopCenter).padding(top = 4.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = Color(0xCCE53935),
                        ) {
                            Text(
                                "编辑模式 · 点击家具选中，点击空地放置",
                                Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                fontSize = 12.sp,
                                color = Color.White,
                            )
                        }
                    }

                    // 选中气泡浮层
                    SelectionBubble(
                        state = state,
                        bubbleAnchor = bubbleAnchor,
                        viewModel = viewModel,
                        onClearBubble = { bubbleAnchor = null },
                        onImportAvatar = {
                            if (state.room?.character == null) viewModel.moveInCharacter()
                            avatarPicker.launch(arrayOf("*/*"))
                        },
                        onExportAvatar = {
                            val ref = state.room?.character?.avatar ?: return@SelectionBubble
                            avatarExporter.launch("lily-avatar-${ref.sha256.take(12)}.vrm")
                        },
                    )

                    // 场景错误
                    if (state.sceneError) {
                        LilyButton(
                            onClick = { viewModel.retryScene() },
                            text = "重试 3D 场景",
                            modifier = Modifier.align(Alignment.BottomCenter).padding(Space.lg),
                        )
                    }

                    // 全局错误提示
                    state.error?.let { err ->
                        Surface(
                            Modifier.align(Alignment.BottomCenter).padding(bottom = 72.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xCC000000),
                        ) {
                            Text(
                                err,
                                Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                fontSize = 12.sp,
                                color = Color.White,
                            )
                        }
                    }
                }
            }
        }
    }

    // === Sheets ===

    if (showFurnitureSheet) {
        ModalBottomSheet(
            onDismissRequest = { showFurnitureSheet = false },
            sheetState = rememberModalBottomSheetState(),
        ) {
            FurnitureSheet(
                state = state,
                onAddItem = { itemId ->
                    viewModel.addItem(itemId)
                },
            )
        }
    }

    if (showCharacterSheet) {
        ModalBottomSheet(
            onDismissRequest = { showCharacterSheet = false },
            sheetState = rememberModalBottomSheetState(),
        ) {
            CharacterSheet(
                state = state,
                onPresetSelected = { appearance ->
                    if (state.room?.character?.avatar != null) pendingPreset = appearance
                    else viewModel.setCharacterAppearance(appearance)
                    showCharacterSheet = false
                },
                onImportAvatar = {
                    if (state.room?.character == null) viewModel.moveInCharacter()
                    avatarPicker.launch(arrayOf("*/*"))
                    showCharacterSheet = false
                },
                onRemoveAvatar = { confirmingAvatarRemoval = true },
                onStandUp = { viewModel.standUp() },
                onMoveIn = { viewModel.moveInCharacter() },
            )
        }
    }

    if (showMoreSheet) {
        ModalBottomSheet(
            onDismissRequest = { showMoreSheet = false },
            sheetState = rememberModalBottomSheetState(),
        ) {
            MoreSheet(
                state = state,
                onReset = { confirmingReset = true; showMoreSheet = false },
                onExportAvatar = {
                    val ref = state.room?.character?.avatar ?: return@MoreSheet
                    avatarExporter.launch("lily-avatar-${ref.sha256.take(12)}.vrm")
                    showMoreSheet = false
                },
            )
        }
    }

    // === Confirmation Dialogs ===

    pendingPreset?.let { appearance ->
        ConfirmDangerDialog(
            title = "切换为内置形象？",
            text = "将停止使用当前 VRM 并切换到所选预设。保存房间后才会清理不再使用的模型；你可以先导出备份。",
            confirmLabel = "切换",
            onConfirm = {
                pendingPreset = null
                viewModel.setCharacterAppearance(appearance)
            },
            onDismiss = { pendingPreset = null },
        )
    }

    if (confirmingAvatarRemoval) {
        ConfirmDangerDialog(
            title = "恢复内置形象？",
            text = "将不再在这个房间使用当前 VRM，并恢复之前的内置预设。保存房间后才会清理旧模型；你也可以先导出备份。",
            confirmLabel = "恢复预设",
            onConfirm = {
                confirmingAvatarRemoval = false
                viewModel.removeCustomAvatar()
            },
            onDismiss = { confirmingAvatarRemoval = false },
        )
    }

    if (confirmingReset) {
        ConfirmDangerDialog(
            title = "清空房间？",
            text = "家具会全部收起，房间布局恢复为空。保存后生效。",
            confirmLabel = "清空",
            onConfirm = { confirmingReset = false; viewModel.reset() },
            onDismiss = { confirmingReset = false },
        )
    }

    if (confirmingRecovery) {
        ConfirmDangerDialog(
            title = "重置房间文件？",
            text = "当前文件无法读取。重置会用新的初始布局覆盖它，原文件无法保留。",
            confirmLabel = "覆盖并重置",
            onConfirm = { confirmingRecovery = false; viewModel.resetUnsafe() },
            onDismiss = { confirmingRecovery = false },
        )
    }
}

// ====================================================================
// 底部 Tab 栏
// ====================================================================

@Composable
private fun HomeBottomTab(
    state: HomeRoomUiState,
    onHome: () -> Unit,
    onFurniture: () -> Unit,
    onCharacter: () -> Unit,
    onMore: () -> Unit,
) {
    var selectedTab by remember { mutableStateOf(0) }
    NavigationBar {
        NavigationBarItem(
            selected = selectedTab == 0,
            onClick = { selectedTab = 0; onHome() },
            icon = { Icon(Icons.Default.Star, contentDescription = null) },
            label = { Text("房间") },
        )
        NavigationBarItem(
            selected = selectedTab == 1,
            onClick = { selectedTab = 1; onFurniture() },
            icon = { Icon(Icons.Default.Warehouse, contentDescription = null) },
            label = { Text("家具") },
            enabled = state.room != null,
        )
        NavigationBarItem(
            selected = selectedTab == 2,
            onClick = { selectedTab = 2; onCharacter() },
            icon = { Icon(Icons.Default.Person, contentDescription = null) },
            label = { Text("角色") },
            enabled = state.room != null,
        )
        NavigationBarItem(
            selected = selectedTab == 3,
            onClick = { selectedTab = 3; onMore() },
            icon = { Icon(Icons.Default.Settings, contentDescription = null) },
            label = { Text("更多") },
            enabled = state.room != null,
        )
    }
}

// ====================================================================
// 选中气泡浮层（叠在 WebView 上）
// ====================================================================

@Composable
private fun SelectionBubble(
    state: HomeRoomUiState,
    bubbleAnchor: Pair<Float, Float>?,
    viewModel: HomeRoomViewModel,
    onClearBubble: () -> Unit,
    onImportAvatar: () -> Unit,
    onExportAvatar: () -> Unit,
) {
    val density = LocalDensity.current
    if (bubbleAnchor == null) return

    val (x, y) = bubbleAnchor
    val offsetX = (x * density.density).roundToInt() - 60
    val offsetY = (y * density.density).roundToInt() - 140

    if (state.selectedInstanceId != null) {
        // 选中了家具
        FloatingBubble(x = offsetX, y = offsetY) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BubbleAction(
                    icon = Icons.Default.Rotate90DegreesCw,
                    label = "旋转",
                    enabled = state.editMode,
                    onClick = { viewModel.rotateSelected(); onClearBubble() },
                )
                BubbleAction(
                    icon = Icons.Default.Delete,
                    label = "删除",
                    enabled = state.editMode,
                    tint = Color(0xFFE53935),
                    onClick = { viewModel.removeSelected(); onClearBubble() },
                )
            }
        }
    } else if (state.characterSelected) {
        // 选中了角色
        FloatingBubble(x = offsetX, y = offsetY) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                BubbleAction(
                    icon = Icons.Default.Star,
                    label = "打招呼",
                    onClick = { viewModel.reactToCharacter(); onClearBubble() },
                )
                val canSit = state.room?.items?.any {
                    val def = HomeCatalog.byId[it.itemId]
                    def != null && (def.itemId == "couch" || def.itemId == "armchair")
                } == true
                BubbleAction(
                    icon = Icons.Default.Person,
                    label = "坐下",
                    enabled = canSit,
                    onClick = { viewModel.sitAnyAvailable(); onClearBubble() },
                )
            }
        }
    }
}

@Composable
private fun FloatingBubble(
    x: Int,
    y: Int,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .offset { IntOffset(x, y) }
            .background(
                color = Color(0xF0FFFFFF),
                shape = RoundedCornerShape(16.dp),
            )
            .border(1.dp, Color(0x22000000), RoundedCornerShape(16.dp))
            .padding(10.dp),
    ) {
        content()
    }
}

@Composable
private fun BubbleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    tint: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
        modifier = Modifier
            .clip(CircleShape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(6.dp),
    ) {
        Icon(
            icon, contentDescription = label,
            tint = if (!enabled) Color.LightGray else (if (tint != Color.Unspecified) tint else MaterialTheme.colorScheme.primary),
            modifier = Modifier.size(24.dp),
        )
        Text(label, fontSize = 11.sp, color = if (!enabled) Color.LightGray else Color.Black)
    }
}

// ====================================================================
// 家具 Sheet
// ====================================================================

@Composable
private fun FurnitureSheet(
    state: HomeRoomUiState,
    onAddItem: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text("添加家具", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().height(360.dp),
        ) {
            items(HomeCatalog.items) { item ->
                Surface(
                    Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .clickable { onAddItem(item.itemId) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                ) {
                    Column(
                        Modifier.fillMaxSize().padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(28.dp))
                        Text(item.displayName, fontSize = 12.sp, textAlign = TextAlign.Center)
                        Text(
                            "${item.width}×${item.depth}",
                            fontSize = 10.sp,
                            color = Color.Gray,
                        )
                    }
                }
            }
        }
    }
}

// ====================================================================
// 角色 Sheet
// ====================================================================

@Composable
private fun CharacterSheet(
    state: HomeRoomUiState,
    onPresetSelected: (String) -> Unit,
    onImportAvatar: () -> Unit,
    onRemoveAvatar: () -> Unit,
    onStandUp: () -> Unit,
    onMoveIn: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text("角色", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))

        if (state.room?.character == null) {
            LilyButton(onClick = onMoveIn, text = "让角色入住")
            Spacer(Modifier.height(8.dp))
        } else {
            Text("当前形象：", color = Color.Gray, fontSize = 13.sp)
            Text(
                if (state.room?.character?.avatar != null) "自定义 VRM" else when (state.room?.character?.appearance) {
                    "lily" -> "法师"
                    "rogue" -> "游侠"
                    "knight" -> "骑士"
                    else -> "预设"
                },
                fontSize = 15.sp,
            )
            Spacer(Modifier.height(12.dp))

            if (state.room?.character?.pose == dev.lily.app.home.CharacterPose.SIT) {
                LilyTextButton(onClick = onStandUp, text = "让角色起身")
            }
        }

        Spacer(Modifier.height(12.dp))
        Text("预设形象", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PresetChip("法师", "lily", state, onPresetSelected)
            PresetChip("游侠", "rogue", state, onPresetSelected)
            PresetChip("骑士", "knight", state, onPresetSelected)
        }

        Spacer(Modifier.height(16.dp))
        Text("自定义形象", color = Color.Gray, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LilyTextButton(
                onClick = onImportAvatar,
                text = if (state.room?.character?.avatar == null) "导入 VRM" else "更换 VRM",
                enabled = !state.avatarBusy,
            )
            if (state.room?.character?.avatar != null) {
                LilyTextButton(
                    onClick = onRemoveAvatar,
                    text = "恢复预设",
                    enabled = !state.avatarBusy,
                )
            }
        }

        state.avatarWarning?.let {
            Text(it, color = Color(0xFFE53935), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "👉 手机浏览器打开 hub.vroid.com 搜免费角色 → 下载 VRM 文件 → 回到这里导入",
            color = Color.Gray, fontSize = 11.sp, maxLines = 3,
        )
    }
}

@Composable
private fun PresetChip(
    label: String,
    id: String,
    state: HomeRoomUiState,
    onSelect: (String) -> Unit,
) {
    val isCurrent = state.room?.character?.appearance == id && state.room?.character?.avatar == null
    Surface(
        shape = CircleShape,
        color = if (isCurrent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.clickable { onSelect(id) },
    ) {
        Text(
            label,
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            color = if (isCurrent) Color.White else Color.Black,
            fontSize = 13.sp,
        )
    }
}

// ====================================================================
// 更多 Sheet
// ====================================================================

@Composable
private fun MoreSheet(
    state: HomeRoomUiState,
    onReset: () -> Unit,
    onExportAvatar: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text("更多", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(12.dp))
        LilyTextButton(onClick = onReset, text = "清空房间（恢复初始布局）")
        if (state.room?.character?.avatar != null) {
            LilyTextButton(onClick = onExportAvatar, text = "导出当前 VRM 备份")
        }
    }
}

// ====================================================================
// RoomContent — WebView + bridge（和之前类似，新增气泡坐标回调）
// ====================================================================

@Composable
private fun RoomContent(
    state: HomeRoomUiState,
    viewModel: HomeRoomViewModel,
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
    onBubbleAnchor: (Float, Float) -> Unit,
    onBubbleCleared: () -> Unit,
) {
    val context = LocalContext.current
    var latestSnapshot by remember { mutableStateOf<String?>(null) }
    val webView = remember {
        HomeWebView(
            context = context,
            roleId = viewModel.roleIdForWeb,
            avatarStore = viewModel.avatarStoreForWeb,
            allowedAvatarHashes = { viewModel.allowedAvatarHashes() },
        ).apply {
            bridge = { raw ->
                dispatchHomeBridgeEvent(
                    raw = raw,
                    viewModel = viewModel,
                    onReady = {
                        evaluateJavascript("window.Home3D && window.Home3D.attach(window.LilyHome);", null)
                        latestSnapshot?.let { snapshot ->
                            evaluateJavascript("window.Home3D && window.Home3D.snapshot($snapshot);", null)
                        }
                    },
                    onBubbleAnchor = { x, y -> onBubbleAnchor(x, y) },
                    onBubbleCleared = { onBubbleCleared() },
                    onInvalid = { reason ->
                        android.util.Log.w("LilyHome", "协议消息被拒绝：$reason")
                    },
                )
            }
            loadUrl(HOME_URL)
        }
    }

    DisposableEffect(webView) {
        onDispose { webView.destroyRoom() }
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, webView) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> webView.evaluateJavascript("window.Home3D && window.Home3D.pause();", null)
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> webView.evaluateJavascript("window.Home3D && window.Home3D.resume();", null)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(reduceMotion) {
        webView.evaluateJavascript("window.Home3D && window.Home3D.setReduceMotion($reduceMotion);", null)
    }

    LaunchedEffect(
        state.room,
        state.previewAvatar,
        state.selectedInstanceId,
        state.characterSelected,
        state.editMode,
        state.walking,
        state.reactionToken,
    ) {
        val room = state.room ?: return@LaunchedEffect
        val catalog = org.json.JSONArray().apply {
            HomeCatalog.items.forEach { item ->
                put(org.json.JSONObject().apply {
                    put("itemId", item.itemId)
                    put("displayName", item.displayName)
                    put("modelPath", item.modelPath)
                    put("width", item.width)
                    put("depth", item.depth)
                    put("layer", item.layer.name)
                })
            }
        }
        val items = org.json.JSONArray().apply {
            room.items.forEach { item ->
                put(org.json.JSONObject().apply {
                    put("instanceId", item.instanceId)
                    put("itemId", item.itemId)
                    put("x", item.x)
                    put("y", item.y)
                    put("rotation", item.rotation)
                })
            }
        }
        val character = room.character?.let { value ->
            val avatar = state.previewAvatar ?: value.avatar
            org.json.JSONObject()
                .put("appearance", value.appearance)
                .put("modelPath", if (avatar == null) HomeCatalog.characterAppearances[value.appearance] else null)
                .put("avatarSha256", avatar?.sha256)
                .put("avatarBytes", avatar?.bytes)
                .put("avatarSpecVersion", avatar?.specVersion)
                .put("x", value.x)
                .put("y", value.y)
                .put("rotation", value.rotation)
                .put("pose", value.pose.name)
                .put("seatInstanceId", value.seatInstanceId)
                .put("seatAnchorX", value.seatAnchorX)
                .put("seatAnchorY", value.seatAnchorY)
        }
        val json = org.json.JSONObject()
            .put("catalog", catalog)
            .put("items", items)
            .put("character", character)
            .put("selectedId", state.selectedInstanceId)
            .put("characterSelected", state.characterSelected)
            .put("walking", state.walking)
            .put("reactionToken", state.reactionToken)
            .put("editMode", state.editMode)
            .toString()
        latestSnapshot = json
        webView.evaluateJavascript("window.Home3D && window.Home3D.snapshot($json);", null)
    }

    AndroidView(
        factory = { webView },
        modifier = modifier.fillMaxWidth(),
    )
}

// ====================================================================
// HomeWebView — 不变，只是 bridge 接口扩展
// ====================================================================

private const val HOME_HOST = "appassets.androidplatform.net"
private const val HOME_URL = "https://appassets.androidplatform.net/home3d/index.html"

private fun blockedResource() = WebResourceResponse("text/plain", "utf-8", null)

@SuppressLint("SetJavaScriptEnabled")
private class HomeWebView(
    context: android.content.Context,
    private val roleId: String,
    private val avatarStore: dev.lily.app.home.VrmAvatarStore,
    private val allowedAvatarHashes: () -> Set<String>,
) : WebView(context) {
    var bridge: ((String) -> Unit)? = null

    init {
        layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        settings.javaScriptEnabled = true
        if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }
        settings.domStorageEnabled = false
        settings.allowFileAccess = false
        settings.allowContentAccess = false
        settings.allowFileAccessFromFileURLs = false
        settings.allowUniversalAccessFromFileURLs = false
        // 捕获 JS console 用于调试
        webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage?): Boolean {
                android.util.Log.d("Home3d", "JS[${message?.lineNumber()}]: ${message?.message()}")
                return true
            }
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.url.toString() != HOME_URL

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val path = request.url.path ?: return blockedResource()
                if (request.url.host != HOME_HOST || !path.startsWith("/home3d/")) return blockedResource()
                val relative = path.removePrefix("/home3d/")
                val segments = relative.split('/')
                val safeRelative = relative == "index.html" || relative == "room.js" ||
                    (segments.size == 2 && segments[0] == "models" && segments[1].endsWith(".glb")) ||
                    (segments.size == 3 && segments[0] == "models" && segments[1] == "characters" && segments[2].endsWith(".glb"))
                if (segments.any { it.isBlank() || it == "." || it == ".." || '\\' in it }) return blockedResource()
                if (relative.startsWith("avatar/")) {
                    val hash = dev.lily.app.home.HomeAvatarRequest.authorizedHash(relative, allowedAvatarHashes())
                        ?: return blockedResource()
                    val stream = avatarStore.openVerified(roleId, hash) ?: return blockedResource()
                    return makeResponse("model/gltf-binary", stream)
                }
                if (!safeRelative) return blockedResource()
                val assetPath = "home3d/$relative"
                return try {
                    val mime = when {
                        assetPath.endsWith(".html") -> "text/html"
                        assetPath.endsWith(".js") -> "text/javascript"
                        assetPath.endsWith(".glb") -> "model/gltf-binary"
                        assetPath.endsWith(".txt") -> "text/plain"
                        else -> "application/octet-stream"
                    }
                    makeResponse(mime, context.assets.open(assetPath))
                } catch (e: Exception) {
                    blockedResource()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError?) {
                if (request.isForMainFrame) bridge?.invoke("""{"protocol":1,"action":"error","reason":"load_failed"}""")
            }
        }
        addJavascriptInterface(HomeBridge(), "LilyHome")
    }

    private var roomDestroyed = false

    private fun makeResponse(mime: String, data: java.io.InputStream): WebResourceResponse {
        val headers = mapOf(
            "Access-Control-Allow-Origin" to "*",
            "Access-Control-Allow-Methods" to "GET, OPTIONS",
            "Cache-Control" to "no-cache",
        )
        return WebResourceResponse(mime, "utf-8", 200, "OK", headers, data)
    }

    fun destroyRoom() {
        if (roomDestroyed) return
        roomDestroyed = true
        evaluateJavascript("window.Home3D && window.Home3D.destroy();", null)
        bridge = null
        removeJavascriptInterface("LilyHome")
        stopLoading()
        loadUrl("about:blank")
        removeAllViews()
        destroy()
    }

    private inner class HomeBridge {
        @JavascriptInterface
        fun onEvent(json: String) {
            post { bridge?.invoke(json) }
        }
    }
}
