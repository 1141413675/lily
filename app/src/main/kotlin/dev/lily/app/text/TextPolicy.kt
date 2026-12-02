package dev.lily.app.text

/**
 * 一条回复的文本策略：协议标记、展示文本、朗读文本、能不能念，都从这一份规则里取。
 *
 * 以前同一件事散在三处——解析器各自一套标记正则，出口守卫一套提示词特征，
 * 语音脚本又一套；三份规则一旦对不上，就会出现「气泡是干净的、语音却在念标记」，
 * 或者「一边删掉了、另一边还在认」。现在：
 *
 * - [Markers] 只在这里定义协议标记；
 * - [Leaks] 只在这里定义提示词/技能说明的特征行；
 * - [Speech] 只在这里定义「念出来之前要剔掉什么」；
 * - [display] / [readableDisplay] / [shouldSpeak] 是展示与呈现通道的统一入口。
 *
 * 解析顺序仍由 [ReplyParser] 决定（呈现标记 → 清唱 → 贴表情/彩蛋/表情包 → 出口守卫），
 * 这里只提供规则，不改变顺序。
 */
object TextPolicy {

    /** 模型写在正文里的控制标记。解析、展示、朗读都认同一组。 */
    object Markers {

        /** 「看情况」的 `[语音]` / `[文字]`，只在开头。 */
        val VOICE_TAG = Regex("""^\s*\[(语音|voice)]\s*""", RegexOption.IGNORE_CASE)
        val TEXT_TAG = Regex("""^\s*\[(文字|text)]\s*""", RegexOption.IGNORE_CASE)

        val REACT = Regex("""\[\[\s*react\s*[:：]\s*([^\]\s]{1,8})\s*]]""", RegexOption.IGNORE_CASE)
        val EFFECT = Regex("""\[\[\s*effect\s*[:：]\s*([a-zA-Z]{3,16})\s*]]""", RegexOption.IGNORE_CASE)
        val STICKER = Regex("""\[\[\s*sticker\s*[:：]\s*([A-Za-z0-9_-]{1,40})\s*]]""", RegexOption.IGNORE_CASE)
        val SONG = Regex("""^\s*\[\[sing:([^\]\r\n]+?)]]\s*([\s\S]+)$""")

        /** 面板里能贴的六个表情；模型写别的表情时只去掉标记，不贴。 */
        val REACTIONS = listOf("❤️", "😂", "🥺", "😮", "😢", "👍")

        /** 残留的完整标记：解析漏掉的、或从别的通道带过来的。 */
        private val LEFTOVER = Regex(
            """\[\[\s*(?:sing|react|effect|sticker)\s*[:：][^\]\r\n]*]]""",
            RegexOption.IGNORE_CASE,
        )

        /** 呈现标签与富文本标签不该出现在气泡里，也不该被念出来。 */
        private val PRESENTATION = Regex("""\[(?:语音|文字|voice|text|laughter)]""", RegexOption.IGNORE_CASE)

        /** 去掉所有残留标记；正文其余部分原样保留。 */
        fun strip(raw: String): String = PRESENTATION.replace(LEFTOVER.replace(raw, ""), "")
    }

    /**
     * 系统提示词、技能说明漏进正文时的特征行。
     *
     * 只认固定片段，正常聊天不会命中；展示与朗读共用这一份，避免
     * 「界面已经删掉、语音却还在念」。
     */
    object Leaks {

        private val PHRASES = listOf(
            "你叫「",
            "少用书面连接词",
            "每次都必须写标记",
            "客户端会去掉标记",
            "replyMode",
            "system prompt",
            "phone_task 的 skill 参数",
        )

        /** 标题行整行丢弃。 */
        private val HEADING = Regex("""^\s*#{1,6}\s""")

        fun isLeak(line: String): Boolean {
            val text = line.trim()
            return text.isEmpty() || HEADING.containsMatchIn(text) || PHRASES.any { it in text }
        }

        /** 丢掉泄漏行与标题行；其余按原顺序保留。 */
        fun drop(raw: String): String = raw.lineSequence().filterNot(::isLeak).joinToString("\n")
    }

    /**
     * 朗读前的文本处理：剔除不该念出来的内容（标记、括号旁白、动作描写、Markdown、列表符号、
     * emoji、链接、表演说明），再切短句。气泡里仍然显示原文，这里只服务语音。
     *
     * 顺序很重要：先剔除再分句，避免把半句括号切开后留下残句。
     */
    object Speech {

        /** 一条回复最多合成几句；再多就截断，避免一长段解释被逐句念完。 */
        const val MAX_SENTENCES = 12

        /** 单句最长字数；超出的按逗号再切，保证第一句尽快出声。 */
        private const val MAX_SENTENCE_CHARS = 42

        private val URL = Regex("""(?i)\b(?:https?://|www\.)\S+""")
        private val IMAGE = Regex("""!\[[^\]]*]\([^)]*\)""")
        private val LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
        private val HTML = Regex("""<[^>\n]{1,40}>""")
        private val FENCE = Regex("""(?m)^\s*```.*$""")

        /** 整段括号/旁白：中文圆括号、英文圆括号、方头括号、直角方括号。 */
        private val BRACKETED = Regex("""（[^（）]*）|\([^()]*\)|【[^【】]*】|［[^［］]*］|\[[^\[\]]*]""")

        /** 用 * 或 ** 包起来的动作描写，如 *伸懒腰*、**叹气**。 */
        private val ACTION = Regex("""\*{1,2}[^*\n]+\*{1,2}""")

        private val QUOTE = Regex("""(?m)^\s*>\s?""")
        private val LIST = Regex("""(?m)^\s{0,3}(?:[-*+•·]|\d{1,2}[.、)])\s+""")
        private val RULE = Regex("""(?m)^\s*(?:[-*_]\s*){3,}$""")
        private val CODE = Regex("""`{1,3}[^`]*`{1,3}""")
        private val EMPHASIS = Regex("""\*\*|__|~~|\*""")

        /** 自指词所在的那一句整句不念：角色是来说话的，不是来解释自己怎么说话的。 */
        private val SELF_REF = listOf("播音腔", "表演指令", "语气指令", "系统提示", "prompt")

        /**
         * 表演说明式的措辞（「语速稍慢」「声音轻一点」）也不能念出来：情绪交给表演指令，
         * 语速交给 `speed` 参数，正文里不该出现这些可被朗读的备注。命中就整句丢掉。
         */
        private val DIRECTION = Regex(
            """语速|放慢语速|声音(?:放轻|轻一?点|轻些|小一?点)|音量(?:放低|小一?点|低一?点)|压低声音|提高音量|咬字|朗读时|念得(?:慢|快)""",
        )

        private val EMOJI = Regex(
            "[" +
                "\\x{2600}-\\x{27BF}" + // ☀…➿
                "\\x{2B00}-\\x{2BFF}" +
                "\\x{FE0F}\\x{200D}\\x{20E3}" +
                "\\x{1F000}-\\x{1FAFF}" +
                "]",
        )

        private val SPACE = Regex("""[ \t\u00A0\u3000]+""")
        private val EMPTY_LINES = Regex("""\n{3,}""")
        private val SENTENCE_END = Regex("""(?<=[。！？!?；;…\n])""")

        /** 剔除不该念的内容，剩下的才是可朗读文本；空串表示整条都不该念。 */
        fun clean(raw: String): String {
            var text = raw.replace("\r\n", "\n")
            // 协议标记与提示词特征行先按行处理，之后才剥 Markdown——否则标题前缀没了就认不出。
            text = Markers.strip(text)
            text = FENCE.replace(text, "")
            text = Leaks.drop(text)
            text = IMAGE.replace(text, "")
            text = LINK.replace(text, "$1")
            text = URL.replace(text, "")
            text = HTML.replace(text, "")
            text = ACTION.replace(text, "")
            text = BRACKETED.replace(text, "")
            text = CODE.replace(text, "")
            text = QUOTE.replace(text, "")
            text = LIST.replace(text, "")
            text = RULE.replace(text, "")
            text = EMPHASIS.replace(text, "")
            // 按句去掉自指句和表演说明，再做标点分句；顺序保证不会留下半句。
            text = withoutSelfReference(text)
            text = withoutDirection(text)
            text = EMOJI.replace(text, "")
            text = text.replace("&nbsp;", " ").replace("&amp;", "&")
            text = SPACE.replace(text, " ")
            text = text.replace(Regex("""\s+([，。！？；：、,.!?;:])"""), "$1")
            text = EMPTY_LINES.replace(text, "\n\n")
            return text.trim()
        }

        /** 剔除后还有没有能念的字；只剩标点、空白、符号时返回 false。 */
        fun readable(raw: String): Boolean = clean(raw).any { it.isLetterOrDigit() }

        /** 把清理后的文本切成短句；过短的碎片并到相邻句，过长的一句按逗号再切。 */
        fun sentences(cleaned: String): List<String> {
            val text = cleaned.trim()
            if (text.isEmpty()) return emptyList()
            val parts = SENTENCE_END.split(text)
                .flatMap { splitLong(it.trim()) }
                .filter { part -> part.any { it.isLetterOrDigit() } }
            val merged = mutableListOf<String>()
            for (part in parts) {
                val last = merged.lastOrNull()
                // 「嗯。」这类一两字的短句跟着下一句走，避免每句都单独发一次请求。
                if (last != null && last.length < 5) {
                    merged[merged.lastIndex] = last + part
                } else {
                    merged += part
                }
            }
            return merged.map { it.trim() }.filter { it.isNotEmpty() }.take(MAX_SENTENCES)
        }

        /**
         * 逐字符扫句子，命中自指词就整句丢掉；标点、省略号、换行原样保留。
         * 不用正则切句，避免「……」被切丢一半。
         */
        fun withoutSelfReference(text: String): String =
            withoutSentences(text) { sentence -> SELF_REF.none { it in sentence.lowercase() } }

        /** 同 [withoutSelfReference]，把「语速稍慢」这类表演说明所在的句子整句丢掉。 */
        fun withoutDirection(text: String): String =
            withoutSentences(text) { sentence -> !DIRECTION.containsMatchIn(sentence) }

        /** 正文里残留的表演说明措辞；出口校验用来记日志，正常应当为 null。 */
        fun directionLeak(text: String): String? = DIRECTION.find(text)?.value

        /**
         * 粗略的朗读时长预估（毫秒）：中文口语约每秒 4 字，再按 `speed` 缩放。
         * 只用于发现「明显超出正文长度」的异常音频（模型把指令也念了），不参与播放。
         */
        fun expectedSpeechMs(chars: Int, speed: Float): Long {
            val rate = 4f * speed.coerceIn(0.25f, 4f)
            return (chars / rate * 1000).toLong().coerceAtLeast(300L)
        }

        private inline fun withoutSentences(text: String, keep: (String) -> Boolean): String {
            val kept = StringBuilder()
            val sentence = StringBuilder()
            for (ch in text) {
                sentence.append(ch)
                if (ch in "。！？!?…\n") {
                    if (keep(sentence.toString())) kept.append(sentence)
                    sentence.clear()
                }
            }
            if (sentence.isNotEmpty() && keep(sentence.toString())) kept.append(sentence)
            return kept.toString()
        }

        /**
         * 一条回复只挑一个表演指令，放在 `<|endofprompt|>` 前面；逐句换语气会听起来精神分裂。
         * 指令会被原样送进合成接口，所以只写短的行为描述，不写语速/音量这类可被朗读的说明
         * （语速由 `VoiceSettings.speed` 控制）。顺序：笑意 > 低落 > 温柔 > 轻松随口。
         */
        fun performance(raw: String): String {
            val text = clean(raw)
            return when {
                SMILE.any { it in text } -> "语气带一点笑意。"
                LOW.any { it in text } -> "语气低落。"
                GENTLE.any { it in text } -> "语气温柔。"
                else -> "语气轻松自然。"
            }
        }

        /**
         * 明显在笑、自嘲时才允许用一次 `[laughter]` 富文本标签（硅基 CosyVoice2 文档示例支持）。
         * 只给第一句加，一条回复最多一个；不满足条件就完全不写进请求。
         */
        fun laughter(raw: String): Boolean =
            raw.contains("哈哈") || raw.contains("笑死") || raw.contains("笑出声") || raw.contains("自嘲")

        /** 长句在逗号处切开；仍超长的按字数硬切，保证每次请求都短。 */
        private fun splitLong(sentence: String): List<String> {
            if (sentence.length <= MAX_SENTENCE_CHARS) return listOf(sentence)
            val out = mutableListOf<String>()
            var rest = sentence
            while (rest.length > MAX_SENTENCE_CHARS) {
                val window = rest.take(MAX_SENTENCE_CHARS)
                val cut = window.lastIndexOfAny(charArrayOf('，', ',', '、', '：', ':'))
                val at = if (cut >= 8) cut + 1 else MAX_SENTENCE_CHARS
                out += rest.take(at)
                rest = rest.drop(at)
            }
            if (rest.isNotBlank()) out += rest
            return out
        }

        private val SMILE = listOf("哈", "嘿", "嘻", "笑", "开心", "可爱", "好玩", "喜欢", "呀～", "嘿嘿")
        private val LOW = listOf("难过", "委屈", "累", "失望", "孤单", "想哭", "不开心", "难受", "算了")
        private val GENTLE = listOf("抱", "睡", "晚安", "乖", "别怕", "心疼", "慢慢", "没关系", "在呢")
    }

    /**
     * 展示文本：去掉残留协议标记与泄漏行，再按句丢掉自指句。
     * 气泡、记忆、群聊都用它，展示与朗读不会各删各的。
     */
    fun display(raw: String): String {
        val stripped = Leaks.drop(Markers.strip(raw))
        return Speech.withoutSelfReference(stripped).trim()
    }

    /** 展示文本里还有没有可读内容；只剩标记时返回 false。 */
    fun readableDisplay(raw: String): Boolean = display(raw).any { it.isLetterOrDigit() }

    /**
     * 模型没写呈现标记时的兜底：一两句、没有列表/解释结构的短话才读出来。
     * 真正「讲事」的内容宁可显示文字，也不要在气泡里念一长段。
     * 入参应是已清理的 [Speech] 文本。
     */
    fun shouldSpeak(cleaned: String): Boolean {
        val t = cleaned.trim()
        if (t.isEmpty() || t.lines().size > 2) return false
        if (t.length > 32) return false
        if (t.contains("：") || t.contains(":") || t.startsWith("- ") || t.contains("\n- ")) return false
        if (Regex("""(?m)^\s*\d+[.、]""").containsMatchIn(t)) return false
        return true
    }
}
