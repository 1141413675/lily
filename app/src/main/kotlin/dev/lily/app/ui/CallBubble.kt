package dev.lily.app.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallEnd
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.R
import dev.lily.app.voice.CallState
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 气泡贴边、不出屏的算术；拿出来单测，不碰 Compose。 */
internal object CallBubbleLayout {
    /** 松手后贴到离它近的那一边。 */
    fun snapX(x: Float, width: Int, parentWidth: Int, margin: Int): Float =
        if (x + width / 2f < parentWidth / 2f) margin.toFloat() else (parentWidth - width - margin).toFloat()

    /** 上下都留在屏里。 */
    fun clampY(y: Float, height: Int, parentHeight: Int, margin: Int): Float =
        y.coerceIn(margin.toFloat(), (parentHeight - height - margin).toFloat().coerceAtLeast(margin.toFloat()))
}

/**
 * 通话收起后的 App 内小气泡：贴边、可拖，点一下回到通话页。
 *
 * 右边的小箭头展开静音 / 免提 / 挂断——在别的页面也能顺手关个麦，
 * 不用为了点一下静音先回到通话页。它很小、贴着边，不挡手。
 */
@Composable
internal fun MinimizedCallBubble(
    graph: AppGraph,
    conversation: AppGraph.Conversation,
    onReturn: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val controller = conversation.call
    val state by controller.state.collectAsStateWithLifecycle()
    val settings by conversation.effectiveSettings.collectAsStateWithLifecycle()
    if (!state.active || state.missed) return
    val name = settings.persona.nameOr(stringResource(R.string.app_name))
    val openLabel = stringResource(R.string.call_bubble_open, name)
    val palette = LocalLilyPalette.current

    var expanded by rememberSaveable { mutableStateOf(false) }
    // NaN = 还没摆过；第一次出现时放到右边、三分之一高的地方。
    var x by remember { mutableFloatStateOf(Float.NaN) }
    var y by remember { mutableFloatStateOf(Float.NaN) }
    var width by remember { mutableIntStateOf(0) }
    var height by remember { mutableIntStateOf(0) }

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val margin = with(density) { Space.sm.roundToPx() }
        val parentWidth = constraints.maxWidth
        val parentHeight = constraints.maxHeight
        LaunchedEffect(width, height, parentWidth, parentHeight) {
            if (width == 0 || height == 0) return@LaunchedEffect
            if (x.isNaN()) x = (parentWidth - width - margin).toFloat()
            if (y.isNaN()) y = parentHeight * 0.3f
            x = CallBubbleLayout.snapX(x, width, parentWidth, margin)
            y = CallBubbleLayout.clampY(y, height, parentHeight, margin)
        }
        Column(
            Modifier
                // 首帧还没量出尺寸时 x/y 是 NaN，直接 roundToInt 会崩；先摆在左上角等它自己归位。
                .offset {
                    IntOffset(
                        x.takeUnless { it.isNaN() }?.roundToInt() ?: 0,
                        y.takeUnless { it.isNaN() }?.roundToInt() ?: 0,
                    )
                }
                .onSizeChanged {
                    width = it.width
                    height = it.height
                }
                .pointerInput(width, height, parentWidth, parentHeight) {
                    detectDragGestures(
                        onDragEnd = {
                            x = CallBubbleLayout.snapX(x, width, parentWidth, margin)
                            y = CallBubbleLayout.clampY(y, height, parentHeight, margin)
                        },
                    ) { change, drag ->
                        change.consume()
                        x = if (x.isNaN()) (parentWidth - width - margin).toFloat() else x + drag.x
                        y = if (y.isNaN()) parentHeight * 0.3f else y + drag.y
                    }
                },
            horizontalAlignment = Alignment.End,
        ) {
            if (expanded) {
                CallBubbleControls(
                    state = state,
                    onMute = { controller.setMuted(!state.muted) },
                    onSpeaker = { controller.setSpeaker(!state.speakerOn) },
                    onHangUp = { controller.endCall() },
                    modifier = Modifier.padding(bottom = Space.sm),
                )
            }
            Surface(
                shape = RoundedCornerShape(Radius.pill),
                color = palette.surface,
                border = BorderStroke(SizeTokens.hairline, palette.line),
                shadowElevation = 6.dp,
            ) {
                Row(
                    Modifier
                        .clickable(onClickLabel = openLabel, role = Role.Button, onClick = onReturn)
                        .padding(start = Space.sm, end = Space.xs)
                        .semantics { contentDescription = openLabel },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PortraitAvatar(graph, SizeTokens.avatarHeader, store = conversation.portrait)
                    Column(Modifier.padding(horizontal = Space.sm)) {
                        Text(
                            if (state.muted) stringResource(R.string.call_muted_short) else stringResource(R.string.call_ongoing),
                            style = CaptionTextStyle,
                            color = if (state.muted) palette.accent else palette.ink2,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            callDuration(startAt = if (state.connectedAt > 0) state.connectedAt else state.startedAt),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                        )
                    }
                    IconButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier
                            .size(SizeTokens.touchTarget)
                            .semantics {
                                contentDescription = if (expanded) "收起通话控制" else "展开通话控制"
                            },
                    ) {
                        Icon(
                            if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = null,
                            tint = palette.ink2,
                        )
                    }
                }
            }
        }
    }
}

/** 静音 / 免提 / 挂断一排；和通话页同一套图标与颜色，只是小一号。 */
@Composable
private fun CallBubbleControls(
    state: CallState,
    onMute: () -> Unit,
    onSpeaker: () -> Unit,
    onHangUp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(Radius.pill),
        color = palette.surface,
        border = BorderStroke(SizeTokens.hairline, palette.line),
        shadowElevation = 6.dp,
    ) {
        Row(
            Modifier.padding(horizontal = Space.md, vertical = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(Space.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BubbleAction(
                icon = if (state.muted) Icons.Outlined.MicOff else Icons.Outlined.Mic,
                label = stringResource(if (state.muted) R.string.call_unmute else R.string.call_mute),
                background = if (state.muted) palette.accentSoft else palette.surface2,
                tint = if (state.muted) palette.accentOnSoft else palette.ink,
                onClick = onMute,
            )
            BubbleAction(
                icon = if (state.speakerOn) Icons.AutoMirrored.Outlined.VolumeUp else Icons.Outlined.Call,
                label = stringResource(if (state.speakerOn) R.string.call_speaker else R.string.call_earpiece),
                background = if (state.speakerOn) palette.accentSoft else palette.surface2,
                tint = if (state.speakerOn) palette.accentOnSoft else palette.ink,
                onClick = onSpeaker,
            )
            BubbleAction(
                icon = Icons.Outlined.CallEnd,
                label = stringResource(R.string.call_hangup),
                background = palette.callHangup,
                tint = palette.callHangupInk,
                onClick = onHangUp,
            )
        }
    }
}

@Composable
private fun BubbleAction(
    icon: ImageVector,
    label: String,
    background: Color,
    tint: Color,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(SizeTokens.touchTarget)
            .background(background, CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(IconSize.lg))
    }
}

/** 每秒走一次的通话时长；还没接通就按拨号开始算，和通话页一致。 */
@Composable
private fun callDuration(startAt: Long): String {
    val now by produceState(System.currentTimeMillis(), startAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val seconds = ((now - startAt) / 1_000).coerceAtLeast(0)
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
