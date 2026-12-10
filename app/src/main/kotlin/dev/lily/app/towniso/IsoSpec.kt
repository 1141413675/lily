package dev.lily.app.towniso

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader

/**
 * 等距像素底座：一套固定规则，所有物件都从这套规则里长出来。
 *
 * 规则（写死，不靠手感）：
 *  - 视角：斜 45° + 俯 30°，2:1 斜率，透视线 ±26.6°
 *  - 比例：1 米 = 20 像素；1 米格投影后 10px 横、5px 竖，2 米地砖 = 40×20
 *  - 线条：一律 1px，关抗锯齿，不用模糊渐变
 *  - 光：固定从左上打，影子一律落右下；影子用 50% 网点，不用半透明
 *  - 台阶：固定 2px
 *  - 调色板：固定色号，明暗靠换色，不靠叠透明度
 */

internal const val PXM = 20f
internal const val MH = 10f
internal const val MV = 5f
internal const val STEP = 2

internal const val CW = 360
internal const val CH = 520

internal const val MAP_I = 40f
internal const val MAP_J = 46f
internal const val OY = 90f

internal object K {
    const val INK = 0xFF2B2129.toInt()
    /** 影子色：比 INK 淡一档的冷灰，网点压 50% 落在草地/砖上都不脏 */
    const val SHADE = 0xFF4A5364.toInt()

    const val ROAD = 0xFF8B8780.toInt()
    const val ROAD_D = 0xFF767268.toInt()
    const val ROAD_L = 0xFF9E9A8E.toInt()
    const val LINE = 0xFFE9E3CD.toInt()
    const val MANHOLE = 0xFF6A6559.toInt()

    const val PAVE = 0xFFCDC2AC.toInt()
    const val PAVE_D = 0xFFAEA391.toInt()
    const val PAVE_L = 0xFFDCD2BC.toInt()

    const val GRASS = 0xFF7FAE5C.toInt()
    const val GRASS_D = 0xFF699749.toInt()
    const val GRASS_L = 0xFF95C070.toInt()

    const val WALL = 0xFFF0E6CE.toInt()
    const val WALL_J = 0xFFD3C4A6.toInt()
    const val WALL_I = 0xFFB2A38A.toInt()

    const val WALL_B = 0xFFDCE3E3.toInt()
    const val WALL_BJ = 0xFFBCC7C9.toInt()
    const val WALL_BI = 0xFF9DA9AD.toInt()

    const val ROOF = 0xFFA75C46.toInt()
    const val ROOF_J = 0xFFC4805E.toInt()
    const val ROOF_I = 0xFF86483A.toInt()

    const val ROOF_T = 0xFF5C8A88.toInt()
    const val ROOF_TJ = 0xFF79A5A2.toInt()
    const val ROOF_TI = 0xFF456C6B.toInt()

    const val WOOD = 0xFF8A5A3C.toInt()
    const val WOOD_D = 0xFF6A422A.toInt()
    const val WOOD_L = 0xFFA87752.toInt()

    const val GLASS = 0xFF7FA4B8.toInt()
    const val GLASS_L = 0xFFB6D2DD.toInt()
    const val FRAME = 0xFF57453A.toInt()

    const val METAL = 0xFF4A4D57.toInt()
    const val METAL_L = 0xFF6E7280.toInt()

    const val LEAF = 0xFF4E8448.toInt()
    const val LEAF_D = 0xFF3C6A3B.toInt()
    const val LEAF_L = 0xFF6DA05B.toInt()

    const val WATER = 0xFF8FBDC6.toInt()
    const val WATER_L = 0xFFB6DADF.toInt()
    const val WATER_D = 0xFF6C9BA6.toInt()

    const val SAND = 0xFFCBB98A.toInt()
    const val FLOWER_A = 0xFFE49AA4.toInt()
    const val FLOWER_B = 0xFFE9C977.toInt()

    const val SIGN_A = 0xFF9C4F42.toInt()
    const val SIGN_B = 0xFF4C6E6A.toInt()
    const val AWNING_A = 0xFFE6D9C2.toInt()
    const val AWNING_B = 0xFFB9564C.toInt()

    const val GLOW = 0xFFFFE7A6.toInt()
    const val NIGHT = 0x99222B52.toInt()
    const val DUSK = 0x33FF9A50
    const val MORNING = 0x33FFD9A8
}

internal fun sx(i: Float, j: Float): Float = (i - j) * MH
internal fun sy(i: Float, j: Float, h: Float = 0f): Float = (i + j) * MV - h * PXM + OY

/**
 * 所有绘制都在 360×520 的低分辨率画布上完成，最后整数倍放大。
 * 像素感来自这里的栅格化（1px 线、关抗锯齿），不来自任何滤镜。
 */
internal class Pen(val c: Canvas) {
    private val fill = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.FILL
    }
    private val line = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    /**
     * 见切：置 true 后所有填充改走 50% 网点，整栋房子变"半透明"，
     * 被它挡住的角色就能透出来。只用棋盘格，不用 alpha，和光影规范一致。
     */
    var ghost = false

    private val ghostPens = HashMap<Int, Paint>()

    /** 见切专用网点：2×2 里只点 1 个，25%，接近"一层纱"，不是网格 */
    private fun ghostDither(tone: Int): Paint = ghostPens.getOrPut(tone) {
        val px = IntArray(4) { if (it == 0 || it == 3) tone else 0 }
        val bmp = Bitmap.createBitmap(px, 2, 2, Bitmap.Config.ARGB_8888)
        Paint().apply {
            isAntiAlias = false
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    /** C 版：真透明（不网点），在 3 倍放大下是"磨砂玻璃"，不是像素点 */
    private fun fillFor(color: Int): Paint =
        if (ghost) fill.also { it.color = (color and 0x00FFFFFF) or (0x66 shl 24) }
        else fill.also { it.color = color }

    private val ditherStrokes = HashMap<Int, Paint>()

    private fun strokeFor(color: Int): Paint =
        if (ghost) ditherStrokes.getOrPut(color) {
            Paint(dither(color)).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f
                isAntiAlias = false
            }
        } else line.also { it.color = color }

    /** 50% 网点：像素画里的"半透明"，靠棋盘格而不是 alpha；每种色缓存一支笔 */
    private val ditherPens = HashMap<Int, Paint>()

    private fun dither(tone: Int): Paint = ditherPens.getOrPut(tone) {
        val px = IntArray(4) { if (it == 0 || it == 3) tone else 0 }
        val bmp = Bitmap.createBitmap(px, 2, 2, Bitmap.Config.ARGB_8888)
        Paint().apply {
            isAntiAlias = false
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    /** 正片叠底：压暗整屏的环境光 */
    fun multiply(color: Int) {
        fill.color = color
        fill.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.MULTIPLY)
        c.drawRect(-3000f, -3000f, 3000f, 3000f, fill)
        fill.xfermode = null
    }

    /** 加色光池：阶梯菱形，越往里越亮，不加模糊 */
    fun addDiamond(cx: Float, cy: Float, r: Float, color: Int) {
        fill.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.ADD)
        var k = 3
        while (k >= 1) {
            val rr = r * k / 3f
            val a = when (k) { 3 -> 0x38; 2 -> 0x48; else -> 0x60 }
            fill.color = (color and 0x00FFFFFF) or (a shl 24)
            val path = android.graphics.Path()
            path.moveTo(cx, cy - rr * 0.5f)
            path.lineTo(cx + rr, cy)
            path.lineTo(cx, cy + rr * 0.5f)
            path.lineTo(cx - rr, cy)
            path.close()
            c.drawPath(path, fill)
            k--
        }
        fill.xfermode = null
    }

    fun clear(color: Int) {
        c.drawColor(color)
    }

    fun rect(color: Int, x: Float, y: Float, w: Float, h: Float) {
        c.drawRect(x, y, x + w, y + h, fillFor(color))
    }

    fun dot(color: Int, x: Float, y: Float) = rect(color, x, y, 1f, 1f)

    fun lineTo(color: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        c.drawLine(x0, y0, x1, y1, strokeFor(color))
    }

    fun poly(color: Int, pts: FloatArray, outline: Boolean = false) {
        val p = Path()
        p.moveTo(pts[0], pts[1])
        var k = 2
        while (k < pts.size) {
            p.lineTo(pts[k], pts[k + 1])
            k += 2
        }
        p.close()
        c.drawPath(p, fillFor(color))
        if (outline && !ghost) c.drawPath(p, strokeFor(K.INK))
    }

    /** 地平面菱形：i/j 与 w/d 都用米 */
    fun tile(i: Float, j: Float, w: Float, d: Float, color: Int, z: Float = 0f, outline: Boolean = false) {
        poly(
            color,
            floatArrayOf(
                sx(i, j), sy(i, j, z),
                sx(i + w, j), sy(i + w, j, z),
                sx(i + w, j + d), sy(i + w, j + d, z),
                sx(i, j + d), sy(i, j + d, z)
            ),
            outline
        )
    }

    /**
     * 立方体：所有物件的唯一来源。
     * 顶面最亮、+j 面（左下）次之、+i 面（右下）最暗——光固定从左上。
     */
    fun box(
        i: Float, j: Float, w: Float, d: Float,
        z0: Float, z1: Float,
        top: Int, faceJ: Int, faceI: Int,
        outline: Boolean = true
    ) {
        poly(
            faceJ, floatArrayOf(
                sx(i, j + d), sy(i, j + d, z0),
                sx(i + w, j + d), sy(i + w, j + d, z0),
                sx(i + w, j + d), sy(i + w, j + d, z1),
                sx(i, j + d), sy(i, j + d, z1)
            ), outline
        )
        poly(
            faceI, floatArrayOf(
                sx(i + w, j), sy(i + w, j, z0),
                sx(i + w, j + d), sy(i + w, j + d, z0),
                sx(i + w, j + d), sy(i + w, j + d, z1),
                sx(i + w, j), sy(i + w, j, z1)
            ), outline
        )
        tile(i, j, w, d, top, z1, outline)
    }

    /** 四坡屋顶：底大顶小，两个斜面明暗分开 */
    fun roof(
        i: Float, j: Float, w: Float, d: Float,
        z0: Float, rise: Float,
        top: Int, faceJ: Int, faceI: Int,
        inset: Float = 0.5f
    ) {
        val z1 = z0 + rise
        poly(
            faceJ, floatArrayOf(
                sx(i, j + d), sy(i, j + d, z0),
                sx(i + w, j + d), sy(i + w, j + d, z0),
                sx(i + w - inset, j + d - inset), sy(i + w - inset, j + d - inset, z1),
                sx(i + inset, j + d - inset), sy(i + inset, j + d - inset, z1)
            ), true
        )
        poly(
            faceI, floatArrayOf(
                sx(i + w, j), sy(i + w, j, z0),
                sx(i + w, j + d), sy(i + w, j + d, z0),
                sx(i + w - inset, j + d - inset), sy(i + w - inset, j + d - inset, z1),
                sx(i + w - inset, j + inset), sy(i + w - inset, j + inset, z1)
            ), true
        )
        tile(i + inset, j + inset, w - 2 * inset, d - 2 * inset, top, z1, true)
    }

    /** 影子：固定朝右下，用 50% 网点 */
    /** 任意多边形阴影：裁进多边形里刷 50% 网点 */
    fun shadowPoly(pts: FloatArray, tone: Int = K.SHADE) {
        if (ghost) return
        val p = Path()
        p.moveTo(pts[0], pts[1])
        var k = 2
        while (k < pts.size) { p.lineTo(pts[k], pts[k + 1]); k += 2 }
        p.close()
        c.save()
        c.clipPath(p)
        c.drawRect(-2000f, -2000f, 2000f, 2000f, dither(tone))
        c.restore()
    }

    fun shadow(i: Float, j: Float, w: Float, d: Float, h: Float, tone: Int = K.SHADE) {
        if (ghost) return
        val ox = h * PXM * 0.46f
        val oy = h * PXM * 0.24f
        val p = Path()
        p.moveTo(sx(i, j) + ox, sy(i, j) + oy)
        p.lineTo(sx(i + w, j) + ox, sy(i + w, j) + oy)
        p.lineTo(sx(i + w, j + d) + ox, sy(i + w, j + d) + oy)
        p.lineTo(sx(i, j + d) + ox, sy(i, j + d) + oy)
        p.close()
        c.save()
        c.clipPath(p)
        c.drawRect(-2000f, -2000f, 2000f, 2000f, dither(tone))
        c.restore()
    }

    /** 夜里的小片光：阶梯菱形，不模糊 */
    fun glowDiamond(cx: Float, cy: Float, r: Float, color: Int, solid: Boolean = false) {
        val p = Path()
        p.moveTo(cx, cy - r * 0.5f)
        p.lineTo(cx + r, cy)
        p.lineTo(cx, cy + r * 0.5f)
        p.lineTo(cx - r, cy)
        p.close()
        if (solid) {
            c.drawPath(p, fillFor(color))
        } else {
            c.save()
            c.clipPath(p)
            c.drawRect(cx - r, cy - r, cx + r, cy + r, dither(color))
            c.restore()
        }
    }

    /** 三组线网格：±26.6° 两组 + 竖直一组，建图对位用，成品可关 */
    fun grid() {
        val g = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = 0x6623E0A8
        }
        var m = 0
        while (m <= MAP_I.toInt()) {
            val x = sx(m.toFloat(), 0f)
            val y = sy(m.toFloat(), 0f)
            c.drawLine(x, y - 600f, x + 600f, y - 300f, g)
            c.drawLine(x, y - 600f, x - 600f, y - 300f, g)
            c.drawLine(x, y - 600f, x, y + 600f, g)
            m += 2
        }
    }
}
