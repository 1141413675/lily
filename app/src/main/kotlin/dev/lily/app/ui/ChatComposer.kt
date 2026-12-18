package dev.lily.app.ui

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
import androidx.compose.ui.draw.drawWithContent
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
import androidx.compose.ui.unit.Dp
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatInput(
    text: String,
    onChange: (String) -> Unit,
    session: AgentSession,
    busy: Boolean,
    answering: Boolean,
    voice: VoiceSend,
    tray: ComposerTray,
    replyTo: ChatItem.Quote?,
    /** 正在编辑已发出去的那一条：发送只改正文，不启动新一轮。 */
    editing: Boolean,
    onCancelEdit: () -> Unit,
    onSubmitEdit: (String) -> Unit,
    peerName: String,
    configured: Boolean,
    onNotConnected: () -> Unit,
    onClearReply: () -> Unit,
    onSent: (String) -> Unit,
    onEffect: (ScreenEffect) -> Unit,
    onToggleAttach: () -> Unit,
    onGallery: () -> Unit,
    onCamera: () -> Unit,
    onStartVoice: () -> Boolean,
    onStopVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    micGranted: Boolean,
    onRequestMic: () -> Unit,
    onDismissVoice: () -> Unit,
    /** 打字时按中文名/情绪标签联想出的表情，点一下即发送。 */
    /** 聊天页底栏嵌在输入区下方：手势区交给底栏，输入条只留一点呼吸。 */
    docked: Boolean = false,
    suggestions: List<StickerStore.Sticker> = emptyList(),
    onSendSticker: (StickerStore.Sticker) -> Unit = {},
) {
    val palette = LocalLilyPalette.current
    val haptic = LocalHapticFeedback.current
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    // 提交层会把回复期间的新消息排进下一批，所以输入框不再因 busy 被禁用。
    val canSend = text.isNotBlank()
    val voiceEnabled = true
    // 进入编辑时把焦点放回输入框，键盘跟着起来；取消或发出去后自然收起。
    val editFocus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(editing) {
        if (editing) {
            runCatching { editFocus.requestFocus() }
            keyboard?.show()
        }
    }
    // 点右侧麦克风直接进入录音面板；文字输入框始终保留，点输入框即可回到键盘。
    val startVoice by rememberUpdatedState(onStartVoice)
    val stopVoice by rememberUpdatedState(onStopVoice)
    val cancelVoice by rememberUpdatedState(onCancelVoice)
    // 面板展开但还没长按麦克风：点输入栏右侧麦克风展开/收起，不立刻开录。
    var voicePanel by rememberSaveable { mutableStateOf(false) }
    // 录音的短提示（太短/已取消/没权限），1.6 秒后自己收起。
    var holdHint by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(holdHint) {
        if (holdHint != null) {
            kotlinx.coroutines.delay(1600)
            holdHint = null
        }
    }
    // 长按发送键：先挑一个效果，再连消息一起放出去。
    var sendPicker by remember { mutableStateOf(false) }
    fun send(effect: ScreenEffect? = null) {
        if (!canSend) return
        // 编辑态：只改原来那条的正文，不启动新一轮，也不清掉回音的回复。
        if (editing) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onSubmitEdit(text)
            onChange(""); onCancelEdit(); focus.clearFocus(); keyboard?.hide()
            return
        }
        // 没配置时不伪造一条消息，只在输入区上方说明并给「去设置」。
        if (!configured) { onNotConnected(); return }
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        when (session.submit(text, quote = replyTo)) {
            AgentSession.Submit.Busy, AgentSession.Submit.Empty -> Unit
            AgentSession.Submit.NotConfigured -> {
                // 气泡已经落进聊天并标了「没发出去」，输入框不再留着同一句，免得发两次。
                onNotConnected()
                onChange(""); onClearReply()
            }
            else -> {
                onSent(text)
                onChange(""); onClearReply(); focus.clearFocus(); keyboard?.hide()
                effect?.let(onEffect)
            }
        }
    }
    // 聊天页没有底栏，输入区贴着屏幕底；补上导航栏 inset，既避让手势条，
    // 也让「按住说话」上滑取消不会触发系统上滑回桌面。键盘弹出时 ime 已含这条 inset，不再叠加。
    // 键盘收起时再留 10dp 呼吸位，输入条和「按住说话」一起抬高，而不是只把背景色顶到手势区。
    val imeOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    // 这台设备的导航栏 inset 只有 2px，靠它避不开手势区；改用系统手势区高度兜底，
    // 再加 8dp 间距，保证「按住说话」的上滑取消不会从手势区里起手。键盘弹起时不再叠加。
    val gestureBottom = WindowInsets.systemGestures.asPaddingValues().calculateBottomPadding()
    // 键盘起落时这段间距跟着 180ms 过渡，避免输入条在最后几帧突然平移。
    val bottomPad by animateDpAsState(
        targetValue = if (imeOpen || docked) Space.xs else maxOf(gestureBottom, Space.lg) + Space.sm,
        animationSpec = tween(if (LocalMotionEnabled.current) Motion.base else 0, easing = Motion.easing),
        label = "inputBottom",
    )
    val darkBar = palette.isDark
    Column(
        // 面板开着时，底部安全区由面板自己让，输入框不再重复留白。
        modifier = (if (imeOpen || tray != ComposerTray.NONE || docked) Modifier else Modifier.navigationBarsPadding())
            .fillMaxWidth()
            .background(
                Brush.verticalGradient(
                    listOf(
                        palette.surface.copy(alpha = if (darkBar) 0.40f else 0.52f),
                        palette.surface.copy(alpha = if (darkBar) 0.66f else 0.80f),
                        palette.surface.copy(alpha = if (darkBar) 0.80f else 0.92f),
                    ),
                ),
            )
            .drawWithContent {
                drawContent()
                val line = SizeTokens.hairline.toPx()
                drawRect(
                    color = palette.line.copy(alpha = 0.7f),
                    size = androidx.compose.ui.geometry.Size(size.width, line),
                )
            },
    ) {
        Column {
            // 编辑态：说明这一条发出去只会改原文，不会让回音重新回答。
            AnimatedVisibility(
                visible = editing,
                enter = expandVertically(sizeTween()) + fadeIn(enterTween()),
                exit = shrinkVertically(sizeTween()) + fadeOut(exitTween()),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = null,
                        tint = palette.accent,
                        modifier = Modifier.size(IconSize.sm),
                    )
                    Text(
                        "编辑这条消息",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.accent,
                        modifier = Modifier.weight(1f).padding(start = Space.xs),
                    )
                    IconButton(onClick = onCancelEdit, modifier = Modifier.size(SizeTokens.touchTarget)) {
                        Icon(Icons.Outlined.Close, contentDescription = "取消编辑", modifier = Modifier.size(IconSize.sm))
                    }
                }
            }
            // 引用条：告诉用户现在回的是哪一句，发送后自动消失。
            // 用 240ms 高度展开/收起，输入区跟着平滑上移，不再瞬间跳一格。
            var shownQuote by remember { mutableStateOf(replyTo) }
            if (replyTo != null) shownQuote = replyTo
            AnimatedVisibility(
                visible = replyTo != null,
                enter = expandVertically(sizeTween()) + fadeIn(enterTween()),
                exit = shrinkVertically(sizeTween()) + fadeOut(exitTween()),
            ) {
                shownQuote?.let { q ->
                    Row(
                        Modifier.fillMaxWidth().padding(start = Space.lg, end = Space.sm, top = Space.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.width(Space.imageGap).height(32.dp).background(palette.line2))
                        Column(Modifier.weight(1f).padding(start = Space.sm)) {
                            Text(
                                "回复 ${if (q.fromMe) "你" else peerName}",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink2,
                            )
                            Text(
                                q.text.replace('\n', ' '),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                        IconButton(onClick = onClearReply, modifier = Modifier.size(SizeTokens.touchTarget)) {
                            Icon(Icons.Outlined.Close, contentDescription = "取消回复", modifier = Modifier.size(IconSize.sm))
                        }
                    }
                }
            }
            VoiceSendStatus(voice, onDismissVoice)
            holdHint?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            // 打字出表情：候选条贴在输入框上方，点一下直接发送；打「难过」「被夸」也能出。
            AnimatedVisibility(
                visible = suggestions.isNotEmpty(),
                enter = expandVertically(sizeTween()) + fadeIn(enterTween()),
                exit = shrinkVertically(sizeTween()) + fadeOut(exitTween()),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(start = Space.lg, end = Space.lg, top = Space.xs),
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    suggestions.forEach { sticker ->
                        Column(
                            Modifier.width(58.dp)
                                .clip(RoundedCornerShape(Radius.md))
                                .clickable { onSendSticker(sticker) }
                                .padding(vertical = 4.dp, horizontal = 2.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            SubcomposeAsyncImage(
                                model = File(sticker.file),
                                contentDescription = sticker.name,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.size(40.dp),
                                loading = {},
                                error = {},
                            )
                            Text(
                                sticker.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.ink2,
                                maxLines = 1,
                                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            if (voicePanel || voice == VoiceSend.Recording) {
                // 设计稿 voice-panel：取消 / 波形与计时 / 发送，固定在底部。
                // 只展开面板不开录；长按中间麦克风说话，滑到左右按钮再松手。
                VoiceRecordPanel(
                    recording = voice == VoiceSend.Recording,
                    onStart = {
                        if (!micGranted) {
                            onRequestMic()
                            false
                        } else {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            startVoice()
                        }
                    },
                    onCancel = {
                        cancelVoice()
                        voicePanel = false
                        holdHint = "已取消"
                    },
                    onSend = { elapsedMs ->
                        voicePanel = false
                        if (elapsedMs < 1_000) {
                            cancelVoice()
                            holdHint = "太短了"
                        } else {
                            stopVoice()
                        }
                    },
                )
            } else {
            // WhatsApp 骨架：框内左表情、右拍摄；框外一个按钮在键盘与麦克风之间切换，有文字时变发送。
            Row(
                Modifier.fillMaxWidth().padding(
                    start = Space.lg,
                    end = Space.lg,
                    top = Space.xs,
                    // 键盘弹起时只吃 ime inset，不再额外叠加这段间距。
                    bottom = bottomPad,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // 左：加号（相册 / 拍照 / 表情），跟设计稿一样放在输入框外。
                IconButton(onClick = onToggleAttach, modifier = Modifier.size(SizeTokens.touchTarget)) {
                    Icon(Icons.Outlined.Add, contentDescription = "更多", tint = palette.ink, modifier = Modifier.size(IconSize.xl))
                }
                Surface(
                    shape = RoundedCornerShape(Radius.pill),
                    color = palette.surface2,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(
                        Modifier.heightIn(min = 40.dp).padding(horizontal = Space.xl),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) {
                            Text(
                                "说点什么",
                                fontSize = TypeScale.body.size,
                                lineHeight = TypeScale.body.line,
                                color = palette.ink3,
                            )
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = onChange,
                            modifier = Modifier.fillMaxWidth().focusRequester(editFocus),
                            textStyle = TextStyle(
                                fontSize = TypeScale.body.size,
                                lineHeight = TypeScale.body.line,
                                color = palette.ink,
                            ),
                            cursorBrush = SolidColor(palette.accent),
                            maxLines = 4,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                        )
                    }
                }
                Spacer(Modifier.width(Space.sm))
                if (sendPicker) {
                    SendEffectDialog(
                        onPick = { picked ->
                            sendPicker = false
                            send(picked)
                        },
                        onDismiss = { sendPicker = false },
                    )
                }
                // 右侧：停止 / 发送 / 麦克风。跟设计稿一样是透明图标键，不加底色圆。
                Box(Modifier.size(SizeTokens.touchTarget), contentAlignment = Alignment.Center) {
                    when {
                        busy && !answering && text.isBlank() -> Box(
                            Modifier.size(SizeTokens.touchTarget).clip(CircleShape)
                                .clickable(onClick = session::stop),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Outlined.Stop, contentDescription = stringResource(R.string.chat_stop), tint = palette.ink, modifier = Modifier.size(IconSize.xl))
                        }
                        canSend -> Box(
                            Modifier.size(SizeTokens.touchTarget).clip(CircleShape).combinedClickable(
                                onClick = { send() },
                                onLongClick = { sendPicker = true },
                            ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.Send,
                                contentDescription = stringResource(R.string.chat_send),
                                tint = palette.ink,
                                modifier = Modifier.size(IconSize.xl),
                            )
                        }
                        else -> Box(
                            Modifier
                                .size(SizeTokens.touchTarget)
                                .clip(CircleShape)
                                .clickable(enabled = voiceEnabled) {
                                    // 第一次点按只展开语音面板；真正录音由面板里的麦克风长按触发。
                                    voicePanel = true
                                    focus.clearFocus()
                                    keyboard?.hide()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.Mic,
                                contentDescription = stringResource(R.string.chat_voice_record),
                                tint = palette.ink.copy(alpha = if (voiceEnabled) 1f else 0.38f),
                                modifier = Modifier.size(IconSize.xl),
                            )
                        }
                    }
                }
            }
            }
        }
    }
}

/**
 * 设计稿 voice-panel：录音中底部显示「正在听 · 0:04」、波形，
 * 以及取消 / 64dp 黑色麦克风 / 发送。不再使用全屏微信式按住浮层。
 */
