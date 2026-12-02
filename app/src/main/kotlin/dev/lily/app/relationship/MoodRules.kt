package dev.lily.app.relationship

/**
 * 心情的推断与自然缓和。
 *
 * 只做纯计算：存哪、什么时候写，仍由 [Relationship.mood] 和 [dev.lily.app.relationship.RelationshipStore] 决定。
 * 聊天用 [classify] 每轮更新；读的时候用 [effective] 叠一层随时间缓和，不改写历史。
 */
object MoodRules {
    const val ENTHUSIASTIC = "ENTHUSIASTIC"
    const val CALM = "CALM"
    const val LOW = "LOW"
    const val BUSY = "BUSY"
    const val UPSET = "UPSET"
    const val COLD = "COLD"

    /** 生气没人哄，三个小时后自己缓下来。 */
    const val UPSET_DECAY_MS = 3 * 3_600_000L

    /** 冷战十二个小时，气就消了。 */
    const val COLD_DECAY_MS = 12 * 3_600_000L

    /** 冷战超过三个小时，角色会先开口。 */
    const val MAKE_UP_AFTER_MS = 3 * 3_600_000L

    private val apology = listOf("对不起", "抱歉", "我错了", "别生气", "别气", "原谅我", "是我不好", "不该说")
    private val anger = listOf("生气", "生你气", "生你的气", "气死", "讨厌你", "烦你", "别烦我", "滚", "闭嘴", "不想理你", "你走", "受够")
    private val cold = listOf("算了", "随便", "没什么", "不想说", "无所谓", "呵呵", "不用了")
    private val positive = listOf("开心", "高兴", "哈哈", "喜欢", "谢谢", "太好了", "顺利", "不错", "棒", "期待", "好呀", "嘿嘿")
    private val negative = listOf("累", "烦", "难过", "焦虑", "不开心", "压力", "加班", "失眠", "崩溃", "委屈", "没精神", "郁闷")

    /**
     * 一条用户消息会把心情带到哪。
     *
     * 道歉只在真的在生气/冷战时才算和好；普通寒暄不会把心情清成「平静」。
     * 返回 null 表示这条消息不改变心情，别为了「有变化」硬猜。
     */
    fun classify(text: String, currentMood: String, now: Long): Pair<String, String>? {
        val value = text.trim()
        if (value.isEmpty()) return null
        if (apology.any { value.contains(it) }) {
            return if (currentMood == UPSET || currentMood == COLD) CALM to "你道了歉" else null
        }
        if (anger.any { value.contains(it) }) return UPSET to "刚起了争执"
        if (cold.any { value.contains(it) }) return COLD to "语气冷下来了"

        val up = positive.sumOf { word -> value.windowed(word.length).count { it == word } }
        val down = negative.sumOf { word -> value.windowed(word.length).count { it == word } }
        return when {
            up >= 2 && up > down -> ENTHUSIASTIC to "这几句里积极词多一些"
            down >= 2 && down > up -> LOW to "这几句里消极词多一些"
            else -> null
        }
    }

    /** 读心情时叠一层「时间会缓和」；存储里的原值不动。 */
    fun effective(mood: String, moodAt: Long, now: Long): String = when {
        mood == UPSET && moodAt > 0 && now - moodAt >= UPSET_DECAY_MS -> CALM
        mood == COLD && moodAt > 0 && now - moodAt >= COLD_DECAY_MS -> CALM
        else -> mood
    }

    fun label(mood: String): String = when (mood) {
        ENTHUSIASTIC -> "兴致高"
        LOW -> "低落"
        BUSY -> "忙碌"
        UPSET -> "在生气"
        COLD -> "在冷战"
        CALM -> "平静"
        else -> "未知"
    }

    /** 进 prompt 的语气要求；没有特别要求就返回空串。 */
    fun instruction(mood: String): String = when (mood) {
        UPSET -> "你刚和用户起了争执，还在生气：句子短、不撒娇、不要反过来哄自己；除非用户道歉或明显缓和。"
        COLD -> "你们在冷战：只回一两个字，不主动起话题，不问候。"
        LOW -> "你情绪不高：话少一点，别硬撑热闹。"
        else -> ""
    }
}
