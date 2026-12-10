package dev.lily.app.world.model

/**
 * 物品目录里的东西：占地、高度、所在层、能不能交互、长什么样、素材从哪来。
 *
 * 目录是**代码**，不是存档：存档里只放 [FurnitureInstance] 指向 [CatalogEntry.id]，
 * 这样调数值不用迁移老存档。
 */
data class CatalogEntry(
    val id: String,
    val name: String,
    /** 未旋转时的占地宽（沿 x）与进深（沿 y），米 */
    val w: Float,
    val d: Float,
    /** 视觉高度，米。用于见切与遮挡排序，不参与碰撞 */
    val height: Float,
    val layer: ItemLayer,
    val category: ItemCategory,
    val interaction: InteractionType = InteractionType.NONE,
    /** 交互点：相对占地左上角、未旋转的局部坐标 */
    val points: List<InteractPoint> = emptyList(),
    /** `proc:` 自绘程序化精灵，或 `asset:` 相对 assets 的文件路径 */
    val sprite: String,
    val source: AssetSource,
    /** CC0 / AI 素材必须指向 manifest.json 里的 set id */
    val assetSet: String = "",
    /** 台面能不能再放东西 */
    val supportsSurface: Boolean = false,
    /** 人能不能踩上去（地毯、门口） */
    val walkable: Boolean = false,
) {
    /** 旋转后的占地，R90/R270 宽进深互换 */
    fun footprint(rotation: Rotation): Pair<Float, Float> =
        if (rotation == Rotation.R90 || rotation == Rotation.R270) d to w else w to d

    /** 旋转后的交互点，世界局部坐标（以占地左上角为原点） */
    fun pointsFor(rotation: Rotation): List<InteractPoint> = points.map { it.rotate(rotation, w, d) }

    fun spriteKind(): SpriteKind = if (sprite.startsWith("asset:")) SpriteKind.ASSET else SpriteKind.PROC

    fun spritePath(): String = sprite.removePrefix("asset:").removePrefix("proc:")
}

enum class ItemLayer { GROUND, SURFACE, WALL }

enum class ItemCategory { SEATING, TABLE, BED, STORAGE, KITCHEN, APPLIANCE, MEDIA, LIGHT, DECOR, FITTING, OUTDOOR }

enum class InteractionType { NONE, SIT, LIE, USE, STORE, SURFACE, PASS }

enum class SpriteKind { PROC, ASSET }

enum class AssetSource { CC0, HAND, AI }

/** 人站在交互点上时朝哪看（朝物件） */
enum class Facing { NORTH, EAST, SOUTH, WEST }

data class InteractPoint(val dx: Float, val dy: Float, val facing: Facing) {

    /**
     * 绕占地矩形中心顺时针旋转。
     * 未旋转占地 w×d，旋转 90° 后占地变 d×w，所以 x' = d - dy。
     */
    fun rotate(rotation: Rotation, w: Float, d: Float): InteractPoint = when (rotation) {
        Rotation.R0 -> this
        Rotation.R90 -> InteractPoint(d - dy, dx, facing.turnClockwise())
        Rotation.R180 -> InteractPoint(w - dx, d - dy, facing.turnClockwise().turnClockwise())
        Rotation.R270 -> InteractPoint(dy, w - dx, facing.turnClockwise().turnClockwise().turnClockwise())
    }

    private fun Facing.turnClockwise(): Facing = when (this) {
        Facing.NORTH -> Facing.EAST
        Facing.EAST -> Facing.SOUTH
        Facing.SOUTH -> Facing.WEST
        Facing.WEST -> Facing.NORTH
    }
}

/** 自绘精灵的合法名字，渲染层必须认得（Test 会比对，防止目录里写了不存在的图） */
object ProcSprites {
    val KNOWN: Set<String> = setOf(
        "chair", "chair-office", "stool", "armchair",
        "table", "table-coffee", "desk", "counter",
        "bed-double", "wardrobe", "bookshelf", "drawer", "fridge", "cabinet", "shoe-rack",
        "stove", "sink", "microwave", "washer", "shower", "toilet",
        "tv", "projector", "speaker", "lamp", "lamp-desk",
        "plant", "rug", "poster", "door", "window",
        "street-lamp", "bench", "tree", "flower-bed",
    )
}