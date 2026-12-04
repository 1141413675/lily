package dev.lily.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.lily.app.heart.HeartModule
import dev.lily.app.heart.HeartRenderState
import dev.lily.app.heart.HeartShape
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 心率唯一的主形态：一个会收缩—舒张的小图形。
 *
 * 不显示数字、不做仪表盘、不提供「加速」交互；颜色只映射 E。
 * 脱腕时只留一圈虚线，基线不清零。
 */
@Composable
internal fun HeartOrb(
    module: HeartModule,
    modifier: Modifier = Modifier,
) {
    var state by remember(module) { mutableStateOf(module.renderState()) }

    LaunchedEffect(module) {
        var last = 0L
        while (true) {
            withFrameNanos { frame ->
                // 30fps 足够看出呼吸；省电，也不逐帧读盘。
                if (frame - last >= FRAME_NANOS) {
                    last = frame
                    state = module.renderState()
                }
            }
        }
    }

    val color = remember(state.e) {
        Color.hsv(
            hue = HeartShape.hue(state.e.toDouble()),
            saturation = 0.42f,
            value = 0.94f,
        )
    }

    Canvas(modifier.size(ORB_SIZE)) {
        drawOrb(state, color)
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOrb(
    state: HeartRenderState,
    color: Color,
) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val base = min(size.width, size.height) / 2f * 0.72f

    // 一点很淡的呼吸光晕，不抢正文。
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = 0.10f), Color.Transparent),
            center = center,
            radius = base * 1.55f,
        ),
        radius = base * 1.55f,
        center = center,
    )

    if (state.offWrist) {
        // 空状态：轮廓还在，里面是空的；不清零基线。
        drawCircle(
            color = color.copy(alpha = 0.30f),
            radius = base * 0.92f,
            center = center,
            style = Stroke(
                width = 1.2.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
            ),
        )
        drawCircle(color = color.copy(alpha = 0.05f), radius = base * 0.72f, center = center)
        return
    }

    val points = 72
    val path = Path()
    for (i in 0..points) {
        val theta = (i.toFloat() / points) * 2f * Math.PI.toFloat()
        val radius = HeartShape.radius(
            base = base,
            scale = state.scale,
            theta = theta,
            tickSeconds = state.tickSeconds,
            hrv = state.hrv,
        )
        val x = center.x + cos(theta) * radius
        val y = center.y + sin(theta) * radius
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()

    drawPath(
        path = path,
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.55f)),
            center = Offset(center.x - base * 0.18f, center.y - base * 0.22f),
            radius = base * 1.35f,
        ),
    )
    // 内侧一点高光，让它更像有厚度的东西，而不是图标。
    drawCircle(
        color = Color.White.copy(alpha = 0.22f),
        radius = base * 0.22f,
        center = Offset(center.x - base * 0.26f, center.y - base * 0.30f),
    )
}

private val ORB_SIZE = 22.dp
private const val FRAME_NANOS = 33_000_000L
