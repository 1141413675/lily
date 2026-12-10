package dev.lily.app.room2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.abs

/**
 * 等距房间的像素底座。
 *
 * 2:1 菱形网格：屏幕上 (i - j) 决定左右，(i + j) 决定上下，高度直接减 y。
 * 画布固定 360×440 虚拟像素，运行时整数倍放大。
 */

internal const val RW = 360
internal const val RH = 400

/** 瓦片：32×16 的水平菱形，画面上放大到 44×22 会更好看，这里直接用后者。 */
internal const val TW = 44f
internal const val TH = 22f
internal const val HW = TW / 2f
internal const val HH = TH / 2f

internal const val OX = 180f
internal const val OY = 172f

internal const val ROOM_W = 9f
internal const val ROOM_D = 7f
internal const val WALL_H = 150f

internal fun isoX(i: Float, j: Float): Float = OX + (i - j) * HW
internal fun isoY(i: Float, j: Float, h: Float = 0f): Float = OY + (i + j) * HH - h

internal fun noise2(x: Int, y: Int): Int {
    var h = x * 374761393 + y * 668265263
    h = (h xor (h shr 13)) * 1274126177
    return abs(h xor (h shr 16))
}

internal object C {
    val bg = Color(0xFF1B181F)
    val bgGlow = Color(0xFF3A2E33)

    val wood = Color(0xFFB07C4E)
    val woodLit = Color(0xFFC99564)
    val woodDark = Color(0xFF8A5E39)
    val woodDeep = Color(0xFF6B4629)

    val wall = Color(0xFFE3CFB4)
    val wallLit = Color(0xFFF1DFC6)
    val wallDark = Color(0xFFC9B196)

    val trim = Color(0xFFA8794F)
    val trimDark = Color(0xFF7E5734)

    val cloth = Color(0xFFB9576B)
    val clothLit = Color(0xFFD2707F)
    val clothDark = Color(0xFF8E3E50)
    val linen = Color(0xFFF1E8DA)
    val linenShade = Color(0xFFD9CBB8)

    val leaf = Color(0xFF4F8449)
    val leafDark = Color(0xFF3B6539)
    val leafLit = Color(0xFF6BA05B)
    val pot = Color(0xFFB4684B)
    val potDark = Color(0xFF8C4C36)

    val metal = Color(0xFF4B4E58)
    val metalLit = Color(0xFF6B6F7C)
    val glow = Color(0xFFFFE7A6)

    val outline = Color(0xFF3A2B33)
    val rug = Color(0xFF7C6A9B)
    val rugLit = Color(0xFF9382B3)
    val rugDark = Color(0xFF655583)
}

internal fun DrawScope.poly(vararg pts: FloatArray, color: Color, outline: Boolean = false) {
    val p = Path()
    p.moveTo(pts[0][0], pts[0][1])
    for (k in 1 until pts.size) p.lineTo(pts[k][0], pts[k][1])
    p.close()
    drawPath(p, color)
    if (outline) drawPath(p, C.outline.copy(alpha = 0.55f), style = Stroke(width = 1f))
}

/** 地块平面上的菱形 */
internal fun DrawScope.isoRect(i: Float, j: Float, w: Float, d: Float, h: Float = 0f, color: Color) {
    poly(
        floatArrayOf(isoX(i, j), isoY(i, j, h)),
        floatArrayOf(isoX(i + w, j), isoY(i + w, j, h)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, h)),
        floatArrayOf(isoX(i, j + d), isoY(i, j + d, h)),
        color = color
    )
}

/**
 * 一个等距方块：顶面最亮、左下侧次之、右下侧最暗。
 * 这就是"立体感"的全部秘密——同一块色只能有一个光源方向。
 */
internal fun DrawScope.isoBox(
    i: Float,
    j: Float,
    w: Float,
    d: Float,
    h: Float,
    top: Color,
    left: Color,
    right: Color,
    outline: Boolean = true
) {
    // 左下侧面（沿 j+d 边）
    poly(
        floatArrayOf(isoX(i, j + d), isoY(i, j + d, 0f)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, 0f)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, h)),
        floatArrayOf(isoX(i, j + d), isoY(i, j + d, h)),
        color = left, outline = outline
    )
    // 右下侧面（沿 i+w 边）
    poly(
        floatArrayOf(isoX(i + w, j), isoY(i + w, j, 0f)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, 0f)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, h)),
        floatArrayOf(isoX(i + w, j), isoY(i + w, j, h)),
        color = right, outline = outline
    )
    // 顶面
    isoRect(i, j, w, d, h, top)
    // 顶面轮廓压一道，避免糊在一起
    if (outline) {
        val p = Path()
        p.moveTo(isoX(i, j), isoY(i, j, h))
        p.lineTo(isoX(i + w, j), isoY(i + w, j, h))
        p.lineTo(isoX(i + w, j + d), isoY(i + w, j + d, h))
        p.lineTo(isoX(i, j + d), isoY(i, j + d, h))
        p.close()
        drawPath(p, C.outline.copy(alpha = 0.5f), style = Stroke(width = 1f))
    }
}


/**
 * 从高度 z0 到 z1 的方块。
 * 堆在桌面、床垫上的东西必须用这个，不能用 [isoBox]（那个永远从地面起）。
 */
internal fun DrawScope.isoBoxZ(
    i: Float, j: Float, w: Float, d: Float,
    z0: Float, z1: Float,
    top: Color, left: Color, right: Color,
    outline: Boolean = true
) {
    poly(
        floatArrayOf(isoX(i, j + d), isoY(i, j + d, z0)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, z0)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, z1)),
        floatArrayOf(isoX(i, j + d), isoY(i, j + d, z1)),
        color = left, outline = outline
    )
    poly(
        floatArrayOf(isoX(i + w, j), isoY(i + w, j, z0)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, z0)),
        floatArrayOf(isoX(i + w, j + d), isoY(i + w, j + d, z1)),
        floatArrayOf(isoX(i + w, j), isoY(i + w, j, z1)),
        color = right, outline = outline
    )
    isoRect(i, j, w, d, z1, top)
    if (outline) {
        val p = Path()
        p.moveTo(isoX(i, j), isoY(i, j, z1))
        p.lineTo(isoX(i + w, j), isoY(i + w, j, z1))
        p.lineTo(isoX(i + w, j + d), isoY(i + w, j + d, z1))
        p.lineTo(isoX(i, j + d), isoY(i, j + d, z1))
        p.close()
        drawPath(p, C.outline.copy(alpha = 0.45f), style = Stroke(width = 1f))
    }
}

/** 地板接触阴影：一块压暗的菱形 */
internal fun DrawScope.isoShadow(i: Float, j: Float, w: Float, d: Float) {
    isoRect(i - 0.08f, j - 0.06f, w + 0.16f, d + 0.12f, 0f, Color.Black.copy(alpha = 0.16f))
}

internal fun DrawScope.dot(x: Float, y: Float, size: Float, color: Color) {
    drawRect(color, Offset(x, y), androidx.compose.ui.geometry.Size(size, size))
}