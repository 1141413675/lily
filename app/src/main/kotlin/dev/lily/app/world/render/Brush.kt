package dev.lily.app.world.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode

/**
 * 绘制笔：只做填多边形、画 1px 线、贴菱形光斑。
 *
 * 规矩和阶段 0 的像素规格一致：
 *  - 关抗锯齿、线宽 1px、不用渐变、不用模糊；
 *  - 明暗靠换调色板里的色，不靠叠半透明；
 *  - 唯一允许的 alpha 是**见切淡化**：前面挡人的墙变淡，人物要透出来。
 */
class Brush(var canvas: Canvas = Canvas()) {

    private val fill = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
    private val stroke = Paint().apply { isAntiAlias = false; style = Paint.Style.STROKE; strokeWidth = 1f }
    private val path = Path()

    /** 整体不透明度：255 正常，见切时降到 90 左右，只影响填充 */
    var alpha: Int = 255

    fun bind(c: Canvas) {
        canvas = c
        alpha = 255
    }

    private fun paintFor(color: Int): Paint = fill.also {
        it.color = color
        it.alpha = alpha
        it.isFilterBitmap = false
    }

    fun clear(color: Int) {
        canvas.drawColor(color)
    }

    fun rect(color: Int, x: Float, y: Float, w: Float, h: Float) {
        canvas.drawRect(x, y, x + w, y + h, paintFor(color))
    }

    fun dot(color: Int, x: Float, y: Float) = rect(color, x, y, 1f, 1f)

    fun lineTo(color: Int, x0: Float, y0: Float, x1: Float, y1: Float) {
        if (alpha < 200) return
        stroke.color = color
        canvas.drawLine(x0, y0, x1, y1, stroke)
    }

    fun poly(color: Int, pts: FloatArray, outline: Boolean = false) {
        path.reset()
        path.moveTo(pts[0], pts[1])
        var k = 2
        while (k < pts.size) {
            path.lineTo(pts[k], pts[k + 1])
            k += 2
        }
        path.close()
        canvas.drawPath(path, paintFor(color))
        if (outline && alpha >= 200) {
            stroke.color = Pal.INK
            canvas.drawPath(path, stroke)
        }
    }

    /** 地面菱形：i/j/w/d 都是米，z 是离地高度 */
    fun tile(i: Float, j: Float, w: Float, d: Float, color: Int, z: Float = 0f, outline: Boolean = false) {
        poly(
            color,
            floatArrayOf(
                Iso.sx(i, j), Iso.sy(i, j, z),
                Iso.sx(i + w, j), Iso.sy(i + w, j, z),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z),
                Iso.sx(i, j + d), Iso.sy(i, j + d, z),
            ),
            outline,
        )
    }

    /**
     * 立方体：所有立体物件的唯一来源。
     * 光固定从左上：顶面最亮、+j 面次之、+i 面最暗。
     */
    fun box(
        i: Float, j: Float, w: Float, d: Float,
        z0: Float, z1: Float,
        top: Int, faceJ: Int, faceI: Int,
        outline: Boolean = true,
    ) {
        if (z1 - z0 <= 0f) {
            tile(i, j, w, d, top, z0, outline)
            return
        }
        poly(
            faceJ,
            floatArrayOf(
                Iso.sx(i, j + d), Iso.sy(i, j + d, z0),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z0),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z1),
                Iso.sx(i, j + d), Iso.sy(i, j + d, z1),
            ),
            outline,
        )
        poly(
            faceI,
            floatArrayOf(
                Iso.sx(i + w, j), Iso.sy(i + w, j, z0),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z0),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z1),
                Iso.sx(i + w, j), Iso.sy(i + w, j, z1),
            ),
            outline,
        )
        tile(i, j, w, d, top, z1, outline)
    }

    /** 四坡屋顶：底大顶小，两个斜面分开明暗 */
    fun roof(
        i: Float, j: Float, w: Float, d: Float,
        z0: Float, rise: Float,
        top: Int, faceJ: Int, faceI: Int,
        inset: Float = 0.4f,
    ) {
        val z1 = z0 + rise
        poly(
            faceJ,
            floatArrayOf(
                Iso.sx(i, j + d), Iso.sy(i, j + d, z0),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z0),
                Iso.sx(i + w - inset, j + d - inset), Iso.sy(i + w - inset, j + d - inset, z1),
                Iso.sx(i + inset, j + d - inset), Iso.sy(i + inset, j + d - inset, z1),
            ),
            true,
        )
        poly(
            faceI,
            floatArrayOf(
                Iso.sx(i + w, j), Iso.sy(i + w, j, z0),
                Iso.sx(i + w, j + d), Iso.sy(i + w, j + d, z0),
                Iso.sx(i + w - inset, j + d - inset), Iso.sy(i + w - inset, j + d - inset, z1),
                Iso.sx(i + w - inset, j + inset), Iso.sy(i + w - inset, j + inset, z1),
            ),
            true,
        )
        tile(i + inset, j + inset, w - 2 * inset, d - 2 * inset, top, z1, true)
    }

    /** 地面影子：朝右下，用调色板里的影色，不用 alpha */
    fun shadow(i: Float, j: Float, w: Float, d: Float, h: Float) {
        if (alpha < 200) return
        val ox = h * Iso.PX_PER_M * 0.46f
        val oy = h * Iso.PX_PER_M * 0.24f
        poly(
            (Pal.SHADE and 0x00FFFFFF) or (0x66 shl 24),
            floatArrayOf(
                Iso.sx(i, j) + ox, Iso.sy(i, j) + oy,
                Iso.sx(i + w, j) + ox, Iso.sy(i + w, j) + oy,
                Iso.sx(i + w, j + d) + ox, Iso.sy(i + w, j + d) + oy,
                Iso.sx(i, j + d) + ox, Iso.sy(i, j + d) + oy,
            ),
        )
    }

    /** 整屏环境压暗（正片叠底） */
    fun multiply(color: Int) {
        fill.color = color
        fill.alpha = 255
        fill.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY)
        canvas.drawRect(-4000f, -4000f, 4000f, 4000f, fill)
        fill.xfermode = null
    }

    /** 灯池：阶梯菱形，越往里越亮，不加模糊 */
    /**
     * 地面灯池：加色混合，从外圈到内圈分 [rings] 档亮度。
     * 颜色先压到三成，加色不会直接烧成白块；[level] 用来区分路灯和窗户漏光。
     */
    fun lightPool(cx: Float, cy: Float, r: Float, color: Int, rings: Int = 3, level: Float = 1f) {
        val cr = ((color shr 16) and 0xFF) * 0.15f
        val cg = ((color shr 8) and 0xFF) * 0.15f
        val cb = (color and 0xFF) * 0.15f
        fill.xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD)
        for (k in 1..rings) {
            val rr = r * k / rings
            val scale = level * (0.35f + 0.45f * k / rings)
            val lr = (cr * scale).toInt().coerceIn(0, 255)
            val lg = (cg * scale).toInt().coerceIn(0, 255)
            val lb = (cb * scale).toInt().coerceIn(0, 255)
            fill.color = (lr shl 16) or (lg shl 8) or lb
            fill.alpha = 255
            path.reset()
            path.moveTo(cx, cy - rr * 0.5f)
            path.lineTo(cx + rr, cy)
            path.lineTo(cx, cy + rr * 0.5f)
            path.lineTo(cx - rr, cy)
            path.close()
            canvas.drawPath(path, fill)
        }
        fill.xfermode = null
    }

    /** 精灵图：关平滑，保持像素边缘 */
    fun sprite(bmp: Bitmap, x: Float, y: Float, alpha: Int = 255) {
        fill.color = 0xFFFFFFFF.toInt()
        fill.alpha = alpha
        fill.isFilterBitmap = false
        canvas.drawBitmap(bmp, x, y, fill)
    }
}