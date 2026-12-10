package dev.lily.app.world.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Task 2.3：深度排序与昼夜光照。
 *
 * TR-2.3.1 截图测试覆盖清晨、白天、傍晚、深夜四个时段。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DepthDaylightTest {

    private val out = File("../docs/world/render")

    private fun save(name: String, bmp: android.graphics.Bitmap) {
        out.mkdirs()
        File(out, name).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `时段按手机时钟四档切换`() {
        assertEquals(DayPhase.NIGHT, Daylight.phaseAt(23f))
        assertEquals(DayPhase.NIGHT, Daylight.phaseAt(2f))
        assertEquals(DayPhase.NIGHT, Daylight.phaseAt(4.99f))
        assertEquals(DayPhase.MORNING, Daylight.phaseAt(5f))
        assertEquals(DayPhase.MORNING, Daylight.phaseAt(7.9f))
        assertEquals(DayPhase.DAY, Daylight.phaseAt(8f))
        assertEquals(DayPhase.DAY, Daylight.phaseAt(12f))
        assertEquals(DayPhase.DAY, Daylight.phaseAt(16.9f))
        assertEquals(DayPhase.DUSK, Daylight.phaseAt(17f))
        assertEquals(DayPhase.DUSK, Daylight.phaseAt(19.5f))
        assertEquals(DayPhase.NIGHT, Daylight.phaseAt(20f))
        // 跨天不能算错
        assertEquals(DayPhase.NIGHT, Daylight.phaseAt(25f))
        assertEquals(DayPhase.NIGHT, Daylight.phaseAt(-1f))
    }

    @Test
    fun `白天不压暗，夜里压得最狠`() {
        assertNull("白天不该有环境色", Daylight.ambient(DayPhase.DAY))
        val dusk = Daylight.ambient(DayPhase.DUSK)!!
        val night = Daylight.ambient(DayPhase.NIGHT)!!
        fun luma(c: Int) = 0.299 * ((c shr 16) and 0xFF) + 0.587 * ((c shr 8) and 0xFF) + 0.114 * (c and 0xFF)
        assertTrue("夜里要比傍晚暗", luma(night) < luma(dusk))
        assertEquals(0f, Daylight.lightStrength(DayPhase.DAY), 0.001f)
        assertEquals(1f, Daylight.lightStrength(DayPhase.NIGHT), 0.001f)
    }

    @Test
    fun `四个时段各出一张图且彼此不同`() {
        val state = RenderHarness.street()
        val camI = 10f
        val camJ = 10f
        val phases = listOf(
            DayPhase.MORNING to "phase-morning",
            DayPhase.DAY to "phase-day",
            DayPhase.DUSK to "phase-dusk",
            DayPhase.NIGHT to "phase-night",
        )
        val shots = phases.map { (phase, name) ->
            val bmp = RenderHarness.render(state, phase, camI, camJ)
            save("$name.png", bmp)
            phase to bmp
        }

        // 两两之间都要有差别，不然「时段」等于没做
        for (i in shots.indices) {
            for (j in i + 1 until shots.size) {
                val ratio = RenderHarness.diffRatio(shots[i].second, shots[j].second)
                assertTrue(
                    "${shots[i].first} 和 ${shots[j].first} 画出来几乎一样：$ratio",
                    ratio > 0.02,
                )
            }
        }

        val luma = shots.associate { it.first to RenderHarness.meanLuma(it.second) }
        println("四时段亮度：$luma")
        assertTrue("夜里必须明显更暗", luma[DayPhase.NIGHT]!! < luma[DayPhase.DAY]!! * 0.75)
        assertTrue("傍晚要比白天暗", luma[DayPhase.DUSK]!! < luma[DayPhase.DAY]!!)
        assertTrue("清晨也要比白天暗一点", luma[DayPhase.MORNING]!! < luma[DayPhase.DAY]!!)
    }

    @Test
    fun `夜里路灯和窗户会亮`() {
        val state = RenderHarness.street()
        val night = RenderHarness.render(state, DayPhase.NIGHT, 10f, 10f)
        val day = RenderHarness.render(state, DayPhase.DAY, 10f, 10f)

        // 路灯在 (11,8)：灯下的地要比同一张图里远离灯的地亮
        val (lx, ly) = RenderHarness.screenOf(11.5f, 8.5f, 0f, 10f, 10f)
        fun meanIn(bmp: android.graphics.Bitmap, x: Int, y: Int, half: Int): Double {
            var sum = 0.0
            var n = 0
            for (px in (x - half)..(x + half)) {
                for (py in (y - half)..(y + half)) {
                    if (px < 0 || py < 0 || px >= bmp.width || py >= bmp.height) continue
                    sum += RenderHarness.luma(bmp.getPixel(px, py))
                    n++
                }
            }
            return if (n == 0) 0.0 else sum / n
        }
        val nightLamp = meanIn(night, lx.toInt(), ly.toInt() + 14, 16)
        val nightFar = meanIn(night, 120, 900, 16)
        val dayLamp = meanIn(day, lx.toInt(), ly.toInt() + 14, 16)
        val dayFar = meanIn(day, 120, 900, 16)
        println("灯下/远处亮度：夜里 $nightLamp / $nightFar，白天 $dayLamp / $dayFar")
        assertTrue("夜里灯下应当比远处亮：$nightLamp vs $nightFar", nightLamp > nightFar * 1.1)
        // 白天的灯不该发光：灯下与远处的比值要明显小于夜里
        assertTrue(
            "白天灯池不该比夜里更显眼：白天 ${dayLamp / dayFar}，夜里 ${nightLamp / nightFar}",
            dayLamp / dayFar < nightLamp / nightFar,
        )
    }

    @Test
    fun `纵深排序稳定且可预测`() {
        val a = DepthKey(10f, "b")
        val b = DepthKey(10f, "a")
        val c = DepthKey(9f, "z")
        assertTrue("同一纵深按 id 收尾", b < a)
        assertTrue("纵深小的先画", c < a)

        // 同状态连续烘两次，顺序必须完全一致（截图回归不能抖）
        val state = RenderHarness.street()
        val first = WorldBaker().bake(state).props.map { it.id }
        val second = WorldBaker().bake(state).props.map { it.id }
        assertEquals(first, second)
        // 前景（i+j 大）排在后面
        val lastDepth = WorldBaker().bake(state).props.last().depth
        val firstDepth = WorldBaker().bake(state).props.first().depth
        assertTrue(lastDepth >= firstDepth)
    }
}