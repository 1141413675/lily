package dev.lily.device

/**
 * 一首歌的候选结果。
 *
 * @param title 歌名
 * @param artist 歌手
 * @param album 专辑，可空
 * @param previewUrl 可播放的音频直链，空表示这台设备上播不了
 * @param artworkUrl 封面图，可空
 * @param durationMillis 时长，0 表示未知
 * @param linkUrl 音乐服务的页面链接，可空。用户点开就能在 App 里听完整版。
 */
data class SongCandidate(
    val title: String,
    val artist: String,
    val album: String = "",
    val previewUrl: String = "",
    val artworkUrl: String = "",
    val durationMillis: Long = 0L,
    val linkUrl: String = "",
)

/**
 * 挑歌的规则。
 *
 * 搜回来的候选有十几首，用户只说了个大概——「放周杰伦的稻香」可能匹配到
 * 各种翻唱、Live 版、伴奏。得有个稳定的规则挑最像的那一首，不然角色每次
 * 点的歌都不一样。
 */
object SongPicker {

    /** 候选少于这个数就说明没搜到像样的歌。 */
    const val MIN_CANDIDATES = 1

    /**
     * 归一化：转简体、去空白、统一大小写、去掉括号里的补充说明（Live 版 / Remaster 等）。
     *
     * 「稻香 (Live)」和「稻香」应该算同一首——不然用户说「稻香」，
     * 带 Live 的版本会因为多几个字反而得分更低。
     *
     * 繁体也要转简体：iTunes 台湾区返回的是「告白氣球」，用户说的是
     * 「告白气球」，不转就永远对不上。
     */
    fun normalize(text: String): String {
        var s = TraditionalSimplified.toSimplified(text.trim().lowercase())
        // 去掉括号内容
        val noBracket = buildString {
            var depth = 0
            for (ch in s) {
                when (ch) {
                    '(', '（', '[', '【' -> depth++
                    ')', '）', ']', '】' -> { if (depth > 0) depth-- }
                    else -> if (depth == 0) append(ch)
                }
            }
        }
        s = noBracket
        // 去掉常见的版本标注：可能是 "- Live" 或 " Live" 或 "（Live）" 里的内容
        var changed = true
        while (changed) {
            changed = false
            for (suffix in SUFFIXES) {
                if (s.endsWith(suffix)) {
                    s = s.dropLast(suffix.length).trim().trim('-', '–', '—', '·', ',').trim()
                    changed = true
                }
            }
        }
        // 空白统一成单空格
        return s.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
    }

    /** 这些词是版本标注，不影响"是不是同一首歌"。 */
    private val SUFFIXES = listOf(
        " live", " remix", " remaster", " remastered", " version", " ver.",
        " explicit", " mono", " stereo", " bonus", " edit",
    )

    /**
     * 给一个候选打分：越高越像用户要的那首。
     *
     * **只看像不像**，不掺"能不能播"这类排序因素——那些是并列时的
     * 决胜项，不是匹配度。掺在一起的话，一首完全不像的歌也能靠
     * "可播 +5"拿到分数，被误选。
     *
     * 看重的顺序：歌名完全匹配 > 歌名包含 > 歌手匹配 > 别的。
     * 歌手写在标题里的（很多老歌这样）也算命中。
     *
     * @return 0 表示不像，不该被选
     */
    fun score(query: String, candidate: SongCandidate): Int {
        val q = normalize(query)
        val title = normalize(candidate.title)
        val artist = normalize(candidate.artist)
        if (q.isEmpty() || title.isEmpty()) return 0
        return splits(q).maxOf { (titlePart, artistPart) ->
            titleScore(titlePart, artistPart, title, artist)
        }
    }

    /**
     * 把用户的说法拆成「歌名 + 歌手」的几种可能。
     *
     * 「稻香 周杰伦」通常是歌名+歌手，但「Hotel California」是一整首歌名——
     * 英文歌名带空格是常事，不能想当然按空格切。所以每种切法都试一遍，取最高分。
     */
    private fun splits(normalizedQuery: String): List<Pair<String, String>> {
        val words = normalizedQuery.split(" ").filter { it.isNotEmpty() }
        if (words.size <= 1) return listOf(normalizedQuery to "")
        val out = ArrayList<Pair<String, String>>(words.size)
        // 整句都当歌名
        out += normalizedQuery to ""
        // 逐个切分点：前面当歌名，后面当歌手
        for (i in 1 until words.size) {
            out += words.take(i).joinToString(" ") to words.drop(i).joinToString(" ")
        }
        return out
    }

    /** 已知切分时，这首歌有多像。 */
    private fun titleScore(
        queryTitle: String,
        queryArtist: String,
        title: String,
        artist: String,
    ): Int {
        var score = 0
        if (queryTitle == title) score += 100
        else if (queryTitle.isNotEmpty() && (title.contains(queryTitle) || queryTitle.contains(title))) score += 60

        // 歌名里带着歌手
        if (artist.isNotEmpty() && title.contains(artist)) score += 25
        if (queryArtist.isNotEmpty()) {
            if (artist == queryArtist) score += 70
            else if (artist.isNotEmpty() && (artist.contains(queryArtist) || queryArtist.contains(artist))) score += 40
        } else if (queryTitle.split(" ").size == 1) {
            // 只说了歌名，没说歌手——那歌手信息就当加分项
            if (artist.isNotEmpty() && title.contains(artist)) score += 10
        }

        return score
    }

    /**
     * 从候选里挑一首。
     *
     * 没有候选、或所有候选得分都是 0（都不像），返回 null——宁可说"没搜到"，
     * 也不要随便放一首不相干的。
     */
    fun pick(query: String, candidates: List<SongCandidate>): SongCandidate? {
        if (candidates.isEmpty()) return null
        val scored = candidates
            .mapIndexed { index, candidate -> Triple(candidate, score(query, candidate), index) }
            .filter { it.second > 0 }
        if (scored.isEmpty()) return null
        // 同分时的顺序：
        // 1. 标题一字不差——「Hotel California」不该选成「Hotel California (Live On MTV, 1994)」
        // 2. **能播**——不能播的选它也没意义。
        // 3. **原始位次**——搜索接口已经按相关性排好序了，第 0 位是正片、
        //    后面是翻唱和 Live 版。同分就该听接口的判断，别自己瞎排。
        // 4. 时长已知
        val best = scored.maxWithOrNull(
            compareBy<Triple<SongCandidate, Int, Int>> { it.second }
                .thenBy { if (isExactTitle(query, it.first)) 1 else 0 }
                .thenBy { if (it.first.previewUrl.isNotEmpty()) 1 else 0 }
                .thenBy { -it.third }
                .thenBy { it.first.durationMillis }
        )
        return best?.first
    }

    /**
     * 歌名和用户说的**一字不差**吗（不算版本后缀）。
     *
     * 「Yellow」和「Yellow (Live In Buenos Aires)」在 [score] 看来同分，
     * 但用户要的大概率是正片。
     */
    private fun isExactTitle(query: String, candidate: SongCandidate): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return false
        // 和原始标题比——原始标题没被去掉括号里的后缀。
        val rawTitle = TraditionalSimplified.toSimplified(candidate.title.trim().lowercase())
        return splits(q).any { (titlePart, _) -> titlePart == rawTitle }
    }

    /**
     * 候选列表的说明文字：给用户看的备选。
     */
    fun describe(candidates: List<SongCandidate>, limit: Int = 5): String {
        if (candidates.isEmpty()) return "没有搜到"
        return candidates.take(limit).joinToString("；") {
            if (it.artist.isBlank()) it.title else "${it.title}（${it.artist}）"
        }
    }

    /**
     * 候选列表的说明文字，**带链接**。
     *
     * 真人聊天里分享音乐，发的是链接。用户点开能在音乐 App 里听完整版——
     * 比只报个歌名有用。
     */
    fun describeWithLinks(candidates: List<SongCandidate>, limit: Int = 3): String {
        if (candidates.isEmpty()) return "没有搜到"
        return candidates.take(limit).joinToString("\n") {
            val name = if (it.artist.isBlank()) it.title else "${it.title}（${it.artist}）"
            if (it.linkUrl.isBlank()) name else "$name $it.linkUrl"
        }
    }
}
