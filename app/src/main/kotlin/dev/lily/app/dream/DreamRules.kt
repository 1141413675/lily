package dev.lily.app.dream

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * 做梦时「哪些东西不许从这里流出去」的规则。
 *
 * 梦里产出的只该是**回音自己**的事。他的工作、地点、作息、喜好、承诺、忌讳
 * 各有专门的人看着（人物档案、关系档案），从这里再开一页就是第三本账——
 * 改了一边另一边还是旧的，出问题还说不清哪处记错。
 *
 * 单独拎出来是因为这条规则的全部正确性都在边界上，而边界被模型绕过好几次：
 * 先是换个目录（`people/me/工作`），再是换个名字（`user/info`），
 * 最后是挂着正确的目录、内容原样搬（`role/` 下面写他的四条）。
 * 所以现在三道一起上：白名单目录、内容判重、规则是不是待办。
 */
internal object DreamRules {

    /** 他本人的档案：归「关于他」（PersonFacts）独占。只用来判重，不判落点。 */
    const val HIS_ARCHIVE = "people/me"

    /**
     * 「我们之间」：一起经历过的、他还没说完的。
     *
     * 同样是他的事，同样已经有专门的入口（关系页），夜里再抄一份也是两本账。
     * 真机上 `events/user_childhood_promise` 就是这么绕进来的——目录对了，
     * 内容却是这段话题加那段经历，一个字不差。
     */
    const val BONDS = "relationship/profile"

    /**
     * 这页是不是记的回音**自己**。
     *
     * 白名单，不是黑名单。模型的想象力在路径命名上很足，`user/info` 就是这么冒出来的，
     * 拦一个它换一个；反过来只放行 `role/`、`events/` 这两处回音自己那边的，
     * 它想往别处写自然就写不进去。
     */
    fun isAboutHer(permalink: String): Boolean {
        val path = permalink.trim().lowercase()
        return path.startsWith("role/") || path.startsWith("events/")
    }

    /**
     * 挑出真的能对上号的证据。
     *
     * 规则是从记忆里归纳出来的，每条得说得清依据。但模型会编：
     * 真机上跑出来的 evidence 是 `2024-XX-XX（对话日期）`——既不是合法日期，
     * 也不是任何一页记忆，纯粹为了让格式看起来对。
     * 这种证据留着比删了危险：以后想问「这条规则凭什么」的时候，看到的是一个假出处。
     *
     * 两种算数：真存在的记忆页，或者最近 [withinDays] 天里的一个真实日期。
     * 判全部对不上就不落这条规则——没依据的规则，宁可少一条。
     */
    fun realEvidence(
        evidence: List<String>,
        today: LocalDate,
        exists: (String) -> Boolean,
        withinDays: Long = EVIDENCE_DAYS,
    ): List<String> = evidence.mapNotNull { raw ->
        val text = raw.trim()
        if (text.isEmpty()) return@mapNotNull null
        if (exists(text)) return@mapNotNull text
        val date = runCatching { LocalDate.parse(text.take(10)) }.getOrNull()
            ?: return@mapNotNull null
        val age = ChronoUnit.DAYS.between(date, today)
        // 未来的日期也是编的；太旧的也不可能是这几天的对话。
        if (age < 0 || age > withinDays) null else text
    }.distinct()

    /** 证据得落在最近两个月里：梦读的是最近一天的对话。 */
    const val EVIDENCE_DAYS = 60L

    /**
     * 这条「规则」其实是一个待办。
     *
     * 规则管的是**怎么对他**——怎么称呼、哪些话别碰、什么语气。
     * 「记得提醒用户讲童年的事」「下周一前可询问体检准备情况」「称呼用户时可提及相关约定」
     * 这些不是规则，是**这周该说的一句话**，说完就过期了。写进规则会被一直念下去。
     *
     * 判法：出现「提醒／询问／可提及」这类要去做事的词，且对象是他，就不是规则。
     * 带否定的放行——「别主动问他前公司的事」也是这个句式，但那是边界，正是规则该有的样子。
     */
    fun looksLikeTodo(statement: String): Boolean {
        val text = statement.filterNot { it.isWhitespace() }
        if (NEGATIONS.any { it in text }) return false
        if (ACTIONS.none { it in text }) return false
        return TARGETS.any { it in text }
    }

    private val ACTIONS = listOf("提醒", "询问", "问起", "过问", "提及", "提起", "说起", "问问", "确认一下")
    private val TARGETS = listOf("用户", "他")
    private val NEGATIONS = listOf("别", "不要", "不必", "避免", "不准", "不要主动")

    /**
     * 一段内容是不是在说他本人是什么情况——那句归「关于他」，不归这里。
     *
     * 这是 [isHisArchive] 的补丁，两件事靠它兜住：
     * 1. `rules/work_place`「用户工作地点为贵阳」：permalink 一点问题没有，
     *    内容却跟他档案里的「在贵阳做 GEO 运营」是同一件事。
     * 2. 换个路径重抄一遍——真机上模型写过 `user/info`，把工作、体检、作息、
     *    童年的事四条原样搬了过去，绕开了「只认 people/me」那道。**看内容，不看路径。**
     *
     * 判法是「重叠系数」：交集 ÷ 较短那条的长度。
     * 不用 Jaccard 是因为长句套短句时会掉到 0.28 以下——
     * 「用户工作地点为贵阳」和「在贵阳做 GEO 运营」这种一眼就是同一件事的，得判得出来。
     */
    fun restatesFact(statement: String, facts: List<String>): Boolean {
        val said = keys(statement)
        if (said.isEmpty()) return false
        return facts.any { fact ->
            val known = keys(fact)
            if (known.isEmpty()) return false
            val shared = said.count { it in known }
            shared.toDouble() / minOf(said.size, known.size) >= SAME_ENOUGH
        }
    }

    /** 短句用这个比会全撞上，所以四个字以下一律不判重。 */
    private fun keys(text: String): Set<Char> {
        val cleaned = text.filterNot { it.isWhitespace() || it in PUNCT }
        if (cleaned.length < MIN_CHARS) return emptySet()
        return cleaned.lowercase().toSet()
    }

    private val PUNCT = charArrayOf(
        '，', '。', '、', '；', '：', '！', '？', ',', '.', ';', ':', '!', '?',
        '“', '”', '"', '‘', '’', '\'', '（', '）', '(', ')',
    )

    const val MIN_CHARS = 4

    /**
     * 重叠到这个比例就算说的是同一件事。
     *
     * 0.5 是量的：他档案里那四条（工作／体检／作息／童年的事）跟真机跑出来的
     * `user/info` 四条分别落在 0.89、0.63、0.75、0.5；而「叫他阿安」「夜里别催他睡」
     * 跟这四条一个字都不搭。再低就开始误伤，再高就漏掉「下周一前可询问体检」这种。
     */
    const val SAME_ENOUGH = 0.5
}