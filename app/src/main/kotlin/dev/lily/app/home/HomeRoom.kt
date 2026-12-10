package dev.lily.app.home

import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/** 家具所在的承载面；首版只开放地面与墙面，台面陈设暂不单独模拟。 */
@Serializable
enum class FurnitureLayer { FLOOR, FLOOR_DECOR, WALL }

/** 目录中一种家具的固定占地（米）。 */
@Serializable
data class FurnitureDefinition(
    val itemId: String,
    val displayName: String,
    val modelPath: String,
    /** 占地宽（米）。用于碰撞检测，不是模型尺寸。 */
    val width: Int,
    /** 占地深（米）。 */
    val depth: Int,
    val layer: FurnitureLayer = FurnitureLayer.FLOOR,
) {
    init {
        require(itemId.isNotBlank()) { "itemId 不能为空" }
        require(width > 0 && depth > 0) { "家具占地必须为正数：$itemId" }
        require(modelPath.startsWith("models/") && modelPath.endsWith(".glb")) {
            "模型必须位于本地 models 目录：$itemId"
        }
    }
}

/** 房间中的一个家具实例。
 *  x/y 是房间坐标（米，浮点，表示中心点位置）。
 *  rotation 是角度（度，任意值 0..360）。
 */
@Serializable
data class PlacedFurniture(
    val instanceId: String,
    val itemId: String,
    val x: Float,
    val y: Float,
    val rotation: Float = 0f,
) {
    init {
        require(instanceId.isNotBlank()) { "instanceId 不能为空" }
        require(x in BOUNDS && y in BOUNDS) { "坐标越界：($x, $y)" }
        require(rotation in 0f..360f) { "旋转角度越界：$rotation" }
    }

    companion object {
        private val BOUNDS = -0.5f..8.5f  // 允许家具中心稍出圈（占地一半）
    }
}

enum class CharacterPose { STAND, SIT }

/** 只保存内容寻址引用，不保存原始文件名、content URI 或模型二进制。 */
@Serializable
data class VrmAvatarReference(
    val sha256: String,
    val bytes: Long,
    val specVersion: Int,
) {
    init {
        require(isValidHash(sha256)) { "非法 avatar sha256" }
        require(bytes in 1..VrmAvatarValidator.MAX_BYTES) { "非法 avatar 大小" }
        require(specVersion in setOf(0, 1)) { "非法 avatar 版本" }
    }

    companion object {
        fun isValidHash(value: String): Boolean =
            value.length == 64 && value.matches(Regex("[0-9a-f]{64}"))
    }
}

/** 每个房间最多一个角色；x/y 是站立位置（米，浮点），坐下时由座椅推导渲染锚点。 */
@Serializable
data class HomeCharacter(
    val appearance: String = "lily",
    val x: Float,
    val y: Float,
    val rotation: Float = 0f,
    val pose: CharacterPose = CharacterPose.STAND,
    val seatInstanceId: String? = null,
    val seatAnchorX: Float? = null,
    val seatAnchorY: Float? = null,
    /** 非空时优先于 appearance；appearance 保留为删除 VRM 后恢复的预设。 */
    val avatar: VrmAvatarReference? = null,
) {
    init {
        require(x in 0f..8f && y in 0f..8f) { "角色坐标越界" }
        require(rotation in 0f..360f) { "角色旋转越界" }
        if (pose == CharacterPose.SIT) {
            require(!seatInstanceId.isNullOrBlank()) { "坐姿缺少座椅" }
        }
    }
}

@Serializable
data class HomeRoom(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val roleId: String,
    val roomId: String = DEFAULT_ROOM_ID,
    val revision: Long = 0,
    val items: List<PlacedFurniture> = emptyList(),
    /** 可空以兼容角色功能之前的房间文件；新初始布局会包含角色。 */
    val character: HomeCharacter? = null,
    /** 房间主题（墙色/地板色），方寸小屋风格的自定义外壳。 */
    val theme: RoomTheme = RoomTheme.DEFAULT,
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
        const val DEFAULT_ROOM_ID = "studio"
    }
}

/** 方寸小屋风格的房间主题（墙色 + 地板色 + 天花板色）。 */
@Serializable
data class RoomTheme(
    val wallColor: Long = 0xF3EDF4L,   // 淡紫白
    val floorColor: Long = 0xE8DED4L,  // 米杏
    val trimColor: Long = 0xD2C2CBL,   // 灰紫
) {
    companion object {
        val DEFAULT = RoomTheme()
        val WARM = RoomTheme(0xFFF5E6L, 0xD4A574L, 0x8B6F47L)       // 暖奶油
        val COOL = RoomTheme(0xE8F0FEL, 0x88AEC1L, 0x4A6B7AL)        // 冷蓝灰
        val FOREST = RoomTheme(0xE8F0E4L, 0x9CB876L, 0x5A7A4AL)      // 森系
        val MOONLIT = RoomTheme(0x2D2D3FL, 0x1A1A2EL, 0x5A5A7AL)     // 月光夜
    }
}

// ====================================================================
// 碰撞检测：2D AABB（支持任意角度旋转）
// ====================================================================

/** 把家具占地（width×depth）按 rotation（度）旋转后得到的 AABB。 */
fun FurnitureDefinition.aabb(x: Float, y: Float, rotation: Float): AABB {
    val halfW = width / 2f
    val halfD = depth / 2f
    val rad = Math.toRadians(rotation.toDouble())
    val cos = cos(rad).toFloat()
    val sin = sin(rad).toFloat()
    // 四个角的相对坐标
    val corners = listOf(
        Pair(-halfW, -halfD),
        Pair(halfW, -halfD),
        Pair(halfW, halfD),
        Pair(-halfW, halfD),
    )
    val rotated = corners.map { (dx, dy) ->
        Pair(dx * cos - dy * sin, dx * sin + dy * cos)
    }
    val xs = rotated.map { it.first }
    val ys = rotated.map { it.second }
    val minX = xs.minOrNull()!! + x
    val maxX = xs.maxOrNull()!! + x
    val minY = ys.minOrNull()!! + y
    val maxY = ys.maxOrNull()!! + y
    return AABB(minX, minY, maxX, maxY)
}

data class AABB(val minX: Float, val minY: Float, val maxX: Float, val maxY: Float) {
    fun intersects(other: AABB, padding: Float = 0.05f): Boolean {
        return minX - padding < other.maxX && maxX + padding > other.minX &&
            minY - padding < other.maxY && maxY + padding > other.minY
    }

    fun contains(px: Float, py: Float): Boolean =
        px in minX..maxX && py in minY..maxY
}

object HomeRoomRules {
    const val ROOM_WIDTH = 8f
    const val ROOM_DEPTH = 8f

    /** 检查两点（AABB 中心）是否足够远离（避免重叠）。装饰层（地毯）不参与碰撞。 */
    fun itemsOverlap(
        items: List<Pair<FurnitureDefinition, PlacedFurniture>>,
        ignoreId: String? = null,
    ): Boolean {
        val boxes = items.filter { it.second.instanceId != ignoreId }
            .filter { it.first.layer != FurnitureLayer.FLOOR_DECOR }
            .map { (def, placed) -> def.aabb(placed.x, placed.y, placed.rotation) }
        for (i in boxes.indices) {
            for (j in i + 1 until boxes.size) {
                if (boxes[i].intersects(boxes[j])) return true
            }
        }
        return false
    }

    /** 角色走到 (x, y) 是否会和任何家具重叠。地毯、挂画不挡路。 */
    fun characterCollides(items: List<Pair<FurnitureDefinition, PlacedFurniture>>, x: Float, y: Float): Boolean {
        val charBox = AABB(x - 0.25f, y - 0.25f, x + 0.25f, y + 0.25f)
        for ((def, placed) in items) {
            if (def.layer != FurnitureLayer.FLOOR) continue
            if (def.itemId == "couch" || def.itemId == "armchair") {
                val seatBox = def.aabb(placed.x, placed.y, placed.rotation)
                if (charBox.intersects(seatBox, padding = -0.1f)) return true
            } else {
                val box = def.aabb(placed.x, placed.y, placed.rotation)
                if (charBox.intersects(box)) return true
            }
        }
        return false
    }

    /** 检查房间边界。 */
    fun inBounds(x: Float, y: Float): Boolean = x in 0f..ROOM_WIDTH && y in 0f..ROOM_DEPTH

    /** 归一化 rotation 到 0..360 范围。 */
    fun normalizeRotation(rotation: Float): Float {
        var r = rotation % 360f
        if (r < 0f) r += 360f
        return r
    }

    // ====================================================================
    // 核心变更方法（ViewModel 调用）
    // ====================================================================

    fun allPlacements(room: HomeRoom, catalog: Map<String, FurnitureDefinition>): List<Pair<FurnitureDefinition, PlacedFurniture>> =
        room.items.mapNotNull { placed -> catalog[placed.itemId]?.let { it to placed } }

    /** 尝试放置新家具，AABB 不重叠 + 边界内。 */
    fun add(room: HomeRoom, catalog: Map<String, FurnitureDefinition>, candidate: PlacedFurniture): HomeRoom? {
        val def = catalog[candidate.itemId] ?: return null
        if (!inBounds(candidate.x, candidate.y)) return null
        // 新家具自己也要参与碰撞：不能把它从比较里排除。
        val existing = allPlacements(room, catalog) + (def to candidate)
        if (itemsOverlap(existing)) return null
        return room.copy(revision = room.revision + 1, items = room.items + candidate)
    }

    /** 更新已有家具（移动/旋转），需通过碰撞检查。 */
    fun update(room: HomeRoom, catalog: Map<String, FurnitureDefinition>, updated: PlacedFurniture): HomeRoom? {
        val def = catalog[updated.itemId] ?: return null
        if (!inBounds(updated.x, updated.y)) return null
        // 旧位置已从列表剔除，剩下的就是「新位置 vs 其他家具」。
        val others = allPlacements(room, catalog).filter { it.second.instanceId != updated.instanceId }
        if (itemsOverlap(others + (def to updated))) return null
        return room.copy(revision = room.revision + 1, items = room.items.map { if (it.instanceId == updated.instanceId) updated else it })
    }

    /** 删除家具。 */
    fun remove(room: HomeRoom, id: String): HomeRoom {
        return room.copy(revision = room.revision + 1, items = room.items.filter { it.instanceId != id })
    }

    /** 重置房间布局为空。 */
    fun reset(room: HomeRoom): HomeRoom {
        return room.copy(revision = room.revision + 1, items = emptyList())
    }

    /** 清空房间但保留角色。 */
    fun resetCharacter(room: HomeRoom): HomeRoom {
        val char = room.character
        return room.copy(
            revision = room.revision + 1,
            items = emptyList(),
            character = char?.copy(x = ROOM_WIDTH / 2, y = ROOM_DEPTH / 2, pose = CharacterPose.STAND, seatInstanceId = null),
        )
    }

    // ====================================================================
    // 角色相关
    // ====================================================================

    fun moveCharacter(room: HomeRoom, x: Float, y: Float, rotation: Float? = null): HomeRoom? {
        val character = room.character ?: return null
        if (!inBounds(x, y)) return null
        // 自由坐标也不允许走进家具里。
        if (characterCollides(allPlacements(room, HomeCatalog.byId), x, y)) return null
        val nextRot = normalizeRotation(rotation ?: character.rotation)
        return room.copy(
            revision = room.revision + 1,
            character = character.copy(x = x, y = y, rotation = nextRot, pose = CharacterPose.STAND, seatInstanceId = null),
        )
    }

    /**
     * A* 风格的简单寻路：从当前位置到目标位置，避开家具 AABB。
     * 返回一系列中间点（含终点），每步步长 0.3m。
     * 失败返回 null（走不过去）。
     */
    /**
     * 0.25m 栅格上的 BFS 寻路，避开家具 AABB（地毯/挂画不挡路）。
     * 返回折线路径（不含起点）；目标不可达返回 null。
     */
    fun findWalkingPath(room: HomeRoom, targetX: Float, targetY: Float): List<Pair<Float, Float>>? {
        val character = room.character ?: return null
        if (!inBounds(targetX, targetY)) return null
        val placements = allPlacements(room, HomeCatalog.byId)
        val cell = 0.25f
        val n = (ROOM_WIDTH / cell).toInt() + 1
        fun point(index: Int) = (index % n) * cell to (index / n) * cell
        val free = BooleanArray(n * n)
        for (yi in 0 until n) {
            for (xi in 0 until n) {
                free[yi * n + xi] = !characterCollides(placements, xi * cell, yi * cell)
            }
        }
        fun nearestFree(x: Float, y: Float): Int? {
            val cx = (x / cell).roundToInt().coerceIn(0, n - 1)
            val cy = (y / cell).roundToInt().coerceIn(0, n - 1)
            if (free[cy * n + cx]) return cy * n + cx
            for (ring in 1..12) {
                for (dy in -ring..ring) {
                    for (dx in -ring..ring) {
                        if (maxOf(kotlin.math.abs(dx), kotlin.math.abs(dy)) != ring) continue
                        val nx = cx + dx
                        val ny = cy + dy
                        if (nx in 0 until n && ny in 0 until n && free[ny * n + nx]) return ny * n + nx
                    }
                }
            }
            return null
        }
        val start = nearestFree(character.x, character.y) ?: return null
        val goal = nearestFree(targetX, targetY) ?: return null
        if (start == goal) return emptyList()

        val dirs = listOf(
            -1 to 0, 1 to 0, 0 to -1, 0 to 1,
            -1 to -1, 1 to -1, -1 to 1, 1 to 1,
        )
        val prev = IntArray(n * n) { -1 }
        val seen = BooleanArray(n * n)
        val queue = ArrayDeque<Int>()
        queue.add(start)
        seen[start] = true
        var found = false
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == goal) {
                found = true
                break
            }
            val cx = cur % n
            val cy = cur / n
            for ((dx, dy) in dirs) {
                val nx = cx + dx
                val ny = cy + dy
                if (nx !in 0 until n || ny !in 0 until n) continue
                val next = ny * n + nx
                if (seen[next] || !free[next]) continue
                // 斜走时不允许穿墙角。
                if (dx != 0 && dy != 0 && (!free[cy * n + nx] || !free[ny * n + cx])) continue
                seen[next] = true
                prev[next] = cur
                queue.add(next)
            }
        }
        if (!found) return null

        val cells = mutableListOf<Int>()
        var cur = goal
        while (cur != start) {
            cells.add(cur)
            cur = prev[cur]
            if (cur == -1) return null
        }
        cells.reverse()

        // 去掉共线的中间点，路径更顺滑。
        val points = cells.map(::point)
        val result = mutableListOf<Pair<Float, Float>>()
        for (i in points.indices) {
            if (i == 0 || i == points.lastIndex) {
                result.add(points[i])
                continue
            }
            val a = points[i - 1]
            val b = points[i]
            val c = points[i + 1]
            val cross = (b.first - a.first) * (c.second - a.second) -
                (b.second - a.second) * (c.first - a.first)
            if (kotlin.math.abs(cross) > 0.001f) result.add(b)
        }
        return result
    }

    /** 让角色走到目标点（非寻路，直接更新位置）。 */
    fun walkCharacter(room: HomeRoom, x: Float, y: Float, rotation: Float? = null): HomeRoom? {
        return moveCharacter(room, x, y, rotation)
    }

    /** 家具的"坐下锚点"——从家具朝向的前边缘再往外 0.5m。 */
    fun seatFrontPoint(placed: PlacedFurniture, depthMeters: Float = 1f): Pair<Float, Float> {
        val rad = Math.toRadians(placed.rotation.toDouble())
        val forwardX = -sin(rad).toFloat()
        val forwardY = -cos(rad).toFloat()
        val reach = depthMeters / 2f + 0.5f
        return (placed.x + forwardX * reach) to (placed.y + forwardY * reach)
    }

    fun seatTarget(room: HomeRoom, seatInstanceId: String): HomeCharacter? {
        val seat = room.items.firstOrNull { it.instanceId == seatInstanceId } ?: return null
        val depth = HomeCatalog.byId[seat.itemId]?.depth?.toFloat() ?: 1f
        val (ax, ay) = seatFrontPoint(seat, depth)
        return room.character?.copy(x = ax, y = ay, rotation = normalizeRotation(seat.rotation), pose = CharacterPose.SIT, seatInstanceId = seatInstanceId, seatAnchorX = ax, seatAnchorY = ay)
    }

    fun sitCharacter(room: HomeRoom, seatInstanceId: String, anchor: Pair<Float, Float>?): HomeRoom? {
        val seat = room.items.firstOrNull { it.instanceId == seatInstanceId } ?: return null
        val depth = HomeCatalog.byId[seat.itemId]?.depth?.toFloat() ?: 1f
        val (ax, ay) = anchor ?: seatFrontPoint(seat, depth)
        val character = room.character ?: return null
        val rot = normalizeRotation(seat.rotation)
        return room.copy(
            revision = room.revision + 1,
            character = character.copy(
                x = ax, y = ay, rotation = rot, pose = CharacterPose.SIT,
                seatInstanceId = seatInstanceId, seatAnchorX = ax, seatAnchorY = ay,
            ),
        )
    }

    fun standCharacter(room: HomeRoom): HomeRoom? {
        val character = room.character ?: return null
        if (character.pose != CharacterPose.SIT) return null
        return room.copy(
            revision = room.revision + 1,
            character = character.copy(pose = CharacterPose.STAND, seatInstanceId = null, seatAnchorX = null, seatAnchorY = null),
        )
    }

    fun changeCharacterAppearance(room: HomeRoom, appearance: String): HomeRoom? {
        val character = room.character ?: return null
        if (appearance !in HomeCatalog.characterAppearances) return null
        if (appearance == character.appearance) return null
        return room.copy(
            revision = room.revision + 1,
            character = character.copy(appearance = appearance, avatar = null),
        )
    }

    /** 简单判断放置是否合法（用于 Store 校验）。 */
    fun canPlace(room: HomeRoom, catalog: Map<String, FurnitureDefinition>, candidate: PlacedFurniture): Boolean {
        if (!inBounds(candidate.x, candidate.y)) return false
        val def = catalog[candidate.itemId] ?: return false
        return !itemsOverlap(allPlacements(room, catalog) + (def to candidate))
    }
}

// ====================================================================
// GridPoint 保留（HomeRoomStore 和 ViewModel 里可能还用到），但转为 Float
// ====================================================================
@Deprecated("Use Float coordinates directly")
data class GridPoint(val x: Float, val y: Float)
