package dev.lily.app.world.render

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Task 2.4：JVM 截图回归。
 *
 * 3 个固定世界 × 4 个时段 = 12 张基准图，放 `app/src/test/snapshots/world/` 随代码提交。
 * 基准图不存在时自动写一份并 **让测试失败**，逼人看一眼再提交，避免「第一次跑就绿」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotTest {

    private val dir = File("src/test/snapshots/world")

    /** 允许的差异像素比例：同机同参数渲染应当完全一致，留一点余量给不同 JDK 的取整差异 */
    private val tolerance = 0.002

    /** 世界 + 镜头；室内那张把镜头放进屋里，顺手把「进屋切屋顶、切近侧墙」钉进基准图 */
    private val worlds = linkedMapOf<String, Pair<() -> dev.lily.app.world.model.WorldState, Pair<Float, Float>>>(
        "terrain" to (RenderHarness::terrainOnly to (6f to 6f)),
        "street" to (RenderHarness::street to (10f to 10f)),
        "room" to (RenderHarness::room to (4.5f to 4.5f)),
    )

    private val phases = listOf(
        DayPhase.MORNING,
        DayPhase.DAY,
        DayPhase.DUSK,
        DayPhase.NIGHT,
    )

    /** 基准图跟着这套参数走；参数变了就整批重建，免得拿旧基准图冤枉新代码 */
    private fun signature(): String = buildString {
        append("WH=${RenderHarness.W}x${RenderHarness.H} ZOOM=${RenderHarness.ZOOM}")
        worlds.forEach { (name, pair) ->
            append(" | ").append(name).append(':').append(pair.second.first).append(',').append(pair.second.second)
        }
    }

    @Test
    fun `十二张基准图逐像素对得上`() {
        dir.mkdirs()
        val sigFile = File(dir, "params.txt")
        val sig = signature()
        val stored = if (sigFile.exists()) sigFile.readText().trim() else ""
        val rebuild = stored != sig
        val missing = ArrayList<String>()
        val drifted = ArrayList<String>()
        val rebuilt = ArrayList<String>()
        if (rebuild) sigFile.writeText(sig)
        var compared = 0

        worlds.forEach { (worldName, pair) ->
            val state = pair.first()
            val (camI, camJ) = pair.second
            phases.forEach { phase ->
                val name = "$worldName-${phase.name.lowercase()}.png"
                val actual = RenderHarness.render(state, phase, camI, camJ)
                val file = File(dir, name)
                if (rebuild) {
                    file.outputStream().use {
                        actual.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    rebuilt.add(name)
                } else if (!file.exists()) {
                    file.outputStream().use {
                        actual.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    missing.add(name)
                } else {
                    val base = android.graphics.BitmapFactory.decodeFile(file.absolutePath)
                    val ratio = RenderHarness.diffRatio(
                        base,
                        actual,
                    )
                    compared++
                    if (ratio > tolerance) drifted.add("$name：差异 $ratio > $tolerance")
                }
            }
        }

        println("截图回归：比对 $compared 张，新建 ${missing.size} 张，重建 ${rebuilt.size} 张，漂移 ${drifted.size} 张")
        assertTrue("基准图已生成，看一眼再提交：$missing", missing.isEmpty())
        assertTrue("渲染参数变了，基准图已按新参数重建，请看一眼再提交：$rebuilt", rebuilt.isEmpty())
        assertTrue("画面和基准图不一致：$drifted", drifted.isEmpty())
    }

    @Test
    fun `十二张基准图都在且尺寸一致`() {
        val files = dir.listFiles { f -> f.name.endsWith(".png") }?.sortedBy { it.name } ?: emptyList()
        assertTrue("基准图数量应当正好 12 张，实际 ${files.size}", files.size == 12)
        files.forEach { f ->
            val bmp = android.graphics.BitmapFactory.decodeFile(f.absolutePath)
            assertTrue(
                "${f.name} 尺寸应当是 540×1200，实际 ${bmp.width}×${bmp.height}",
                bmp.width == RenderHarness.W && bmp.height == RenderHarness.H,
            )
        }
    }
}