package dev.lily.app.towniso

import kotlin.math.hypot
import kotlin.random.Random

/**
 * 小镇里的落脚点。她不"巡逻"，是"想去哪儿去哪儿"：
 * 每个点有自己活跃的时段，早上更可能去路口，中午在喷泉边，傍晚往池塘走。
 */
internal class Poi(
    val i: Float,
    val j: Float,
    val name: String,
    val from: Int,
    val to: Int
)

internal val POIS = listOf(
    Poi(8.2f, 13.0f, "镇口", 6, 23),
    Poi(17.9f, 15.6f, "路口", 7, 22),
    Poi(19.0f, 17.2f, "喷泉边", 9, 21),
    Poi(23.0f, 22.0f, "广场东头", 8, 22),
    Poi(23.5f, 28.0f, "池塘边", 10, 19),
    Poi(12.5f, 26.0f, "公园草坪", 8, 20),
    Poi(30.0f, 13.8f, "商店街", 9, 21),
    // 家门口的台阶：深夜她回这儿，屋里留一盏灯
    Poi(3.5f, 20.95f, "家门口", 0, 24)
)

/**
 * 极简的"想去哪"决策：效用打分选点，选完交给 A* 走。
 *
 * 打分 = 时段匹配 × 距离衰减 × 去过的次数惩罚 × 一点随机。
 * 先跑起来有"她自己在过日子"的感觉，后面再接情绪和需求（饿了往面包店走之类）。
 *
 * manual > 0 时她不自己动：玩家正在跟她说话、或者刚叫她过来，得站住陪人。
 */
internal class NpcBrain {

    var lastIdx = -1
        private set
    var wait = 1.5f
    var manual = 0f

    fun pick(gi: Float, gj: Float, hour: Int): Poi {
        var best = POIS[0]
        var bestScore = -1f
        POIS.forEachIndexed { idx, p ->
            if (hour < p.from || hour > p.to) return@forEachIndexed
            val dist = hypot(p.i - gi, p.j - gj)
            var score = 1f / (1f + dist * 0.18f)
            if (idx == lastIdx) score *= 0.25f          // 刚去过，先别原地打转
            score *= 0.85f + Random.nextFloat() * 0.3f  // 别每次都一模一样
            if (score > bestScore) {
                bestScore = score
                best = p
            }
        }
        lastIdx = POIS.indexOf(best)
        return best
    }

    /** 到达之后发呆多久再走，2~6 秒，像人一样会站一会儿 */
    fun rest() {
        wait = 2f + Random.nextFloat() * 4f
    }
}