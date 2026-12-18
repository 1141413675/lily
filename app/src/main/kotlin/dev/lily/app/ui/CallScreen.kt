package dev.lily.app.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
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
    /** 视频通话：接通后自动打开「给回音看」的镜头；角色不会出画面。 */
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
    val activity = LocalActivity.current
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
                    Text(stringResource(R.string.ui_auto_aaa5f2e9f0), color = if (captionsOpen) palette.accent else palette.ink2)
                }
            }
        } else {
            null
        },
    )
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
