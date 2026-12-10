package dev.lily.app.tiles64

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.graphics.asImageBitmap
import dev.lily.app.town.Facing
import dev.lily.app.town.LpcSheet
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * 不用模拟器出预览图：直接把 64px/米 小镇渲成 1080×2400 的 PNG。
 * 跑法：./gradlew :app:testDebugUnitTest --tests "*Town64PreviewTest*"
 * 出图：.screenshots/p64-*.png
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Town64PreviewTest {

    private fun sheet(name: String, cols: Int): LpcSheet {
        val bmp = BitmapFactory.decodeFile("src/main/assets/town/lpc/$name.png")
        return LpcSheet(bmp.asImageBitmap(), cols, 4)
    }

    @Test
    fun render() {
        IsoArt.install { name ->
            val f = File("src/main/assets/town/iso2x/$name.png")
            if (f.exists()) BitmapFactory.decodeFile(f.path) else null
        }
        val paint = Paint().apply { isAntiAlias = false; isFilterBitmap = false }
        val playerIdle = sheet("player_idle", 2)
        val playerWalk = sheet("player_walk", 9)
        val girlIdle = sheet("girl_idle", 2)
        val girlWalk = sheet("girl_walk", 9)

        fun shot(world: T64World, name: String, camI: Float, camJ: Float, pi: Float, pj: Float, z: Float) {
            val bmp = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            drawTownFrame(
                c = c, w0 = 1080f, h0 = 2400f, world = world,
                camI = camI, camJ = camJ, z = z, tick = 24,
                pi = pi, pj = pj, moving = false, facing = Facing.DOWN,
                gi = 8.9f, gj = 5.1f,
                playerIdle = playerIdle, playerWalk = playerWalk,
                girlIdle = girlIdle, girlWalk = girlWalk,
                paint = paint, rect = Rect(), pen = P64(),
            )
            val out = File("../.screenshots/$name.png")
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            println("wrote ${out.absolutePath}")
        }

        // 手绘房版本（默认）
        useArtRow = false
        val hand = T64World()
        shot(hand, "p64-street", 6.4f, 5.0f, 6.4f, 5.0f, 1.5f)
        shot(hand, "p64-plaza", 8f, 17.4f, 7.6f, 15.2f, 1.5f)
        shot(hand, "p64-all", 7.6f, 12.5f, 7.6f, 12.5f, 0.78f)

        // 换成 opengameart 贴图楼，同一个机位，用来对比
        useArtRow = true
        val art = T64World()
        shot(art, "p64-street-art", 6.4f, 5.0f, 6.4f, 5.0f, 1.5f)
        shot(art, "p64-all-art", 7.6f, 12.5f, 7.6f, 12.5f, 0.78f)
        useArtRow = false
    }
}
