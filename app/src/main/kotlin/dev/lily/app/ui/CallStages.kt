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

@Composable
internal fun WaitingStage(graph: AppGraph, portrait: dev.lily.app.portrait.PortraitStore, state: CallState, name: String, modifier: Modifier) {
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
internal fun VoiceStage(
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
internal fun CallStatusLine(state: CallState, palette: LilyPalette) {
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
internal fun CallTopStatus(state: CallState, palette: LilyPalette, modifier: Modifier = Modifier) {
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
internal fun CallOrb(phase: CallState.Phase, spectrum: FloatArray, modifier: Modifier = Modifier) {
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
internal fun WaveformBars(color: Color, spectrum: FloatArray, modifier: Modifier = Modifier) {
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
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

/** 状态由图形承担，但读屏软件仍然需要一句话，所以这里把阶段翻译成语音描述。 */
internal fun phaseDescription(phase: CallState.Phase, muted: Boolean): String = when {
    phase == CallState.Phase.SPEAKING -> "正在说"
    phase == CallState.Phase.CONNECTING -> "正在连接"
    phase == CallState.Phase.THINKING || phase == CallState.Phase.TRANSCRIBING -> "在想"
    muted -> "麦克风已静音"
    else -> "正在听你说"
}

@Composable
internal fun CallCaptions(state: CallState, name: String) {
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
internal fun CallControl(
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
internal fun CallPrimary(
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
internal fun CallButton(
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

