package dev.lily.app.world.render

import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** 出图给自己看：docs/world/render/ 下四张，用来肉眼检查画面 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderPreviewTest {

    private val out = File("../docs/world/render")

    @Test
    fun preview() {
        out.mkdirs()
        val street = RenderHarness.street()
        val room = RenderHarness.room()
        val terrain = RenderHarness.terrainOnly()
        listOf(
            Triple("street-day", street, DayPhase.DAY) to (10f to 10f),
            Triple("street-night", street, DayPhase.NIGHT) to (10f to 10f),
            Triple("room-day", room, DayPhase.DAY) to (4f to 4f),
            Triple("terrain-day", terrain, DayPhase.DAY) to (6f to 6f),
            Triple("occlude-behind", street, DayPhase.DAY) to (10f to 10f),
        ).forEach { (meta, cam) ->
            val (name, state, phase) = meta
            val actors = if (name == "occlude-behind") listOf(ActorDraw("lily", 4.6f, 8.5f)) else emptyList()
            val bmp = RenderHarness.render(state, phase, cam.first, cam.second, actors = actors)
            File(out, "$name.png").outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
