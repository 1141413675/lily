package dev.lily.app.ui
import dev.lily.app.session.react
import dev.lily.app.session.retry
import dev.lily.app.session.recall
import dev.lily.app.session.regenerate
import dev.lily.app.session.edit
import dev.lily.app.session.postAssistant
import dev.lily.app.session.sendSticker
import dev.lily.app.session.retrySticker
import dev.lily.app.session.postImage
import dev.lily.app.session.updateImageDescription
import dev.lily.app.session.imageRowId
import dev.lily.app.session.noteImageContext
import dev.lily.app.session.removeItem

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.SubcomposeAsyncImage
import dev.lily.app.AppGraph
import dev.lily.app.MessageSource
import dev.lily.app.R
import dev.lily.app.appearance.AppearanceSettings
import dev.lily.app.appearance.ChatBackdrop
import dev.lily.app.image.ChatImageStore
import dev.lily.app.media.StickerStore
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.PersonaPrompt
import dev.lily.app.session.AgentSession
import dev.lily.app.session.ChatItem
import dev.lily.app.session.UserStickerInfo
import dev.lily.app.vision.VisionAskDialog
import dev.lily.app.vision.VisionDescriber
import dev.lily.app.vision.VisionDisclosureDialog
import dev.lily.app.vision.VisionJpeg
import dev.lily.app.vision.VisionPrivacy
import dev.lily.app.voice.VoiceSend
import dev.lily.api.ModelRole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable

@Composable
internal fun ChatScreen(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    onBack: (() -> Unit)?,
    onOpenSettings: () -> Unit,
    /** 未配置模型时直接落到「模型与接口」，不要只把用户丢在设置首页。 */
    onConfigureModel: () -> Unit = onOpenSettings,
    onOpenAgentSettings: () -> Unit,
    onOpenCompanionship: () -> Unit,
    onOpenHome: () -> Unit = {},
    onVoiceCall: () -> Unit,
    onVideoCall: () -> Unit,
    onOpenChatInfo: () -> Unit,
    onViewImage: (ViewingImage?) -> Unit,
    /** 全站共用的底栏浮在页面之上：输入区下方留出它的位置，页面背景从这里透出来。 */
    bottomBarReserve: Boolean = false,
) {
    val session = conversation.session
    val initialItems = remember(session) { session.visibleItemsNow() }
    val items by session.visibleItems.collectAsStateWithLifecycle(initialValue = initialItems)
    val busy by session.busy.collectAsStateWithLifecycle()
    val question by session.question.collectAsStateWithLifecycle()
    val approval by session.approval.collectAsStateWithLifecycle()
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    // 发图失败只在这一轮确实尝试过之后才出现；回音决定不发、或根本没调工具时这里是空的。
    val imageNotice by conversation.chatImages.notice.collectAsStateWithLifecycle()
    val voice = conversation.voice
    val voiceSend by voice.send.collectAsStateWithLifecycle()
    val stickers by graph.stickers.stickers.collectAsStateWithLifecycle()
    val stickerGroups by graph.stickers.groups.collectAsStateWithLifecycle()
    val mic = rememberMicPermission()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 仍保留通知权限的自动申请；聊天页不再用横幅提示任何配置或引导。
    var draft by rememberSaveable { mutableStateOf("") }
    // 把「用户正在输入、草稿非空」同步给主动开口判断；只作参考信号，不改变发送行为。
    LaunchedEffect(draft) { session.noteDraft(draft.isNotBlank()) }
    DisposableEffect(Unit) { onDispose { session.noteDraft(false) } }
    var tray by rememberSaveable { mutableStateOf(ComposerTray.NONE) }
    // 点聊天区或顶栏空白处收起表情面板；打字联想候选条同理，改动草稿后重新允许出现。
    var suggestionsDismissed by rememberSaveable { mutableStateOf(false) }
    fun dismissTransientPanels() {
        tray = ComposerTray.NONE
        suggestionsDismissed = true
    }
    var library by rememberSaveable { mutableStateOf(false) }
    // 选好但还没入库的表情：先预览、逐张起名和写含义，确认后才进素材库。
    var pendingStickers by remember { mutableStateOf<List<PendingSticker>>(emptyList()) }
    // 聊天背景移到设置 → 外观，聊天页只保留对话。
    var replyTo by remember { mutableStateOf<ChatItem.Quote?>(null) }
    // 正在改自己发出去的那条：输入框内容换成它的正文，发出去只改这一条，不触发新一轮。
    var editing by remember { mutableStateOf<ChatItem.User?>(null) }
    // 放一次全屏效果；放完由效果层自己清空。
    var effect by remember { mutableStateOf<ScreenEffect?>(null) }
    var cameraFile by remember { mutableStateOf<File?>(null) }
    // 拍完直接问：照片先落进聊天，再弹一句「想问回音什么」；关掉就只发照片。
    var askShot by remember { mutableStateOf<String?>(null) }
    var showVisionIntro by remember { mutableStateOf(false) }
    var looking by remember { mutableStateOf(false) }
    // 长按「转发」后要转给谁。
    var notConnected by remember { mutableStateOf(false) }
    val rows = remember(items) { chatTimeline(items) }
    // 日期分隔与时间戳：换天标日期，隔了 5 分钟以上补一次时间，旧消息没时间就不标。
    val marks = remember(rows) { chatTimeMarks(rows) }
    // 打字联想：只在输入框有内容且不在编辑态时算；按中文名与情绪标签匹配。
    val stickerSuggestions = remember(draft, editing, stickers) {
        if (draft.isBlank() || editing != null) emptyList() else graph.stickers.suggest(draft)
    }
    // 首次进入时的最后一条：之后新到的消息才逐条入场，历史消息交给页面转场。
    val enterFromId = remember { items.maxOfOrNull { it.id } ?: 0L }
    val listState = rememberLazyListState(
        // 进来就直接落在最新一条：不要从第 0 条一路滚下来，
        // 那会把整段历史都走一遍合成动画，看起来就是闪屏。
        initialFirstVisibleItemIndex = if (rows.isEmpty()) 0 else rows.size - 1,
    )
    // 换会话时清掉回复与编辑态，编辑中的那条不能跟到别人的对话里。
    LaunchedEffect(conversation.id) {
        replyTo = null
        editing = null
    }
    DisposableEffect(voice) {
        onDispose {
            voice.cancelRecording()
            voice.player.stop()
        }
    }
    LaunchedEffect(notConnected) {
        if (notConnected) {
            kotlinx.coroutines.delay(8_000)
            notConnected = false
        }
    }
    // 彩蛋：用户发关键词、或回音回复里带 [[effect:…]]，都从会话层冒出来，这里只负责放。
    LaunchedEffect(session) {
        session.effects.collect { effect = it.toScreenEffect() }
    }
    // 只认手指拖动。滚到最底就恢复跟随，见下面的 canScrollForward 监看。
    var followBottom by remember { mutableStateOf(true) }
    // 「回到底部」只在用户真的离开底部时出现。
    // 不能直接拿 canScrollForward：流式文字每长一行它都会闪一下 true，
    // 按钮就会跟着一亮一灭，看起来就是整页在闪。
    val showJumpToBottom by remember { derivedStateOf { !followBottom && listState.canScrollForward } }
    // 只认手指拖动：程序滚动和新内容撑高都会改变 canScrollForward，不能拿它判断意图。
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is androidx.compose.foundation.interaction.DragInteraction.Start) {
                followBottom = false
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }.collect { canForward ->
            // 真的到底了就恢复跟随。
            if (!canForward) followBottom = true
        }
    }
    // 自己发的消息一定要看见：上一句是我说的，就重新咬住底部。
    LaunchedEffect(rows.size, busy) {
        if (rows.isNotEmpty() && senderKey(items.last()) == 0) followBottom = true
    }
    // 唯一的滚动归属：布局一变，按「是否跟随」贴一次底就停。
    //
    // 观察项必须包含视口高度和 canScrollForward：发送时键盘收起会让列表变高，
    // 但最后一个可见条目的位置可能没变；新条目尚未测量时 canScrollForward 也可能
    // 还是 false。漏掉这两个信号，就会错过下一次补滚，刚发的消息被挤到输入栏下面。
    // 贴底本身不做动画：新条目已有自己的入场/让位动画，再叠加滚动动画会在键盘
    // 收起和图片测量时互相抢位置，看起来像整页弹一下。
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()
            BottomPinSnapshot(
                count = info.totalItemsCount,
                viewportHeight = info.viewportSize.height,
                lastVisibleKey = last?.let { it.index to (it.offset + it.size) },
                canScrollForward = listState.canScrollForward,
                scrolling = listState.isScrollInProgress,
                following = followBottom,
            )
        }.collect { pin ->
            if (!pin.following || pin.scrolling || pin.count <= 0 || !pin.canScrollForward) return@collect
            listState.scrollToItem(pin.count - 1, BottomOffset)
        }
    }
    LaunchedEffect(approval?.id) {
        if (approval != null) { focus.clearFocus(); keyboard?.hide() }
    }
    // 键盘弹出时收起面板，面板与键盘不同时占位。
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    LaunchedEffect(keyboardOpen) { if (keyboardOpen) tray = ComposerTray.NONE }

    fun copyToCache(uri: Uri): File? = try {
        val temp = File(context.cacheDir, "import-${System.currentTimeMillis()}-${(0..999).random()}")
        context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
        temp.takeIf { it.length() > 0 }
    } catch (e: Exception) {
        null
    }

    fun nameOf(uri: Uri): String {
        val fromProvider = runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getString(0) else null
            }
        }.getOrNull()
        return (fromProvider ?: "表情").substringBeforeLast('.')
    }

    // 发图/拍照都要先读画面：回音得真的看见，才接得住下一句。
    fun currentSettings() = conversation.effectiveSettings.value
    val vision = remember {
        VisionDescriber(
            config = {
                currentSettings().runtime.visionModel()
                    .toModelConfig(ModelRole.CHAT)
                    .takeIf { it.model.isNotBlank() && it.baseUrl.isNotBlank() }
            },
            systemPrompt = {
                val s = currentSettings()
                PersonaPrompt.section(
                    s.persona,
                    s.emojiStyle,
                    fallbackName = context.getString(R.string.app_name),
                    replyMode = s.replyMode,
                    life = s.life,
                    // 与聊天人格段同一个中性档判据。
                    neutralTone = s.relation.neutralTone,
                )
            },
        )
    }

    /**
     * 回音看过的一张照片写成一条普通记忆，走现有的 Markdown + 向量索引管线。
     *
     * 一句话就够，带时间；同一张图按内容哈希只记一次。
     * 写失败只影响这条记忆，不影响发图与对话。
     */
    fun rememberPhoto(path: String, description: String) {
        val line = description.trim().lineSequence().firstOrNull()?.trim().orEmpty()
        if (line.isBlank()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val file = File(path).takeIf { it.isFile } ?: return@runCatching
                val digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(file.readBytes()).take(8)
                    .joinToString("") { "%02x".format(it) }
                val permalink = "photos/$digest"
                if (conversation.memory.read(permalink) != null) return@runCatching
                val now = System.currentTimeMillis()
                val stamp = java.text.SimpleDateFormat("yyyy年M月d日 HH:mm", java.util.Locale.CHINA).format(java.util.Date(now))
                conversation.memory.write(
                    dev.lily.api.Note(
                        title = "用户发来的照片（$stamp）",
                        permalink = permalink,
                        tags = listOf("照片"),
                        observations = listOf(
                            dev.lily.api.Observation(
                                category = "photo",
                                content = "$stamp，用户发来一张照片，画面里是：${line.take(160)}",
                                tags = listOf("照片"),
                                context = "用户发的图",
                            ),
                        ),
                        updatedAtMillis = now,
                    ),
                )
            }
        }
    }

    fun sendPhoto(uri: Uri) {
        scope.launch(Dispatchers.IO) {
            val temp = copyToCache(uri) ?: return@launch
            val saved = conversation.photos.save(temp)
            temp.delete()
            if (saved == null) return@launch
            val quote = replyTo
            val rowId = withContext(Dispatchers.Main) {
                val id = session.postImage(saved.absolutePath, quote)
                replyTo = null
                tray = ComposerTray.NONE
                id
            }
            // 图片先占住消息顺序；视觉结果按 rowId 回填，批次会等它识别完成。
            val jpeg = VisionJpeg.normalize(File(saved.absolutePath))
            val detail = currentSettings().base.modelRequest.chatImageDetail
            val line = jpeg?.let { vision.describe(it, VisionDescriber.DEFAULT_QUESTION, detail = detail) }
                ?: vision.answerTextOnly(VisionDescriber.DEFAULT_QUESTION)
            withContext(Dispatchers.Main) { session.updateImageDescription(rowId, line) }
            if (line != null) rememberPhoto(saved.absolutePath, line)
        }
    }

    /** 拍照后没问回音问题：识别结果回填到刚发出的图片行。 */
    fun learnImage(path: String) {
        scope.launch(Dispatchers.IO) {
            val rowId = withContext(Dispatchers.Main) { session.imageRowId(path) }
            val jpeg = VisionJpeg.normalize(File(path))
            val detail = currentSettings().base.modelRequest.chatImageDetail
            val line = jpeg?.let { vision.describe(it, VisionDescriber.DEFAULT_QUESTION, detail = detail) }
            withContext(Dispatchers.Main) { session.updateImageDescription(rowId, line) }
            if (line != null) rememberPhoto(path, line)
        }
    }

    val galleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        uris.forEach(::sendPhoto)
    }

    // 「看图」浮层问出来的那一句同样要留住画面：下一句回音不能装作没看过。
    fun askAbout(path: String, question: String) {
        scope.launch {
            looking = true
            try {
                val jpeg = withContext(Dispatchers.IO) { VisionJpeg.normalize(File(path)) }
                val detail = currentSettings().base.modelRequest.chatImageDetail
                val line = if (jpeg != null) vision.describe(jpeg, question, detail = detail) else null
                val reply = line ?: vision.answerTextOnly(question) ?: "这张我没看清。"
                if (line != null) {
                    session.noteImageContext(line)
                    rememberPhoto(path, line)
                }
                withContext(Dispatchers.Main) {
                    session.postAssistant(reply, MessageSource.REPLY)
                }
            } finally {
                withContext(Dispatchers.Main) { looking = false }
            }
        }
    }
    val stickerImporter = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            val picked = uris.mapNotNull { uri ->
                val temp = copyToCache(uri) ?: return@mapNotNull null
                val animated = context.contentResolver.getType(uri) == "image/gif"
                PendingSticker(temp, animated, nameOf(uri).take(10))
            }
            withContext(Dispatchers.Main) { pendingStickers = picked }
        }
    }
    fun sendSticker(s: StickerStore.Sticker) {
        when (session.sendSticker(UserStickerInfo(s.id, s.file, s.name, s.tags), replyTo)) {
            AgentSession.Submit.NotConfigured -> notConnected = true
            AgentSession.Submit.Busy, AgentSession.Submit.Empty -> Unit
            else -> {
                graph.stickers.bumpUse(s.id)
                graph.chatSounds.sent()
            }
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val shot = cameraFile
        cameraFile = null
        if (shot == null) return@rememberLauncherForActivityResult
        if (!ok) { shot.delete(); return@rememberLauncherForActivityResult }
        scope.launch(Dispatchers.IO) {
            val saved = conversation.photos.save(shot)
            shot.delete()
            if (saved != null) withContext(Dispatchers.Main) {
                session.postImage(saved.absolutePath, replyTo)
                replyTo = null
                tray = ComposerTray.NONE
                // 照片已经发出去；接着问回音看到了什么，关掉就只留照片。
                askShot = saved.absolutePath
            }
        }
    }

    fun startCameraNow() {        val shot = File(context.cacheDir, "camera-${System.currentTimeMillis()}.jpg")
        cameraFile = shot
        runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shot) }
            .onSuccess { camera.launch(it) }
            .onFailure { Toast.makeText(context, "相机不可用", Toast.LENGTH_SHORT).show() }
    }

    /** 第一次拍照问回音之前，先把「只传静帧、不传视频和声音」说清楚。 */
    fun startCamera() {
        if (!VisionPrivacy.seen(context)) showVisionIntro = true else startCameraNow()
    }

    if (library) {
        StickerLibraryScreen(
            store = graph.stickers,
            groups = stickerGroups,
            stickers = stickers,
            onBack = { library = false },
            onImport = { stickerImporter.launch("image/*") },
        )
        return
    }

    // 键盘或表情面板占着底部时底栏让位，输入区也不再为它留白。
    val reserveBar = bottomBarReserve && !keyboardOpen && tray == ComposerTray.NONE
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // 底栏本身是 60dp 胶囊 + 上下 8dp 呼吸，再加导航条 inset；留白和它对齐。
    val barReserve = if (reserveBar) navBottom + 76.dp else 0.dp

    // 聊天是独立全屏页：系统返回回到上一次的内容页。
    BackHandler(enabled = onBack != null) { onBack?.invoke() }

    // 昵称为空时统一回退到当前应用名，标题、气泡与来电都用同一个名字。
    val herName = settings.persona.nameOr(stringResource(R.string.app_name))
    Box(Modifier.fillMaxSize()) {
        ScreenEffectLayer(effect) { effect = null }
        Column(Modifier.fillMaxSize()) {
            // 顶栏只说回音在不在；「正在回你」交给三点气泡，不做状态读数。
            val presence = if (!settings.configured) "还没配置" else "在"
            Box(Modifier.fillMaxWidth().pointerInput(Unit) { detectTapGestures { dismissTransientPanels() } }) {
                ChatHeader(name = herName, presence = presence,
                    onBack = onBack,
                    onOpenHome = onOpenHome,
                    onOpenAgentSettings = onOpenAgentSettings,
                    onOpenCompanionship = onOpenCompanionship,
                    onOpenInfo = onOpenChatInfo,
                    avatar = { PortraitAvatar(graph, SizeTokens.avatarHeader, store = conversation.portrait) })
            }
            Box(
                Modifier.weight(1f).fillMaxWidth()
                    .pointerInput(Unit) { detectTapGestures { dismissTransientPanels() } },
            ) {
                ChatBackgroundLayer(settings.appearance)
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // 底部留白必须固定：它一旦跟着「能不能继续滚」变化，
                    // 就会和滚动位置互相触发，表现为进聊天页后整页狂闪。
                    contentPadding = PaddingValues(
                        start = Space.page,
                        end = Space.page,
                        top = Space.lg,
                        bottom = Space.lg,
                    ),
                ) {
                    // 日期分隔跟着真实时间插在每一行前面；见 chatTimeMarks。
                    val lastAssistant = rows.indexOfLast { it is TimelineRow.Message && it.item is ChatItem.Assistant }
                    val lastUser = rows.indexOfLast { it is TimelineRow.Message && it.item is ChatItem.User }
                    itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                        val nextItem = (rows.getOrNull(index + 1) as? TimelineRow.Message)?.item
                        val item = (row as? TimelineRow.Message)?.item
                        val sameNext = item != null && nextItem != null && senderKey(nextItem) == senderKey(item)
                        Box(
                            Modifier.fillMaxWidth()
                                // 只保留让位动画：入场由 ChatMessage 自己的淡入 + 上滑负责。
                                // 两处都做淡入等于同一行被淡了两次；替换行（流式转过程展示）
                                // 还会先淡出再淡入，看起来就是闪一下。
                                .animateItem(
                                    fadeInSpec = null,
                                    placementSpec = placementTween(),
                                    fadeOutSpec = null,
                                )
                                // 设计稿消息区每两条之间都是 12dp。
                                .padding(top = Space.lg),
                        ) {
                            Column(Modifier.fillMaxWidth()) {
                                // 换天写「今天 9:03」，同一天隔久了只写「9:15」；连着说的几句不标。
                                marks[index]?.takeUnless { it.isEmpty }?.let { mark ->
                                    DayDivider(listOfNotNull(mark.day, mark.time).joinToString(" "))
                                }
                                when (row) {
                                    is TimelineRow.Message ->                             ChatMessage(
                                        item = row.item,
                                        player = voice.player,
                                        onOpenImage = { path ->
                                            onViewImage(when (val item = row.item) {
                                                is ChatItem.UserImage -> ViewingImage(item.id, path, mine = true)
                                                is ChatItem.AssistantImage -> ViewingImage(item.id, path, mine = false)
                                                // 分享卡删消息时不连带删掉动态里的原图。
                                                is ChatItem.UserFeedShare -> ViewingImage(item.id, path, mine = false)
                                                else -> null
                                            })
                                        },
                                        // 回音的每条消息左侧带 28dp 头像，跟设计稿一致。
                                        avatar = { PortraitAvatar(graph, SizeTokens.avatarHeader, store = conversation.portrait) },
                                        shareAvatar = (row.item as? ChatItem.UserFeedShare)?.let { share ->
                                            { PortraitAvatar(graph, SizeTokens.avatarHeader, store = if (share.authorIsMe) graph.myAvatar else graph.portrait) }
                                        },
                                        seen = index == lastUser && index < lastAssistant,
                                        peerName = herName,
                                        onReply = {
                                            if (editing != null) {
                                                editing = null
                                                draft = ""
                                            }
                                            replyTo = it
                                        },
                                        onReact = { session.react(row.item.id, it) },
                                        onRecall = (row.item as? ChatItem.User)?.let { user ->
                                            { session.recall(user.id) }
                                        },
                                        onEdit = { user ->
                                            draft = user.text
                                            replyTo = null
                                            tray = ComposerTray.NONE
                                            editing = user
                                        },
                                        onRetry = { user ->
                                            if (!session.retry(user.id) && !busy) notConnected = true
                                        },
                                        onRetrySticker = { sticker ->
                                            if (!session.retrySticker(sticker.id) && !busy) notConnected = true
                                        },
                                        onRetryRow = { rowId ->
                                            val voiceRow = session.items.value.firstOrNull {
                                                it.id == rowId && it is ChatItem.UserVoice && it.transcriptionError != null
                                            } as? ChatItem.UserVoice
                                            val retried = if (voiceRow != null) {
                                                conversation.voice.retryTranscription(rowId)
                                            } else {
                                                session.retry(rowId)
                                            }
                                            if (!retried && !busy) notConnected = true
                                        },
                                        // 「重新生成」只挂在回音的消息上：用户自己的话重发没有意义。
                                        onRegenerate = if (row.item is ChatItem.Assistant ||
                                            row.item is ChatItem.AssistantVoice
                                        ) {
                                            { scope.launch { session.regenerate() } }
                                        } else {
                                            null
                                        },
                                        onDelete = { target ->
                                            session.removeItem(target.id)
                                            // 自己发的照片删消息时连文件一起删；回音分享的图来自图库，不删原图。
                                            if (target is ChatItem.UserImage) conversation.photos.delete(target.file)
                                        },
                                        groupEnd = !sameNext,
                                        animateEnter = row.item.id > enterFromId,
                                    )
                                    is TimelineRow.Process -> ProcessCard(row.entries)
                                }
                            }
                        }
                    }
                    // 不再单独追加底部「正在输入」：回音的回复占位（含语音合成中的三点）
                    // 已经在消息流里表达正在回复，再追加一行会出现两套点。
                }
                if (rows.isEmpty()) {
                    EmptyChatPrompt(
                        name = herName,
                        configured = settings.configured,
                        onConfigure = onConfigureModel,
                        avatar = { PortraitAvatar(graph, SizeTokens.avatarStage, store = conversation.portrait) },
                    )
                }
                if (showJumpToBottom) {
                    Surface(
                        onClick = {
                            scope.launch {
                                val last = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                                listState.animateScrollToItem(last, BottomOffset)
                            }
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surface,
                        border = androidx.compose.foundation.BorderStroke(SizeTokens.hairline, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .padding(end = Space.page, bottom = Space.lg)
                            .size(SizeTokens.touchTarget),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "回到底部",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(IconSize.lg),
                            )
                        }
                    }
                }
                // 微信式的按住说话浮层已移除：录音面板固定在输入栏位置，不再遮挡聊天区。
            }
            if (approval != null) {
                ApprovalCard(approval!!, session)
            } else {
                // 发图失败：一行朴素提示贴在输入框上方，不用浮层，也不放回旧的提示条。
                imageNotice?.let { notice ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = Space.page, end = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            notice.text,
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (notice.openSettings) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        if (notice.openSettings) {
                            TextButton(onClick = onOpenSettings, modifier = Modifier.tapTarget()) {
                                Text(stringResource(R.string.ui_auto_1f2998c9c8))
                            }
                        }
                        TextButton(
                            onClick = { conversation.chatImages.dismissNotice() },
                            modifier = Modifier.tapTarget(),
                        ) { Text(stringResource(R.string.ui_auto_cb63c62e50)) }
                    }
                }
                if (notConnected) {
                    // 只有真正要发却发不出去时才说；不在聊天里常驻一条配置横幅。
                    Row(
                        Modifier.fillMaxWidth().padding(start = Space.page, end = Space.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "还没连上",
                            Modifier.weight(1f),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = onOpenSettings, modifier = Modifier.tapTarget()) { Text(stringResource(R.string.ui_auto_1f2998c9c8)) }
                    }
                }
                if (looking) {
                    Text(
                        "正在看…",
                        modifier = Modifier.padding(start = Space.page, top = Space.sm),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                ChatInput(
                    draft, { draft = it; suggestionsDismissed = false }, session, busy, question != null,
                    voice = voiceSend,
                    tray = tray,
                    docked = reserveBar,
                    replyTo = replyTo,
                    editing = editing != null,
                    onCancelEdit = { editing = null; draft = "" },
                    onSubmitEdit = { text ->
                        editing?.let { session.edit(it.id, text) }
                        editing = null
                    },
                    peerName = herName,
                    configured = settings.configured,
                    onNotConnected = { notConnected = true },
                    onClearReply = { replyTo = null },
                    onSent = { graph.chatSounds.sent() },
                    onEffect = { effect = it },
                    onToggleAttach = {
                        focus.clearFocus(); keyboard?.hide()
                        tray = if (tray == ComposerTray.ATTACH) ComposerTray.NONE else ComposerTray.ATTACH
                    },
                    onGallery = {
                        focus.clearFocus(); keyboard?.hide(); tray = ComposerTray.NONE
                        galleryPicker.launch("image/*")
                    },
                    onCamera = {
                        focus.clearFocus(); keyboard?.hide(); tray = ComposerTray.NONE
                        startCamera()
                    },
                    onStartVoice = voice::startRecording,
                    onStopVoice = {
                        voice.stopAndSend(replyTo)
                        replyTo = null
                    },
                    onCancelVoice = voice::cancelRecording,
                    micGranted = mic.granted,
                    onRequestMic = mic.request,
                    onDismissVoice = voice::dismiss,
                    suggestions = if (suggestionsDismissed) emptyList() else stickerSuggestions,
                    onSendSticker = { s ->
                        sendSticker(s)
                        draft = ""
                        replyTo = null
                        focus.clearFocus()
                        keyboard?.hide()
                        tray = ComposerTray.NONE
                    },
                )
                // 面板挂在输入框下方（微信式），输入框留在面板上沿。
                AnimatedVisibility(
                    visible = tray == ComposerTray.STICKERS,
                    enter = expandVertically(enterSizeTween()) + fadeIn(enterTween()),
                    exit = shrinkVertically(exitSizeTween()) + fadeOut(exitTween()),
                ) {
                    StickerTray(
                        groups = stickerGroups,
                        stickers = stickers,
                        onSend = { s -> sendSticker(s) },
                        onAdd = { stickerImporter.launch("image/*") },
                        onManage = { tray = ComposerTray.NONE; library = true },
                    )
                }
                AnimatedVisibility(
                    visible = tray == ComposerTray.ATTACH,
                    enter = expandVertically(enterSizeTween()) + fadeIn(enterTween()),
                    exit = shrinkVertically(exitSizeTween()) + fadeOut(exitTween()),
                ) {
                    AttachTray(
                        onVoiceCall = { tray = ComposerTray.NONE; onVoiceCall() },
                        onVideoCall = { tray = ComposerTray.NONE; onVideoCall() },
                        onGallery = { tray = ComposerTray.NONE; galleryPicker.launch("image/*") },
                        onCamera = { tray = ComposerTray.NONE; startCamera() },
                        onStickers = { focus.clearFocus(); keyboard?.hide(); tray = ComposerTray.STICKERS },
                    )
                }
            }
            if (reserveBar) androidx.compose.foundation.layout.Spacer(Modifier.height(barReserve))
        }
        if (pendingStickers.isNotEmpty()) {
            StickerImportSheet(
                pending = pendingStickers,
                onChange = { index, name, meaning ->
                    pendingStickers = pendingStickers.mapIndexed { i, item ->
                        if (i == index) item.copy(name = name, meaning = meaning) else item
                    }
                },
                onRemove = { index ->
                    pendingStickers.getOrNull(index)?.file?.delete()
                    pendingStickers = pendingStickers.filterIndexed { i, _ -> i != index }
                },
                onConfirm = {
                    val batch = pendingStickers
                    pendingStickers = emptyList()
                    scope.launch(Dispatchers.IO) {
                        batch.forEach { item ->
                            graph.stickers.add(item.file, item.name, item.animated, item.meaning)
                            item.file.delete()
                        }
                    }
                },
                onDismiss = {
                    pendingStickers.forEach { it.file.delete() }
                    pendingStickers = emptyList()
                },
            )
        }
        askShot?.let { path ->
            VisionAskDialog(
                defaultQuestion = draft.ifBlank { "这是什么" },
                onSend = { question ->
                    askShot = null
                    if (draft.isNotBlank()) draft = ""
                    askAbout(path, question)
                },
                // 关掉提问框也把画面记下来：图已经发给回音了，下一句回音该知道。
                onDismiss = {
                    askShot = null
                    learnImage(path)
                },
            )
        }
        if (showVisionIntro) {
            VisionDisclosureDialog(
                onConfirm = {
                    VisionPrivacy.markSeen(context)
                    showVisionIntro = false
                    startCameraNow()
                },
                onDismiss = { showVisionIntro = false },
                body = VisionPrivacy.CHAT_DISCLOSURE,
            )
        }
    }
}

/** 看图浮层要记的消息 id 与归属：用户照片删除时连文件一起删，回音分享的图只删这条消息。 */
internal data class ViewingImage(val id: Long, val file: String, val mine: Boolean)

/**
 * 贴到底部用的滚动偏移。
 *
 * LazyList 把它和条目起点相加；[Int.MAX_VALUE] 会溢出成负数，反而回到顶部。
 * 取一个足够大、又不会溢出的值即可。
 */
private const val BottomOffset = 1_000_000

/** 贴底监听的完整输入；任一项变化都可能意味着需要重新对齐。 */
private data class BottomPinSnapshot(
    val count: Int,
    val viewportHeight: Int,
    val lastVisibleKey: Pair<Int, Int>?,
    val canScrollForward: Boolean,
    val scrolling: Boolean,
    val following: Boolean,
)

/** 气泡分组只看谁在说：文字、语音、图片、表情都算同一方的连续发言。 */
internal fun senderKey(item: ChatItem): Int = when (item) {
    is ChatItem.User, is ChatItem.UserImage, is ChatItem.UserSticker, is ChatItem.UserVoice, is ChatItem.UserFeedShare -> 0
    is ChatItem.Assistant, is ChatItem.AssistantImage, is ChatItem.AssistantVoice,
    is ChatItem.AssistantSticker,
    -> 1
    else -> 2
}



/** 空聊天：不要留一整块灰。给回音一张脸、一句话和一个明确的下一步。 */
@Composable
private fun EmptyChatPrompt(
    name: String,
    configured: Boolean,
    onConfigure: () -> Unit,
    avatar: @Composable () -> Unit,
) {
    val palette = LocalLilyPalette.current
    Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(SizeTokens.avatarStage)) { avatar() }
        Spacer(Modifier.height(Space.xl))
        Text(
            name,
            color = palette.ink,
            fontSize = TypeScale.title.size,
            lineHeight = TypeScale.title.line,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(Space.sm))
        Text(
            if (configured) "今天想聊点什么？" else "我还差一步就能开口了。",
            color = palette.ink2,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            textAlign = TextAlign.Center,
        )
        if (!configured) {
            Spacer(Modifier.height(Space.xl))
            LilyButton(onClick = onConfigure, text = "去配置模型")
            Spacer(Modifier.height(Space.sm))
            Text(
                "在「我的 → 模型与接口」填好地址和 Key，就能开始。",
                color = palette.ink2,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(Radius.md))
                    .background(palette.surface2)
                    .padding(horizontal = Space.lg, vertical = Space.sm),
            )
        } else {
            Spacer(Modifier.height(Space.sm))
            Text(
                "在下面说第一句吧。",
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        }
    }
}
