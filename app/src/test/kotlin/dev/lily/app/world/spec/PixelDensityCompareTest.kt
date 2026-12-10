package dev.lily.app.world.spec

import android.graphics.Bitmap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 阶段 0 / Task 0.2 的密度对比样张。
 * 跑法：JAVA_HOME=<jdk17> scripts/gradle.sh :app:testDebugUnitTest --tests "*PixelDensityCompareTest*"
 * 产物：docs/world/pixel-spec/ 下 4 张 PNG，随代码提交，供规格文档引用。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PixelDensityCompareTest {

    private val out = File("../docs/world/pixel-spec")

    private fun write(name: String, bmp: Bitmap) {
        out.mkdirs()
        File(out, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** 两种密度的整屏样张：20px/米按 ×4，32px/米按 ×3 */
    @Test
    fun fullScene() {
        write("cmp-20ppm.png", DensityCompare.render(ppm = 20, zoom = 4, screenW = 1080, screenH = 2400))
        write("cmp-32ppm.png", DensityCompare.render(ppm = 32, zoom = 3, screenW = 1080, screenH = 2400))
    }

    /** 人物单独放大 ×8，用来数像素 */
    @Test
    fun characterZoom() {
        write("char-20ppm-x8.png", DensityCompare.character(ppm = 20, scale = 8))
        write("char-32ppm-x8.png", DensityCompare.character(ppm = 32, scale = 8))
    }

    /**
     * TR-0.2.2：人物在默认镜头下的高度不小于屏幕高度的 5%。
     * 1.7 米 × 每米像素 × 放大倍数 ÷ 2400。
     */
    @Test
    fun characterTakesAtLeastFivePercentOfScreen() {
        val screenH = 2400f
        val cases = listOf(Triple("20px/m ×4", 20, 4), Triple("32px/m ×3", 32, 3))
        for ((name, ppm, zoom) in cases) {
            val px = 1.7f * ppm * zoom
            val ratio = px / screenH
            println("$name → 人物 ${px.toInt()}px，占屏 ${"%.1f".format(ratio * 100)}%")
            assertTrue("$name 人物高度占比 ${ratio * 100}% 低于 5%", ratio >= 0.05f)
        }
        // 20px/米 只有靠 ×4 才刚好过线，32px/米 在 ×3 就有富余 —— 这两个数字要写进规格文档
        assertEquals(136f, 1.7f * 20 * 4, 0.5f)
        assertEquals(163f, 1.7f * 32 * 3, 0.5f)
    }
}