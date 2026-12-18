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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
 * 珍珠水面的 AGSL 实现：解析波场 → 表面法线 → 薄膜干涉色。
 * 颜色不是贴上去的色块，而是随波面朝向连续变化的虹彩。
 */
private const val PEARL_WATER_AGSL = """
uniform float2 uSize;
uniform float uTime;
uniform float2 uTouch;
uniform float uPulse;
uniform float uDark;

float3 spectrum(float t) {
    t = fract(t);
    float3 c0 = float3(0.24, 0.84, 1.00);
    float3 c1 = float3(0.40, 0.52, 1.00);
    float3 c2 = float3(0.72, 0.44, 1.00);
    float3 c3 = float3(1.00, 0.52, 0.82);
    float3 c4 = float3(1.00, 0.76, 0.58);
    if (t < 0.25) { return mix(c0, c1, t / 0.25); }
    if (t < 0.50) { return mix(c1, c2, (t - 0.25) / 0.25); }
    if (t < 0.75) { return mix(c2, c3, (t - 0.50) / 0.25); }
    return mix(c3, c4, (t - 0.75) / 0.25);
}

half4 main(float2 fragCoord) {
    float t = uTime;

    // 落指水波：先算这一圈波面的坡度，再用它去「推开」背景的水纹坐标。
    // 真实水滴看到的是水纹被折射扭曲，而不是一层贴在屏幕上的亮圆环。
    float2 d = fragCoord - uTouch;
    float ang = atan(d.y, d.x);
    // 真实的落水涟漪不是正圆：半径随角度轻微起伏，波前参差。
    float dist = length(d) * (1.0 + 0.016 * sin(ang * 3.0 + 1.7) + 0.010 * sin(ang * 5.0 - 0.6));
    float pulse = clamp(uPulse, 0.0, 1.0);
    float maxR = uSize.y * 0.17;
    float R = (1.0 - pow(1.0 - pulse, 2.6)) * maxR;
    float w = 16.0 + 40.0 * pulse;
    float amp = pow(1.0 - pulse, 1.4);
    float k = (dist - R) / w;
    // 波前窄而陡，往外迅速消失；内侧留两圈渐弱的余波。
    float env = exp(-k * k * 0.20) * amp;
    if (k > 0.0) { env *= exp(-k * 2.8); }
    // 余波向外变疏（真实涟漪的间距随传播变大），相位里加一点角度扰动。
    float phase = k * 5.6 + 0.35 * sin(ang * 3.0 + 0.8);
    float wob = sin(phase);
    // 坡度：波面法线靠它，明暗与折射都由「光从一侧照过来」决定。
    float slopeW = cos(phase) * (5.6 / max(w, 1.0)) * env;
    float2 dir = d / max(dist, 1.0);
    float2 fc = fragCoord + dir * slopeW * 900.0;

    float2 p = fc / uSize;
    float2 q = p * 2.0 - 1.0;
    q.x *= uSize.x / uSize.y;

    float big = sin(q.x * 4.0 + t * 1.10)
              + sin(q.y * 5.0 - t * 0.86 + q.x * 1.8)
              + sin((q.x * 0.72 + q.y) * 3.2 + t * 1.46);
    float fine = sin(q.x * 16.0 + q.y * 9.0 + t * 2.0) * 0.12
               + sin(q.y * 14.0 - q.x * 7.0 - t * 2.4) * 0.09;
    float h = big + fine + wob * env * 0.25;

    // 法线只取落指波纹这一项：背景大波太陡会让高光断层。
    float3 n = normalize(float3(-dir.x * slopeW * 2.6, -dir.y * slopeW * 2.6, 1.0));

    float fres = pow(1.0 - max(n.z, 0.0), 1.6);
    float filmT = 0.05 + h * 0.12 + p.y * 0.48 + fres * 0.85;
    float3 film = spectrum(filmT);

    float3 base = mix(float3(0.940, 0.955, 0.970), float3(0.020, 0.030, 0.050), uDark);
    float3 lightDir = normalize(float3(-0.32, 0.55, 0.78));
    float3 reflected = reflect(-float3(0.0, 0.0, 1.0), n);
    float spec = pow(max(dot(reflected, lightDir), 0.0), 18.0);

    // 焦散频率压到「宽而软」的一档：高频 pow 会在屏幕上撒一层亮点，像泡沫颗粒。
    float c1 = sin(q.x * 7.0 + h * 0.9 + t * 0.90);
    float c2 = sin(q.y * 6.0 - h * 0.7 - t * 0.70);
    float c3 = sin((q.x + q.y) * 10.0 + t * 1.20);
    float c4 = sin((q.x - q.y) * 9.0 - t * 1.45);
    float caustic = pow(abs(c1 * c2), 4.0) * 0.8 + pow(abs(c3 * c4), 6.0) * 0.35;

    float strength = mix(0.05 + fres * 0.06 + caustic * 0.22, 0.0, uDark);
    float3 col = base * mix(float3(1.0), film, strength);
    col += film * caustic * mix(0.16, 0.30, uDark);
    col += float3(1.0, 0.99, 0.97) * caustic * mix(0.03, 0.05, uDark);
    col += float3(spec) * mix(0.05, 0.20, uDark);
    // 真实涟漪：光从左上照过来，波面朝光的一侧亮、背光的一侧暗，
    // 再加一小片锐利反射。这样才是「水被压出一个坑」，而不是贴了一圈发光圆环。
    float3 Lm = normalize(float3(-0.45, -0.80, 0.55));
    float3 Hm = normalize(Lm + float3(0.0, 0.0, 1.0));
    float shade = dot(n, Lm);
    float glint = pow(max(dot(n, Hm), 0.0), 150.0) * env;
    col *= 1.0 + (shade - 0.55) * env * 0.16;
    col += float3(1.0, 0.995, 0.985) * glint * 0.14;
    // 圈内的高频水光：波面把光线聚成不规则亮纹，这才是涟漪看起来「是水」的关键。
    float2 q2 = fc / uSize * 2.0 - 1.0;
    q2.x *= uSize.x / uSize.y;
    float cx = sin(q2.x * 33.0 + wob * 4.0 + t * 0.6);
    float cy = sin(q2.y * 27.0 - wob * 3.0 - t * 0.5);
    float cm = pow(abs(cx * cy), 3.0);
    col += float3(1.0, 0.99, 0.975) * cm * env * 0.26;
    col -= float3(0.03, 0.042, 0.055) * pow(abs(cx + cy) * 0.5, 2.0) * env * 0.30;
    return half4(col, 1.0);
}
"""

/**
 * 珍珠玻璃底：冷白/石墨的平面，上面铺一层很慢的棱镜水光。
 *
 * 不是色块拼贴：底色只有一条极轻的纵向明度变化，颜色来自两块大面积的
 * 扫掠渐变和三团柔光；手指按下去会在 [RippleFieldState] 里留下一圈水波，
 * 水波同时有白色高光和一圈彩虹色散，像玻璃表面被轻轻敲了一下。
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
            runCatching { RuntimeShader(PEARL_WATER_AGSL) }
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
            shader.setFloatUniform("uTime", t * 2f * PI.toFloat() * 3f)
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
