package dev.lily.app.world.model

import kotlinx.serialization.Serializable

/**
 * 世界状态：是唯一真相，world 下所有分层都从它派生。
 *
 * 约定：
 *  - 所有坐标一律用米，地面平面是 (x, y)，x 对应等距的 i，y 对应 j；
 *  - 全部字段有默认值，加字段不会让老存档解不出来；
 *  - 不可变，任何修改都返回新的 [WorldState] 并让 [revision] 加一；
 *  - 这里不准出现任何 Android 类型，守卫测试会拦。
 */
@Serializable
data class WorldState(
    val schemaVersion: Int = WORLD_SCHEMA_VERSION,
    /** 为将来多世界留的占位，首版固定 "main" */
    val worldId: String = "main",
    val revision: Long = 0L,
    val bounds: WorldBounds = WorldBounds(),
    val terrain: List<TerrainCell> = emptyList(),
    val walls: List<WallSegment> = emptyList(),
    val floors: List<FloorArea> = emptyList(),
    val buildings: List<Building> = emptyList(),
    val furniture: List<FurnitureInstance> = emptyList(),
    val residents: List<Resident> = emptyList(),
    val pantry: Pantry = Pantry(),
    val media: List<MediaRef> = emptyList(),
) {
    fun furnitureById(id: String): FurnitureInstance? = furniture.firstOrNull { it.id == id }

    fun residentById(id: String): Resident? = residents.firstOrNull { it.id == id }

    /** 写操作统一走这里：内容变了才加 revision */
    fun edited(block: (WorldState) -> WorldState): WorldState {
        val next = block(this)
        if (next === this) return this
        return next.copy(schemaVersion = WORLD_SCHEMA_VERSION, revision = revision + 1)
    }
}

const val WORLD_SCHEMA_VERSION = 1

/** 世界范围，单位米。level 目前只用 0（地面层），室内二层靠 level 字段预留 */
@Serializable
data class WorldBounds(
    val widthM: Float = 48f,
    val depthM: Float = 48f,
    val levels: Int = 1,
) {
    fun contains(x: Float, y: Float, w: Float = 0f, d: Float = 0f): Boolean =
        x >= 0f && y >= 0f && x + w <= widthM && y + d <= depthM
}

@Serializable
enum class TerrainKind { GRASS, ROAD, PAVING, WATER, SAND }

/** 1 米一格的地形，只记非默认值，草地是默认 */
@Serializable
data class TerrainCell(val x: Int, val y: Int, val kind: TerrainKind)

@Serializable
enum class Axis { X, Y }

@Serializable
enum class WallKind { SOLID, WINDOW, DOORWAY }

/** 墙：从 (x, y) 起，沿 [axis] 走 [length] 米，厚度固定 0.15 米 */
@Serializable
data class WallSegment(
    val id: String,
    val x: Float,
    val y: Float,
    val length: Float,
    val axis: Axis = Axis.X,
    val kind: WallKind = WallKind.SOLID,
    val level: Int = 0,
) {
    val thickness: Float get() = WALL_THICKNESS
    val w: Float get() = if (axis == Axis.X) length else WALL_THICKNESS
    val d: Float get() = if (axis == Axis.X) WALL_THICKNESS else length

    companion object {
        const val WALL_THICKNESS = 0.15f
    }
}

@Serializable
enum class FloorKind { WOOD, TILE, CARPET, STONE, CONCRETE }

@Serializable
data class FloorArea(
    val id: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val d: Float,
    val kind: FloorKind = FloorKind.WOOD,
    val level: Int = 0,
)

@Serializable
enum class RoofKind { NONE, PITCHED, FLAT }

/** 建筑外壳：挡路、挡视线，内部由墙和地板描述 */
@Serializable
data class Building(
    val id: String,
    val x: Float,
    val y: Float,
    val w: Float,
    val d: Float,
    val height: Float = 2.6f,
    val roof: RoofKind = RoofKind.PITCHED,
    val level: Int = 0,
)

@Serializable
enum class Rotation { R0, R90, R180, R270 }

@Serializable
enum class SupportKind { GROUND, SURFACE, WALL }

/**
 * 支撑关系：只能放在地面、某件家具的台面、或某面墙上。
 * [hostId] 在 SURFACE / WALL 时必填。
 */
@Serializable
data class Support(
    val kind: SupportKind = SupportKind.GROUND,
    val hostId: String = "",
)

/**
 * 摆在世界里的一件家具。
 * [catalogId] 指向物品目录，[id] 是这一件的唯一编号；拆掉一件不影响同目录的其它件。
 */
@Serializable
data class FurnitureInstance(
    val id: String,
    val catalogId: String,
    val x: Float,
    val y: Float,
    val rotation: Rotation = Rotation.R0,
    val level: Int = 0,
    val support: Support = Support(),
    /** 换色 / 换纹理用的变体号，空表示默认 */
    val variant: String = "",
)

@Serializable
data class Resident(
    val id: String,
    val name: String,
    /** 对应人物外观资源，不存模型 Key，也不存对话内容 */
    val characterId: String = "",
    /** 住的建筑，空表示住帐篷/露宿 */
    val homeBuildingId: String = "",
    val spawnX: Float = 0f,
    val spawnY: Float = 0f,
    val level: Int = 0,
    /** 是否由用户手动邀请入住 */
    val invited: Boolean = false,
)

/** 食材库存：key 是目录里的食材编号，value 是份数 */
@Serializable
data class Pantry(val stock: Map<String, Int> = emptyMap()) {
    fun count(itemId: String): Int = stock[itemId] ?: 0

    fun plus(itemId: String, amount: Int = 1): Pantry {
        if (amount == 0) return this
        val next = (count(itemId) + amount).coerceAtLeast(0)
        val map = stock.toMutableMap()
        if (next == 0) map.remove(itemId) else map[itemId] = next
        return copy(stock = map)
    }

    fun minus(itemId: String, amount: Int = 1): Pantry = plus(itemId, -amount)
}

@Serializable
enum class MediaKind { VIDEO, MUSIC }

@Serializable
enum class MediaPlatform { BILIBILI, NETEASE_MUSIC, TENCENT_VIDEO, DOUYIN, QQ_MUSIC, LOCAL, OTHER }

/** 媒体库引用：只存链接与封面，不缓存受版权保护的内容 */
@Serializable
data class MediaRef(
    val id: String,
    val platform: MediaPlatform,
    val kind: MediaKind,
    val url: String,
    val title: String = "",
    val coverUrl: String = "",
    /** 嵌入播放是否可用，来自阶段 0 的平台结论 */
    val embeddable: Boolean = false,
)