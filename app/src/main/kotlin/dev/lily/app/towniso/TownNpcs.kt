package dev.lily.app.towniso

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.lily.app.town.Facing
import kotlin.math.hypot

/**
 * 镇上的一个角色：位置、日程、今天的日记，都是他自己的一套。
 *
 * 以前只有一位“同住的人”，全镇共用一份状态；现在邀请进来的人各走各的，
 * 一个人回家了不影响另一个人在广场晒太阳。
 */
internal class TownNpc(
    val id: String,
    val name: String,
    si: Float,
    sj: Float,
    /** 日程往后错几个小时：几个人同时在场，才不会一起挤到同一个地方 */
    val shift: Int = 0,
) {
    var i by mutableFloatStateOf(si)
    var j by mutableFloatStateOf(sj)
    var facing by mutableStateOf(Facing.DOWN)
    var moving by mutableStateOf(false)
    /** 他现在在做什么，用一句话说清楚（HUD 与日记都读它） */
    var act by mutableStateOf("在镇口站着")
    var path by mutableStateOf<List<Pair<Float, Float>>>(emptyList())
    var wp by mutableIntStateOf(0)
    /** 站着不动的剩秒数：刚说完话、刚坐下，别立刻转身走 */
    var manual by mutableFloatStateOf(0f)
    var wait by mutableFloatStateOf(0f)
    var lastTalkAt by mutableFloatStateOf(-999f)
    var lastApproachAt by mutableFloatStateOf(0f)
    var bubble by mutableStateOf<String?>(null)
    var bubbleAt by mutableFloatStateOf(0f)
    var lastPosted by mutableStateOf("")
    val recentSaid = ArrayDeque<String>()
    val diary = Diary()
}

/**
 * 路人：不打 AI 的主，只在这几条街上走，走到你旁边偶尔说一句。
 *
 * 他们让镇子看起来是有人住的，不需要模型，也不需要什么状态机。
 */
internal class Villager(
    val name: String,
    val loop: List<Pair<Float, Float>>,
    startAt: Int = 0,
    val barks: List<String>,
) {
    var i by mutableFloatStateOf(loop[startAt % loop.size].first)
    var j by mutableFloatStateOf(loop[startAt % loop.size].second)
    var facing by mutableStateOf(Facing.DOWN)
    var moving by mutableStateOf(false)
    var path by mutableStateOf<List<Pair<Float, Float>>>(emptyList())
    var wp by mutableIntStateOf(0)
    var leg by mutableIntStateOf(startAt % loop.size)
    var line by mutableStateOf<String?>(null)
    var lineAt by mutableFloatStateOf(0f)
    var wait by mutableFloatStateOf(0f)
    var lastBarkAt by mutableFloatStateOf(-999f)
}

/** 镇上的路人。路线贴着街道走，别穿房子。 */
internal fun buildVillagers(): List<Villager> = listOf(
    Villager(
        "卖花的阿婆", listOf(9f to 13.4f, 18f to 14.6f, 22f to 19.6f, 12f to 26f),
        startAt = 0,
        barks = listOf("花刚剪的，带一把回去？", "今天风好，晒被子最合适。"),
    ),
    Villager(
        "邮差", listOf(30f to 13.6f, 20f to 15.4f, 8.2f to 13.2f, 17.9f to 15.6f),
        startAt = 1,
        barks = listOf("有你的信，回头给你送过去。", "今天跑第三趟了。"),
    ),
    Villager(
        "钓鱼的老伯", listOf(23.5f to 28f, 19f to 17.2f, 12.5f to 26f),
        startAt = 0,
        barks = listOf("水底下有东西在动。", "太阳一落，鱼就不咬了。"),
    ),
    Villager(
        "小孩", listOf(17f to 21.5f, 21f to 21f, 23f to 22f, 19f to 17.2f),
        startAt = 2,
        barks = listOf("你追得上我吗！", "喷泉里有硬币！"),
    ),
)

/** 路人沿路线走一格，到点就换下一站。 */
internal fun stepVillager(v: Villager, dt: Float, nav: NavGrid) {
    val step = 1.6f * dt
    if (v.wp < v.path.size) {
        val (wi, wj) = v.path[v.wp]
        val di = wi - v.i
        val dj = wj - v.j
        val d = hypot(di, dj)
        if (d <= step || d < 0.05f) {
            v.i = wi
            v.j = wj
            v.wp++
            if (v.wp >= v.path.size) v.moving = false
        } else {
            v.i += di / d * step
            v.j += dj / d * step
            v.moving = true
            v.facing = faceOf(di - dj, di + dj)
        }
        return
    }
    v.moving = false
    if (v.wait > 0f) {
        v.wait -= dt
        return
    }
    v.leg = (v.leg + 1) % v.loop.size
    val (ti, tj) = v.loop[v.leg]
    val spot = nav.nearestFree(ti, tj)
    val p = nav.path(v.i, v.j, spot.first, spot.second)
    if (p.isNotEmpty()) {
        v.path = p
        v.wp = 0
    }
    v.wait = 2.5f
}