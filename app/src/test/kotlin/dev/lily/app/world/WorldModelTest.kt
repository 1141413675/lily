package dev.lily.app.world

import dev.lily.app.world.model.Axis
import dev.lily.app.world.model.Building
import dev.lily.app.world.model.FloorArea
import dev.lily.app.world.model.FloorKind
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.MediaKind
import dev.lily.app.world.model.MediaPlatform
import dev.lily.app.world.model.MediaRef
import dev.lily.app.world.model.Pantry
import dev.lily.app.world.model.Resident
import dev.lily.app.world.model.RoofKind
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.Support
import dev.lily.app.world.model.SupportKind
import dev.lily.app.world.model.TerrainCell
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WORLD_SCHEMA_VERSION
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WallSegment
import dev.lily.app.world.model.WorldJson
import dev.lily.app.world.model.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Task 1.1：世界数据模型的序列化与分层守卫。
 *
 * TR-1.1.1 往返等价、未知字段被忽略；
 * TR-1.1.2 模型层源码没有 `import android.`。
 */
class WorldModelTest {

    private fun sample(): WorldState = WorldState(
        worldId = "main",
        revision = 7,
        terrain = listOf(
            TerrainCell(3, 4, TerrainKind.ROAD),
            TerrainCell(3, 5, TerrainKind.PAVING),
            TerrainCell(9, 9, TerrainKind.WATER),
        ),
        walls = listOf(
            WallSegment("w1", 2f, 2f, 4f, Axis.X, WallKind.SOLID),
            WallSegment("w2", 6f, 2f, 3f, Axis.Y, WallKind.WINDOW),
            WallSegment("w3", 2f, 5f, 4f, Axis.X, WallKind.DOORWAY),
        ),
        floors = listOf(FloorArea("f1", 2f, 2f, 4f, 3f, FloorKind.WOOD)),
        buildings = listOf(Building("b1", 2f, 2f, 4f, 3f, 2.6f, RoofKind.PITCHED)),
        furniture = listOf(
            FurnitureInstance("i1", "bed-single", 2.2f, 2.4f, Rotation.R90, 0, Support()),
            FurnitureInstance("i2", "lamp-desk", 3.0f, 2.6f, Rotation.R0, 0, Support(SupportKind.SURFACE, "i1")),
            FurnitureInstance("i3", "poster", 4.0f, 2f, Rotation.R180, 0, Support(SupportKind.WALL, "w1"), "warm"),
        ),
        residents = listOf(
            Resident("r-player", "我", "char-player", "b1", 3f, 3.5f),
            Resident("r-lily", "小林", "char-girl", "b1", 4f, 3.5f, invited = true),
        ),
        pantry = Pantry(mapOf("egg" to 6, "rice" to 2)),
        media = listOf(
            MediaRef("m1", MediaPlatform.BILIBILI, MediaKind.VIDEO, "https://www.bilibili.com/video/BV1xx", "一部片", embeddable = true),
        ),
    )

    @Test
    fun `未知字段被忽略而不是报错`() {
        val text = """
            {
              "schemaVersion": 1,
              "worldId": "main",
              "revision": 3,
              "weather": "rain",
              "futureThing": {"a": [1,2,3]},
              "terrain": [{"x": 1, "y": 2, "kind": "ROAD", "wetness": 0.4}],
              "furniture": []
            }
        """.trimIndent()
        val state = WorldJson.decode(text)
        assertEquals(3L, state.revision)
        assertEquals(1, state.terrain.size)
        assertEquals(TerrainKind.ROAD, state.terrain[0].kind)
    }

    @Test
    fun `往返序列化完全等价`() {
        val origin = sample()
        val text = WorldJson.encode(origin)
        val back = WorldJson.decode(text)
        assertEquals(origin, back)

        // 再走一轮，确认编码稳定（不是靠一次巧合）
        assertEquals(text, WorldJson.encode(back))
    }

    @Test
    fun `编辑后 revision 自动加一而内容不变时不动`() {
        val origin = sample().copy(revision = 5)
        val same = origin.edited { it }
        assertEquals(5L, same.revision)
        assertTrue(same === origin)

        val changed = origin.edited { it.copy(pantry = it.pantry.plus("egg", 1)) }
        assertEquals(6L, changed.revision)
        assertEquals(7, changed.pantry.count("egg"))
        assertEquals(WORLD_SCHEMA_VERSION, changed.schemaVersion)
    }

    @Test
    fun `缺失字段用默认值补齐`() {
        val state = WorldJson.decode("""{"revision": 1}""")
        assertEquals("main", state.worldId)
        assertEquals(WORLD_SCHEMA_VERSION, state.schemaVersion)
        assertTrue(state.furniture.isEmpty())
        assertEquals(48f, state.bounds.widthM)
    }

    @Test
    fun `模型层不许 import android`() {
        val dirs = listOf("src/main/kotlin/dev/lily/app/world/model")
        val bad = mutableListOf<String>()
        dirs.forEach { d ->
            val dir = File(d)
            assertTrue("找不到模型层目录 $d", dir.isDirectory)
            dir.walkTopDown().filter { it.name.endsWith(".kt") }.forEach { f ->
                f.readLines().forEachIndexed { i, line ->
                    val t = line.trim()
                    if (t.startsWith("import android.") || t.startsWith("import androidx.")) {
                        bad.add("${f.path}:${i + 1} $t")
                    }
                }
            }
        }
        assertTrue("模型层出现了 Android 依赖：\n${bad.joinToString("\n")}", bad.isEmpty())
        assertFalse(dirs.isEmpty())
    }
}