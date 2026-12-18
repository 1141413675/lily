package dev.lily.app.ui

import android.annotation.SuppressLint
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/**
 * 池水 + 液态玻璃的 AGSL 实现：水色渐变、两层水面光纹、慢波和几团融合漂移的玻璃，
 * 按瓷砖尺寸量化成一颗颗同色方块，缝里压暗；落指水波只负责折射采样坐标。
 * uTime 是持续累加的秒数（不是 0..1 循环），否则动画会在循环点跳一下。
 */
private const val AQUARIUM_GLASS_AGSL = """
uniform float2 uSize;
uniform float uTime;
uniform float2 uTouch;
uniform float uPulse;
uniform float uDark;

float hash21(float2 p) {
    return fract(sin(dot(p, float2(127.1, 311.7))) * 43758.5453);
}

// 液态玻璃：池水底子上浮着几团慢慢变形、彼此融合的玻璃，边缘带一道亮折光。
// 马赛克一格 30 多像素，块太小的形状都会被吃成噪点，所以这里只用大块柔和的东西。
float3 scene(float2 p, float t, float dk) {
    // 池底的水色：靠近光源（左上）浅，四边深，像从池边往下看。
    float2 q = p - float2(-0.18, -0.35);
    q.x *= 0.85;
    float glow = exp(-dot(q, q) * 1.25);
    float3 shallow = mix(float3(0.44, 0.82, 0.88), float3(0.07, 0.20, 0.26), dk);
    float3 deep = mix(float3(0.03, 0.30, 0.42), float3(0.01, 0.06, 0.10), dk);
    float3 col = mix(deep, shallow, glow * 0.70 + 0.14);

    // 水面光纹：两张慢速移动的网纹相乘，压成亮线，是俯视池水最认得出的一层。
    float w1 = sin(p.x * 6.5 + p.y * 2.6 + t * 1.45 + sin(p.y * 4.0 + t * 0.85) * 1.6);
    float w2 = sin(p.y * 5.8 - p.x * 2.1 - t * 1.12 + sin(p.x * 3.4 - t * 0.62) * 1.5);
    float mesh = pow(abs(w1 * w2), 2.0);
    col += float3(0.62, 0.94, 1.00) * mesh * mix(0.34, 0.16, dk);

    // 更慢的一层大波，让水面不是一张静止的网。
    float slow = sin(p.x * 2.3 - t * 0.50 + sin(p.y * 1.7 + t * 0.34) * 1.2)
               * sin(p.y * 2.0 + t * 0.44);
    col += float3(0.42, 0.80, 0.94) * max(slow, 0.0) * 0.08;

    // 四团玻璃：缓慢绕圈漂移，用指数场柔和相加，靠近时会自己融成一团。
    float2 c0 = float2(-0.34 + 0.24 * sin(t * 0.58), -0.34 + 0.22 * cos(t * 0.50));
    float2 c1 = float2(0.30 + 0.22 * cos(t * 0.46), -0.62 + 0.20 * sin(t * 0.56));
    float2 c2 = float2(-0.62 + 0.20 * sin(t * 0.40), 0.52 + 0.19 * cos(t * 0.52));
    float2 c3 = float2(0.58 + 0.22 * sin(t * 0.51), 0.44 + 0.22 * sin(t * 0.43 + 1.7));
    float f0 = 1.00 * exp(-dot(p - c0, p - c0) * 7.0);
    float f1 = 0.85 * exp(-dot(p - c1, p - c1) * 6.0);
    float f2 = 0.90 * exp(-dot(p - c2, p - c2) * 5.0);
    float f3 = 0.78 * exp(-dot(p - c3, p - c3) * 6.5);
    // 一点流动的形变，别让它们像固定圆斑。
    float warp = 0.20 * sin(p.x * 3.1 + t * 0.72) * sin(p.y * 2.7 - t * 0.61);
    float F = (f0 + f1 + f2 + f3) * (1.0 + warp);

    float glass = smoothstep(0.30, 0.68, F);
    float rim = smoothstep(0.16, 0.34, F) - smoothstep(0.34, 0.60, F);

    // 玻璃体内的折射感：中间偏白，靠边缘略透出深水色。
    float3 tint = mix(float3(0.86, 0.96, 1.00), float3(0.16, 0.28, 0.34), dk);
    col = mix(col, tint, glass * mix(0.58, 0.40, dk));
    col = mix(col, col * 0.72, (1.0 - glass) * smoothstep(0.10, 0.30, F) * 0.35);
    // 边缘那一圈亮折光，是“液态玻璃”最关键的识别点。
    col += float3(0.92, 0.99, 1.00) * rim * mix(0.68, 0.40, dk);
    // 顶部一点高光，像光线穿过玻璃。
    col += float3(1.00, 1.00, 1.00) * pow(max(glass, 0.0), 3.0) * mix(0.10, 0.06, dk);

    return col;
}

half4 main(float2 fragCoord) {
    float t = uTime;

    // 落指水波只负责「折射」：把采样坐标顺着波面坡度推开，马赛克本身才不会被盖掉。
    float2 d = fragCoord - uTouch;
    float ang = atan(d.y, d.x);
    float dist = length(d) * (1.0 + 0.016 * sin(ang * 3.0 + 1.7) + 0.010 * sin(ang * 5.0 - 0.6));
    float pulse = clamp(uPulse, 0.0, 1.0);
    float maxR = uSize.y * 0.17;
    float R = (1.0 - pow(1.0 - pulse, 2.6)) * maxR;
    float w = 16.0 + 40.0 * pulse;
    float amp = pow(1.0 - pulse, 1.4);
    float k = (dist - R) / w;
    float env = exp(-k * k * 0.20) * amp;
    if (k > 0.0) { env *= exp(-k * 2.8); }
    float phase = k * 5.6 + 0.35 * sin(ang * 3.0 + 0.8);
    float slopeW = cos(phase) * (5.6 / max(w, 1.0)) * env;
    float2 dir = d / max(dist, 1.0);
    float2 fc = fragCoord + dir * slopeW * 900.0;

    // 马赛克：一颗瓷砖只取中心一点的颜色，整块同色；缝隙压暗，左上留一点玻璃反光。
    float cellPx = clamp(uSize.y * 0.0135, 16.0, 44.0);
    float2 cellId = floor(fc / cellPx);
    float2 samplePx = (cellId + 0.5) * cellPx;
    float2 p = samplePx / uSize * 2.0 - 1.0;
    p.x *= uSize.x / uSize.y;

    float3 col = scene(p, t, uDark);
    col *= 0.94 + 0.12 * hash21(cellId);
    float2 g = fract(fc / cellPx);
    float edge = min(min(g.x, 1.0 - g.x), min(g.y, 1.0 - g.y));
    float grout = smoothstep(0.0, 0.09, edge);
    col *= mix(0.82, 1.0, grout);
    col += float3(0.55, 0.75, 0.85) * (0.06 * (1.0 - g.y) * (1.0 - g.x)) * mix(1.0, 0.35, uDark);

    // 波前高光：贴着水纹的一圈锐利反光，说明玻璃被按了一下。
    float3 n = normalize(float3(-dir.x * slopeW * 2.6, -dir.y * slopeW * 2.6, 1.0));
    float3 Lm = normalize(float3(-0.45, -0.80, 0.55));
    float3 Hm = normalize(Lm + float3(0.0, 0.0, 1.0));
    float glint = pow(max(dot(n, Hm), 0.0), 150.0) * env;
    col *= 1.0 + (dot(n, Lm) - 0.55) * env * 0.20;
    col += float3(1.0, 0.995, 0.985) * glint * 0.30;

    // 水面本身的一层薄反光：左上到右下的一条宽白带，慢慢移动。
    float shk = ((fragCoord.x + fragCoord.y * 0.6) / uSize.y - 0.55 - 0.9 * sin(t * 0.42)) / 0.55;
    float sheen = exp(-shk * shk);
    col += float3(1.0, 1.0, 1.0) * sheen * mix(0.05, 0.03, uDark);

    // 一层很淡的整体薄雾：让背景退后，卡片和文字才压得住。
    col = mix(col, mix(float3(0.93, 0.97, 1.00), float3(0.02, 0.05, 0.08), uDark), mix(0.16, 0.20, uDark));

    // 暗角：边缘压暗，把注意力收回中间。
    col *= 1.0 - 0.22 * smoothstep(0.75, 1.55, length(p));

    col = clamp(col, 0.0, 1.0);
    return half4(col, 1.0);
}
"""

/**
 * 全站底图：一面马赛克水族馆。
 *
 * 鱼、光柱、海草全部由 shader 现算，不占资源、也不依赖网络图；手指按下去会在
 * [RippleFieldState] 里留下一圈水波，波面把马赛克的采样坐标推开，看起来像
 * 整面水族馆玻璃被按了一下。所有卡片都是这面墙前面的一层磨砂玻璃。
 */
@SuppressLint("NewApi")
@Composable
internal fun TechBackdrop(
    modifier: Modifier = Modifier,
    ripples: RippleFieldState? = LocalRippleField.current,
    warm: Boolean = false,
) {
    val palette = LocalLilyPalette.current
    val motion = LocalMotionEnabled.current
    // 持续累加的秒数。原来用 0..1 的循环值喂 uTime，循环点会跳，而且整体慢到看不出来。
    val clock = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(motion) {
        if (!motion) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                val dt = ((now - last) / 1_000_000_000.0).toFloat().coerceIn(0f, 0.05f)
                last = now
                clock.floatValue = (clock.floatValue + dt) % 3_600f
            }
        }
    }
    val transition = rememberInfiniteTransition(label = "pearlField")
    val drift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(46_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "pearlDrift",
    )
    val breath by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(11_000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pearlBreath",
    )
    val t = if (motion) drift else 0.18f
    val b = if (motion) breath else 0.4f
    val shader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { RuntimeShader(AQUARIUM_GLASS_AGSL) }
                .onFailure { android.util.Log.e("LilyShader", it.message ?: "compile", it) }
                .getOrNull()
        } else {
            null
        }
    }
    val shaderBrush = remember(shader) { shader?.let { ShaderBrush(it) } }
    val latestPulse = ripples?.pulses?.lastOrNull()
    val dark = palette.isDark
    val pearl = if (dark) Color.White else Color.White
    val prismAlpha = if (dark) 0.16f else 0.09f
    val sheenAlpha = if (dark) 0.16f else 0.70f
    val pulseAlpha = if (dark) 0.50f else 0.58f
    val pulses = ripples?.pulses

    Canvas(modifier.fillMaxSize()) {
        if (shaderBrush != null && shader != null) {
            shader.setFloatUniform("uSize", size.width, size.height)
            shader.setFloatUniform("uTime", if (motion) clock.floatValue else 0.18f)
            shader.setFloatUniform(
                "uTouch",
                latestPulse?.center?.x ?: -10_000f,
                latestPulse?.center?.y ?: -10_000f,
            )
            shader.setFloatUniform("uPulse", latestPulse?.progress?.value ?: 0f)
            shader.setFloatUniform("uDark", if (dark) 1f else 0f)
            drawRect(shaderBrush)
        } else {
        drawRect(
            Brush.verticalGradient(
                listOf(
                    palette.bg,
                    palette.surface2.copy(alpha = 0.42f),
                    palette.bg,
                ),
            ),
        )

        // 整屏缓慢旋转的扫掠光：只给 6% 左右的色，远看是珍珠表面的虹彩。
        rotate(degrees = t * 360f, pivot = center) {
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        Prism.cyan.copy(alpha = prismAlpha),
                        Prism.blue.copy(alpha = prismAlpha * 0.7f),
                        Prism.violet.copy(alpha = prismAlpha),
                        Prism.pink.copy(alpha = prismAlpha * 0.65f),
                        Prism.peach.copy(alpha = prismAlpha * 0.8f),
                        Prism.mint.copy(alpha = prismAlpha * 0.7f),
                        Prism.cyan.copy(alpha = prismAlpha),
                    ),
                    center = center,
                ),
                radius = size.maxDimension * 0.82f,
                center = center,
            )
        }

        // 三团柔光：位置随呼吸缓慢漂移，边缘完全透明，不形成任何可辨认的色块边界。
        val cyanCenter = Offset(
            size.width * (0.14f + 0.05f * b),
            size.height * (0.24f + 0.03f * t),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Prism.cyan.copy(alpha = (if (dark) 0.13f else 0.20f) * if (warm) 0.55f else 1f),
                    Color.Transparent,
                ),
                center = cyanCenter,
                radius = size.width * 0.78f,
            ),
            radius = size.width * 0.78f,
            center = cyanCenter,
        )
        val violetCenter = Offset(
            size.width * (0.88f - 0.04f * b),
            size.height * (0.52f + 0.05f * (1f - t)),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Prism.violet.copy(alpha = if (dark) 0.12f else 0.15f), Color.Transparent),
                center = violetCenter,
                radius = size.width * 0.72f,
            ),
            radius = size.width * 0.72f,
            center = violetCenter,
        )
        val peachCenter = Offset(
            size.width * (0.42f + 0.05f * t),
            size.height * (0.94f - 0.04f * b),
        )
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Prism.peach.copy(alpha = (if (dark) 0.09f else 0.13f) * if (warm) 1.7f else 1f),
                    Color.Transparent,
                ),
                center = peachCenter,
                radius = size.width * 0.7f,
            ),
            radius = size.width * 0.7f,
            center = peachCenter,
        )

        // 三条流动的虹彩水带：宽笔触叠成柔光，中央一条细线收边。
        repeat(3) { band ->
            val baseY = size.height * (0.26f + band * 0.16f)
            val amplitude = size.height * (0.024f + band * 0.009f)
            val path = Path()
            var x = -40f
            path.moveTo(x, baseY)
            while (x <= size.width + 40f) {
                val y = baseY +
                    sin(x / (size.width * 0.15f) + t * 2f * PI.toFloat() + band * 1.7f) * amplitude +
                    sin(x / (size.width * 0.047f) - t * 3.4f + band) * amplitude * 0.28f
                path.lineTo(x, y)
                x += 16f
            }
            val ribbon = Brush.linearGradient(
                colors = listOf(
                    Prism.cyan.copy(alpha = 0.00f),
                    Prism.cyan.copy(alpha = if (dark) 0.16f else 0.13f),
                    Prism.blue.copy(alpha = if (dark) 0.10f else 0.09f),
                    Prism.violet.copy(alpha = if (dark) 0.13f else 0.11f),
                    Prism.pink.copy(alpha = if (dark) 0.10f else 0.09f),
                    Prism.peach.copy(alpha = 0.00f),
                ),
                start = Offset(0f, baseY),
                end = Offset(size.width, baseY),
            )
            drawPath(
                path,
                brush = ribbon,
                style = Stroke(width = (34f - band * 6f).dp.toPx(), cap = StrokeCap.Round),
                alpha = if (dark) 0.22f else 0.20f,
            )
            drawPath(
                path,
                brush = ribbon,
                style = Stroke(width = (1.2f + band * 0.3f).dp.toPx(), cap = StrokeCap.Round),
                alpha = if (dark) 0.85f else 0.75f,
            )
        }

        // 斜向高光：一条很宽的白色带缓慢掠过，制造玻璃的镜面感。
        val sheenX = size.width * (t * 1.6f - 0.45f)
        drawRect(
            Brush.linearGradient(
                colors = listOf(
                    Color.Transparent,
                    pearl.copy(alpha = sheenAlpha * 0.16f),
                    pearl.copy(alpha = sheenAlpha * 0.30f),
                    pearl.copy(alpha = sheenAlpha * 0.10f),
                    Color.Transparent,
                ),
                start = Offset(sheenX - size.width * 0.45f, 0f),
                end = Offset(sheenX + size.width * 0.45f, size.height),
            ),
        )

        // 两道极细的水纹线，只在底部一带，给平面一点“水面”而不是纯渐变的暗示。
        val lineColor = pearl.copy(alpha = if (dark) 0.10f else 0.42f)
        repeat(2) { index ->
            val path = Path()
            val baseY = size.height * (0.70f + index * 0.075f)
            val amplitude = size.height * (0.008f + index * 0.004f)
            val phase = t * 2f * PI.toFloat() + index * 1.9f
            var x = -20f
            path.moveTo(x, baseY)
            while (x <= size.width + 20f) {
                val y = baseY + sin(x / (size.width * 0.16f) + phase) * amplitude
                path.lineTo(x, y)
                x += 18f
            }
            drawPath(
                path,
                color = lineColor.copy(alpha = lineColor.alpha * (0.55f - index * 0.18f)),
                style = Stroke(width = (1.1f - index * 0.3f).dp.toPx(), cap = StrokeCap.Round),
            )
        }

        pulses?.forEach { pulse ->
            val p = pulse.progress.value
            val fade = (1f - p) * (1f - p)
            if (fade <= 0f) return@forEach
            val radius = 16f + size.width * 0.58f * p
            val center = pulse.center
            // 白色高光：最先出现，也最先消失。
            drawCircle(
                color = pearl.copy(alpha = pulseAlpha * fade * 0.42f),
                radius = radius,
                center = center,
                style = Stroke(width = (1.4f + 1.6f * (1f - p)).dp.toPx()),
            )
            // 彩虹色散：一圈 sweep 渐变，比高光慢半拍。
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = Prism.all.map { it.copy(alpha = pulseAlpha * fade * 0.30f) } +
                        Prism.cyan.copy(alpha = pulseAlpha * fade * 0.30f),
                    center = center,
                ),
                radius = radius * 0.86f,
                center = center,
                style = Stroke(width = (2.2f * (1f - p) + 0.6f).dp.toPx()),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(pearl.copy(alpha = pulseAlpha * fade * 0.28f), Color.Transparent),
                    center = center,
                    radius = radius * 0.85f,
                ),
                radius = radius * 0.85f,
                center = center,
            )
            // 内圈滞后半拍，形成水面连续扩散的层次。
            drawCircle(
                color = pearl.copy(alpha = pulseAlpha * fade * 0.22f),
                radius = radius * 0.56f,
                center = center,
                style = Stroke(width = 1.dp.toPx()),
            )
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = Prism.all.map { it.copy(alpha = pulseAlpha * fade * 0.22f) } +
                        Prism.cyan.copy(alpha = pulseAlpha * fade * 0.22f),
                    center = center,
                ),
                radius = radius * 1.12f,
                center = center,
                style = Stroke(width = 0.8.dp.toPx()),
            )
        }
        }
    }
}
