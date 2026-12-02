package dev.lily.app.text

/** 清唱：模型用 `[[sing:情绪]]` 带的歌词与情绪。 */
data class SongReply(val lyrics: String, val emotion: String)

/**
 * 一段回复解析出来的全部通道字段。
 *
 * 解析只做一次，之后每个通道各取所需：
 * - [display] 给聊天气泡与记忆；
 * - [speech] 给语音合成；
 * - [presentation]、[reaction]、[effect]、[stickerId]、[song] 分别是呈现方式、贴表情、
 *   彩蛋、表情包和清唱。
 *
 * 这样语音层不再需要自己拿正文重新解析一遍标记，也不会因为出口守卫删掉标记而丢掉清唱等字段。
 */
data class ReplyParts(
    /** 展示文本：去掉全部协议标记，并经出口守卫；气泡与记忆都用它。 */
    val display: String = "",
    /** 朗读文本：在展示文本基础上再剔掉旁白、Markdown、表情等，只服务语音。 */
    val speech: String = "",
    /** 呈现方式：true 语音、false 文字、null 模型没写。 */
    val presentation: Boolean? = null,
    /** 贴在用户消息上的表情；白名单之外的不贴。 */
    val reaction: String? = null,
    /** 聊天彩蛋。 */
    val effect: ChatEffect? = null,
    /** 表情库里的表情包 id。 */
    val stickerId: String? = null,
    /** 清唱：歌词与情绪；不唱时为 null。 */
    val song: SongReply? = null,
)

/**
 * 回复协议的唯一解析器。
 *
 * 私聊、语音、群聊都只调用 [parse] 一次，然后各取 [ReplyParts] 的字段；
 * 标记长什么样、展示与朗读各剔掉什么，全部来自 [TextPolicy]，这里只管顺序。
 */
object ReplyParser {

    private val DOUBLE_SPACE = Regex("""[ \t]{2,}""")

    /** 面板里能贴的六个表情；模型写别的表情时只去掉标记，不贴。 */
    val REACTIONS = TextPolicy.Markers.REACTIONS

    /**
     * 解析一次，返回所有通道的字段。
     *
     * 顺序固定：先剥呈现标记，再取清唱，再剥另外三种标记，最后才过出口守卫。
     * 清唱必须先于守卫：守卫会把 `[[sing:…]]` 从展示文本里删掉，
     * 先守卫再取清唱的话，这条分支永远匹配不到。
     */
    fun parse(raw: String): ReplyParts {
        val (withoutPresentation, presentation) = parsePresentation(raw)
        // 清唱先于守卫：守卫会删掉 sing 标记，歌词必须在那之前拿到。
        val (withoutSong, song) = parseSong(withoutPresentation)
        val (withoutReact, reaction) = parseReaction(withoutSong)
        val (withoutEffect, effect) = parseEffect(withoutReact)
        val (withoutSticker, stickerId) = parseSticker(withoutEffect)
        // 守卫只作用于展示文本；语音/彩蛋/表情/表情包字段已经单独取出，不受影响。
        val display = TextPolicy.display(withoutSticker)
        return ReplyParts(
            display = display,
            speech = TextPolicy.Speech.clean(song?.lyrics ?: display),
            presentation = presentation,
            reaction = reaction,
            effect = effect,
            stickerId = stickerId,
            song = song,
        )
    }

    /** 「看情况」的 `[语音]` / `[文字]` 标记只在开头，去掉后返回呈现方式。 */
    private fun parsePresentation(raw: String): Pair<String, Boolean?> {
        val head = raw.trimStart()
        if (TextPolicy.Markers.VOICE_TAG.containsMatchIn(head)) {
            return head.replaceFirst(TextPolicy.Markers.VOICE_TAG, "").trimStart() to true
        }
        if (TextPolicy.Markers.TEXT_TAG.containsMatchIn(head)) {
            return head.replaceFirst(TextPolicy.Markers.TEXT_TAG, "").trimStart() to false
        }
        return raw to null
    }

    /** `[[sing:情绪]]` + 歌词；标记那一行去掉，歌词作为展示文本留下。 */
    private fun parseSong(raw: String): Pair<String, SongReply?> {
        val match = TextPolicy.Markers.SONG.matchEntire(raw.trimStart()) ?: return raw to null
        val emotion = match.groupValues[1].trim()
        val lyrics = match.groupValues[2].trim()
        if (emotion.isEmpty() || emotion.length > 24 || lyrics.isEmpty()) return raw to null
        return lyrics to SongReply(lyrics, emotion)
    }

    private fun parseReaction(raw: String): Pair<String, String?> {
        val matches = TextPolicy.Markers.REACT.findAll(raw).toList()
        if (matches.isEmpty()) return raw to null
        val emoji = matches.mapNotNull { it.groupValues[1].trim().takeIf { e -> e in REACTIONS } }.lastOrNull()
        return without(raw, matches) to emoji
    }

    private fun parseEffect(raw: String): Pair<String, ChatEffect?> {
        val matches = TextPolicy.Markers.EFFECT.findAll(raw).toList()
        if (matches.isEmpty()) return raw to null
        val hit = matches.mapNotNull { ChatEffects.fromMarker(it.groupValues[1]) }.lastOrNull()
        return without(raw, matches) to hit
    }

    private fun parseSticker(raw: String): Pair<String, String?> {
        val matches = TextPolicy.Markers.STICKER.findAll(raw).toList()
        if (matches.isEmpty()) return raw to null
        val id = matches.lastOrNull()?.groupValues?.get(1)?.trim()
        return without(raw, matches) to id
    }

    /** 去掉命中标记，再收一下多余空白。 */
    private fun without(raw: String, matches: List<MatchResult>): String {
        var clean = raw
        matches.asReversed().forEach { clean = clean.removeRange(it.range) }
        return clean.replace(DOUBLE_SPACE, " ").trim()
    }
}
