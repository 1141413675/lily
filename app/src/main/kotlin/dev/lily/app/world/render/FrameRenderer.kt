package dev.lily.app.world.render

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import dev.lily.app.world.model.WorldState

/**
 * 一帧画面：底图 + 按纵深穿插的道具与人 + 光照。
 *
 * 每帧要做的事只有三件：贴地面位图、按纵深贴道具小图（挡人的那块降不透明度）、
 * 压一层环境色再点灯。地形和家具的像素在 [BakeCache] 里，不在这一步。
 */
class FrameRenderer(private val cache: BakeCache = BakeCache()) {

    private val blit = Paint().apply {
        isAntiAlias = false
        isFilterBitmap = false
    }

    val bakeCount: Int get() = cache.bakeCount

    fun baked(state: WorldState): BakedWorld = cache.get(state)

    fun draw(
        canvas: Canvas,
        viewW: Float,
        viewH: Float,
        state: WorldState,
        camera: Camera,
        phase: DayPhase,
        actors: List<ActorDraw>,
    ) {
        val world = cache.get(state)
        val brush = Brush(canvas)

        canvas.drawColor(Pal.GRASS)

        // 镜头平移取整，避免像素在亚像素位置上发虚
        val tx = (viewW / 2f - Iso.sx(camera.centerI, camera.centerJ) * camera.zoom).roundToPx()
        val ty = (viewH / 2f - Iso.sy(camera.centerI, camera.centerJ, 0f) * camera.zoom).roundToPx()
        canvas.save()
        canvas.translate(tx, ty)
        canvas.scale(camera.zoom, camera.zoom)

        // 1. 地面
        canvas.drawBitmap(world.low, world.lowX, world.lowY, blit)

        // 2. 道具与人物按纵深穿插；被挡住的墙降不透明度，人物压暗
        val entries = ArrayList<Pair<DepthKey, Any>>(world.props.size + actors.size)
        world.props.forEach { entries.add(DepthKey(it.depth, it.id) to it) }
        actors.forEach { entries.add(DepthKey(depthOf(it.i, it.j), "actor:${it.id}") to it) }
        entries.sortWith { a, b -> a.first.compareTo(b.first) }

        entries.forEach { (_, item) ->
            when (item) {
                is BakedProp -> {
                    // 进屋：屋顶和靠镜头的两面墙切开，不然屋里什么都看不见
                    if (item.hideInsideBuilding != null && cameraInside(world, item.hideInsideBuilding, camera)) {
                        if (item.isRoof || item.nearWall) return@forEach
                    }
                    val decision = Occlusion.decide(item.depth, item.rect, item.occluder, actors)
                    brush.sprite(item.bmp, item.x, item.y, if (decision.fade) Occlusion.FADED_ALPHA else 255)
                }
                is ActorDraw -> {
                    val hidden = Occlusion.actorHidden(item, world.props)
                    // 人压在墙后：换成调色板里深一档的颜色，轮廓不动，也不叠半透明
                    PropsDraw.character(brush, item, dim = hidden)
                }
            }
        }

        // 3. 光照
        Daylight.ambient(phase)?.let { brush.multiply(it) }
        val strength = Daylight.lightStrength(phase)
        if (strength > 0f) {
            world.lights.forEach { light ->
                val cx = Iso.sx(light.i, light.j)
                // 灯池永远铺在地上：光源挂多高，光斑都落在脚下
                val cy = Iso.sy(light.i, light.j, 0f)
                val r = light.radius * Iso.X_PER_M * (0.6f + 0.4f * strength)
                brush.lightPool(
                    cx, cy, r, light.color,
                    rings = if (light.radius > 2.5f) 4 else 3,
                    level = light.level,
                )
            }
        }

        canvas.restore()
    }

    private fun cameraInside(world: BakedWorld, buildingId: String, camera: Camera): Boolean {
        val b = world.buildings.firstOrNull { it.id == buildingId } ?: return false
        return camera.centerI in b.x..(b.x + b.w) && camera.centerJ in b.y..(b.y + b.d)
    }
}

/** 内存精灵库：测试和小工具用，App 里换成 assets 版 */
class MapSpriteBank(private val map: Map<String, Bitmap>) : SpriteBank {
    override fun bitmap(path: String): Bitmap? = map[path]
}