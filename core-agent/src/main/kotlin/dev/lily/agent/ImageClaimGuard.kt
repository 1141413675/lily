package dev.lily.agent

/**
 * 区分「角色决定不发」与「伪造已经发送的事实」。
 *
 * 是否发图可以由模型按人设决定；但「已经发了」只能由真实的 send_image 成功回执证明。
 * 这里只拦截完成态，不拦截「等会儿发」「现在不想发」「你想看吗」「发不了」等态度或能力说明。
 */
object ImageClaimGuard {

    private val SENT_CLAIM = Regex(
        "(已经|刚|刚刚|这就|早就|都|已)?(发|拍|生成|做好|准备好|传)" +
            "(了|完|好|出|过去|上来|过来)" +
            "|" +
            "(图片|照片|图|自拍|腹肌照|成品图)(已经|刚|刚刚|就在|在下面|在上面|如下|发你|给你)" +
            "|" +
            "图(发|放|贴|传)(在|到|给你|下面|上面)了?" +
            "|" +
            "发(给你|你|出去|上来)了" +
            "|" +
            "拍好啦|拍好了|照片如下|图片如下|图如下",
    )

    private val NEGATED = Regex(
        "(没|没有|没能|没法|无法|不能|不会|尚未|还没|未)" +
            "[^。！？\\n]{0,10}" +
            "(发|拍|生成|传|准备好|完成)",
    )

    private val IMAGE_TOPIC = Regex(
        "图片|照片|自拍|腹肌|合照|成品图|发张图|发张照|拍一张|拍张|画一张|生成一张|看看你现在",
    )

    /** 当前用户或最近几轮是否在说图片；避免把“刚拍完戏”误判成发图。 */
    fun imageRequested(text: String): Boolean = IMAGE_TOPIC.containsMatchIn(text.replace(" ", ""))

    /** 这段话是否在陈述「图片已经生成/发出」；否定句和将来时不算。 */
    fun claimsSent(text: String, imageTopic: Boolean = true): Boolean {
        val normalized = text.replace(" ", "")
        if (normalized.isBlank()) return false
        return normalized.lineSequence().any { line ->
            if (!imageTopic && !IMAGE_TOPIC.containsMatchIn(line)) return@any false
            val withoutNegations = NEGATED.replace(line, "")
            SENT_CLAIM.containsMatchIn(withoutNegations) &&
                // 「等我拍好发给你」「拍好就发」是承诺，不是完成态。
                !containsFuturePromise(withoutNegations)
        }
    }

    /**
     * 没有成功回执时，把完成态句子替换成真实失败说明；其余符合人设的借口原样保留。
     * 整段都是伪造事实时直接给统一说明，避免残留「拍好啦」这类句子。
     */
    fun rewriteUnsentClaim(text: String, failure: String?, imageTopic: Boolean = true): String {
        if (!claimsSent(text, imageTopic)) return text
        val honest = failure?.trim()?.takeIf { it.isNotEmpty() }
            ?: "这张图这次没发出去。"
        val kept = text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { line ->
                // 同一行里可能是「拍好啦。现在不想给你看。」，按句去掉假事实，保留后半句。
                line.split(Regex("(?<=[。！？!?])"))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !claimsSent(it, imageTopic) }
                    .joinToString("")
            }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
        return if (kept.isBlank()) honest else "$honest\n$kept"
    }

    private fun containsFuturePromise(line: String): Boolean {
        val future = listOf(
            "等我", "等会儿", "等一下", "稍后", "马上", "这就", "下次",
            "以后", "明天", "下班", "练完", "拍完就", "拍好就", "发完就",
        )
        // 「这就发好了」很少见；「这就拍好给你」仍是将来时，按承诺处理。
        return future.any { line.contains(it) } &&
            !Regex("(已经|刚|刚刚|早就).{0,8}(发|拍|生成)").containsMatchIn(line)
    }
}
