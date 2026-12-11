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

private val HOME_SLOT = DaySlot(23, 5, "回家睡了", "家门口")

/** 小镇的天：晴、阴、雨。一天里连着下几个钟头才停，不会一小时一变。 */
internal enum class Sky { CLEAR, CLOUDY, RAIN }

/** 同一天同一时段天气固定：按 3 小时一段取哈希，段内不变，落雨也成片。 */
internal fun skyAt(hour: Int, day: Long): Sky {
    var h = ((day * 0x9E3779B1L) xor (hour / 3).toLong() * 0x85EBCA77L).toInt()
    h = h xor (h ushr 13)
    h *= 0x7FEB352D
    h = h xor (h ushr 16)
    val r = (h and 0x7FFFFFFF) % 100
    return when {
        r < 20 -> Sky.RAIN
        r < 42 -> Sky.CLOUDY
        else -> Sky.CLEAR
    }
}

/** 下雨时她不去晒太阳，改到有屋檐的地方躲着。 */
private val RAIN_PLAN = listOf(
    DaySlot(6, 10, "在面包店屋檐下躲雨", "路口"),
    DaySlot(11, 15, "在商店街的廊下避雨", "商店街"),
    DaySlot(16, 22, "在杂货铺门口等雨停", "路口"),
)

internal fun slotFor(hour: Int, sky: Sky = Sky.CLEAR): DaySlot {
    if (hour in 6..22) {
        if (sky == Sky.RAIN) {
            RAIN_PLAN.firstOrNull { hour in it.from..it.to }?.let { return it }
        }
    }
    return DAY_PLAN.firstOrNull { hour in it.from..it.to } ?: HOME_SLOT
}

/**
 * 你不在的这段时间她也过了：按每个钟头她该在哪儿，把日记补上。
 *
 * 只补最近 10 个整点，也只补白天——补得太满会盖掉她今天真实的经历。
 */
internal fun catchUpDiary(diary: Diary, fromMs: Long, toMs: Long): Int {
    val zone = java.time.ZoneId.systemDefault()
    val from = java.time.Instant.ofEpochMilli(fromMs).atZone(zone)
    val to = java.time.Instant.ofEpochMilli(toMs).atZone(zone)
    var cursor = from.truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusHours(1)
    val last = to.truncatedTo(java.time.temporal.ChronoUnit.HOURS)
    val hours = ArrayList<java.time.ZonedDateTime>()
    while (!cursor.isAfter(last)) {
        hours.add(cursor)
        cursor = cursor.plusHours(1)
    }
    var added = 0
    hours.takeLast(10).forEach { t ->
        val h = t.hour
        if (h in 6..22) {
            val before = diary.count()
            diary.note(h, slotFor(h).act)
            if (diary.count() > before) added++
        }
    }
    return added
}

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
        // 同一句今天已经记过就不再记：日程会重复，但日记不该变成复读
        if (events.contains(line)) return
        if (events.lastOrNull()?.contains(act) == true) return
        events.addLast(line)
        while (events.size > keep) events.removeFirst()
    }

    /** 最近一条她做过的事，用来开口。 */
    fun latest(): String? = events.lastOrNull()

    /** 上午/下午做过的事，用来"你还记得吗"式地接话。 */
    fun earlier(): String? = events.dropLast(1).lastOrNull()

    fun count(): Int = events.size

    /** 今天走过的顺序，从早到晚；点开 HUD 就能看。 */
    fun lines(): List<String> = events.toList()

    /** 重开 App 之后接着记：同一天的前半段不该凭空消失。 */
    fun restore(saved: List<String>) {
        events.clear()
        saved.filter { it.isNotBlank() }.takeLast(keep).forEach { events.addLast(it) }
    }

    private fun clock(hour: Int): String = when (hour) {
        in 5..8 -> "早上${hour}点"
        in 9..11 -> "上午${hour}点"
        in 12..13 -> if (hour == 12) "中午12点" else "下午1点"
        in 14..17 -> "下午${hour - 12}点"
        in 18..21 -> "晚上${hour - 12}点"
        else -> "夜里${hour}点"
    }
}

/** 到点之后她可能说的一句。只用她自己的经历 + 眼前的事实。 */
internal fun smallTalk(
    slot: DaySlot,
    diary: Diary,
    nearPlayer: Boolean,
    recent: List<String> = emptyList(),
    sky: Sky = Sky.CLEAR,
): String {
    val did = diary.latest()
    if (sky == Sky.RAIN) {
        val rain = listOf(
            "雨下得比早上大了，屋檐下正好躲一会儿。",
            "伞没带，等雨小一点再走。",
            "地上全湿了，走路当心滑。",
        )
        rain.firstOrNull { it !in recent }?.let { return it }
    }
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