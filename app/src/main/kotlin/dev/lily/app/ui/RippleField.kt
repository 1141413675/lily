package dev.lily.app.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class RipplePulse(
    val center: Offset,
    val progress: Animatable<Float, AnimationVector1D>,
)

/**
 * 全屏水波：任何一次按下都在按点荡开一圈很淡的棱镜环。
 *
 * 只记录落点和进度，不持有 Bitmap；绘制在背景层完成，所以点按钮、滚列表、
 * 拖输入框都会留下同一套反馈，而不是只有「可点区域」才有。
 */
@Stable
internal class RippleFieldState internal constructor(private val scope: CoroutineScope) {
    internal val pulses = mutableStateListOf<RipplePulse>()

    fun spawn(position: Offset) {
        if (pulses.size >= 5) pulses.removeAt(0)
        val pulse = RipplePulse(position, Animatable(0f))
        pulses.add(pulse)
        scope.launch {
            pulse.progress.animateTo(1f, tween(2_400, easing = LinearEasing))
            pulses.remove(pulse)
        }
    }
}

@Composable
internal fun rememberRippleFieldState(): RippleFieldState {
    val scope = rememberCoroutineScope()
    return remember(scope) { RippleFieldState(scope) }
}

internal val LocalRippleField = staticCompositionLocalOf<RippleFieldState?> { null }

/**
 * 在父容器上旁路观察触摸：走 Initial 通道，只看不消费，子组件的点击、滚动都照常。
 */
@Composable
internal fun Modifier.rippleTouches(
    state: RippleFieldState,
    onDown: () -> Unit = {},
): Modifier {
    val down by rememberUpdatedState(onDown)
    return pointerInput(state) {
        awaitEachGesture {
            val event = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            down()
            state.spawn(event.position)
            waitForUpOrCancellation(pass = PointerEventPass.Initial)
        }
    }
}
