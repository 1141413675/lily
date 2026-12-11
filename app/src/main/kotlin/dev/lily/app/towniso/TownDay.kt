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
internal fun smallTalk(slot: DaySlot, diary: Diary, nearPlayer: Boolean): String {
    val did = diary.latest()
    return when {
        slot.poi == "路口" && did != null -> "刚在路口买了早饭，你要不要也来一口。"
        slot.poi == "喷泉边" -> "水声一直响，坐着就不想动。"
        slot.poi == "公园草坪" -> "草坪上今天有风，躺下会很舒服。"
        slot.poi == "商店街" && did != null -> "商店街那家换了新橱窗，我看了好一会儿。"
        slot.poi == "池塘边" -> "塘里的锦鲤今天特别活跃，你看见没。"
        slot.poi == "广场东头" -> "东头有人弹琴，弹得一般，但气氛挺好。"
        nearPlayer && did != null -> "刚才${did.substringAfter("，")}。"
        else -> "你今天来得早，我还没吃完早饭。"
    }
}