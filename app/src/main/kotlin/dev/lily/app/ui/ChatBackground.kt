package dev.lily.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import dev.lily.app.appearance.AppearanceSettings
import dev.lily.app.appearance.ChatBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun ChatBackgroundLayer(a: AppearanceSettings) {
    // 背景只铺满屏幕：先量尺寸再按 inSampleSize 解码，避免一张相机原图占几十 MB。
    var bitmap by remember(a.imagePath) {
        mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
    }
    LaunchedEffect(a.imagePath) {
        bitmap = if (a.imagePath.isBlank()) {
            null
        } else {
            withContext(Dispatchers.IO) { decodeBackground(a.imagePath) }
        }
    }
    val image = bitmap
    Box(Modifier.fillMaxSize()) {
        if (image != null) {
            Image(
                image,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(if (a.blur > 0) Modifier.blur(a.blur.dp) else Modifier),
            )
            if (a.dim > 0) {
                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = (a.dim / 100f) * 0.7f)))
            }
        } else {
            TechBackdrop(
                Modifier.fillMaxSize(),
                ripples = LocalRippleField.current,
                warm = a.backdrop == ChatBackdrop.GLOW,
            )
        }
        // §1：不再无条件叠一层主色渐变雾——大面积渐变是明令禁止的装饰，
        // 它还会削弱顶栏文字的对比度。背景由用户自己选，界面不再加料。
    }
}

/** 背景图最大边压到 2048；聊天页不需要相机原图精度。 */
private const val BACKGROUND_MAX_EDGE = 2048

private fun decodeBackground(path: String): androidx.compose.ui.graphics.ImageBitmap? {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / sample > BACKGROUND_MAX_EDGE ||
        bounds.outHeight / sample > BACKGROUND_MAX_EDGE
    ) {
        sample *= 2
    }
    val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    return runCatching { android.graphics.BitmapFactory.decodeFile(path, options)?.asImageBitmap() }.getOrNull()
}

/** 内置背景一：淡紫柔光，顶部一团柔光向紫雾白过渡，不做纹理。 */
@Composable
private fun GlowBackdrop() {
    val palette = LocalLilyPalette.current
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.verticalGradient(
                0f to palette.accentSoft,
                0.42f to palette.bg,
                1f to palette.accentSoft.copy(alpha = 0.55f),
            ),
        )
        // 右上柔光：径向渐变提亮一档，靠明度而不是装饰制造氛围。
        val center = Offset(size.width * 0.78f, size.height * 0.13f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.accent.copy(alpha = 0.20f), Color.Transparent),
                center = center,
                radius = size.width,
            ),
            radius = size.width,
            center = center,
        )
        // 左侧再补一团更淡的，避免只有右上角发亮。
        val left = Offset(size.width * 0.12f, size.height * 0.40f)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(palette.accent.copy(alpha = 0.08f), Color.Transparent),
                center = left,
                radius = size.width * 0.8f,
            ),
            radius = size.width * 0.8f,
            center = left,
        )
    }
}

/** 内置背景二：极低透明度隐百合暗纹，按网格铺开，近看有花，远看只像一层雾。 */
@Composable
private fun LilyBackdrop() {
    val palette = LocalLilyPalette.current
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.verticalGradient(
                0f to palette.bg,
                0.55f to palette.accentSoft.copy(alpha = 0.50f),
                1f to palette.bg,
            ),
        )
        // 花纹只做氛围：间距大、线细，透明度仍压在 5% 上下，不挡正文。
        val unit = 124.dp.toPx()
        val pen = Stroke(width = 1.dp.toPx(), cap = StrokeCap.Round)
        // 暗色底吸光，同样透明度会更难看见，单独提一档。
        val ink = palette.accent.copy(alpha = if (palette.bg.luminance() >= 0.4f) 0.045f else 0.075f)
        var row = 0
        var y = -unit
        while (y < size.height + unit) {
            var x = if (row % 2 == 0) -unit * 0.5f else 0f
            while (x < size.width + unit) {
                drawLily(Offset(x, y), unit, ink, pen)
                x += unit
            }
            y += unit * 1.12f
            row++
        }
    }
}

/** 暗纹里的一朵：中央花瓣 + 两片侧瓣 + 一小段花茎，全部是曲线路径。 */
private fun DrawScope.drawLily(center: Offset, unit: Float, color: Color, pen: Stroke) {
    val cx = center.x
    val cy = center.y
    val flower = Path().apply {
        // 中央花瓣：窄长、收尖
        moveTo(cx, cy + unit * 0.28f)
        cubicTo(cx - unit * 0.10f, cy + unit * 0.04f, cx - unit * 0.05f, cy - unit * 0.28f, cx, cy - unit * 0.44f)
        cubicTo(cx + unit * 0.05f, cy - unit * 0.28f, cx + unit * 0.10f, cy + unit * 0.04f, cx, cy + unit * 0.28f)
        // 左瓣：向外张、尖头
        moveTo(cx, cy + unit * 0.24f)
        cubicTo(cx - unit * 0.22f, cy + unit * 0.12f, cx - unit * 0.38f, cy - unit * 0.10f, cx - unit * 0.36f, cy - unit * 0.30f)
        cubicTo(cx - unit * 0.20f, cy - unit * 0.24f, cx - unit * 0.06f, cy - unit * 0.02f, cx, cy + unit * 0.24f)
        // 右瓣
        moveTo(cx, cy + unit * 0.24f)
        cubicTo(cx + unit * 0.22f, cy + unit * 0.12f, cx + unit * 0.38f, cy - unit * 0.10f, cx + unit * 0.36f, cy - unit * 0.30f)
        cubicTo(cx + unit * 0.20f, cy - unit * 0.24f, cx + unit * 0.06f, cy - unit * 0.02f, cx, cy + unit * 0.24f)
    }
    drawPath(flower, color, style = pen)
    drawLine(
        color = color,
        start = Offset(cx, cy + unit * 0.30f),
        end = Offset(cx + unit * 0.05f, cy + unit * 0.52f),
        strokeWidth = pen.width,
        cap = StrokeCap.Round,
    )
}

/** 转发给谁：头像网格，可多选；只列还在的角色，排除当前会话。 */
