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
internal fun VoiceRecordPanel(
    recording: Boolean,
    onStart: () -> Boolean,
    onCancel: () -> Unit,
    onSend: (elapsedMs: Long) -> Unit,
) {
    val palette = LocalLilyPalette.current
    val motion = LocalMotionEnabled.current
    var startedAt by remember { mutableLongStateOf(0L) }
    var seconds by remember { mutableIntStateOf(0) }
    var dragZone by remember { mutableStateOf(VoiceDragZone.NONE) }
    LaunchedEffect(recording) {
        if (recording) {
            if (startedAt == 0L) startedAt = System.currentTimeMillis()
            while (true) {
                seconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
                kotlinx.coroutines.delay(200)
            }
        } else {
            seconds = 0
        }
    }
    val transition = rememberInfiniteTransition(label = "voice-record-wave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(Motion.loop, easing = LinearEasing)),
        label = "voice-record-phase",
    )
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.xl, vertical = Space.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            when {
                dragZone == VoiceDragZone.CANCEL -> "松开取消"
                dragZone == VoiceDragZone.SEND -> "松开发送"
                recording -> "正在听 · %d:%02d".format(seconds / 60, seconds % 60)
                else -> "长按麦克风说话"
            },
            color = if (dragZone == VoiceDragZone.CANCEL) palette.danger else palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
        )
        Row(
            Modifier.height(32.dp).padding(top = Space.sm),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(8.dp, 18.dp, 28.dp, 14.dp, 24.dp, 32.dp, 16.dp, 22.dp, 12.dp, 20.dp, 8.dp)
                .forEachIndexed { i, base ->
                    val u = ((phase * 11f - i) % 11f + 11f) % 11f / 11f
                    val boost = if (recording && motion) 0.55f + 0.45f * (1f - 2f * u).coerceAtLeast(0f) else 0.45f
                    Box(
                        Modifier.width(3.dp).height(base * boost)
                            .clip(CircleShape)
                            .background(palette.ink2.copy(alpha = if (recording) 1f else 0.35f)),
                    )
                }
        }
        Row(
            Modifier.padding(top = Space.xl),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            // 左：取消；录音中拖到这里松手取消。
            val cancelActive = dragZone == VoiceDragZone.CANCEL
            Box(
                Modifier.size(SizeTokens.touchTarget).clip(CircleShape)
                    .background(if (cancelActive) palette.dangerSoft else Color.Transparent)
                    .border(SizeTokens.hairline, if (cancelActive) palette.danger else palette.line2, CircleShape)
                    .clickable(onClick = onCancel),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Close,
                    contentDescription = "取消",
                    tint = if (cancelActive) palette.danger else palette.ink,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
            // 中：64dp 黑色麦克风。长按开始录音，按住后左右拖动选择取消/发送。
            val micScale by animateFloatAsState(if (recording) 1.08f else 1f, label = "voice-mic-scale")
            var dragX by remember { mutableFloatStateOf(0f) }
            var gestureStarted by remember { mutableStateOf(false) }
            Box(
                Modifier.size(64.dp).graphicsLayer { scaleX = micScale; scaleY = micScale }
                    .clip(CircleShape).background(palette.accent)
                    .pointerInput(Unit) {
                        detectDragGesturesAfterLongPress(
                            onDragStart = {
                                dragX = 0f
                                dragZone = VoiceDragZone.NONE
                                gestureStarted = onStart()
                                if (gestureStarted) startedAt = System.currentTimeMillis()
                            },
                            onDrag = { change, amount ->
                                if (!gestureStarted) return@detectDragGesturesAfterLongPress
                                change.consume()
                                dragX += amount.x
                                // 左右按钮中心距麦克风约 84dp，拖过 76dp 即进入对应区域。
                                val threshold = 76.dp.toPx()
                                dragZone = when {
                                    dragX < -threshold -> VoiceDragZone.CANCEL
                                    dragX > threshold -> VoiceDragZone.SEND
                                    else -> VoiceDragZone.NONE
                                }
                            },
                            onDragEnd = {
                                if (gestureStarted) {
                                    val elapsed = System.currentTimeMillis() - startedAt
                                    when (dragZone) {
                                        VoiceDragZone.CANCEL -> onCancel()
                                        // 原地松手或拖到右侧松手都发送。
                                        VoiceDragZone.SEND, VoiceDragZone.NONE -> onSend(elapsed)
                                    }
                                }
                                gestureStarted = false
                                dragZone = VoiceDragZone.NONE
                                dragX = 0f
                            },
                            onDragCancel = {
                                if (gestureStarted) onCancel()
                                gestureStarted = false
                                dragZone = VoiceDragZone.NONE
                                dragX = 0f
                            },
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Outlined.Mic, contentDescription = "按住说话", tint = palette.accentInk, modifier = Modifier.size(26.dp))
            }
            // 右：发送；点按直接结束并发送，录音中也可拖到这里松手。
            val sendActive = dragZone == VoiceDragZone.SEND
            Box(
                Modifier.size(SizeTokens.touchTarget).clip(CircleShape)
                    .background(if (sendActive) palette.bubbleUser else palette.accent)
                    .clickable { if (recording) onSend(System.currentTimeMillis() - startedAt) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Send,
                    contentDescription = stringResource(R.string.chat_send),
                    tint = palette.accentInk,
                    modifier = Modifier.size(IconSize.lg),
                )
            }
        }
    }
}

private enum class VoiceDragZone { NONE, CANCEL, SEND }

/** 录音/识别状态条：只在录音、识别或出错时出现。 */
@Composable
internal fun VoiceSendStatus(state: VoiceSend, onDismiss: () -> Unit) {
    when (state) {
        VoiceSend.Idle -> Unit
        // 录音中的状态由「按住说话」长条自己显示（时长 + 松开取消），这里不再重复一行。
        VoiceSend.Recording -> Unit
        VoiceSend.Transcribing -> Row(
            Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.chat_voice_transcribing), style = CaptionTextStyle)
        }
        is VoiceSend.Failed -> {
            // 只留一行、几秒后自动收起；配置好之后不再出现，也不再长期占输入区。
            LaunchedEffect(state) {
                kotlinx.coroutines.delay(6000)
                onDismiss()
            }
            Row(
                Modifier.fillMaxWidth().padding(start = 18.dp, end = 6.dp, top = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    state.message,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                TextButton(onClick = onDismiss, modifier = Modifier.tapTarget()) { Text(stringResource(R.string.chat_voice_dismiss)) }
            }
        }
    }
}

