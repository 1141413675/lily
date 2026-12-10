package dev.lily.app.world.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Task 2.2：地形与建筑绘制。
 *
 * TR-2.2.1 人物站在房子后面时，遮挡他的墙体变淡，人物仍可辨认。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerrainBuildingTest {

    private val out = File("../docs/world/render")

    private fun save(name: String, bmp: android.graphics.Bitmap) {
        out.mkdirs()
        File(out, name).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 人物身上「暖色皮肤」的像素数：淡化之后仍然要有，代表人还看得见 */
    private fun warmPixels(bmp: android.graphics.Bitmap, x0: Int, y0: Int, x1: Int, y1: Int): Int {
        var n = 0
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val c = bmp.getPixel(x, y)
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF
                if (r > g && g > b && r - b > 18) n++
            }
        }
        return n
    }

    @Test
    fun `人物在墙后时墙体变淡且人仍可辨认`() {
        val state = RenderHarness.street()
        val camI = 10f
        val camJ = 10f
        // 站在屋里靠南墙（墙 x 5.85~8）：这面墙纵深更大，正好挡在他前面
        val actor = ActorDraw("lily", 6.6f, 8.6f)

        val withActor = RenderHarness.render(state, DayPhase.DAY, camI, camJ, actors = listOf(actor))
        val empty = RenderHarness.render(state, DayPhase.DAY, camI, camJ)
        save("occlude-behind.png", withActor)

        // 1. 判定层：南墙确实挡住他
        val baked = WorldBaker().bake(state)
        val southWall = baked.props.first { it.id == "wall:w5" }
        val decision = Occlusion.decide(southWall.depth, southWall.rect, southWall.occluder, listOf(actor))
        assertTrue("南墙应当被判定为遮挡", decision.fade)
        assertTrue("人应当被压暗", decision.dimActor)
        assertTrue("人也应当被判定为被挡住", Occlusion.actorHidden(actor, baked.props))

        // 2. 画面层：整幅图里的「墙面纯色」像素明显变少（被淡化后变成了混合色）
        val wallEmpty = RenderHarness.countNear(empty, 0, 0, 540, 1200, Pal.WALL, 4)
        val wallFaded = RenderHarness.countNear(withActor, 0, 0, 540, 1200, Pal.WALL, 4)
        assertTrue("淡化后墙面纯色应当变少：$wallFaded vs $wallEmpty", wallFaded < wallEmpty)

        // 3. 人还看得见：人物框里要有暖色（皮肤）像素
        val feet = RenderHarness.screenOf(actor.i, actor.j, 0f, camI, camJ)
        val left = feet.first.toInt() - 24
        val top = feet.second.toInt() - 132
        val warm = warmPixels(withActor, left, top, left + 48, top + 132)
        assertTrue("淡化之后人物应当仍可辨认，暖色像素只有 $warm", warm > 40)

        // 4. 人没被挡时不该淡化：把人挪到房子南侧的街上
        val outside = actor.copy(j = 11.5f)
        val outsideBmp = RenderHarness.render(state, DayPhase.DAY, camI, camJ, actors = listOf(outside))
        val outsideWall = RenderHarness.countNear(outsideBmp, 0, 0, 540, 1200, Pal.WALL, 4)
        assertFalse("站在街上不该被墙盖住", Occlusion.actorHidden(outside, baked.props))
        println("墙面色像素：空场 $wallEmpty / 淡化 $wallFaded / 人在街上 $outsideWall")
        assertTrue(
            "站在街上时墙不该淡化：$outsideWall vs 空场 $wallEmpty",
            outsideWall > wallEmpty * 0.7,
        )
    }

    @Test
    fun `镜头进屋时屋顶和近侧墙切开`() {
        val room = RenderHarness.room()
        // 外面：能看到屋顶
        val outside = RenderHarness.render(room, DayPhase.DAY, 0.5f, 0.5f)
        // 里面：屋顶与南墙、东墙都不画，能看进屋里
        val inside = RenderHarness.render(room, DayPhase.DAY, 4f, 4f)
        save("room-outside.png", outside)
        save("room-inside.png", inside)

        val roofOutside = RenderHarness.countNear(outside, 0, 0, 540, 1200, Pal.PAVE, 4)
        val roofInside = RenderHarness.countNear(inside, 0, 0, 540, 1200, Pal.PAVE, 4)
        assertTrue("在外面应当看得到平屋顶", roofOutside > 200)
        assertTrue("进屋后屋顶要收起来：$roofInside", roofInside < roofOutside)

        // 屋里能看到木地板
        val floorWood = RenderHarness.countNear(inside, 0, 0, 540, 1200, Pal.WOOD_L, 6)
        assertTrue("进屋后应当看得见木地板，实际 $floorWood", floorWood > 500)
    }

    @Test
    fun `地形种类画得出区别`() {
        val state = RenderHarness.terrainOnly()
        val bmp = RenderHarness.render(state, DayPhase.DAY, 6f, 6f)
        save("terrain-kinds.png", bmp)
        // 草地、大街
        assertTrue(RenderHarness.countNear(bmp, 0, 0, 540, 1200, Pal.GRASS, 4) > 1000)
        assertTrue(RenderHarness.countNear(bmp, 0, 0, 540, 1200, Pal.ROAD, 4) > 1000)
    }

    @Test
    fun `窗户和门洞不挡路也不挡光`() {
        val state = RenderHarness.room()
        val baked = WorldBaker().bake(state)
        val windowWall = baked.props.first { it.id == "wall:e" }
        // 窗还是墙：挡得住人，只是能从玻璃看进去（玻璃不会被判成可走）
        assertTrue("窗墙仍然是遮挡体", windowWall.occluder)
        val door = baked.props.first { it.id == "wall:s" }
        assertFalse("门洞不该遮挡", door.occluder)
        assertEquals("窗要登记成光源", 1, baked.lights.count { it.z == 1.4f })
    }
}