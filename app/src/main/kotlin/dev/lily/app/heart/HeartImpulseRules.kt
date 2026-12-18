package dev.lily.app.heart

/**
 * 对话事件 → 瞬时脉冲。
 *
 * 只做语气与关键词的粗分类；它决定的是「这一下心跳被扰动多少」，
 * 不是「永久的 E 要不要写」。E 永远由角色自己判定。
 *
 * 脉冲幅度取文档给的区间，用文本哈希在区间内取一个稳定值：
 * 同一句话反复出现，扰动一致；不同的话有轻微差异。
 */
object HeartImpulseRules {

    private val apology = listOf("对不起", "抱歉", "我错了", "原谅我", "是我不好", "别生气")
    private val praise = listOf(
        "喜欢你", "爱你", "想你", "好可爱", "真可爱", "好厉害", "真厉害",
        "谢谢你", "辛苦你", "抱抱", "亲亲", "你最好了", "好想你",
    )
    private val strong = listOf(
        "滚", "闭嘴", "讨厌你", "烦你", "受够", "分手", "不想理你",
        "崩溃", "难过", "委屈", "失眠", "焦虑",
    )

    /**
     * 一条用户消息带来的脉冲。
     *
     * 返回 null 只用于空文本；普通话题也会给一个很小的扰动，
     * 让「回音在被说话」这件事有一点体温。
     */
    fun classify(text: String): HeartImpulse? {
        val value = text.trim()
        if (value.isEmpty()) return null
        val hash = value.hashCode()

        if (apology.any { value.contains(it) }) {
            return HeartImpulse(HeartImpulseKind.APOLOGY, range(10, 14, hash), halfLife(50, 70, hash))
        }
        if (strong.any { value.contains(it) }) {
            return HeartImpulse(HeartImpulseKind.STRONG, range(10, 16, hash), halfLife(40, 55, hash))
        }
        if (praise.any { value.contains(it) }) {
            return HeartImpulse(HeartImpulseKind.PRAISE, range(10, 14, hash), halfLife(50, 70, hash))
        }
        if (value.contains("你")) {
            return HeartImpulse(HeartImpulseKind.SELF_REFERENCE, range(8, 14, hash), halfLife(50, 70, hash))
        }
        return HeartImpulse(HeartImpulseKind.ORDINARY, range(3, 6, hash), 25.0)
    }

    private fun range(min: Int, max: Int, hash: Int): Double {
        val span = max - min + 1
        val offset = (hash and Int.MAX_VALUE) % span
        return (min + offset).toDouble()
    }

    private fun halfLife(min: Int, max: Int, hash: Int): Double {
        val span = max - min + 1
        val offset = ((hash ushr 7) and Int.MAX_VALUE) % span
        return (min + offset).toDouble()
    }
}
