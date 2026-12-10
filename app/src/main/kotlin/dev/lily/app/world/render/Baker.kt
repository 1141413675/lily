package dev.lily.app.world.render

import android.graphics.Bitmap
import dev.lily.app.world.model.Axis
import dev.lily.app.world.model.Building
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.ItemCategory
import dev.lily.app.world.model.ItemLayer
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WorldCatalog
import dev.lily.app.world.model.WorldState
import kotlin.math.ceil

/**
 * 烘焙：
 *  - 地面（地形、地板、能踩的平铺件）整块烘成一张位图；
 *  - 每堵墙、每座屋顶、每件家具各烘一张小图，带自己的纵深；
 *  - 灯和窗户登记成光源，每帧按当前时段决定亮不亮。
 *
 * 只在世界变了（revision 变）之后重烘，平时每帧就是几次 drawBitmap。
 */
data class BakedProp(
    val id: String,
    val depth: Float,
    val bmp: Bitmap,
    val x: Float,
    val y: Float,
    val rect: ScreenRect,
    val occluder: Boolean,
    /** 镜头进到这栋楼里时整块不画（屋顶挡住视线） */
    val hideInsideBuilding: String? = null,
    /** 这堵墙在这栋楼的近侧（南墙或东墙）；进屋后要切开，不然挡死视线 */
    val nearWall: Boolean = false,
    /** 是屋顶：进屋后整块不画 */
    val isRoof: Boolean = false,
)

class LightSource(
    val i: Float,
    val j: Float,
    val z: Float,
    val radius: Float,
    val color: Int,
    /** 亮度权重：窗户漏进来的光只有台灯的一半，不然地上烧成一片白 */
    val level: Float = 1f,
)

class BakedWorld(
    val revision: Long,
    val low: Bitmap,
    val lowX: Float,
    val lowY: Float,
    val props: List<BakedProp>,
    val lights: List<LightSource>,
    val buildings: List<Building>,
)

class WorldBaker(private val sprites: SpriteBank? = null) {

    fun bake(state: WorldState): BakedWorld {
        val w = state.bounds.widthM
        val d = state.bounds.depthM
        // 地面位图的坐标原点：i 方向最小 sx 出现在 (0, d)，最大在 (w, 0)
        val originX = d * Iso.X_PER_M + 1f
        val originY = 1f
        val bmpW = ceil((w + d) * Iso.X_PER_M).toInt() + 2
        val bmpH = ceil((w + d) * Iso.Y_PER_M).toInt() + 2

        val low = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
        val lowCanvas = android.graphics.Canvas(low)
        lowCanvas.drawColor(Pal.GRASS)
        val brush = Brush(lowCanvas)
        lowCanvas.translate(originX, originY)

        state.terrain.forEach { PropsDraw.terrain(brush, it) }
        state.floors.forEach { PropsDraw.floor(brush, it) }
        // 能踩的平铺件（地毯、门槛）画在地面层里，别浪费一张小图
        state.furniture.forEach { f ->
            val e = WorldCatalog[f.catalogId] ?: return@forEach
            if (e.walkable) PropsDraw.furniture(brush, f, sprites)
        }

        val props = mutableListOf<BakedProp>()
        val lights = mutableListOf<LightSource>()

        state.walls.forEach { wall ->
            val rect = ScreenRect.around(wall.x, wall.y, wall.w, wall.d, wall.level * PropsDraw.WALL_H + PropsDraw.WALL_H)
            // 这堵墙属于哪栋楼：取墙心落在谁家占地里
            val owner = state.buildings.firstOrNull { b ->
                val cx = wall.x + wall.w / 2f
                val cy = wall.y + wall.d / 2f
                cx >= b.x - 0.3f && cx <= b.x + b.w + 0.3f && cy >= b.y - 0.3f && cy <= b.y + b.d + 0.3f
            }
            val near = owner != null && (
                (wall.axis == Axis.X && wall.y >= owner.y + owner.d - 0.3f) ||
                    (wall.axis == Axis.Y && wall.x >= owner.x + owner.w - 0.3f)
                )
            props.add(
                bakeProp("wall:${wall.id}", depthOf(wall.x, wall.y, wall.w, wall.d), rect) { b ->
                    PropsDraw.wall(b, wall)
                }.copy(
                    occluder = wall.kind != WallKind.DOORWAY,
                    hideInsideBuilding = owner?.id,
                    nearWall = near,
                ),
            )
            if (wall.kind == WallKind.WINDOW) {
                // 光斑往屋里挪半米，落在墙根而不是墙外面的街上
                val inset = 0.55f
                val li = if (wall.axis == Axis.Y) wall.x + wall.w / 2f + inset else wall.x + wall.w / 2f
                val lj = if (wall.axis == Axis.X) wall.y + wall.d / 2f + inset else wall.y + wall.d / 2f
                lights.add(LightSource(li, lj, 1.4f, 1.1f, 0xFFFFD79C.toInt(), level = 0.55f))
            }
        }

        state.buildings.forEach { b ->
            val z = b.level * PropsDraw.WALL_H + b.height + PropsDraw.ROOF_RISE
            val rect = ScreenRect.around(b.x, b.y, b.w, b.d, z)
            props.add(
                bakeProp("roof:${b.id}", depthOf(b.x, b.y, b.w, b.d) + 0.01f, rect) { br ->
                    PropsDraw.roof(br, b)
                }.copy(occluder = true, hideInsideBuilding = b.id, isRoof = true),
            )
        }

        state.furniture.forEach { f ->
            val e = WorldCatalog[f.catalogId] ?: return@forEach
            if (e.walkable) return@forEach
            val (fw, fd) = e.footprint(f.rotation)
            val base = if (e.layer == ItemLayer.SURFACE) 0.9f else 0f
            val rect = ScreenRect.around(f.x, f.y, fw, fd, base + e.height)
            props.add(
                bakeProp("item:${f.id}", depthOf(f.x, f.y, fw, fd), rect) { b ->
                    PropsDraw.furniture(b, f, sprites)
                }.copy(occluder = e.height >= 1.4f),
            )
            // 路灯在目录里归「室外」，但它确实是光源
            if (e.category == ItemCategory.LIGHT || f.catalogId == "street-lamp") {
                lights.add(
                    LightSource(
                        f.x + fw / 2f, f.y + fd / 2f, base + e.height,
                        if (f.catalogId == "street-lamp") 3.2f else 1.8f,
                        if (f.catalogId == "street-lamp") 0xFFFFC46A.toInt() else 0xFFFFD79C.toInt(),
                    ),
                )
            }
        }

        return BakedWorld(
            revision = state.revision,
            low = low,
            lowX = -originX,
            lowY = -originY,
            props = props.sortedWith { a, b -> DepthKey(a.depth, a.id).compareTo(DepthKey(b.depth, b.id)) },
            lights = lights,
            buildings = state.buildings,
        )
    }

    private fun bakeProp(
        id: String,
        depth: Float,
        rect: ScreenRect,
        draw: (Brush) -> Unit,
    ): BakedProp {
        val pad = 2f
        val w = ceil(rect.right - rect.left + pad * 2).toInt().coerceAtLeast(1)
        val h = ceil(rect.bottom - rect.top + pad * 2).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        val brush = Brush(canvas)
        canvas.translate(-rect.left + pad, -rect.top + pad)
        draw(brush)
        return BakedProp(
            id = id,
            depth = depth,
            bmp = bmp,
            x = rect.left - pad,
            y = rect.top - pad,
            rect = rect,
            occluder = false,
        )
    }
}

/** 同一个 revision 只烘一次；世界一改才重来 */
class BakeCache(private val baker: WorldBaker = WorldBaker()) {
    private var cached: BakedWorld? = null

    var bakeCount: Int = 0
        private set

    fun get(state: WorldState): BakedWorld {
        val hit = cached
        if (hit != null && hit.revision == state.revision) return hit
        val fresh = baker.bake(state)
        cached = fresh
        bakeCount++
        return fresh
    }

    fun invalidate() {
        cached = null
    }
}