package dev.lily.app.tiles64

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/**
 * 64px / 米 拼装原型。
 *
 * 和 towniso 那版的区别只有三条：
 *  1. 1 米 = 64 像素，2 米一格 = 128×64 的菱形瓦片，所以每个物件有 3.2 倍的像素去堆细节；
 *  2. 地面由「瓦片编号 + 一张格子图」拼出来，不再是整块地表一次画完 —— 这一层将来可以直接换成
 *     CC0 素材包（SBS 那套就是 128×64 网格），换的是贴图，不是代码；
 *  3. 所有描边仍是 1 像素、调色板固定、光源固定从左上来，不使用任何渐变。
 */

const val PXM64 = 64f          // 每米像素
const val MH = 32f             // i 每米 → 屏幕 x（2 米格宽 128，一半就是 64，除以 2 米 = 32）
const val MV = 16f             // i 每米 → 屏幕 y
const val OX = 540f
const val OY = 1008f
const val CW = 1080
const val CH = 2400

/** 米 → 屏幕。z 是高度（米），1 米 = 64 像素高 */
internal fun sx(i: Float, j: Float): Float = (i - j) * MH + OX
internal fun sy(i: Float, j: Float, z: Float = 0f): Float = (i + j) * MV - z * PXM64 + OY

/** 一个点：世界坐标三件套，画面上算一次就够 */
internal class T(val x: Float, val y: Float)

internal fun pt(i: Float, j: Float, z: Float = 0f) = T(sx(i, j), sy(i, j, z))

internal object C64 {
    val INK = 0xFF2E2A35.toInt()
    val GRASS = 0xFF8FBF5E.toInt()
    val GRASS_D = 0xFF74A649.toInt()
    val GRASS_L = 0xFFA8D279.toInt()
    val PAVE = 0xFFCFC9BC.toInt()
    val PAVE_D = 0xFFAFA89A.toInt()
    val PAVE_L = 0xFFE2DDD0.toInt()
    val ROAD = 0xFF5B5C66.toInt()
    val ROAD_D = 0xFF494A53.toInt()
    val ROAD_L = 0xFF6F707B.toInt()
    val WALL = 0xFFEADFC8.toInt()
    val WALL_L = 0xFFF7EEDB.toInt()
    val WALL_D = 0xFFC4B79D.toInt()
    val BRICK = 0xFFB4A387.toInt()
    val ROOF = 0xFFC0563F.toInt()
    val ROOF_D = 0xFF8F3D2C.toInt()
    val ROOF_L = 0xFFD97656.toInt()
    val TEAL = 0xFF4E8C86.toInt()
    val TEAL_D = 0xFF396A65.toInt()
    val TEAL_L = 0xFF6FA9A1.toInt()
    val WOOD = 0xFF8A6242.toInt()
    val WOOD_D = 0xFF674831.toInt()
    val GLASS = 0xFF9FC8CE.toInt()
    val GLASS_L = 0xFFD8EEF1.toInt()
    val LEAF = 0xFF4F8C4C.toInt()
    val LEAF_D = 0xFF386C3C.toInt()
    val LEAF_L = 0xFF74AC5C.toInt()
    val TRUNK = 0xFF6B4A33.toInt()
    val METAL = 0xFF4A4A55.toInt()
    val WHITE = 0xFFF2EFE6.toInt()
    val GLOW = 0xFFFFE7A6.toInt()
    val SAND = 0xFFDCCB9E.toInt()
}

/** 只做三件事：填多边形、画 1px 像素点、画 1px 线。没有抗锯齿，没有渐变。 */
internal class P64(var c: Canvas = Canvas()) {

    fun bind(cv: Canvas) {
        c = cv
    }
    private val f = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
    private val l = Paint().apply { isAntiAlias = false; style = Paint.Style.STROKE; strokeWidth = 1f }
    private val path = Path()

    fun px(x: Float, y: Float, color: Int) {
        f.color = color
        c.drawRect(x, y, x + 1f, y + 1f, f)
    }

    fun rect(x: Float, y: Float, w: Float, h: Float, color: Int) {
        f.color = color
        c.drawRect(x, y, x + w, y + h, f)
    }

    fun line(x0: Float, y0: Float, x1: Float, y1: Float, color: Int) {
        l.color = color
        c.drawLine(x0, y0, x1, y1, l)
    }

    fun quad(color: Int, a: T, b: T, d: T, e: T) {
        path.reset()
        path.moveTo(a.x, a.y)
        path.lineTo(b.x, b.y)
        path.lineTo(d.x, d.y)
        path.lineTo(e.x, e.y)
        path.close()
        f.color = color
        c.drawPath(path, f)
    }

    fun tri(color: Int, a: T, b: T, d: T) {
        path.reset()
        path.moveTo(a.x, a.y)
        path.lineTo(b.x, b.y)
        path.lineTo(d.x, d.y)
        path.close()
        f.color = color
        c.drawPath(path, f)
    }

    /** 两根点之间画一条 1 像素虚线，用来做屋顶瓦垄、砖缝之外的虚线 */
    fun dash(x0: Float, y0: Float, x1: Float, y1: Float, color: Int, on: Int = 3, off: Int = 3) {
        val len = kotlin.math.hypot(x1 - x0, y1 - y0)
        var s = 0f
        while (s < len) {
            val e = minOf(s + on, len)
            line(
                x0 + (x1 - x0) * s / len, y0 + (y1 - y0) * s / len,
                x0 + (x1 - x0) * e / len, y0 + (y1 - y0) * e / len, color
            )
            s += on + off
        }
    }
}

/** 便宜的确定性噪声：同一格每次画出来都一样，不会闪 */
internal fun h2(a: Int, b: Int): Int {
    var x = a * 73856093 xor b * 19349663 xor 0x5f3759df
    x = x xor (x ushr 13)
    return (x * 1274126177) xor (x ushr 16)
}

internal fun rnd(a: Int, b: Int, n: Float): Float = ((h2(a, b) and 0xFFFF).toFloat() / 65535f) * n