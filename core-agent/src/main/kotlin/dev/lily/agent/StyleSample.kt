package dev.lily.agent

import dev.lily.api.ChatMessage

/**
 * 一条「角色自己说过的话」样例。
 *
 * 少样本示例解决的是**语气稳不稳**：向量检索给的是「角色记得什么」，
 * 少样本给的是「角色怎么说」。两件事不能互相替代——
 * 前者靠检索，后者靠示范。
 *
 * 只放**角色自己的**回复，用户说的话只是上下文，不进示例库。
 */
data class StyleSample(
    /** 用户当时说了什么。 */
    val user: String,
    /** 角色当时怎么回的。 */
    val reply: String,
) {
    /** 放进对话里的两条消息。 */
    fun toMessages(): List<ChatMessage> = listOf(
        ChatMessage.user(user),
        ChatMessage.assistant(reply),
    )
}

/**
 * 挑少样本示例的规矩。
 *
 * 挑得不好会适得其反——模型会照着示例学，包括它的缺点。所以：
 * - **要短**：长回复往往是"在讲道理"，不是角色平时的语气；
 * - **要像人**：带工具调用痕迹、拒绝提示、模板话的一律不要；
 * - **要多样**：全是同一类问答，示范出来的语气是偏的；
 * - **要有来回**：一问一答最够，多轮对"语气"的示范反而弱。
 */
object StyleSamplePicker {

    /** 一条回复的合理长度区间（字）。太短没信息，太长是长篇大论。 */
    private const val MIN_REPLY_CHARS = 4
    private const val MAX_REPLY_CHARS = 120

    /** 明显的模板/失败痕迹，这些不能当范例。 */
    private val rejectMarkers = listOf(
        "工具执行失败", "参数错误", "识别失败", "朗读失败",
        "（工具调用）", "TODO", "未找到",
    )

    /** 挑出最像样的一条到 [limit] 条。 */
    fun pick(samples: List<StyleSample>, limit: Int = 4): List<StyleSample> {
        if (samples.isEmpty() || limit <= 0) return emptyList()
        val usable = samples.filter { it.isUsable() }
        if (usable.isEmpty()) return emptyList()

        // 先按长度排序，取中间那段——既不是最短的（信息太少）也不是最长的（长篇）。
        val sorted = usable.sortedBy { it.reply.length }
        val mid = sorted.size / 2
        val window = sorted
            .drop((mid - limit / 2).coerceAtLeast(0))
            .take(limit)

        // 去重：开头一样的一堆，多半是同一句模板换了个说法。
        val distinct = LinkedHashMap<String, StyleSample>()
        for (s in window) {
            val key = s.reply.take(6)
            distinct.putIfAbsent(key, s)
        }
        return distinct.values.toList()
    }

    /** 这条能不能当范例。 */
    fun StyleSample.isUsable(): Boolean {
        if (user.isBlank() || reply.isBlank()) return false
        if (reply.length < MIN_REPLY_CHARS || reply.length > MAX_REPLY_CHARS) return false
        if (rejectMarkers.any { reply.contains(it, ignoreCase = true) }) return false
        return true
    }
}
