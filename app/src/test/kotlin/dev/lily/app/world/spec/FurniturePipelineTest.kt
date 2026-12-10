package dev.lily.app.world.spec

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Task 0.5：把 3 件 AI 家具、CC0 地形与建筑、自绘地面与人物放进同一个场景，
 * 检查三类来源能不能混用，尺寸是否符合 32px/米 的定稿规格。
 *
 * 全图按定稿规格画：每米 32 像素、2:1、整数倍 ×3、nearest 放大。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FurniturePipelineTest {

    private val assets = File("src/main/assets")
    private val out = File("../docs/world/make")
    private val ppm = 32
    private val zoom = 3
    private val baseW = 1080 / zoom
    private val baseH = 2400 / zoom
    private val mh = ppm / 2f
    private val mv = ppm / 4f

    private fun sx(i: Float, j: Float) = (i - j) * mh
    private fun sy(i: Float, j: Float, h: Float = 0f) = (i + j) * mv - h * ppm

    private fun load(path: String): Bitmap = BitmapFactory.decodeFile(File(assets, path).path)

    /** 底部中心对齐到 (i,j) 的地面点，即占地菱形的南角 */
    private fun put(c: Canvas, bmp: Bitmap, i: Float, j: Float, p: Paint) {
        val cx = sx(i, j)
        val by = sy(i, j)
        val r = Rect(
            (cx - bmp.width / 2f).toInt(), (by - bmp.height).toInt(),
            (cx + bmp.width / 2f).toInt(), by.toInt()
        )
        c.drawBitmap(bmp, null, r, p)
    }

    private fun diamond(c: Canvas, color: Int, i: Float, j: Float, w: Float, d: Float, p: Paint) {
        val path = android.graphics.Path()
        path.moveTo(sx(i, j), sy(i, j))
        path.lineTo(sx(i + w, j), sy(i + w, j))
        path.lineTo(sx(i + w, j + d), sy(i + w, j + d))
        path.lineTo(sx(i, j + d), sy(i, j + d))
        path.close()
        p.color = color
        c.drawPath(path, p)
    }

    @Test
    fun threeSourcesInOneScene() {
        val base = Bitmap.createBitmap(baseW, baseH, Bitmap.Config.ARGB_8888)
        val c = Canvas(base)
        val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        c.translate(baseW / 2f, 40f)

        // 1) 自绘地面：平涂草地 + 一档色差的棋盘纹理
        for (i in -40..60) {
            for (j in -40..120) {
                val tone = if ((i + j) % 2 == 0) 0xFF7FAE5C.toInt() else 0xFF79A858.toInt()
                diamond(c, tone, i.toFloat() * 2, j.toFloat() * 2, 2f, 2f, p)
            }
        }

        // 2) CC0 地形：草地瓦片铺一块 8×8 米的取样区
        val grass = load("world/terrain/grass-2m.png")
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                val cx = sx(8f + i * 2f + 1f, 16f + j * 2f + 1f)
                val cy = sy(8f + i * 2f + 1f, 16f + j * 2f + 1f)
                val r = Rect(
                    (cx - grass.width / 2f).toInt(), (cy - grass.height / 2f).toInt(),
                    (cx + grass.width / 2f).toInt(), (cy + grass.height / 2f).toInt()
                )
                c.drawBitmap(grass, null, r, p)
            }
        }

        // 3) CC0 建筑：b_001 降到 1/4，落在取样区旁
        put(c, load("world/props/cc0-building.png"), 12f, 20f, p)

        // 4) 1 米网格，只盖家具区，验收尺寸
        val grid = Paint().apply {
            isAntiAlias = false
            style = Paint.Style.STROKE
            strokeWidth = 1f
            color = 0x5523E0A8
        }
        for (m in 14..26) {
            c.drawLine(sx(m.toFloat(), 16f), sy(m.toFloat(), 16f), sx(m.toFloat(), 28f), sy(m.toFloat(), 28f), grid)
        }
        for (m in 16..28) {
            c.drawLine(sx(14f, m.toFloat()), sy(14f, m.toFloat()), sx(26f, m.toFloat()), sy(26f, m.toFloat()), grid)
        }

        // 5) 三件 AI 家具，占地按规格：床 2.0×1.4、桌 1.2×0.8、沙发 1.8×0.9
        put(c, load("world/furniture/bed.png"), 20f, 22f, p)
        put(c, load("world/furniture/table.png"), 23.2f, 22.8f, p)
        put(c, load("world/furniture/sofa.png"), 20.4f, 25.6f, p)

        // 6) 自绘人物当比例尺：1.7 米 = 54px
        put(c, DensityCompare.figureBitmap(ppm), 16.6f, 25.4f, p)

        val screen = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val oc = Canvas(screen)
        oc.drawColor(0xFF7FAE5C.toInt())
        oc.drawBitmap(base, null, Rect(0, 0, 1080, 2400), p)
        out.mkdirs()
        File(out, "pipe-scene.png").outputStream().use {
            screen.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    /** 三件家具 1:1 与 ×6 并排，检查像素与调色板是否干净 */
    @Test
    fun furnitureCloseUp() {
        val names = listOf("bed", "table", "sofa")
        val bmps = names.map { load("world/furniture/$it.png") }
        val scale = 6
        val gap = 4
        val w = bmps.sumOf { it.width + gap } + gap
        val h = bmps.maxOf { it.height } + gap * 2
        val base = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(base)
        c.drawColor(0xFF7FAE5C.toInt())
        var x = gap
        for (b in bmps) {
            c.drawBitmap(b, x.toFloat(), (h - gap - b.height).toFloat(), null)
            x += b.width + gap
        }
        val screen = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)
        val p = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        Canvas(screen).drawBitmap(base, null, Rect(0, 0, w * scale, h * scale), p)
        out.mkdirs()
        File(out, "pipe-closeup.png").outputStream().use {
            screen.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}