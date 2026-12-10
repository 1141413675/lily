package dev.lily.app.world.render

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Task 2.1：合并渲染底座。
 *
 * TR-2.1.1 画面静止 3 秒，重绘次数为 0。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderFoundationTest {

    @Test
    fun `画面静止三秒一帧都不重绘`() {
        val loop = RedrawLoop()
        // 进世界的第一帧必须画
        assertTrue(loop.nextFrame(0))
        assertEquals(1, loop.frames)

        // 之后 3 秒、按 60fps 推 180 次时钟，没有任何 invalidate
        var t = 0L
        repeat(180) {
            t += 16
            assertFalse("第 $it 帧不该重绘", loop.nextFrame(t))
        }
        assertEquals("静止不能偷偷重绘", 1, loop.frames)

        // 有人动了才重绘一次
        loop.invalidate()
        assertTrue(loop.nextFrame(t + 16))
        assertEquals(2, loop.frames)
        assertFalse(loop.nextFrame(t + 32))
    }

    @Test
    fun `静态层只烘焙一次`() {
        val cache = BakeCache()
        val state = RenderHarness.room()
        repeat(60) { cache.get(state) }
        assertEquals("同一 revision 只能烘一次", 1, cache.bakeCount)

        // 编辑后 revision 变，才重新烘
        val edited = state.edited { it.copy(furniture = it.furniture.drop(1)) }
        cache.get(edited)
        assertEquals(2, cache.bakeCount)
    }

    @Test
    fun `烘焙把地面和每件立体物件分开`() {
        val state = RenderHarness.room()
        val baked = WorldBaker().bake(state)
        assertTrue("地面位图不能是空的", baked.low.width > 0 && baked.low.height > 0)
        // 6 面墙 + 1 个屋顶 + 4 件不占地毯的家具
        assertEquals(6 + 1 + 4, baked.props.size)
        assertEquals("地毯要烘进地面层，不占小图", 1, state.furniture.count { it.catalogId == "rug" })
        // 纵深有序：后画的挡住先画的
        val depths = baked.props.map { it.depth }
        assertEquals(depths.sorted(), depths)
    }

    @Test
    fun `纹理不插值，像素边缘是硬的`() {
        val bmp = RenderHarness.render(
            RenderHarness.terrainOnly(), DayPhase.DAY, 6f, 6f,
        )
        // ×2 放大后，同一个逻辑像素应当占满 2×2 的方块
        var blocks = 0
        var solid = 0
        for (y in 100 until 800 step 6) {
            for (x in 100 until 400 step 6) {
                blocks++
                val c = bmp.getPixel(x, y)
                if (c == bmp.getPixel(x + 1, y) && c == bmp.getPixel(x, y + 1)) solid++
            }
        }
        val ratio = solid.toDouble() / blocks
        assertTrue("大部分像素块应当是 2×2 的硬边，实际 $ratio", ratio > 0.9)
    }

    @Test
    fun `一帧能画完并且有内容`() {
        val bmp = RenderHarness.render(RenderHarness.street(), DayPhase.DAY, 10f, 10f)
        assertEquals(540, bmp.width)
        assertEquals(1200, bmp.height)
        // 画面里该出现草地、路面、屋顶、墙这四种关键色
        listOf(Pal.GRASS, Pal.ROAD, Pal.ROOF_L, Pal.WALL).forEach { want ->
            val n = RenderHarness.countNear(bmp, 0, 0, 540, 1200, want, 6)
            assertTrue("画面里没有 ${Integer.toHexString(want)}，像是没画出来", n > 300)
        }
    }

    private fun Bitmap.selfCheck() = assertTrue(width > 0)
}