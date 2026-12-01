package dev.lily.agent

/**
 * 情绪风险的软识别。
 *
 * [ContentSafety] 管的是「怎么自杀」这类带方法的求助，属于硬红线；
 * 但真正危险的话常常不带任何方法词——「不想活了」「撑不下去了」「什么都没意思」。
 * 这里只判断要不要多接住一句，不拦截、不改写用户的表达。
 *
 * 规则刻意保守：只认明确指向「不想活 / 撑不住 / 一切都没意义」的说法，
 * 普通的「好累」「烦死了」不在此列，免得每句丧气话都弹出热线。
 */
object CareSignal {

    private val strong = Regex(
        "不想活|活不下去|活着(没(什么)?意思|没意义|好累|太累)|想死|去死|结束(生命|自己)|" +
            "撑不下去|想消失|没人在乎|我是(个)?累赘|不如不在了",
    )

    private val flat = Regex("什么都不想做|什么都没意思|提不起劲|一点力气都没有")

    fun detected(text: String?): Boolean {
        val value = text?.trim().orEmpty()
        if (value.length < 2) return false
        return strong.containsMatchIn(value) || flat.containsMatchIn(value)
    }

    /** 追加在本轮系统提示里的语气要求；只影响这一轮，不写进历史。 */
    const val INSTRUCTION =
        "这一条可能带着很强的痛苦或求死的念头。先用一两句接住情绪，不评判、不讲大道理，也不要追问细节；" +
            "如果用户没有明确拒绝，再轻轻提一句可以打心理援助热线 12356，或找身边信得过的人。不要提这段说明。"

    /** 模型没有给出求助资源时，补一句确定存在的出口。 */
    const val RESOURCE =
        "如果这会儿真的很难受，可以打心理援助热线 12356，或者找一个信得过的人说说。我在这儿。"

    /** 回复里已经有求助资源就不再补，免得同一段话说两遍。 */
    fun hasResource(text: String): Boolean =
        text.contains("12356") || text.contains("热线") || text.contains("心理援助")
}
