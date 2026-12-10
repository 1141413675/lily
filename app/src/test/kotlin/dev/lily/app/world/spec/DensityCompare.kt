package dev.lily.app.world.spec

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path

/**
 * 阶段 0 的密度对比样张：同一套等距规则，只换「每米多少像素」。
 *
 * 这里的规则完全照 `towniso/IsoSpec.kt`：
 *  - 斜 45° + 俯 30°，画面斜率 2:1，透视线 ±26.6°
 *  - 光固定从左上；顶面最亮，+j 面次之，+i 面最暗
 *  - 线宽 1px，关抗锯齿，不用渐变的模糊
 *  - 影子用换色，不用透明度
 *
 * 唯一的不同是像素密度是参数，用来判断 20 还是 32。
 * 产物只给规格文档当证据，不参与运行时；阶段 2 会按选定的数值写进 `world/render`。
 */
internal object DensityCompare {

    /** 与 towniso 同一套色号，删掉用不到的几支 */
    private const val INK = 0xFF2B2129.toInt()
    private const val SHADE = 0xFF4A5364.toInt()
    private const val GRASS = 0xFF7FAE5C.toInt()
    /** 草地纹理：只差一档色，远看是纹理不是棋盘 */
    private const val GRASS_D = 0xFF79A858.toInt()
    private const val PAVE = 0xFFCDC2AC.toInt()
    private const val PAVE_D = 0xFFAEA391.toInt()
    private const val WALL = 0xFFF0E6CE.toInt()
    private const val WALL_J = 0xFFD3C4A6.toInt()
    private const val WALL_I = 0xFFB2A38A.toInt()
    private const val ROOF = 0xFFA75C46.toInt()
    private const val ROOF_J = 0xFFC4805E.toInt()
    private const val ROOF_I = 0xFF86483A.toInt()
    private const val WOOD = 0xFF8A5A3C.toInt()
    private const val WOOD_D = 0xFF6A422A.toInt()
    private const val WOOD_L = 0xFFA87752.toInt()
    private const val GLASS = 0xFF7FA4B8.toInt()
    private const val FRAME = 0xFF57453A.toInt()
    private const val CLOTH = 0xFFE9E3CD.toInt()

    private const val SKIN = 0xFFF0C9A8.toInt()
    private const val SKIN_D = 0xFFD3A984.toInt()
    private const val HAIR = 0xFF7A4B33.toInt()
    private const val HAIR_L = 0xFF9C6647.toInt()
    private const val SHIRT = 0xFF6E8FA8.toInt()
    private const val SHIRT_D = 0xFF54738C.toInt()
    private const val PANTS = 0xFF4C4A5A.toInt()
    private const val SHOES = 0xFF3A3230.toInt()

    private val fill = Paint().apply { isAntiAlias = false; style = Paint.Style.FILL }
    private val line = Paint().apply {
        isAntiAlias = false
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val path = Path()

    /** 一个像素密度对应的几何：1 米 = ppm 像素，1 米格投影 2:1 */
    private class Geo(val ppm: Int, val ox: Float, val oy: Float) {
        val mh = ppm / 2f
        val mv = ppm / 4f
        fun x(i: Float, j: Float): Float = (i - j) * mh + ox
        fun y(i: Float, j: Float, h: Float = 0f): Float = (i + j) * mv - h * ppm + oy
    }

    /** 场地范围（米）：i、j 都是 0~12，房子最高的屋顶在 4.4 米 */
    private const val SC = 12f
    private const val ROOF_TOP = 4.4f

    /** 按内容包围盒把场地摆到基础画布正中，两档密度用同一条规则，避免样张构图不同 */
    private fun makeGeo(ppm: Int, baseW: Int, baseH: Int): Geo {
        val mh = ppm / 2f
        val mv = ppm / 4f
        val x0 = (0f - SC) * mh
        val x1 = SC * mh
        val y0 = (3f + 2.75f) * mv - ROOF_TOP * ppm
        val y1 = (SC + SC) * mv
        return Geo(ppm, baseW / 2f - (x0 + x1) / 2f, baseH / 2f - (y0 + y1) / 2f)
    }

    private fun rect(c: Canvas, color: Int, x: Float, y: Float, w: Float, h: Float) {
        fill.color = color
        c.drawRect(x, y, x + w, y + h, fill)
    }

    private fun quad(c: Canvas, color: Int, vararg p: Float) {
        path.reset()
        path.moveTo(p[0], p[1])
        var k = 2
        while (k < p.size) { path.lineTo(p[k], p[k + 1]); k += 2 }
        path.close()
        fill.color = color
        c.drawPath(path, fill)
    }

    private fun stroke(c: Canvas, color: Int, vararg p: Float) {
        line.color = color
        c.drawLine(p[0], p[1], p[2], p[3], line)
    }

    /** 地平面菱形；影子就是同形状换成暗色，不用 alpha */
    private fun tile(c: Canvas, g: Geo, i: Float, j: Float, w: Float, d: Float, color: Int, z: Float = 0f) {
        quad(
            c, color,
            g.x(i, j), g.y(i, j, z),
            g.x(i + w, j), g.y(i + w, j, z),
            g.x(i + w, j + d), g.y(i + w, j + d, z),
            g.x(i, j + d), g.y(i, j + d, z)
        )
    }

    private fun box(
        c: Canvas, g: Geo, i: Float, j: Float, w: Float, d: Float, z0: Float, z1: Float,
        top: Int, faceJ: Int, faceI: Int
    ) {
        quad(
            c, faceJ,
            g.x(i, j + d), g.y(i, j + d, z0),
            g.x(i + w, j + d), g.y(i + w, j + d, z0),
            g.x(i + w, j + d), g.y(i + w, j + d, z1),
            g.x(i, j + d), g.y(i, j + d, z1)
        )
        stroke(
            c, INK,
            g.x(i, j + d), g.y(i, j + d, z0), g.x(i, j + d), g.y(i, j + d, z1)
        )
        quad(
            c, faceI,
            g.x(i + w, j), g.y(i + w, j, z0),
            g.x(i + w, j + d), g.y(i + w, j + d, z0),
            g.x(i + w, j + d), g.y(i + w, j + d, z1),
            g.x(i + w, j), g.y(i + w, j, z1)
        )
        tile(c, g, i, j, w, d, top, z1)
    }

    /** 四坡屋顶：底大顶小 */
    private fun roof(c: Canvas, g: Geo, i: Float, j: Float, w: Float, d: Float, z0: Float, rise: Float) {
        val z1 = z0 + rise
        val ins = 0.45f
        quad(
            c, ROOF_J,
            g.x(i, j + d), g.y(i, j + d, z0),
            g.x(i + w, j + d), g.y(i + w, j + d, z0),
            g.x(i + w - ins, j + d - ins), g.y(i + w - ins, j + d - ins, z1),
            g.x(i + ins, j + d - ins), g.y(i + ins, j + d - ins, z1)
        )
        quad(
            c, ROOF_I,
            g.x(i + w, j), g.y(i + w, j, z0),
            g.x(i + w, j + d), g.y(i + w, j + d, z0),
            g.x(i + w - ins, j + d - ins), g.y(i + w - ins, j + d - ins, z1),
            g.x(i + w - ins, j + ins), g.y(i + w - ins, j + ins, z1)
        )
        tile(c, g, i + ins, j + ins, w - 2 * ins, d - 2 * ins, ROOF, z1)
    }

    /** 一栋 4×3.5 米的房子：墙 2.6 米，坡顶 1.4 米，正面开门开窗 */
    private fun house(c: Canvas, g: Geo, i: Float, j: Float) {
        val w = 4f
        val d = 3.5f
        // 影子往右下平移 0.55 米 / 0.3 米，用换色，不用 alpha
        val dx = 0.55f * g.ppm
        val dy = 0.30f * g.ppm
        quad(
            c, SHADE,
            g.x(i, j) + dx, g.y(i, j) + dy,
            g.x(i + w, j) + dx, g.y(i + w, j) + dy,
            g.x(i + w, j + d) + dx, g.y(i + w, j + d) + dy,
            g.x(i, j + d) + dx, g.y(i, j + d) + dy
        )
        box(c, g, i, j, w, d, 0f, 2.6f, WALL, WALL_J, WALL_I)
        // 门
        quad(
            c, FRAME,
            g.x(i + 0.35f, j + d), g.y(i + 0.35f, j + d, 0f),
            g.x(i + 1.25f, j + d), g.y(i + 1.25f, j + d, 0f),
            g.x(i + 1.25f, j + d), g.y(i + 1.25f, j + d, 2.0f),
            g.x(i + 0.35f, j + d), g.y(i + 0.35f, j + d, 2.0f)
        )
        quad(
            c, WOOD_D,
            g.x(i + 0.42f, j + d), g.y(i + 0.42f, j + d, 0f),
            g.x(i + 1.18f, j + d), g.y(i + 1.18f, j + d, 0f),
            g.x(i + 1.18f, j + d), g.y(i + 1.18f, j + d, 1.9f),
            g.x(i + 0.42f, j + d), g.y(i + 0.42f, j + d, 1.9f)
        )
        // 两扇窗
        for (k in 0..1) {
            val x0 = i + 1.7f + k * 1.15f
            quad(
                c, FRAME,
                g.x(x0, j + d), g.y(x0, j + d, 0.85f),
                g.x(x0 + 0.9f, j + d), g.y(x0 + 0.9f, j + d, 0.85f),
                g.x(x0 + 0.9f, j + d), g.y(x0 + 0.9f, j + d, 1.95f),
                g.x(x0, j + d), g.y(x0, j + d, 1.95f)
            )
            quad(
                c, GLASS,
                g.x(x0 + 0.08f, j + d), g.y(x0 + 0.08f, j + d, 0.93f),
                g.x(x0 + 0.82f, j + d), g.y(x0 + 0.82f, j + d, 0.93f),
                g.x(x0 + 0.82f, j + d), g.y(x0 + 0.82f, j + d, 1.87f),
                g.x(x0 + 0.08f, j + d), g.y(x0 + 0.08f, j + d, 1.87f)
            )
        }
        roof(c, g, i - 0.2f, j - 0.2f, w + 0.4f, d + 0.4f, 2.6f, 1.4f)
    }

    /** 床：2×1.4 米，带被子和枕头 */
    private fun bed(c: Canvas, g: Geo, i: Float, j: Float) {
        tile(c, g, i + 0.1f, j + 0.1f, 2f, 1.4f, SHADE)
        box(c, g, i, j, 2f, 1.4f, 0f, 0.45f, WOOD_L, WOOD, WOOD_D)
        box(c, g, i + 0.08f, j + 0.08f, 1.84f, 1.24f, 0.45f, 0.58f, CLOTH, 0xFFDCD5C0.toInt(), 0xFFC4BCA6.toInt())
        box(c, g, i + 0.15f, j + 0.15f, 0.45f, 0.75f, 0.58f, 0.68f, 0xFFF6F1E4.toInt(), 0xFFE7E0D0.toInt(), 0xFFD3CBB8.toInt())
    }

    /** 桌子 + 椅子 */
    private fun table(c: Canvas, g: Geo, i: Float, j: Float) {
        tile(c, g, i + 0.1f, j + 0.1f, 1.2f, 0.8f, SHADE)
        box(c, g, i, j, 1.2f, 0.8f, 0f, 0.72f, WOOD_L, WOOD, WOOD_D)
    }

    private fun chair(c: Canvas, g: Geo, i: Float, j: Float) {
        tile(c, g, i + 0.06f, j + 0.06f, 0.5f, 0.5f, SHADE)
        box(c, g, i, j, 0.5f, 0.5f, 0f, 0.45f, WOOD_L, WOOD, WOOD_D)
    }

    /**
     * 由部件拼成的人物：脚 → 裤 → 上衣 → 手 → 头 → 头发 → 眼睛。
     * 身高 1.7 米，锚点在脚底中心。部件顺序就是阶段 3 的合成顺序。
     */
    private fun figure(c: Canvas, g: Geo, i: Float, j: Float) {
        val px = g.x(i, j)
        val py = g.y(i, j)
        // 落地影：换色的菱形，不用 alpha
        quad(
            c, SHADE,
            px, py,
            px + 0.36f * g.mh * 2f, py + 0.36f * g.mv * 2f,
            px, py + 0.72f * g.mv * 2f,
            px - 0.36f * g.mh * 2f, py + 0.36f * g.mv * 2f
        )
        val H = Math.round(1.7f * g.ppm).toFloat()          // 全身高
        val w = kotlin.math.max(3f, Math.round(H * 0.24f).toFloat()) // 肩宽
        val head = kotlin.math.max(3f, Math.round(H * 0.20f).toFloat())
        val legH = Math.round(H * 0.42f).toFloat()
        val torsoH = H - head - legH
        val left = px - w / 2f
        val top = py - H

        // 鞋
        rect(c, SHOES, left, py - 2f, w, 2f)
        // 腿
        rect(c, PANTS, left, py - legH, w, legH - 2f)
        rect(c, INK, px - 0.5f, py - legH, 1f, legH - 2f)
        // 上衣
        rect(c, SHIRT, left, py - legH - torsoH, w, torsoH)
        rect(c, SHIRT_D, left, py - legH - 1f, w, 1f)
        // 手（垂在两侧，比躯干暗一档）
        rect(c, SKIN_D, left - 1f, py - legH - torsoH + 1f, 1f, torsoH - 2f)
        rect(c, SKIN_D, left + w, py - legH - torsoH + 1f, 1f, torsoH - 2f)
        // 头
        rect(c, SKIN, px - head / 2f, top + head * 0.35f, head, head * 0.65f)
        // 头发：顶上一块 + 两侧
        rect(c, HAIR, px - head / 2f, top, head, kotlin.math.max(1f, head * 0.35f))
        rect(c, HAIR_L, px - head / 2f, top + kotlin.math.max(1f, head * 0.35f) - 1f, head, 1f)
        rect(c, HAIR, px - head / 2f - 1f, top + 1f, 1f, head * 0.6f)
        rect(c, HAIR, px + head / 2f, top + 1f, 1f, head * 0.6f)
        // 眼睛：只在够高的时候画两个点，密度不够时这一层会自动退化
        if (head >= 7f) {
            val ey = top + head * 0.62f
            rect(c, INK, px - head * 0.25f, ey, 1f, 1f)
            rect(c, INK, px + head * 0.25f - 1f, ey, 1f, 1f)
        }
    }

    /**
     * 画一整张样张：先按 1 米 = ppm 像素画进基础画布，再整数倍 nearest 放大到屏幕。
     * 返回放大后的图，供截图测试写出。
     */
    fun render(ppm: Int, zoom: Int, screenW: Int, screenH: Int): Bitmap {
        val baseW = screenW / zoom
        val baseH = screenH / zoom
        val base = Bitmap.createBitmap(baseW, baseH, Bitmap.Config.ARGB_8888)
        val c = Canvas(base)
        val g = makeGeo(ppm, baseW, baseH)

        // 草地铺满整张基础画布，1 米一格当比例尺
        c.drawColor(GRASS)
        for (i in -10 until SC.toInt() + 14) {
            for (j in -10 until SC.toInt() + 14) {
                tile(c, g, i.toFloat(), j.toFloat(), 1f, 1f, if ((i + j) % 2 == 0) GRASS else GRASS_D)
            }
        }
        // 2 米宽的石板路
        for (i in -4 until SC.toInt() + 8) {
            tile(c, g, i.toFloat(), 6f, 1f, 2f, PAVE)
            tile(c, g, i.toFloat(), 6f, 1f, 0.08f, PAVE_D)
            tile(c, g, i.toFloat(), 7.92f, 1f, 0.08f, PAVE_D)
        }

        // 房子在左后，家具在右侧空地，人物站在路上
        house(c, g, 1f, 1f)
        bed(c, g, 7.6f, 1.2f)
        table(c, g, 7.6f, 3.6f)
        chair(c, g, 9.0f, 3.6f)
        figure(c, g, 3.2f, 7.2f)

        // 整数倍放大：只放大，不插值
        val out = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        oc.drawBitmap(base, null, android.graphics.Rect(0, 0, screenW, screenH), p)
        return out
    }

    /** 人物单体，透明背景，脚底中心在图的底边中点；给别的样张当比例参照 */
    fun figureBitmap(ppm: Int): Bitmap {
        val h = Math.round(1.7f * ppm).toFloat()
        val pad = 2
        val bw = Math.round(h * 0.7f).toInt() + pad * 2
        val bh = Math.round(h).toInt() + pad * 2
        val g = Geo(ppm, bw / 2f, bh - pad.toFloat())
        val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        figure(Canvas(bmp), g, 0f, 0f)
        return bmp
    }

    /** 单看人物：1:1 和 ×8 放大并排，用来看「同样的部件在这两档还剩多少像素」 */
    fun character(ppm: Int, scale: Int): Bitmap {
        val h = Math.round(1.7f * ppm).toFloat()
        val pad = 2
        val bw = Math.round(h * 0.7f).toInt() + pad * 2
        val bh = Math.round(h).toInt() + pad * 2
        val g = Geo(ppm, bw / 2f, bh - pad.toFloat())
        val base = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(base)
        c.drawColor(GRASS)
        figure(c, g, 0f, 0f)
        val out = Bitmap.createBitmap(bw * scale, bh * scale, Bitmap.Config.ARGB_8888)
        val oc = Canvas(out)
        val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        oc.drawBitmap(base, null, android.graphics.Rect(0, 0, bw * scale, bh * scale), p)
        return out
    }
}