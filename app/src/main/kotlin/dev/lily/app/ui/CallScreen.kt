package dev.lily.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Headset
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material.icons.outlined.SwitchCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.vision.Camera2StillCamera
import dev.lily.app.vision.VisionCameraPreview
import dev.lily.app.vision.VisionDisclosureDialog
import dev.lily.app.vision.VisionPrivacy
import dev.lily.app.voice.CallController
import dev.lily.app.voice.CallState
import kotlinx.coroutines.delay

/** 语音通话浮层。系统返回或收起通话不会结束正在进行的语音。 */
@Composable
internal fun CallScreen(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    startOutgoing: Boolean,
    /** 视频通话：接通后自动打开「给她看」的镜头；角色不会出画面。 */
    startWithCamera: Boolean = false,
    onOutgoingHandled: () -> Unit,
    onMinimize: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenChat: () -> Unit,
    onEnd: () -> Unit,
) {
    val controller = conversation.call
    val state by controller.state.collectAsStateWithLifecycle()
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    val question by conversation.session.question.collectAsStateWithLifecycle()
    val approval by conversation.session.approval.collectAsStateWithLifecycle()
    val mic = rememberMicPermission()
    val context = LocalContext.current
    // 「给角色看」：先过第一次说明，再要相机权限，最后才开取景；随时能停。
    var visionIntro by remember { mutableStateOf(false) }
    var pendingWatch by remember { mutableStateOf(false) }
    var cameraOpen by remember { mutableStateOf(false) }
    // 看不了画面时要把原因说出来，不能点了像没点。
    var watchHint by remember { mutableStateOf<String?>(null) }
    var frontCamera by remember { mutableStateOf(false) }
    val cameraPermission = rememberCameraPermission { grantedNow ->
        if (!grantedNow) {
            pendingWatch = false
            Toast.makeText(context, "需要相机权限才能查看画面", Toast.LENGTH_SHORT).show()
            watchHint = "需要相机权限才能看画面。"
        }
    }
    val camera = remember { Camera2StillCamera(context) }
    var outgoingPermissionRequested by rememberSaveable { mutableStateOf(false) }
    var retryOutgoing by rememberSaveable { mutableStateOf(false) }
    var acceptRequested by rememberSaveable { mutableStateOf(false) }
    var captionsOpen by rememberSaveable { mutableStateOf(false) }

    // 默认轮次通话需要识别和朗读，实时通道单独配置。
    val runtime = settings.runtime
    val ready = (runtime.asr().configured && runtime.tts(settings.persona.voice, settings.persona.gender).configured) ||
        (settings.realtimeEnabled && runtime.realtime().configured)
    // 振铃 / 接通 / 来电全部来自 CallState，界面不再自己拼。
    val ringing = state.ringing
    val inVoiceMode = state.connected
    val incoming = state.incomingRinging
    // 紧凑屏只收动作带和舞台的留白，键本身不缩。
    val compact = LocalConfiguration.current.screenHeightDp < 700

    // 通话中不让屏幕熄灭：手机放在桌上时能一直看着通话，而不是黑屏后自己断掉。
    val activity = LocalContext.current as? Activity
    DisposableEffect(inVoiceMode, activity) {
        if (inVoiceMode) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    // 挂断由控制器记为 ENDED；界面只对这一个状态收尾，不再自己记「刚才是不是在通话」。
    LaunchedEffect(state.status) {
        if (state.status == CallState.Status.ENDED) {
            delay(250)
            onEnd()
        }
    }
    LaunchedEffect(startOutgoing, retryOutgoing, mic.granted, ready, state.active) {
        if ((!startOutgoing && !retryOutgoing) || state.active || !ready) return@LaunchedEffect
        if (mic.granted) {
            controller.startCall()
            retryOutgoing = false
            if (startOutgoing) onOutgoingHandled()
        } else if (!outgoingPermissionRequested) {
            outgoingPermissionRequested = true
            mic.request()
        }
    }
    LaunchedEffect(acceptRequested, mic.granted, incoming) {
        if (acceptRequested && incoming && mic.granted) {
            acceptRequested = false
            controller.connectNow()
        }
    }
    fun hangUp() {
        controller.endCall()
        onEnd()
    }
    fun beginWatch() {
        if (!state.connected) return
        if (!cameraPermission.granted) {
            pendingWatch = true
            cameraPermission.request()
            return
        }
        cameraOpen = true
    }
    LaunchedEffect(pendingWatch, cameraPermission.granted) {
        if (pendingWatch && cameraPermission.granted) {
            pendingWatch = false
            beginWatch()
        }
    }
    LaunchedEffect(cameraOpen) {
        if (cameraOpen && !controller.startWatching(camera)) {
            camera.release()
            cameraOpen = false
            watchHint = "画面没能打开，稍后再试。"
        }
    }
    LaunchedEffect(state.watching) {
        if (!state.watching) cameraOpen = false
    }
    // 视频通话：接通后自动开镜头；语音通话不受影响。
    LaunchedEffect(startWithCamera, state.connected) {
        if (startWithCamera && state.connected && !state.watching) beginWatch()
    }
    DisposableEffect(Unit) {
        onDispose {
            controller.stopWatching()
            camera.shutdown()
        }
    }
    LaunchedEffect(state.active) {
        if (!state.active) {
            controller.stopWatching()
            cameraOpen = false
        }
    }
    BackHandler {
        if (inVoiceMode) {
            onMinimize()
        } else if (ringing) {
            hangUp()
        } else {
            onEnd()
        }
    }

    val name = settings.persona.nameOr(stringResource(R.string.app_name))
    val palette = LocalLilyPalette.current
    // 通话页不再自带调色板：背景、控制键、挂断全部取自 DesignTokens。
    val background = palette.surface2
    val controlColor = palette.surface2
    val hangupColor = palette.danger

    Box(Modifier.fillMaxSize().background(background)) {
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
        CallHeader(
            graph = graph,
            portrait = conversation.portrait,
            incoming = incoming,
            inVoiceMode = inVoiceMode,
            connected = state.connected,
            captionsOpen = captionsOpen,
            onMinimize = onMinimize,
            onToggleCaptions = { captionsOpen = !captionsOpen },
        )
        if (inVoiceMode) {
            VoiceStage(state, controller, graph, conversation.portrait, name, Modifier.weight(1f))
            if (captionsOpen) CallCaptions(state, name)
        } else {
            WaitingStage(graph, conversation.portrait, state, name, Modifier.weight(1f))
        }

        Column(Modifier.fillMaxWidth().padding(horizontal = Space.xl)) {
            if (!settings.configured) {
                BannerText(stringResource(R.string.banner_models), stringResource(R.string.banner_models_action), onOpenSettings)
            } else if (!ready) {
                BannerText(stringResource(R.string.call_voice_unconfigured), stringResource(R.string.banner_models_action), onOpenSettings)
            }
            if (!mic.granted && (!incoming || acceptRequested)) {
                BannerText(stringResource(R.string.call_mic_permission), stringResource(R.string.call_mic_action), mic.request)
            }
            if (question != null || approval != null) {
                BannerText(stringResource(R.string.call_need_confirm), stringResource(R.string.call_go_chat), onOpenChat)
            }

            when {
                ringing -> Column(
                    Modifier.fillMaxWidth()
                        .padding(start = Space.xl, end = Space.xl, top = Space.lg, bottom = if (compact) Space.xxl else 64.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (incoming) {
                        // 只在这条分支出现接听 / 拒接；呼出永远没有「接通」。
                        Row(horizontalArrangement = Arrangement.spacedBy(Space.group)) {
                            CallPrimary(
                                color = hangupColor,
                                icon = Icons.Outlined.CallEnd,
                                label = "拒接",
                                iconTint = palette.accentInk,
                                onClick = ::hangUp,
                            )
                            CallPrimary(
                                color = palette.ink,
                                icon = Icons.Outlined.Call,
                                label = stringResource(R.string.call_answer),
                                iconTint = palette.accentInk,
                                onClick = {
                                    if (mic.granted) controller.connectNow()
                                    else {
                                        acceptRequested = true
                                        mic.request()
                                    }
                                },
                            )
                        }
                    } else {
                        CallPrimary(
                            color = hangupColor,
                            icon = Icons.Outlined.CallEnd,
                            label = stringResource(R.string.cancel),
                            iconTint = palette.accentInk,
                            onClick = ::hangUp,
                        )
                    }
                }
                state.active -> Column(
                    Modifier.fillMaxWidth()
                        .padding(start = Space.xl, end = Space.xl, top = Space.lg, bottom = if (compact) Space.xxl else 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.group)) {
                        CallControl(
                            color = if (state.muted) palette.accentSoft else controlColor,
                            icon = if (state.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                            iconTint = if (state.muted) palette.accentOnSoft else palette.ink,
                            label = stringResource(if (state.muted) R.string.call_unmute else R.string.call_mute),
                            onClick = { controller.setMuted(!state.muted) },
                        )
                        CallControl(
                            color = if (state.speakerOn) palette.accentSoft else controlColor,
                            icon = if (state.speakerOn) Icons.AutoMirrored.Outlined.VolumeUp else Icons.Outlined.Headset,
                            iconTint = if (state.speakerOn) palette.accentOnSoft else palette.ink,
                            label = stringResource(if (state.speakerOn) R.string.call_speaker else R.string.call_earpiece),
                            onClick = { controller.setSpeaker(!state.speakerOn) },
                        )
                        CallControl(
                            color = if (state.watching) palette.accentSoft else controlColor,
                            icon = Icons.Outlined.CameraAlt,
                            iconTint = if (state.watching) palette.accentOnSoft else palette.ink,
                            label = "看画面",
                            onClick = {
                                when {
                                    state.watching -> controller.stopWatching()
                                    // 实时通道是一条不中断的声音流，塞不进画面：先讲清楚，别让人以为点坏了。
                                    state.mode == CallState.Mode.REALTIME ->
                                        watchHint = "实时通话是一条不中断的声音通道，塞不进照片。切到「轮次」通话后就能边看边聊。"
                                    !state.connected -> watchHint = "还没接通，等接通后再看。"
                                    !VisionPrivacy.seen(context) -> visionIntro = true
                                    else -> beginWatch()
                                }
                            },
                        )
                    }
                    watchHint?.let { hint ->
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.ink2,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = Space.sm),
                        )
                    }
                    Spacer(Modifier.height(Space.group))
                    CallPrimary(
                        color = hangupColor,
                        icon = Icons.Outlined.CallEnd,
                        label = stringResource(R.string.call_hangup),
                        iconTint = palette.accentInk,
                        onClick = ::hangUp,
                    )
                }
                else -> Row(
                    Modifier.fillMaxWidth()
                        .padding(start = Space.xl, end = Space.xl, top = Space.lg, bottom = if (compact) Space.xxl else 48.dp),
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    Button(
                        onClick = onEnd,
                        modifier = Modifier.weight(1f).heightIn(min = SizeTokens.rowSingle),
                        shape = RoundedCornerShape(Radius.pill),
                    ) { Text(stringResource(R.string.call_close)) }
                    OutlinedButton(
                        enabled = ready,
                        onClick = {
                            retryOutgoing = true
                            if (!mic.granted) {
                                outgoingPermissionRequested = true
                                mic.request()
                            }
                        },
                        modifier = Modifier.weight(1f).heightIn(min = SizeTokens.rowSingle),
                        shape = RoundedCornerShape(Radius.pill),
                    ) { Text(stringResource(R.string.call_retry)) }
                }
            }
        }
        }
        if (cameraOpen) {
            VisionOverlay(
                camera = camera,
                front = frontCamera,
                watching = state.watching,
                onToggleLens = { frontCamera = !frontCamera },
                onStop = {
                    controller.stopWatching()
                    cameraOpen = false
                },
            )
        }
        if (visionIntro) {
            VisionDisclosureDialog(
                onConfirm = {
                    VisionPrivacy.markSeen(context)
                    visionIntro = false
                    beginWatch()
                },
                onDismiss = { visionIntro = false },
            )
        }
    }
}

@Composable
private fun CallHeader(
    graph: AppGraph,
    portrait: dev.lily.app.portrait.PortraitStore,
    incoming: Boolean,
    inVoiceMode: Boolean,
    connected: Boolean,
    captionsOpen: Boolean,
    onMinimize: () -> Unit,
    onToggleCaptions: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilyTopBar(
        // 名字和状态都在舞台里，顶栏只保留收起和字幕两个动作。
        title = "",
        // 与通话舞台同色、不画分隔线：顶部不能再像普通二级页那样压一条白栏。
        background = palette.surface2,
        divider = false,
        onBack = if (inVoiceMode) onMinimize else null,
        action = if (inVoiceMode) {
            {
                TextButton(
                    onClick = onToggleCaptions,
                    modifier = Modifier.semantics {
                        stateDescription = if (captionsOpen) "已打开" else "已关闭"
                    },
                ) {
                    Text("字幕", color = if (captionsOpen) palette.accent else palette.ink2)
                }
            }
        } else {
            null
        },
    )
}

@Composable
private fun WaitingStage(graph: AppGraph, portrait: dev.lily.app.portrait.PortraitStore, state: CallState, name: String, modifier: Modifier) {
    val ringing = state.ringing
    val palette = LocalLilyPalette.current
    Column(
        modifier.fillMaxWidth().padding(horizontal = Space.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (ringing || state.missed) {
            Box(
                Modifier.size(SizeTokens.avatarRing).background(palette.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) { PortraitAvatar(graph, SizeTokens.avatarProfile, store = portrait) }
            Text(name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = Space.lg))
            Text(
                when {
                    state.missed -> stringResource(R.string.call_missed_title)
                    state.incoming -> "${name}想和你说话"
                    else -> "等待${name}接听…"
                },
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.missed) palette.danger else palette.ink2,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Space.xs).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        state.message?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.missed) palette.ink2 else palette.danger,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Space.lg),
            )
        }
    }
}

@Composable
private fun VoiceStage(
    state: CallState,
    controller: CallController,
    graph: AppGraph,
    portrait: dev.lily.app.portrait.PortraitStore,
    name: String,
    modifier: Modifier,
) {
    val palette = LocalLilyPalette.current
    val speaking = state.phase == CallState.Phase.SPEAKING
    val spectrum = controller.spectrum.collectAsStateWithLifecycle()
    val interrupt = if (speaking) {
        Modifier.clickable(onClickLabel = "打断语音", role = Role.Button, onClick = controller::interrupt)
    } else {
        Modifier
    }
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        CallTopStatus(
            state = state,
            palette = palette,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = Space.xl),
        )
        Column(
            Modifier.align(Alignment.Center).padding(horizontal = Space.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 舞台只有一个主角：这颗圆。听 / 想 / 说都靠圆内波形与三点呼吸表达。
            Box(
                Modifier.size(168.dp).then(interrupt),
                contentAlignment = Alignment.Center,
            ) {
                CallOrb(phase = state.phase, spectrum = spectrum.value)
            }
            Spacer(Modifier.height(20.dp))
            Text(
                name,
                style = TextStyle(fontSize = TypeScale.title.size, lineHeight = TypeScale.title.line),
                fontWeight = FontWeight.SemiBold,
                color = palette.ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(Space.xs))
            CallStatusLine(state, palette)
            if (state.muted) {
                Row(
                    Modifier.padding(top = Space.sm)
                        .clip(CircleShape)
                        .background(palette.accentSoft)
                        .padding(horizontal = Space.sm, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Outlined.MicOff,
                        contentDescription = null,
                        tint = palette.accentOnSoft,
                        modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "静音",
                        style = TextStyle(fontSize = TypeScale.label.size, lineHeight = TypeScale.label.line),
                        color = palette.accentOnSoft,
                    )
                }
            }
            state.message?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.danger,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Space.lg).clickable { controller.dismissMessage() },
                )
            }
        }
    }
}

/** 名字下面只放事实：连接中转圈，其余写一句角色在做什么。 */
@Composable
private fun CallStatusLine(state: CallState, palette: LilyPalette) {
    when {
        state.phase == CallState.Phase.CONNECTING -> SpinningArc(
            modifier = Modifier.size(IconSize.sm),
            color = palette.ink2,
        )
        state.phase == CallState.Phase.THINKING || state.phase == CallState.Phase.TRANSCRIBING -> Text(
            stringResource(R.string.call_thinking),
            style = TextStyle(
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            ),
            color = palette.ink3,
            textAlign = TextAlign.Center,
        )
        else -> Text(
            phaseDescription(state.phase, muted = false),
            style = TextStyle(
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            ),
            color = palette.ink3,
            textAlign = TextAlign.Center,
        )
    }
}

/** 顶部只有状态小字：通话中 · MM:SS。 */
@Composable
private fun CallTopStatus(state: CallState, palette: LilyPalette, modifier: Modifier = Modifier) {
    var seconds by remember(state.connectedAt) { mutableStateOf(0L) }
    LaunchedEffect(state.connectedAt) {
        while (true) {
            seconds = ((System.currentTimeMillis() - state.connectedAt) / 1000).coerceAtLeast(0)
            kotlinx.coroutines.delay(1000)
        }
    }
    Text(
        "通话中 · %02d:%02d".format(seconds / 60, seconds % 60),
        style = TextStyle(
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            fontFeatureSettings = "tnum",
        ),
        color = palette.ink3,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

/** 通话页中间那颗圆：听是黑底白波形，想是三点呼吸，说是浅灰底黑波形。 */
@Composable
private fun CallOrb(phase: CallState.Phase, spectrum: FloatArray, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    val listening = phase == CallState.Phase.LISTENING
    val speaking = phase == CallState.Phase.SPEAKING
    val thinking = phase == CallState.Phase.THINKING || phase == CallState.Phase.TRANSCRIBING
    Box(
        modifier
            .size(168.dp)
            .clip(CircleShape)
            .background(if (listening) palette.accent else palette.surface2),
        contentAlignment = Alignment.Center,
    ) {
        when {
            listening -> WaveformBars(color = palette.accentInk, spectrum = spectrum)
            speaking -> WaveformBars(color = palette.ink, spectrum = spectrum)
            thinking -> PulsingDots(dotSize = 8.dp, gap = 6.dp, color = palette.ink3, description = "在想")
            else -> SpinningArc(size = IconSize.lg, color = palette.ink2, description = "正在连接")
        }
    }
}

/**
 * 圆内的七段真实声纹：每根柱子对应一个频段，高度只由当前 PCM 频谱决定。
 * 安静时保留 6dp 的短柱作为静止形态；不再叠加固定的呼吸波，避免看起来像假跳。
 */
@Composable
private fun WaveformBars(color: Color, spectrum: FloatArray, modifier: Modifier = Modifier) {
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(7) { i ->
            val energy = spectrum.getOrElse(i) { 0f }.coerceIn(0f, 1f)
            val h = (6.dp + 46.dp * energy).coerceAtMost(52.dp)
            Box(
                Modifier
                    .width(3.dp)
                    .height(h)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

/** 状态由图形承担，但读屏软件仍然需要一句话，所以这里把阶段翻译成语音描述。 */
private fun phaseDescription(phase: CallState.Phase, muted: Boolean): String = when {
    phase == CallState.Phase.SPEAKING -> "正在说"
    phase == CallState.Phase.CONNECTING -> "正在连接"
    phase == CallState.Phase.THINKING || phase == CallState.Phase.TRANSCRIBING -> "在想"
    muted -> "麦克风已静音"
    else -> "正在听你说"
}

@Composable
private fun CallCaptions(state: CallState, name: String) {
    val palette = LocalLilyPalette.current
    val reply = state.reply?.takeIf { it.isNotBlank() && it != "(语音回复)" && it != "（语音回复）" }
    val heard = state.heard?.takeIf { it.isNotBlank() }
    val showReply = reply != null && (state.phase == CallState.Phase.SPEAKING || heard == null)
    // §5：卡片走 LilyCard（不描边分层）。
    LilyCard(
        modifier = Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.sm),
    ) {
        Column(Modifier.padding(Space.lg).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(if (showReply) name else if (heard != null) "你" else "字幕", style = MaterialTheme.typography.labelMedium)
            Text(
                (if (showReply) reply else heard) ?: "开始说话后，字幕会显示在这里。",
                style = MaterialTheme.typography.bodySmall,
                color = palette.ink2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Space.xs),
            )
        }
    }
}

/** 次级控制：56dp 圆 + 12.5 标签，键间距由外层 24dp 控制。 */
@Composable
private fun CallControl(
    color: Color,
    icon: ImageVector,
    label: String,
    iconTint: Color,
    onClick: () -> Unit,
) {
    CallButton(
        diameter = 64.dp,
        iconSize = IconSize.xl,
        color = color,
        icon = icon,
        label = label,
        iconTint = iconTint,
        onClick = onClick,
    )
}

/** 主键：挂断 / 接听 / 拒接 / 取消，72dp，按下有轻触反馈。 */
@Composable
private fun CallPrimary(
    color: Color,
    icon: ImageVector,
    label: String,
    iconTint: Color,
    onClick: () -> Unit,
) {
    CallButton(
        diameter = 64.dp,
        iconSize = IconSize.xl,
        color = color,
        icon = icon,
        label = label,
        iconTint = iconTint,
        onClick = onClick,
        haptic = true,
    )
}

@Composable
private fun CallButton(
    diameter: Dp,
    iconSize: Dp,
    color: Color,
    icon: ImageVector,
    label: String,
    iconTint: Color,
    onClick: () -> Unit,
    haptic: Boolean = false,
) {
    val motion = LocalMotionEnabled.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && motion) 0.96f else 1f,
        animationSpec = tween(if (motion) Motion.press else 0, easing = Motion.easing),
        label = "call-press",
    )
    val hapticFeedback = LocalHapticFeedback.current
    Box(
        Modifier.size(diameter)
            .clip(CircleShape)
            .background(color)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = label,
            ) {
                if (haptic) hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = label, tint = iconTint, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun BannerText(text: String, action: String, onClick: () -> Unit) {
    LilyInlineNotice(
        text = text,
        modifier = Modifier.padding(top = Space.lg),
        actionLabel = action,
        onAction = onClick,
    )
}

internal class MicPermission(val granted: Boolean, val request: () -> Unit)

/** RECORD_AUDIO 运行时权限；回到前台时重新读一次，用户可能在系统设置里改过。 */
@Composable
internal fun rememberMicPermission(): MicPermission {
    val context = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) granted = check() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return MicPermission(granted) { launcher.launch(Manifest.permission.RECORD_AUDIO) }
}

internal class CameraPermission(val granted: Boolean, val request: () -> Unit)

/** CAMERA 运行时权限；「给角色看」要用 App 内取景，不能用系统相机。 */
@Composable
internal fun rememberCameraPermission(onResult: (Boolean) -> Unit = {}): CameraPermission {
    val context = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
        onResult(it)
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) granted = check() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return CameraPermission(granted) { launcher.launch(Manifest.permission.CAMERA) }
}

/** 通话里的取景浮层：只为了对准，画面本身不会录下来。 */
@Composable
private fun VisionOverlay(
    camera: Camera2StillCamera,
    front: Boolean,
    watching: Boolean,
    onToggleLens: () -> Unit,
    onStop: () -> Unit,
) {
    BackHandler(onBack = onStop)
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        VisionCameraPreview(camera, front, Modifier.fillMaxSize())
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(Space.lg)) {
            Text(
                if (watching) "正在看" else "就到这里",
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
            )
            Text(
                VisionPrivacy.OVERLAY_NOTE,
                color = Color.White.copy(alpha = 0.72f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = Space.xs),
            )
        }
        Row(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = Space.xl),
            horizontalArrangement = Arrangement.spacedBy(Space.lg),
        ) {
            VisionPill(Icons.Outlined.SwitchCamera, "换镜头", onToggleLens)
            VisionPill(Icons.Outlined.Close, "先不看了", onStop)
        }
    }
}

@Composable
private fun VisionPill(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(Radius.pill))
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(IconSize.md))
        Spacer(Modifier.size(Space.xs))
        Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}
