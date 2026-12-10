package dev.lily.app.towniso

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 1 米一格的可走图。
 *
 * - 八向 A*，禁止切角（斜着走时两个正交邻格必须都通）
 * - 出路径后做一次视线拉直，抹掉格子留下的锯齿
 * - 目标格被挡时自动就近找一格能站的，点房子不会罚站
 *
 * 坐标一律用米，和场景的 (i, j) 同一套。
 */
internal class NavGrid(val wi: Int, val wj: Int) {
    private val blocked = BooleanArray(wi * wj)

    private val gScore = FloatArray(wi * wj)
    private val fScore = FloatArray(wi * wj)
    private val cameFrom = IntArray(wi * wj)
    private val stamp = IntArray(wi * wj)
    private var round = 0

    fun block(i0: Float, j0: Float, w: Float, d: Float) {
        val a0 = floor(i0).toInt()
        val a1 = floor(i0 + w).toInt()
        val b0 = floor(j0).toInt()
        val b1 = floor(j0 + d).toInt()
        for (j in b0..b1) {
            for (i in a0..a1) {
                if (i < 0 || j < 0 || i >= wi || j >= wj) continue
                val ci = i + 0.5f
                val cj = j + 0.5f
                if (ci >= i0 - 0.18f && ci <= i0 + w + 0.18f &&
                    cj >= j0 - 0.18f && cj <= j0 + d + 0.18f
                ) {
                    blocked[j * wi + i] = true
                }
            }
        }
    }

    fun walkable(i: Int, j: Int): Boolean =
        i in 0 until wi && j in 0 until wj && !blocked[j * wi + i]

    fun walkableAt(i: Float, j: Float): Boolean = walkable(floor(i).toInt(), floor(j).toInt())

    /** 被挡时就近找一格；8 米内找不到就放弃（返回现在的位置） */
    fun nearestFree(i: Float, j: Float): Pair<Float, Float> {
        val ci = floor(i).toInt()
        val cj = floor(j).toInt()
        if (walkable(ci, cj)) return i to j
        for (r in 1..8) {
            var best: Pair<Int, Int>? = null
            var bestD = Float.MAX_VALUE
            for (dj in -r..r) {
                for (di in -r..r) {
                    if (max(abs(di), abs(dj)) != r) continue
                    if (!walkable(ci + di, cj + dj)) continue
                    val d = hypot(di.toFloat(), dj.toFloat())
                    if (d < bestD) { bestD = d; best = ci + di to cj + dj }
                }
            }
            if (best != null) return best.first + 0.5f to best.second + 0.5f
        }
        return i to j
    }

    /** 返回一串路点（米），第一个点在起点附近，最后一个点是终点；走不通返回空 */
    fun path(fi: Float, fj: Float, ti: Float, tj: Float): List<Pair<Float, Float>> {
        val s = nearestFree(fi, fj)
        val t = nearestFree(ti, tj)
        val si = floor(s.first).toInt(); val sj = floor(s.second).toInt()
        val gi = floor(t.first).toInt(); val gj = floor(t.second).toInt()
        if (si == gi && sj == gj) return listOf(t.first to t.second)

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
            if (cur == goal) { found = true; break }
            if (!closed.add(cur)) continue
            val ci = cur % wi
            val cj = cur / wi
            for (k in 0 until 8) {
                val di = DX[k]
                val dj = DJ[k]
                val ni = ci + di
                val nj = cj + dj
                if (!walkable(ni, nj)) continue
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
        while (c != -1) { cells.add(c); c = cameFrom[c] }
        cells.reverse()

        // 格子中心 → 视线拉直
        val pts = cells.map { (it % wi) + 0.5f to (it / wi) + 0.5f }.toMutableList()
        pts[pts.size - 1] = t.first to t.second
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
                if (straight(cur, pts[k])) { far = k; break }
                k--
            }
            out.add(pts[far])
            cur = pts[far]
            idx = far + 1
        }
        return out
    }

    /** 两点之间能不能直着走过去（沿采样，步长 0.12 米） */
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

    private companion object {
        val DX = intArrayOf(1, -1, 0, 0, 1, 1, -1, -1)
        val DJ = intArrayOf(0, 0, 1, -1, 1, -1, 1, -1)
    }
}