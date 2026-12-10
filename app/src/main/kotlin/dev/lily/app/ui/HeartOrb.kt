package dev.lily.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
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
    // state 只在 draw 阶段读：心跳每帧变化只让这一小块 Canvas 失效重绘，
    // 不重组 HeartOrb，更不会波及顶栏和消息列表。
    val state = remember(module) { mutableStateOf(module.renderState()) }
    // 渐变和虚线画笔按颜色/尺寸缓存，见 OrbPaint。
    val paint = remember(module) { OrbPaint() }

    LaunchedEffect(module) {
        var last = 0L
        while (true) {
            withFrameNanos { frame ->
                // 30fps 足够看出呼吸；省电，也不逐帧读盘。
                if (frame - last >= FRAME_NANOS) {
                    last = frame
                    state.value = module.renderState()
                }
            }
        }
    }

    Canvas(
        modifier
            .size(ORB_SIZE)
            // 独立图层：心跳每帧只重录这一小块，不牵动整页背景和消息列表。
            // 明确指定合成策略，确保这一层真的被创建，而不是被当成无参数的装饰。
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen),
    ) {
        val current = state.value
        drawOrb(current, colorOf(current.e), paint)
    }
}

/** 颜色只映射 E；放在 draw 阶段算，避免在 composition 里订阅心跳状态。 */
private fun colorOf(e: Float): Color = Color.hsv(
    hue = HeartShape.hue(e.toDouble()),
    saturation = 0.42f,
    value = 0.94f,
)

/**
 * 画一颗心每帧只需要重算形状，不需要重建画笔。
 *
 * 径向渐变在录制显示列表时才真正建 Shader，而录制在 UI 线程；
 * 30fps 的顶栏动画每帧新建两个渐变会把 UI 线程一直占着。
 * 颜色只在 E 变化时才换，所以按颜色/尺寸缓存就够了。
 */
private class OrbPaint {
    var color: Color? = null
    var base = 0f
    var glow: Brush? = null
    var fill: Brush? = null
    var offWristStroke: Stroke? = null
    val path = Path()
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawOrb(
    state: HeartRenderState,
    color: Color,
    paint: OrbPaint,
) {
    val center = Offset(size.width / 2f, size.height / 2f)
    val base = min(size.width, size.height) / 2f * 0.72f

    if (paint.glow == null || paint.color != color || paint.base != base) {
        paint.color = color
        paint.base = base
        // 一点很淡的呼吸光晕，不抢正文。
        paint.glow = Brush.radialGradient(
            colors = listOf(color.copy(alpha = 0.10f), Color.Transparent),
            center = center,
            radius = base * 1.55f,
        )
        paint.fill = Brush.radialGradient(
            colors = listOf(color.copy(alpha = 0.95f), color.copy(alpha = 0.55f)),
            center = Offset(center.x - base * 0.18f, center.y - base * 0.22f),
            radius = base * 1.35f,
        )
    }
    drawCircle(
        brush = paint.glow!!,
        radius = base * 1.55f,
        center = center,
    )

    if (state.offWrist) {
        // 空状态：轮廓还在，里面是空的；不清零基线。
        val stroke = paint.offWristStroke ?: Stroke(
            width = 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
        ).also { paint.offWristStroke = it }
        drawCircle(
            color = color.copy(alpha = 0.30f),
            radius = base * 0.92f,
            center = center,
            style = stroke,
        )
        drawCircle(color = color.copy(alpha = 0.05f), radius = base * 0.72f, center = center)
        return
    }

    val points = 72
    val path = paint.path.apply { rewind() }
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

    drawPath(path = path, brush = paint.fill!!)
    // 内侧一点高光，让它更像有厚度的东西，而不是图标。
    drawCircle(
        color = Color.White.copy(alpha = 0.22f),
        radius = base * 0.22f,
        center = Offset(center.x - base * 0.26f, center.y - base * 0.30f),
    )
}

private val ORB_SIZE = 22.dp
private const val FRAME_NANOS = 33_000_000L
