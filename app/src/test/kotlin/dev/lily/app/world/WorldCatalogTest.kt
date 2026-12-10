package dev.lily.app.world

import dev.lily.app.world.model.AssetSource
import dev.lily.app.world.model.InteractionType
import dev.lily.app.world.model.ItemLayer
import dev.lily.app.world.model.ProcSprites
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.SpriteKind
import dev.lily.app.world.model.WorldCatalog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Task 1.2：物品目录。
 *
 * TR-1.2.1 占地合法 + 精灵图存在 + 许可已登记；
 * TR-1.2.2 能交互的家具至少有一个交互点，且交互点落在占地之外。
 */
class WorldCatalogTest {

    private val assetsDir = File("src/main/assets")

    @Test
    fun `占地合法且精灵图存在`() {
        val all = WorldCatalog.all
        assertTrue("目录件数应在 30~40，实际 ${all.size}", all.size in 30..40)
        assertEquals("id 不能重复", all.size, all.map { it.id }.toSet().size)

        val bad = mutableListOf<String>()
        all.forEach { e ->
            if (e.w <= 0f || e.d <= 0f) bad.add("${e.id} 占地非正 ${e.w}×${e.d}")
            // 一件家具不该比一间屋还大
            if (e.w > 4f || e.d > 4f) bad.add("${e.id} 占地过大 ${e.w}×${e.d}")
            if (e.height <= 0f || e.height > 5f) bad.add("${e.id} 高度异常 ${e.height}")
            // 地毯踩在地上、门槛踩在墙洞里；台面上的东西不可能踩
            if (e.walkable && e.layer == ItemLayer.SURFACE) bad.add("${e.id} 台面上的东西不该标成可踩")

            when (e.spriteKind()) {
                SpriteKind.PROC -> if (e.spritePath() !in ProcSprites.KNOWN) {
                    bad.add("${e.id} 的 proc 精灵 ${e.spritePath()} 不在已实现清单里")
                }
                SpriteKind.ASSET -> {
                    val f = File(assetsDir, e.spritePath())
                    if (!f.isFile) bad.add("${e.id} 的素材文件不存在 ${f.path}")
                    else if (f.length() < 200L) bad.add("${e.id} 的素材文件过小 ${f.length()} 字节")
                }
            }
        }
        assertTrue("目录不合格：\n${bad.joinToString("\n")}", bad.isEmpty())
    }

    @Test
    fun `CC0 与 AI 素材都在 manifest 登记`() {
        val manifest = File(assetsDir, "world/manifest.json")
        assertTrue("找不到 manifest ${manifest.absolutePath}", manifest.isFile)
        val root = Json.parseToJsonElement(manifest.readText()).jsonObject
        val ids = root["sets"]!!.jsonArray.map { it.jsonObject["id"]!!.jsonPrimitive.content }.toSet()
        assertTrue("manifest 应该是空的？", ids.isNotEmpty())

        val bad = mutableListOf<String>()
        WorldCatalog.all.forEach { e ->
            when (e.source) {
                AssetSource.CC0, AssetSource.AI -> {
                    if (e.assetSet.isEmpty()) bad.add("${e.id} 用了外部/AI 素材却没写 assetSet")
                    else if (e.assetSet !in ids) bad.add("${e.id} 的 assetSet ${e.assetSet} 不在 manifest 里")
                }
                AssetSource.HAND -> {
                    if (e.assetSet.isNotEmpty()) bad.add("${e.id} 是自绘，不该挂 assetSet")
                    if (e.spriteKind() != SpriteKind.PROC) bad.add("${e.id} 自绘却引用了图片文件")
                }
            }
        }
        assertTrue("许可登记不合格：\n${bad.joinToString("\n")}", bad.isEmpty())
    }

    @Test
    fun `能交互的家具至少一个交互点且落在占地之外`() {
        val bad = mutableListOf<String>()
        var interactable = 0
        WorldCatalog.all.forEach { e ->
            if (e.interaction == InteractionType.NONE) return@forEach
            interactable++
            // 台面小件（微波炉/投影仪/台灯）不占站人的位置，够得着靠宿主家具的交互点
            if (e.layer != ItemLayer.SURFACE && e.points.isEmpty()) {
                bad.add("${e.id} 可交互但没有交互点")
            }
            e.points.forEach { p ->
                val inside = p.dx >= 0f && p.dx <= e.w && p.dy >= 0f && p.dy <= e.d
                if (inside) bad.add("${e.id} 的交互点 (${p.dx},${p.dy}) 站在家具里面")
                // 站位不能离得太远，否则一条长桌子中间够不到
                val reach = maxOf(
                    -p.dx, p.dx - e.w, -p.dy, p.dy - e.d,
                )
                if (reach > 1.2f) bad.add("${e.id} 的交互点太远 ${reach}米")
            }
        }
        assertTrue("没有一件可交互家具？", interactable >= 20)
        assertTrue("交互点不合格：\n${bad.joinToString("\n")}", bad.isEmpty())
    }

    @Test
    fun `旋转后占地互换且交互点跟着转`() {
        val chair = WorldCatalog.require("chair-wood")
        assertEquals(0.45f to 0.45f, chair.footprint(Rotation.R90))

        val bed = WorldCatalog.require("bed-single")
        assertEquals(1.0f to 2.0f, bed.footprint(Rotation.R0))
        assertEquals(2.0f to 1.0f, bed.footprint(Rotation.R90))
        assertEquals(2.0f to 1.0f, bed.footprint(Rotation.R270))

        val bad = mutableListOf<String>()
        WorldCatalog.all.forEach { e ->
            listOf(Rotation.R0, Rotation.R90, Rotation.R180, Rotation.R270).forEach { r ->
                val (fw, fd) = e.footprint(r)
                e.pointsFor(r).forEach { p ->
                    val inside = p.dx >= 0f && p.dx <= fw && p.dy >= 0f && p.dy <= fd
                    if (inside) bad.add("${e.id} $r 的交互点 (${p.dx},${p.dy}) 转进占地 ${fw}×${fd} 里了")
                }
            }
        }
        assertTrue("旋转后交互点不合格：\n${bad.joinToString("\n")}", bad.isEmpty())
    }
}