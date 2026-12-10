package dev.lily.app.world.render

import android.graphics.Bitmap
import dev.lily.app.world.model.Building
import dev.lily.app.world.model.CatalogEntry
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.FloorArea
import dev.lily.app.world.model.ItemCategory
import dev.lily.app.world.model.ItemLayer
import dev.lily.app.world.model.RoofKind
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.TerrainCell
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WallSegment
import dev.lily.app.world.model.WorldCatalog
import dev.lily.app.world.model.WorldState

/**
 * 各种物件怎么落笔。
 *
 * 全部由 [Brush] 的 tile/box/roof 组合出来，透视只由投影负责，
 * 这里不出现任何「手调角度」的坐标——那正是 AI 出图拼不齐的原因。
 */
object PropsDraw {

    const val WALL_H = 2.6f
    const val ROOF_RISE = 1.2f

    fun terrain(b: Brush, cell: TerrainCell) {
        val x = cell.x.toFloat()
        val y = cell.y.toFloat()
        when (cell.kind) {
            TerrainKind.GRASS -> {
                b.tile(x, y, 1f, 1f, Pal.GRASS)
                // 三撮草：位置由格号算出来，每帧一致
                repeat(3) { k ->
                    val a = noiseUnit(cell.x * 7 + k, cell.y * 13 + k)
                    val bx = noiseUnit(cell.x * 31 + k, cell.y * 17)
                    val px = (x + bx) * Iso.X_PER_M - (y + a) * Iso.X_PER_M
                    val py = (x + bx) * Iso.Y_PER_M + (y + a) * Iso.Y_PER_M
                    b.dot(if (k % 2 == 0) Pal.GRASS_D else Pal.GRASS_L, px, py)
                }
            }
            TerrainKind.PAVING -> {
                b.tile(x, y, 1f, 1f, Pal.PAVE)
                b.lineTo(Pal.PAVE_D, Iso.sx(x, y), Iso.sy(x, y), Iso.sx(x + 1, y), Iso.sy(x + 1, y))
                b.lineTo(Pal.PAVE_D, Iso.sx(x, y), Iso.sy(x, y), Iso.sx(x, y + 1), Iso.sy(x, y + 1))
            }
            TerrainKind.ROAD -> {
                b.tile(x, y, 1f, 1f, Pal.ROAD)
                b.dot(Pal.ROAD_D, Iso.sx(x, y) + 8f, Iso.sy(x, y) + 4f)
                b.dot(Pal.ROAD_L, Iso.sx(x + 1, y + 1) - 8f, Iso.sy(x + 1, y + 1) - 4f)
            }
            TerrainKind.WATER -> {
                b.tile(x, y, 1f, 1f, Pal.WATER)
                val cx = Iso.sx(x, y) + 6f
                val cy = Iso.sy(x, y) + 4f
                b.lineTo(Pal.WATER_L, cx, cy, cx + 8f, cy + 4f)
                b.lineTo(Pal.WATER_D, cx + 2f, cy + 5f, cx + 10f, cy + 9f)
            }
            TerrainKind.SAND -> b.tile(x, y, 1f, 1f, Pal.SAND)
        }
    }

    fun floor(b: Brush, area: FloorArea) {
        val color = when (area.kind) {
            dev.lily.app.world.model.FloorKind.WOOD -> Pal.WOOD_L
            dev.lily.app.world.model.FloorKind.TILE -> Pal.PAVE_L
            dev.lily.app.world.model.FloorKind.CARPET -> Pal.CLOTH
            dev.lily.app.world.model.FloorKind.STONE -> Pal.PAVE
            dev.lily.app.world.model.FloorKind.CONCRETE -> Pal.PAVE_D
        }
        b.tile(area.x, area.y, area.w, area.d, color, area.level * 0.05f)
        // 每米一道缝，让地面有尺度感
        var k = 1
        while (k < area.w.toInt()) {
            b.lineTo(
                Pal.WOOD_D, Iso.sx(area.x + k, area.y), Iso.sy(area.x + k, area.y),
                Iso.sx(area.x + k, area.y + area.d), Iso.sy(area.x + k, area.y + area.d),
            )
            k++
        }
    }

    fun wall(b: Brush, wall: WallSegment) {
        val z = wall.level * WALL_H
        when (wall.kind) {
            WallKind.SOLID -> b.box(
                wall.x, wall.y, wall.w, wall.d, z, z + WALL_H,
                Pal.WALL, Pal.WALL_D, Pal.WALL_DD,
            )
            WallKind.WINDOW -> {
                // 窗台以下 + 窗顶以上，中间留玻璃，室内外都能看透
                b.box(wall.x, wall.y, wall.w, wall.d, z, z + 0.95f, Pal.WALL, Pal.WALL_D, Pal.WALL_DD)
                b.box(wall.x, wall.y, wall.w, wall.d, z + 2.0f, z + WALL_H, Pal.WALL, Pal.WALL_D, Pal.WALL_DD)
                // 玻璃要贴在墙的朝阳那面：横墙看南面，竖墙看东面
                val z0 = z + 0.95f
                val z1 = z + 2.0f
                val g: FloatArray = if (wall.axis == dev.lily.app.world.model.Axis.X) {
                    val yFace = wall.y + wall.d
                    floatArrayOf(
                        Iso.sx(wall.x, yFace), Iso.sy(wall.x, yFace, z0),
                        Iso.sx(wall.x + wall.w, yFace), Iso.sy(wall.x + wall.w, yFace, z0),
                        Iso.sx(wall.x + wall.w, yFace), Iso.sy(wall.x + wall.w, yFace, z1),
                        Iso.sx(wall.x, yFace), Iso.sy(wall.x, yFace, z1),
                    )
                } else {
                    val xFace = wall.x + wall.w
                    floatArrayOf(
                        Iso.sx(xFace, wall.y), Iso.sy(xFace, wall.y, z0),
                        Iso.sx(xFace, wall.y + wall.d), Iso.sy(xFace, wall.y + wall.d, z0),
                        Iso.sx(xFace, wall.y + wall.d), Iso.sy(xFace, wall.y + wall.d, z1),
                        Iso.sx(xFace, wall.y), Iso.sy(xFace, wall.y, z1),
                    )
                }
                b.poly(Pal.GLASS, g, outline = true)
                b.lineTo(Pal.GLASS_L, g[0], g[1] + 2f, g[2] - 2f, g[3] + 2f)
            }
            WallKind.DOORWAY -> {
                // 门洞：只留门槛与两侧门框，人要从这儿过
                b.tile(wall.x, wall.y, wall.w, wall.d, Pal.WOOD_D, z)
                val post = 0.12f
                if (wall.axis == dev.lily.app.world.model.Axis.X) {
                    b.box(wall.x, wall.y, post, wall.d, z, z + WALL_H, Pal.WALL_D, Pal.WALL_DD, Pal.WALL_DD)
                    b.box(wall.x + wall.w - post, wall.y, post, wall.d, z, z + WALL_H, Pal.WALL_D, Pal.WALL_DD, Pal.WALL_DD)
                    b.box(wall.x, wall.y, wall.w, wall.d, z + 2.05f, z + WALL_H, Pal.WALL, Pal.WALL_D, Pal.WALL_DD)
                } else {
                    b.box(wall.x, wall.y, wall.w, post, z, z + WALL_H, Pal.WALL_D, Pal.WALL_DD, Pal.WALL_DD)
                    b.box(wall.x, wall.y + wall.d - post, wall.w, post, z, z + WALL_H, Pal.WALL_D, Pal.WALL_DD, Pal.WALL_DD)
                    b.box(wall.x, wall.y, wall.w, wall.d, z + 2.05f, z + WALL_H, Pal.WALL, Pal.WALL_D, Pal.WALL_DD)
                }
            }
        }
    }

    /** 屋顶单独画，镜头进到屋里时整块不画 */
    fun roof(b: Brush, building: Building) {
        val z = building.level * WALL_H + building.height
        when (building.roof) {
            RoofKind.NONE -> Unit
            RoofKind.FLAT -> b.box(
                building.x, building.y, building.w, building.d, z, z + 0.2f,
                Pal.PAVE, Pal.PAVE_D, Pal.PAVE_D,
            )
            RoofKind.PITCHED -> b.roof(
                building.x, building.y, building.w, building.d, z, ROOF_RISE,
                Pal.ROOF_L, Pal.ROOF, Pal.ROOF_D,
            )
        }
    }

    /** 家具：按分类给一个可辨认的形体，全部由 box 叠出来 */
    fun furniture(b: Brush, inst: FurnitureInstance, sprites: SpriteBank?) {
        val entry = WorldCatalog[inst.catalogId] ?: return
        if (entry.layer == ItemLayer.SURFACE) {
            // 台面小件：直接摞在宿主面上，高度算在宿主之上
            val hostTop = 0.9f
            drawShape(b, entry, inst, hostTop)
            return
        }
        drawShape(b, entry, inst, 0f)
        if (entry.height > 0.4f) b.shadow(inst.x, inst.y, entry.w, entry.d, entry.height * 0.6f)
    }

    private fun drawShape(b: Brush, entry: CatalogEntry, inst: FurnitureInstance, base: Float) {
        val (w, d) = entry.footprint(inst.rotation)
        val x = inst.x
        val y = inst.y
        val h = entry.height
        when (entry.category) {
            ItemCategory.SEATING -> {
                b.box(x, y, w, d, base + 0.35f, base + 0.45f, Pal.CLOTH, Pal.CLOTH_D, Pal.CLOTH_D)
                val backH = if (entry.id == "stool") 0f else 0.45f
                if (backH > 0f) {
                    val t = 0.12f
                    b.box(x, y, w, t, base + 0.45f, base + 0.45f + backH, Pal.CLOTH, Pal.CLOTH_D, Pal.CLOTH_D)
                }
                legs(b, x, y, w, d, base, 0.35f)
            }
            ItemCategory.TABLE -> {
                b.box(x, y, w, d, base + h - 0.08f, base + h, Pal.WOOD_L, Pal.WOOD, Pal.WOOD_D)
                legs(b, x, y, w, d, base, h - 0.08f)
            }
            ItemCategory.BED -> {
                b.box(x, y, w, d, base + 0.1f, base + 0.45f, Pal.PAVE_L, Pal.PAVE, Pal.PAVE_D)
                b.box(x + 0.06f, y + 0.06f, w - 0.12f, 0.35f, base + 0.45f, base + 0.55f, Pal.PAVE_L, Pal.PAVE, Pal.PAVE_D)
            }
            ItemCategory.STORAGE -> {
                b.box(x, y, w, d, base, base + h, Pal.WOOD_L, Pal.WOOD, Pal.WOOD_D)
                b.lineTo(
                    Pal.WOOD_D, Iso.sx(x + w * 0.5f, y + d), Iso.sy(x + w * 0.5f, y + d, base),
                    Iso.sx(x + w * 0.5f, y + d), Iso.sy(x + w * 0.5f, y + d, base + h),
                )
            }
            ItemCategory.KITCHEN -> {
                b.box(x, y, w, d, base, base + h, Pal.METAL_L, Pal.METAL, Pal.METAL)
                b.tile(x + 0.1f, y + 0.1f, w - 0.2f, d - 0.2f, Pal.METAL, base + h)
            }
            ItemCategory.APPLIANCE -> {
                b.box(x, y, w, d, base, base + h, Pal.PAVE_L, Pal.PAVE, Pal.PAVE_D)
                b.box(x + 0.1f, y + d * 0.3f, w - 0.2f, d * 0.5f, base + h * 0.3f, base + h * 0.7f, Pal.GLASS, Pal.GLASS, Pal.GLASS)
            }
            ItemCategory.MEDIA -> {
                b.box(x, y, w, d, base, base + h, Pal.INK, Pal.METAL, Pal.METAL)
                b.tile(x + 0.08f, y + 0.02f, w - 0.16f, d - 0.04f, Pal.GLASS, base + h * 0.9f)
            }
            ItemCategory.LIGHT -> {
                b.box(x + w / 2f - 0.05f, y + d / 2f - 0.05f, 0.1f, 0.1f, base, base + h * 0.75f, Pal.METAL_L, Pal.METAL, Pal.METAL)
                b.box(x, y, w, d, base + h * 0.75f, base + h, Pal.GLOW, Pal.GLOW, Pal.GLOW)
            }
            ItemCategory.DECOR -> when (entry.id) {
                "rug" -> {
                    b.tile(x, y, w, d, Pal.CLOTH, base + 0.01f)
                    b.lineTo(Pal.CLOTH_D, Iso.sx(x, y), Iso.sy(x, y), Iso.sx(x + w, y + d), Iso.sy(x + w, y + d))
                }
                "poster" -> b.box(x, y, w, d, base + 1.2f, base + 1.9f, Pal.WOOD_L, Pal.WOOD, Pal.WOOD_D)
                else -> {
                    b.box(x + 0.08f, y + 0.08f, w - 0.16f, d - 0.16f, base, base + 0.25f, Pal.LEAF_D, Pal.LEAF_D, Pal.LEAF_D)
                    b.box(x + 0.1f, y + 0.1f, w - 0.2f, d - 0.2f, base + 0.25f, base + h, Pal.LEAF, Pal.LEAF_D, Pal.LEAF_D)
                }
            }
            ItemCategory.FITTING -> b.box(x, y, w, d, base, base + h, Pal.WOOD_L, Pal.WOOD, Pal.WOOD_D)
            ItemCategory.OUTDOOR -> when (entry.id) {
                "tree" -> {
                    b.box(x + w / 2f - 0.1f, y + d / 2f - 0.1f, 0.2f, 0.2f, base, base + 1.2f, Pal.WOOD, Pal.WOOD_D, Pal.WOOD_D)
                    b.box(x, y, w, d, base + 1.2f, base + h, Pal.LEAF, Pal.LEAF_D, Pal.LEAF_D)
                }
                "street-lamp" -> {
                    b.box(x + w / 2f - 0.04f, y + d / 2f - 0.04f, 0.08f, 0.08f, base, base + h, Pal.METAL_L, Pal.METAL, Pal.METAL)
                    b.box(x, y, w, d, base + h, base + h + 0.25f, Pal.GLOW, Pal.GLOW, Pal.GLOW)
                }
                else -> b.box(x, y, w, d, base, base + h, Pal.WOOD_L, Pal.WOOD, Pal.WOOD_D)
            }
        }
    }

    private fun legs(b: Brush, x: Float, y: Float, w: Float, d: Float, base: Float, h: Float) {
        if (h <= 0f) return
        val t = 0.08f
        b.box(x, y, t, t, base, base + h, Pal.WOOD_D, Pal.WOOD_D, Pal.WOOD_D)
        b.box(x + w - t, y, t, t, base, base + h, Pal.WOOD_D, Pal.WOOD_D, Pal.WOOD_D)
        b.box(x, y + d - t, t, t, base, base + h, Pal.WOOD_D, Pal.WOOD_D, Pal.WOOD_D)
        b.box(x + w - t, y + d - t, t, t, base, base + h, Pal.WOOD_D, Pal.WOOD_D, Pal.WOOD_D)
    }

    /**
     * 人物：阶段 3 换成部件合成的精灵，这里先用同一套盒子搭个能看清轮廓的人。
     * 尺寸按规格：1.7 米高、半米宽，站着时脚底就是 (i, j)。
     */
    fun character(b: Brush, actor: ActorDraw, dim: Boolean = false) {
        val cloth = if (dim) Pal.CLOTH_D else Pal.CLOTH
        val clothDark = if (dim) Pal.METAL else Pal.CLOTH_D
        val skin = if (dim) Pal.SKIN_D else Pal.SKIN
        val skinDark = if (dim) Pal.WOOD_D else Pal.SKIN_D
        val x = actor.i
        val y = actor.j
        val step = if (actor.pose == Pose.WALK) (if (actor.frame % 2 == 0) 0.03f else -0.03f) else 0f
        val sitting = actor.pose == Pose.SIT
        val bodyTop = if (sitting) 0.85f else 1.35f
        val headTop = if (sitting) 1.55f else 2.05f
        val dx = when (actor.pose) {
            Pose.SIT -> -0.1f
            else -> step
        }
        val hw = 0.22f
        // 腿
        if (!sitting) {
            b.box(x - 0.1f, y - 0.1f, 0.1f, 0.2f, 0f, 0.75f, clothDark, clothDark, clothDark)
            b.box(x + 0.02f, y - 0.1f, 0.1f, 0.2f, 0f, 0.75f, clothDark, clothDark, clothDark)
        }
        // 身体
        b.box(x - hw + dx, y - 0.12f, hw * 2, 0.24f, if (sitting) 0.4f else 0.75f, bodyTop, cloth, clothDark, clothDark)
        // 头
        b.box(x - 0.12f + dx, y - 0.12f + (if (sitting) 0.1f else 0f), 0.24f, 0.24f, headTop - 0.35f, headTop, skin, skinDark, skinDark)
        // 头发：盖住上半个头
        b.box(x - 0.13f + dx, y - 0.13f, 0.26f, 0.26f, headTop - 0.12f, headTop + 0.03f, Pal.INK, Pal.INK, Pal.INK)
        // 朝向：面向 i 或 j 时把脸侧的一块压暗，读得出他朝哪
        when (actor.facing) {
            // 眼睛：朝南时画在脸的下半，朝北时看不见，靠头发的边线区分
            FacingDraw.NORTH -> {
                b.rect(skinDark, Iso.sx(x, y) - 1f, Iso.sy(x, y, headTop) + 9f, 2f, 2f)
                b.rect(skinDark, Iso.sx(x, y) + 5f, Iso.sy(x, y, headTop) + 9f, 2f, 2f)
            }
            FacingDraw.SOUTH -> {
                b.rect(Pal.INK, Iso.sx(x, y) - 4f, Iso.sy(x, y, headTop) + 12f, 2f, 2f)
                b.rect(Pal.INK, Iso.sx(x, y) + 3f, Iso.sy(x, y, headTop) + 12f, 2f, 2f)
            }
            FacingDraw.EAST, FacingDraw.WEST -> Unit
        }
    }

    /** 人物在屏幕上的占地框，遮挡判定用 */
    fun charRect(actor: ActorDraw): ScreenRect {
        val cx = Iso.sx(actor.i, actor.j)
        val bottom = Iso.sy(actor.i, actor.j)
        val top = Iso.sy(actor.i, actor.j, 1.9f)
        return ScreenRect(cx - 14f, top, cx + 14f, bottom)
    }
}

enum class Pose { STAND, WALK, SIT, LIE }

enum class FacingDraw { NORTH, SOUTH, EAST, WEST }

/** 要被画出来的一个人 */
data class ActorDraw(
    val id: String,
    val i: Float,
    val j: Float,
    val facing: FacingDraw = FacingDraw.SOUTH,
    val pose: Pose = Pose.STAND,
    val frame: Int = 0,
)

/** 精灵来源：自带素材从 assets 解，用户导入的从 files 解，测试里用内存图 */
interface SpriteBank {
    fun bitmap(path: String): Bitmap?
}