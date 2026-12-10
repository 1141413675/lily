package dev.lily.app.world.sim

import dev.lily.app.world.model.CatalogEntry
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.ItemLayer
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WorldCatalog
import dev.lily.app.world.model.WorldState
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import java.util.PriorityQueue

/**
 * 世界的可走图，从 [WorldState] 派生。
 *
 * 迁自 `towniso/NavGrid.kt`（八向 A*、禁切角、视线拉直、被挡就近找格），
 * 区别是格子不再由调用方手写，而是按世界内容重建：
 *  - 水面、墙（门洞除外）、不可踩的家具都会挡路；
 *  - 建筑只当外壳/屋顶，不挡人，真正挡人的是墙；
 *  - 世界改了就给 [apply] 一张新状态，图会整体重算。
 *
 * 坐标一律用米，和外层同一套。
 */
class WorldNav(initial: WorldState, private val cellSize: Float = 0.5f) {

    var state: WorldState = initial
        private set

    val wi: Int = ceil(initial.bounds.widthM / cellSize).toInt().coerceAtLeast(1)
    val wj: Int = ceil(initial.bounds.depthM / cellSize).toInt().coerceAtLeast(1)

    private val blocked = BooleanArray(wi * wj)
    private val gScore = FloatArray(wi * wj)
    private val fScore = FloatArray(wi * wj)
    private val cameFrom = IntArray(wi * wj)
    private val stamp = IntArray(wi * wj)
    private var round = 0

    init {
        rebuild()
    }

    /** 世界编辑之后换一张状态并重算可走图 */
    fun apply(next: WorldState) {
        state = next
        rebuild()
    }

    private fun rebuild() {
        blocked.fill(false)
        state.terrain.forEach { t ->
            // 地形格子永远是 1 米一格，和可走图的 0.5 米分辨率无关
            if (t.kind == TerrainKind.WATER) mark(t.x.toFloat(), t.y.toFloat(), 1f, 1f)
        }
        state.walls.forEach { wall ->
            if (wall.kind != WallKind.DOORWAY) mark(wall.x, wall.y, wall.w, wall.d)
        }
        state.furniture.forEach { f ->
            val entry = WorldCatalog[f.catalogId] ?: return@forEach
            if (entry.walkable) return@forEach
            val (w, d) = entry.footprint(f.rotation)
            mark(f.x, f.y, w, d)
        }
    }

    /**
     * 标脏：格子方块与障碍方块只要真有重叠就挡。
     *
     * 不能用格心判定——墙只有 0.15 米厚，格心大概率落在墙外，结果人能穿墙。
     * 格子用 0.5 米：1 米格会让 0.45 米宽的椅子占满一整格，
     * 连它自己的交互点都落进墙里，人只能站到家具背后去。
     */
    private fun mark(x0: Float, y0: Float, w: Float, d: Float) {
        val a0 = floor(x0 / cellSize).toInt()
        val a1 = floor((x0 + w) / cellSize).toInt()
        val b0 = floor(y0 / cellSize).toInt()
        val b1 = floor((y0 + d) / cellSize).toInt()
        for (j in b0..b1) {
            for (i in a0..a1) {
                if (!inGrid(i, j)) continue
                val cx = i * cellSize
                val cy = j * cellSize
                val hitX = cx + cellSize > x0 + 1e-4f && x0 + w > cx + 1e-4f
                val hitY = cy + cellSize > y0 + 1e-4f && y0 + d > cy + 1e-4f
                if (hitX && hitY) blocked[j * wi + i] = true
            }
        }
    }

    private fun inGrid(i: Int, j: Int): Boolean = i in 0 until wi && j in 0 until wj

    fun walkable(i: Int, j: Int): Boolean = inGrid(i, j) && !blocked[j * wi + i]

    fun walkableAt(x: Float, y: Float): Boolean =
        walkable(floor(x / cellSize).toInt(), floor(y / cellSize).toInt())

    /** 站不进格子时就近找一格；8 格内找不到就退回原坐标 */
    fun nearestFree(x: Float, y: Float): Pair<Float, Float> {
        val ci = floor(x / cellSize).toInt()
        val cj = floor(y / cellSize).toInt()
        if (walkable(ci, cj)) return x to y
        for (r in 1..8) {
            var best: Pair<Int, Int>? = null
            var bestD = Float.MAX_VALUE
            for (dj in -r..r) {
                for (di in -r..r) {
                    if (max(abs(di), abs(dj)) != r) continue
                    if (!walkable(ci + di, cj + dj)) continue
                    val d = hypot(di.toFloat(), dj.toFloat())
                    if (d < bestD) {
                        bestD = d
                        best = ci + di to cj + dj
                    }
                }
            }
            if (best != null) {
                return (best.first + 0.5f) * cellSize to (best.second + 0.5f) * cellSize
            }
        }
        return x to y
    }

    /** 走不通返回空表；走通返回拉直后的路点，末点尽量贴近目标 */
    fun path(fromX: Float, fromY: Float, toX: Float, toY: Float): List<Pair<Float, Float>> {
        val s = nearestFree(fromX, fromY)
        val t = nearestFree(toX, toY)
        val si = floor(s.first / cellSize).toInt()
        val sj = floor(s.second / cellSize).toInt()
        val gi = floor(t.first / cellSize).toInt()
        val gj = floor(t.second / cellSize).toInt()
        if (!walkable(si, sj) || !walkable(gi, gj)) return emptyList()
        if (si == gi && sj == gj) return listOf(t)

        round++
        val start = sj * wi + si
        val goal = gj * wi + gi
        val open = PriorityQueue<Int> { a, b -> fScore[a].compareTo(fScore[b]) }
        gScore[start] = 0f
        fScore[start] = h(si, sj, gi, gj)
        cameFrom[start] = -1
        stamp[start] = round
        open.add(start)
        var found = false
        val closed = HashSet<Int>()

        while (open.isNotEmpty()) {
            val cur = open.poll()
            if (cur == goal) {
                found = true
                break
            }
            if (!closed.add(cur)) continue
            val ci = cur % wi
            val cj = cur / wi
            for (k in 0 until 8) {
                val di = DX[k]
                val dj = DJ[k]
                val ni = ci + di
                val nj = cj + dj
                if (!walkable(ni, nj)) continue
                // 禁切角：斜走时两个正交邻格都得通
                if (di != 0 && dj != 0 && (!walkable(ci + di, cj) || !walkable(ci, cj + dj))) continue
                val nid = nj * wi + ni
                if (closed.contains(nid)) continue
                val g = gScore[cur] + if (di != 0 && dj != 0) 1.4142f else 1f
                if (stamp[nid] != round || g < gScore[nid]) {
                    stamp[nid] = round
                    gScore[nid] = g
                    fScore[nid] = g + h(ni, nj, gi, gj)
                    cameFrom[nid] = cur
                    open.add(nid)
                }
            }
        }
        if (!found) return emptyList()

        val cells = ArrayList<Int>()
        var c = goal
        while (c != -1) {
            cells.add(c)
            c = cameFrom[c]
        }
        cells.reverse()

        val pts = cells.map { (it % wi + 0.5f) * cellSize to (it / wi + 0.5f) * cellSize }.toMutableList()
        pts[pts.size - 1] = t
        return smooth(s, pts)
    }

    private fun smooth(from: Pair<Float, Float>, pts: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        if (pts.size <= 1) return pts
        val out = ArrayList<Pair<Float, Float>>()
        var cur = from
        var idx = 0
        while (idx < pts.size) {
            var far = idx
            var k = pts.size - 1
            while (k > idx) {
                if (straight(cur, pts[k])) {
                    far = k
                    break
                }
                k--
            }
            out.add(pts[far])
            cur = pts[far]
            idx = far + 1
        }
        return out
    }

    private fun straight(a: Pair<Float, Float>, b: Pair<Float, Float>): Boolean {
        val dx = b.first - a.first
        val dy = b.second - a.second
        val n = max(1, (hypot(dx, dy) / 0.12f).toInt())
        for (k in 1..n) {
            val t = k.toFloat() / n
            if (!walkableAt(a.first + dx * t, a.second + dy * t)) return false
        }
        return true
    }

    private fun h(i: Int, j: Int, gi: Int, gj: Int): Float {
        val dx = abs(i - gi)
        val dy = abs(j - gj)
        return (max(dx, dy) + 0.4142f * min(dx, dy)).toFloat()
    }

    // ── 交互点 ──────────────────────────────────────────────

    /** 一件家具的交互点换算成世界坐标（台面小件没有站位，返回空表） */
    fun interactPointsOf(instance: FurnitureInstance): List<Pair<Float, Float>> {
        val entry = WorldCatalog[instance.catalogId] ?: return emptyList()
        if (entry.layer == ItemLayer.SURFACE) return emptyList()
        return entry.pointsFor(instance.rotation).map { instance.x + it.dx to instance.y + it.dy }
    }

    /** 范围附近的空位，按距离由近到远，最多 [count] 个 */
    fun freeSpots(centerX: Float, centerY: Float, radius: Float, count: Int = 3): List<Pair<Float, Float>> {
        val out = ArrayList<Pair<Float, Float>>()
        val ci = floor(centerX / cellSize).toInt()
        val cj = floor(centerY / cellSize).toInt()
        val r = ceil(radius / cellSize).toInt()
        for (dj in -r..r) {
            for (di in -r..r) {
                val i = ci + di
                val j = cj + dj
                if (!walkable(i, j)) continue
                val x = (i + 0.5f) * cellSize
                val y = (j + 0.5f) * cellSize
                if (hypot(x - centerX, y - centerY) > radius) continue
                out.add(x to y)
            }
        }
        return out.sortedBy { (x, y) -> hypot(x - centerX, y - centerY) }.take(count)
    }

    /** 整张图里能不能从 A 走到 B（走不通返回 false 而不是抛异常） */
    fun canReach(fromX: Float, fromY: Float, toX: Float, toY: Float, tolerance: Float = 0.8f): Boolean {
        val route = path(fromX, fromY, toX, toY)
        if (route.isEmpty()) return false
        val last = route.last()
        return hypot(last.first - toX, last.second - toY) <= tolerance
    }

    /** 某件家具是否至少有一个交互点此刻走得到（被别人占着的不算） */
    fun canInteract(
        fromX: Float,
        fromY: Float,
        instance: FurnitureInstance,
        occupied: Set<String> = emptySet(),
    ): Boolean = routeToInteract(fromX, fromY, instance, occupied).isNotEmpty()

    /**
     * 让角色贴近某件家具：返回「先站到交互点」的路，回退方案是该家具外沿最近的可走格。
     * 家具本身不可达时返回空表，由上层决定是放弃还是隔空互动。
     */
    fun routeToInteract(fromX: Float, fromY: Float, instance: FurnitureInstance, occupied: Set<String> = emptySet()): List<Pair<Float, Float>> {
        val entry: CatalogEntry = WorldCatalog[instance.catalogId] ?: return emptyList()
        val points = interactPointsOf(instance)
        var best: List<Pair<Float, Float>> = emptyList()
        var bestCost = Float.MAX_VALUE
        points.forEachIndexed { index, p ->
            if (Occupancy.keyOf(instance.id, index) in occupied) return@forEachIndexed
            val route = path(fromX, fromY, p.first, p.second)
            if (route.isEmpty()) return@forEachIndexed
            val last = route.last()
            if (hypot(last.first - p.first, last.second - p.second) > 0.8f) return@forEachIndexed
            val cost = route.size.toFloat()
            if (cost < bestCost) {
                bestCost = cost
                best = route
            }
        }
        if (best.isNotEmpty()) return best
        // 有交互点但全被占了：就是到不了，别退化成「站到旁边」骗上层
        if (points.isNotEmpty()) return emptyList()
        // 压根没有交互点（纯装饰）才走到它旁边
        val (w, d) = entry.footprint(instance.rotation)
        val spots = freeSpots(instance.x + w / 2f, instance.y + d / 2f, 2.0f, 1)
        return spots.firstOrNull()?.let { path(fromX, fromY, it.first, it.second) } ?: emptyList()
    }

    private companion object {
        val DX = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
        val DJ = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    }
}

/** 交互点占用登记：一个点同一时间只能被一个角色占 */
class Occupancy {

    private val owners = HashMap<String, String>()

    fun keyOfPoint(instanceId: String, index: Int): String = keyOf(instanceId, index)

    /** 抢占成功返回 true；已被别人占着返回 false；自己已经占着算成功 */
    fun claim(instanceId: String, index: Int, residentId: String): Boolean {
        val key = keyOf(instanceId, index)
        val holder = owners[key]
        if (holder != null && holder != residentId) return false
        // 一个人只坐一把椅子：先把旧的放了
        releaseAll(residentId)
        owners[key] = residentId
        return true
    }

    fun release(instanceId: String, index: Int) {
        owners.remove(keyOf(instanceId, index))
    }

    fun releaseAll(residentId: String) {
        owners.entries.removeAll { it.value == residentId }
    }

    fun occupantOf(instanceId: String, index: Int): String? = owners[keyOf(instanceId, index)]

    fun occupiedKeys(): Set<String> = owners.keys.toSet()

    fun isFree(instanceId: String, index: Int, residentId: String? = null): Boolean {
        val holder = owners[keyOf(instanceId, index)] ?: return true
        return residentId != null && holder == residentId
    }

    fun size(): Int = owners.size

    companion object {
        fun keyOf(instanceId: String, index: Int): String = "$instanceId#$index"
    }
}
