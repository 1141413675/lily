package dev.lily.app.world.render

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.lily.app.world.model.Axis
import dev.lily.app.world.model.Building
import dev.lily.app.world.model.FloorArea
import dev.lily.app.world.model.FloorKind
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.RoofKind
import dev.lily.app.world.model.TerrainCell
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WallSegment
import dev.lily.app.world.model.WorldBounds
import dev.lily.app.world.model.WorldState

/**
 * 测试用的三个固定小世界与出图工具。
 *
 * 画面尺寸固定 540×1200（1080×2400 的一半），镜头 ×2，
 * 这样一张基准图几十 KB，比对也快。
 */
object RenderHarness {

    const val W = 540
    const val H = 1200
    const val ZOOM = 2f

    fun terrainOnly(): WorldState {
        val cells = ArrayList<TerrainCell>()
        for (x in 0 until 12) {
            for (y in 0 until 12) {
                cells.add(TerrainCell(x, y, TerrainKind.GRASS))
            }
        }
        // 十字路口
        for (k in 0 until 12) {
            cells.add(TerrainCell(5, k, TerrainKind.ROAD))
            cells.add(TerrainCell(6, k, TerrainKind.ROAD))
            cells.add(TerrainCell(k, 5, TerrainKind.ROAD))
            cells.add(TerrainCell(k, 6, TerrainKind.ROAD))
        }
        return WorldState(bounds = WorldBounds(12f, 12f), terrain = cells, revision = 1)
    }

    fun street(): WorldState {
        val cells = ArrayList<TerrainCell>()
        for (x in 0 until 20) {
            for (y in 0 until 20) {
                cells.add(TerrainCell(x, y, if (y in 9..10) TerrainKind.ROAD else TerrainKind.GRASS))
            }
        }
        return WorldState(
            bounds = WorldBounds(20f, 20f),
            revision = 2,
            terrain = cells,
            walls = listOf(
                WallSegment("w1", 3f, 5f, 5f, Axis.X, WallKind.SOLID),
                WallSegment("w2", 3f, 5f, 4f, Axis.Y, WallKind.WINDOW),
                WallSegment("w3", 8f, 5f, 4f, Axis.Y, WallKind.SOLID),
                WallSegment("w4", 3f, 9f, 2f, Axis.X, WallKind.DOORWAY),
                WallSegment("w5", 5.85f, 9f, 2.15f, Axis.X, WallKind.SOLID),
            ),
            floors = listOf(FloorArea("f1", 3f, 5f, 5f, 4f, FloorKind.WOOD)),
            buildings = listOf(Building("b1", 3f, 5f, 5f, 4f, 2.6f, RoofKind.PITCHED)),
            furniture = listOf(
                FurnitureInstance("i1", "street-lamp", 11f, 8f),
                FurnitureInstance("i2", "bench", 10f, 11f),
                FurnitureInstance("i3", "tree", 14f, 4f),
                FurnitureInstance("i4", "tree", 2f, 13f),
                FurnitureInstance("i5", "flower-bed", 15f, 12f),
            ),
        )
    }

    fun room(): WorldState {
        val cells = ArrayList<TerrainCell>()
        for (x in 0 until 8) {
            for (y in 0 until 8) {
                cells.add(TerrainCell(x, y, TerrainKind.PAVING))
            }
        }
        return WorldState(
            bounds = WorldBounds(8f, 8f),
            revision = 3,
            terrain = cells,
            walls = listOf(
                WallSegment("n", 1f, 1f, 6f, Axis.X, WallKind.SOLID),
                WallSegment("s", 1f, 7f, 3f, Axis.X, WallKind.DOORWAY),
                WallSegment("s2", 4.9f, 7f, 2.1f, Axis.X, WallKind.SOLID),
                WallSegment("w", 1f, 1f, 6f, Axis.Y, WallKind.SOLID),
                WallSegment("e", 7f, 1f, 3f, Axis.Y, WallKind.WINDOW),
                WallSegment("e2", 7f, 4.9f, 2.1f, Axis.Y, WallKind.SOLID),
            ),
            floors = listOf(FloorArea("f1", 1f, 1f, 6f, 6f, FloorKind.WOOD)),
            buildings = listOf(Building("b1", 1f, 1f, 6f, 6f, 2.6f, RoofKind.FLAT)),
            furniture = listOf(
                FurnitureInstance("bed", "bed-single", 1.3f, 1.3f, Rotation.R0),
                FurnitureInstance("table", "table-dining", 3.6f, 2.2f),
                FurnitureInstance("chair", "chair-wood", 3.0f, 3.1f),
                FurnitureInstance("lamp", "lamp-floor", 6.3f, 5.6f),
                FurnitureInstance("rug", "rug", 3.2f, 4.4f),
            ),
        )
    }

    fun render(
        state: WorldState,
        phase: DayPhase,
        cameraI: Float,
        cameraJ: Float,
        actors: List<ActorDraw> = emptyList(),
        w: Int = W,
        h: Int = H,
        renderer: FrameRenderer = FrameRenderer(),
    ): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        renderer.draw(canvas, w.toFloat(), h.toFloat(), state, Camera(cameraI, cameraJ, ZOOM), phase, actors)
        return bmp
    }

    /** 与渲染同一套换算：世界米 → 画布像素 */
    fun screenOf(i: Float, j: Float, z: Float, cameraI: Float, cameraJ: Float, w: Int = W, h: Int = H): Pair<Float, Float> {
        val tx = (w / 2f - Iso.sx(cameraI, cameraJ) * ZOOM).roundToPx()
        val ty = (h / 2f - Iso.sy(cameraI, cameraJ, 0f) * ZOOM).roundToPx()
        return tx + Iso.sx(i, j) * ZOOM to ty + Iso.sy(i, j, z) * ZOOM
    }

    fun luma(c: Int): Double =
        0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)

    fun meanLuma(bmp: Bitmap): Double {
        var sum = 0.0
        var n = 0
        for (y in 0 until bmp.height step 4) {
            for (x in 0 until bmp.width step 4) {
                val c = bmp.getPixel(x, y)
                sum += 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
                n++
            }
        }
        return sum / n
    }

    /** 两张图不同像素的占比 */
    fun diffRatio(a: Bitmap, b: Bitmap): Double {
        require(a.width == b.width && a.height == b.height)
        var diff = 0
        var n = 0
        for (y in 0 until a.height) {
            for (x in 0 until a.width) {
                n++
                if (a.getPixel(x, y) != b.getPixel(x, y)) diff++
            }
        }
        return diff.toDouble() / n
    }

    fun countNear(bmp: Bitmap, x0: Int, y0: Int, x1: Int, y1: Int, color: Int, tol: Int): Int {
        val r0 = (color shr 16) and 0xFF
        val g0 = (color shr 8) and 0xFF
        val b0 = color and 0xFF
        var hit = 0
        for (y in y0.coerceAtLeast(0) until y1.coerceAtMost(bmp.height)) {
            for (x in x0.coerceAtLeast(0) until x1.coerceAtMost(bmp.width)) {
                val c = bmp.getPixel(x, y)
                val dr = ((c shr 16) and 0xFF) - r0
                val dg = ((c shr 8) and 0xFF) - g0
                val db = (c and 0xFF) - b0
                if (dr * dr + dg * dg + db * db <= tol * tol) hit++
            }
        }
        return hit
    }
}