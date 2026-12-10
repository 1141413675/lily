package dev.lily.app.town

import java.time.LocalTime
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 小镇的状态与规则。
 *
 * 这一层不含任何 Compose：位置、寻路、日程、交互都在这儿算完，屏幕那层只负责画。
 * 日程先用本地时钟驱动，后面接 `life/LifeClock` 只要换掉 [spotsForHour]。
 */

internal enum class Facing { DOWN, UP, LEFT, RIGHT }

private const val WALK_SPEED = 88f
private const val TALK_RANGE = 64f

internal class Actor(var x: Float, var y: Float) {
    var facing = Facing.DOWN
    var sitting = false
    var moving = false
    var walkPhase = 0f
    val path = ArrayDeque<FloatArray>()

    fun stop() {
        path.clear()
        moving = false
        walkPhase = 0f
    }

    /** 沿当前路径走一步；返回是否还有剩余路程。 */
    fun step(dt: Float) {
        val next = path.firstOrNull()
        if (next == null) {
            moving = false
            return
        }
        val dx = next[0] - x
        val dy = next[1] - y
        val dist = hypot(dx, dy)
        val stepLen = WALK_SPEED * dt
        if (dist <= stepLen || dist == 0f) {
            x = next[0]
            y = next[1]
            path.removeFirst()
        } else {
            x += dx / dist * stepLen
            y += dy / dist * stepLen
        }
        if (abs(dx) > abs(dy)) {
            facing = if (dx > 0f) Facing.RIGHT else Facing.LEFT
        } else {
            facing = if (dy > 0f) Facing.DOWN else Facing.UP
        }
        moving = true
        walkPhase += dt * 7f
    }
}

internal class TownWorld {
    val player = Actor(176f, 440f)
    val girl = Actor(160f, 352f)

    var following = false
    var talked = false

    private var pendingTalk = false
    private var talkReady = false
    private var followCooldown = 0f
    /** 说话时她原地待着，不按日程走开。 */
    var talkHold = false
    private var dwell = 2.4f
    private var spotIndex = 0
    private var hour: Int = LocalTime.now().hour

    private val blocked: Set<Int> = buildSet {
        // 长椅：坐面那两排，人可以站到椅前
        add(tileIndex(4, 19)); add(tileIndex(5, 19)); add(tileIndex(6, 19))
        add(tileIndex(4, 20)); add(tileIndex(5, 20)); add(tileIndex(6, 20))
        // 树
        listOf(1, 9).forEach { c -> add(tileIndex(c, 20)); add(tileIndex(c, 23)) }
        // 花坛（下人行道两侧）
        listOf(1, 2, 3, 7, 8, 9).forEach { c -> add(tileIndex(c, 16)) }
        // 路灯
        add(tileIndex(3, 11)); add(tileIndex(6, 16))
        // 街边小摊
        listOf(1, 2, 3).forEach { c -> add(tileIndex(c, 22)) }
    }

    fun setHour(h: Int) {
        hour = h
    }

    fun isWalkable(col: Int, row: Int): Boolean {
        if (col !in 0 until MAP_COLS || row !in 0 until MAP_ROWS) return false
        // 石墙和房子整块不可走；能走的是人行道、马路和公园
        if (row <= 9) return false
        return !blocked.contains(tileIndex(col, row))
    }

    fun update(dt: Float) {
        player.step(dt)
        girl.step(dt)

        // 跟随：她在走、你落后了，就重新给她算一条路。
        if (following && !player.sitting) {
            followCooldown -= dt
            if (followCooldown <= 0f && player.path.isEmpty()) {
                followCooldown = 0.5f
                if (hypot(girl.x - player.x, girl.y - player.y) > 46f) {
                    walkTo(player, standSpotNear(tileOf(girl.x, girl.y)))
                }
            }
        }

        if (pendingTalk && hypot(girl.x - player.x, girl.y - player.y) <= TALK_RANGE) {
            player.stop()
            pendingTalk = false
            talkReady = true
            talked = true
        }

        updateGirl(dt)
    }

    /** 她自己在镇上过日子：走到当下该去的地方，待一会儿，再换下一个。 */
    private fun updateGirl(dt: Float) {
        if (girl.sitting || talkHold) return
        if (girl.path.isNotEmpty()) return
        dwell -= dt
        if (dwell > 0f) return
        val spots = spotsForHour(hour)
        if (spots.isEmpty()) return
        spotIndex = (spotIndex + 1) % spots.size
        walkTo(girl, spots[spotIndex])
        dwell = 9f + (spotIndex % 3) * 4f
    }

    /** 她在几点大概在哪儿。现在写死，接 LifeClock 后按人设生成。 */
    private fun spotsForHour(h: Int): List<Pair<Int, Int>> = when (h) {
        in 6..8 -> listOf(4 to 11, 5 to 11)
        in 9..11 -> listOf(6 to 11, 4 to 16, 5 to 11)
        in 12..13 -> listOf(4 to 21, 5 to 21)
        in 14..17 -> listOf(8 to 16, 7 to 16)
        in 18..22 -> listOf(6 to 21, 5 to 20)
        else -> listOf(5 to 11)
    }

    fun requestWalk(worldX: Float, worldY: Float) {
        standUp()
        walkTo(player, tileOf(worldX, worldY))
    }

    /** 点她：够近就说话，不够近就先走过去。 */
    fun requestTalk() {
        standUp()
        talked = true
        if (hypot(girl.x - player.x, girl.y - player.y) <= TALK_RANGE) {
            talkReady = true
        } else {
            pendingTalk = true
            walkTo(player, standSpotNear(tileOf(girl.x, girl.y)))
        }
    }

    /** 走过去说话时站在她旁边的空位上，别两个人叠在同一格。 */
    private fun standSpotNear(tile: Pair<Int, Int>): Pair<Int, Int> {
        val candidates = listOf(
            tile.first to tile.second + 1,
            tile.first - 1 to tile.second,
            tile.first + 1 to tile.second,
            tile.first to tile.second - 1,
            tile.first to tile.second,
        )
        return candidates.firstOrNull { isWalkable(it.first, it.second) } ?: tile
    }

    fun consumeTalkReady(): Boolean {
        if (!talkReady) return false
        talkReady = false
        return true
    }

    fun nearBench(): Boolean = hypot(player.x - 176f, player.y - BENCH_Y) < 104f

    fun sitTogether() {
        following = false
        player.stop()
        girl.stop()
        player.sitting = true
        girl.sitting = true
        player.facing = Facing.DOWN
        girl.facing = Facing.DOWN
        player.x = BENCH_PLAYER_X
        player.y = BENCH_Y + 10f
        girl.x = BENCH_GIRL_X
        girl.y = BENCH_Y + 10f
    }

    fun standUp() {
        if (player.sitting) {
            player.sitting = false
            player.y = BENCH_Y + 28f
        }
        if (girl.sitting) {
            girl.sitting = false
            girl.y = BENCH_Y + 30f
            dwell = 2f
        }
    }

    fun isSitting(): Boolean = player.sitting && girl.sitting

    fun tapGirl(worldX: Float, worldY: Float): Boolean {
        val left = girl.x - 18f
        val right = girl.x + 18f
        val top = girl.y - 56f
        return worldX in left..right && worldY in top..(girl.y + 2f)
    }

    fun tapBench(worldX: Float, worldY: Float): Boolean =
        worldX in 124f..228f && worldY in 596f..664f

    private fun walkTo(actor: Actor, target: Pair<Int, Int>) {
        if (actor.sitting) actor.sitting = false
        val start = tileOf(actor.x, actor.y)
        val path = findPath(start, target)
        actor.path.clear()
        path.forEach { (col, row) ->
            actor.path.addLast(floatArrayOf(col * TILE + 16f, row * TILE + 24f))
        }
    }

    private fun findPath(from: Pair<Int, Int>, to: Pair<Int, Int>): List<Pair<Int, Int>> {
        val goal = if (isWalkable(to.first, to.second)) to else nearestWalkable(to) ?: return emptyList()
        if (from == goal) return emptyList()
        if (!isWalkable(from.first, from.second)) return emptyList()

        val total = MAP_COLS * MAP_ROWS
        val prev = IntArray(total) { -1 }
        val seen = BooleanArray(total)
        val queue = ArrayDeque<Int>()
        val startIdx = tileIndex(from.first, from.second)
        val goalIdx = tileIndex(goal.first, goal.second)
        seen[startIdx] = true
        queue.addLast(startIdx)

        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur == goalIdx) break
            val col = cur % MAP_COLS
            val row = cur / MAP_COLS
            for ((dc, dr) in DIRECTIONS) {
                val nc = col + dc
                val nr = row + dr
                if (!isWalkable(nc, nr)) continue
                val idx = tileIndex(nc, nr)
                if (seen[idx]) continue
                seen[idx] = true
                prev[idx] = cur
                queue.addLast(idx)
            }
        }

        if (!seen[goalIdx]) return emptyList()
        val out = ArrayList<Pair<Int, Int>>()
        var node = goalIdx
        while (node != startIdx && node >= 0) {
            out.add((node % MAP_COLS) to (node / MAP_COLS))
            node = prev[node]
        }
        out.reverse()
        return out
    }

    private fun nearestWalkable(tile: Pair<Int, Int>): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (row in 0 until MAP_ROWS) {
            for (col in 0 until MAP_COLS) {
                if (!isWalkable(col, row)) continue
                val d = abs(col - tile.first) + abs(row - tile.second)
                if (d < bestDist) {
                    bestDist = d
                    best = col to row
                }
            }
        }
        return best
    }

    private fun tileOf(x: Float, y: Float): Pair<Int, Int> {
        val col = (x / TILE).toInt().coerceIn(0, MAP_COLS - 1)
        val row = (y / TILE).toInt().coerceIn(0, MAP_ROWS - 1)
        return col to row
    }

    private companion object {
        val DIRECTIONS = listOf(0 to 1, 0 to -1, 1 to 0, -1 to 0)
    }
}

private fun tileIndex(col: Int, row: Int): Int = row * MAP_COLS + col

/** 她这个点可能说的话。接大模型之前先用这几句撑住气泡。 */
internal fun townLine(sitting: Boolean, index: Int): String {
    val sittingLines = listOf(
        "坐一会儿吧，今天的风很软。",
        "你看，灯亮起来了。",
        "我在这儿待了很久，也没觉得无聊。",
    )
    val walkingLines = listOf(
        "你来了。我刚刚在巷子口站了一会儿。",
        "这条街晚上很安静，只有面包店的灯还亮着。",
        "要一起走走吗？我知道一条近路。",
        "今天店里来了新的花，我挑了一枝。",
    )
    return if (sitting) sittingLines[index % sittingLines.size] else walkingLines[index % walkingLines.size]
}