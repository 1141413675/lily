package dev.lily.app.towniso

/**
 * 她的一天。
 *
 * 小镇不需要"NPC 巡逻"：给每个时段定一件事，她按表走，走到就记一笔，
 * 之后她说的话只从自己记下的事里挑——她只知道自己经历过的，不会全知。
 *
 * 这张表刻意排得很松（很多时段空着）。空着的时候她就在镇口等你，
 * 而不是被日程追着跑，这更像"一起住在这儿"，不像任务 NPC。
 */
internal data class DaySlot(
    val from: Int,
    val to: Int,
    val act: String,
    val poi: String,
)

internal val DAY_PLAN = listOf(
    DaySlot(6, 8, "在镇口等你起床", "镇口"),
    DaySlot(9, 10, "去面包店买早饭", "路口"),
    DaySlot(11, 12, "在喷泉边晒太阳", "喷泉边"),
    DaySlot(13, 14, "在草坪上吃午饭", "公园草坪"),
    DaySlot(15, 17, "逛商店街的橱窗", "商店街"),
    DaySlot(18, 19, "在池塘边看夕阳", "池塘边"),
    DaySlot(20, 22, "在广场东头听人唱歌", "广场东头"),
)

private val HOME_SLOT = DaySlot(23, 5, "在镇口等你", "镇口")

internal fun slotFor(hour: Int): DaySlot =
    DAY_PLAN.firstOrNull { hour in it.from..it.to } ?: HOME_SLOT

internal fun poiByName(name: String): Poi =
    POIS.firstOrNull { it.name == name } ?: POIS[0]

/**
 * 她的日记。每条都是"她真的去过、真的看见了"，
 * 主动搭话时只从中取最近几条，绝不去编没发生过的事。
 */
internal class Diary(private val keep: Int = 12) {

    private val events = ArrayDeque<String>()

    fun note(hour: Int, act: String) {
        val line = "${clock(hour)}，$act"
        if (events.lastOrNull()?.contains(act) == true) return
        events.addLast(line)
        while (events.size > keep) events.removeFirst()
    }

    /** 最近一条她做过的事，用来开口。 */
    fun latest(): String? = events.lastOrNull()

    /** 上午/下午做过的事，用来"你还记得吗"式地接话。 */
    fun earlier(): String? = events.dropLast(1).lastOrNull()

    fun count(): Int = events.size

    private fun clock(hour: Int): String = when (hour) {
        in 5..10 -> "早上${if (hour > 6) hour - 5 else ""}点"
        in 11..12 -> "上午十一点"
        13 -> "下午一点"
        in 14..17 -> "下午${hour - 12}点"
        in 18..20 -> "傍晚${hour - 17}点"
        in 21..23 -> "晚上${hour - 12}点"
        else -> "深夜"
    }
}

/** 到点之后她可能说的一句。只用她自己的经历 + 眼前的事实。 */
internal fun smallTalk(
    slot: DaySlot,
    diary: Diary,
    nearPlayer: Boolean,
    recent: List<String> = emptyList(),
): String {
    val did = diary.latest()
    val pool = when (slot.poi) {
        "路口" -> listOf(
            "刚在路口买了早饭，你要不要也来一口。",
            "路口这家豆浆是现磨的，比家里冲的香。",
            "路过路口闻见油条味，站那儿犹豫了半天。",
        )
        "喷泉边" -> listOf(
            "水声一直响，坐着就不想动。",
            "喷泉这边的风是凉的，晒不到太阳。",
            "刚有只鸽子落到池沿上，抖了两下翅膀又飞了。",
        )
        "公园草坪" -> listOf(
            "草坪上今天有风，躺下会很舒服。",
            "草坪那边有人在放风筝，线拉得老高。",
            "坐久了草叶印在手上，一道一道的。",
        )
        "商店街" -> listOf(
            "商店街那家换了新橱窗，我看了好一会儿。",
            "街口那家店在打折，我在门口站了一会儿没进去。",
            "刚才有辆自行车从商店街上骑过去，铃一直响。",
        )
        "池塘边" -> listOf(
            "塘里的锦鲤今天特别活跃，你看见没。",
            "池塘边上有股水腥味，闻久了居然习惯。",
            "刚有片叶子掉进塘里，转了两圈才沉。",
        )
        "广场东头" -> listOf(
            "东头有人弹琴，弹得一般，但气氛挺好。",
            "广场东头那块地最平，小孩都爱在那儿跑。",
            "刚才有人在东头唱歌，唱到一半自己笑了。",
        )
        else -> emptyList()
    }
    if (did != null && pool.isNotEmpty()) {
        pool.firstOrNull { it !in recent }?.let { return it }
    }
    if (nearPlayer && did != null) {
        val said = "刚才${did.substringAfter("，")}。"
        if (said !in recent) return said
    }
    for (fallback in pool) if (fallback !in recent) return fallback
    return "你今天来得早，我还没吃完早饭。"
}