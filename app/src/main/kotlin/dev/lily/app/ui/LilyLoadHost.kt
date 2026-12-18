package dev.lily.app.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.lily.app.ui.state.EmptySpec
import dev.lily.app.ui.state.FailureSpec
import dev.lily.app.ui.state.LoadState
import dev.lily.app.ui.state.primaryAction
import dev.lily.app.ui.state.resolvedCopy
import dev.lily.app.ui.state.skeletonVisible
import kotlinx.coroutines.delay

/** 骨架出现延迟：短于这个值的读取直接出内容，不闪一下骨架。 */
internal const val SKELETON_APPEAR_DELAY_MILLIS = 200L

/**
 * 读状态的统一出口：加载、成功、空、失败四种结果只在这里分派。
 *
 * 约定（对应状态契约 §2.1）：
 * - `Loading` 先占位，超过 [appearAfterMillis] 才显示骨架；
 * - `Empty` 与 `Failed` 的文案来自 [EmptySpec] / [FailureSpec]，页面可以整体替换；
 * - 整个 host 是 `liveRegion = Polite`，状态变化朗读一次；
 * - 系统关闭动画时不播转场。
 */
@Composable
internal fun <T> LilyLoadHost(
    state: LoadState<T>,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
    appearAfterMillis: Long = SKELETON_APPEAR_DELAY_MILLIS,
    skeleton: @Composable () -> Unit = { LilySkeletonRows() },
    emptyContent: (@Composable (EmptySpec) -> Unit)? = null,
    failedContent: (@Composable (FailureSpec) -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    val motion = LocalMotionEnabled.current
    val enter = enterTween()
    val exit = exitTween()
    AnimatedContent(
        targetState = state,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        transitionSpec = {
            if (motion) fadeIn(enter) togetherWith fadeOut(exit)
            else EnterTransition.None togetherWith ExitTransition.None
        },
        label = "lily-load-host",
    ) { current ->
        when (current) {
            LoadState.Loading -> SkeletonGate(appearAfterMillis, skeleton)
            is LoadState.Ready -> content(current.data)
            is LoadState.Empty -> if (emptyContent != null) {
                emptyContent(current.spec)
            } else {
                DefaultEmptyContent(current.spec)
            }
            is LoadState.Failed -> if (failedContent != null) {
                failedContent(current.spec)
            } else {
                DefaultFailedContent(current.spec, onRetry)
            }
        }
    }
}

@Composable
private fun SkeletonGate(appearAfterMillis: Long, skeleton: @Composable () -> Unit) {
    var shown by remember(appearAfterMillis) {
        mutableStateOf(skeletonVisible(elapsedMillis = 0, appearAfterMillis = appearAfterMillis))
    }
    LaunchedEffect(appearAfterMillis) {
        if (!shown) {
            delay(appearAfterMillis)
            shown = true
        }
    }
    Box(Modifier.fillMaxWidth()) {
        if (shown) {
            skeleton()
        } else {
            // 与骨架同高：延迟期间高度不跳，出现时不把下面的内容顶开。
            Spacer(Modifier.fillMaxWidth().height(SizeTokens.rowDouble))
        }
    }
}

@Composable
private fun DefaultEmptyContent(spec: EmptySpec) {
    LilyEmptyState(
        text = spec.text,
        modifier = Modifier.fillMaxWidth().padding(Space.xxl),
        detail = spec.detail,
        actionLabel = spec.action?.label,
        onAction = spec.action?.onRun,
    )
}

@Composable
private fun DefaultFailedContent(spec: FailureSpec, onRetry: (() -> Unit)?) {
    val palette = LocalLilyPalette.current
    val copy = spec.resolvedCopy()
    val action = spec.primaryAction(onRetry)
    Column(
        Modifier.fillMaxWidth().padding(Space.xxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        LilyErrorState(text = copy.title, onRetry = action?.onRun, retryLabel = action?.label)
        Text(
            copy.detail,
            style = MaterialTheme.typography.bodySmall,
            color = palette.ink2,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * 骨架行：形状与真实行一致（行高、左右内边距、分隔线），只是内容换成灰条。
 *
 * 颜色取 `palette.line`；系统关闭动画时静止。整块只念一句 [description]，
 * 内部的条目不单独进读屏。
 */
@Composable
internal fun LilySkeletonRows(
    modifier: Modifier = Modifier,
    count: Int = 3,
    lines: Int = 2,
    description: String = "正在读取",
) {
    val palette = LocalLilyPalette.current
    val motion = LocalMotionEnabled.current
    val transition = rememberInfiniteTransition(label = "skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(tween(Motion.loop, easing = LinearEasing), RepeatMode.Reverse),
        label = "skeleton-pulse",
    )
    val alpha = if (motion) pulse else 0.6f
    Column(
        modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        repeat(count) { index ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (lines > 1) SizeTokens.rowDouble else SizeTokens.rowSingle)
                    .padding(vertical = Space.lg),
                verticalArrangement = Arrangement.Center,
            ) {
                SkeletonBar(widthFraction = 0.42f, height = 12.dp, alpha = alpha)
                if (lines > 1) {
                    SkeletonBar(
                        widthFraction = 0.68f,
                        height = 10.dp,
                        alpha = alpha,
                        top = 6.dp,
                    )
                }
            }
            if (index != count - 1) {
                HorizontalDivider(color = palette.line.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun SkeletonBar(widthFraction: Float, height: Dp, alpha: Float, top: Dp = 0.dp) {
    val palette = LocalLilyPalette.current
    Box(
        Modifier
            .padding(top = top)
            .fillMaxWidth(widthFraction)
            .height(height)
            .clip(RoundedCornerShape(Radius.xs))
            .background(palette.line.copy(alpha = alpha)),
    )
}
