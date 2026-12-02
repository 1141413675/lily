package dev.lily.app.relationship

/**
 * 兑现一条钩子时的话术。
 *
 * 只有一件事是硬规矩：角色问的必须是上面真的出现过的内容。
 * 钩子是「用户说过什么」，不是「你们一起经历过什么」——
 * 后者只能来自关系档案里的共同经历。
 */
object HookPrompt {
    /**
     * 模型不可用（或它的话被守卫拦下）时的兜底：照着原话问回去。
     *
     * 兜底本身也要过一遍 [ProactiveGuard]：用户自己的原话里也可能撞上守卫的硬规矩
     * （用户说「我昨天去」不代表角色能这么说），撞上了就换一句更短的。
     */
    fun fallback(hook: HookDue): String {
        val quote = hook.quote.trim().take(MAX_QUOTE_IN_FALLBACK)
        if (quote.isNotEmpty()) {
            val withQuote = "上次你提的「$quote」，后来怎么样了？"
            // 引号里是用户原话，守卫对它网开一面。
            if (ProactiveGuard.checkHookText(withQuote, listOf(quote)) == null) return withQuote
        }
        val topic = hook.topic.trim().take(MAX_TOPIC)
        if (topic.isNotEmpty()) {
            val withTopic = "上次你提的「$topic」，后来怎么样了？"
            if (ProactiveGuard.checkHookText(withTopic, listOf(topic)) == null) return withTopic
        }
        return "上次有件事想问你，后来怎么样了？"
    }

    /**
     * 兑现一条钩子的系统提示：把当时那句话摆在眼前，让角色照着它问。
     *
     * 这里**不放**关系档案里的共同经历：钩子问的是用户说过的话，
     * 混进别的东西只会让角色去编。
     */
    fun opening(
        hook: HookDue,
        context: String,
        address: String,
        name: String,
        neutral: Boolean,
        now: Long,
    ): String = buildString {
        append("你是").append(name).append("。现在由你主动给用户发一条消息，只输出这条消息本身：中文，12-60 字，一到两句，不用引号，不加解释，不用表情符号。\n")
        append("你之前记着要问用户一件事：").append(hook.topic.trim().take(MAX_TOPIC)).append("。\n")
        if (hook.quote.isNotBlank()) {
            if (context.isBlank()) {
                // 没找到当时的对话（群聊里的话不留档），就只能凭记下的这一句。
                append("你记下用户当时说过的一句话：「").append(hook.quote.trim().take(MAX_QUOTE)).append("」\n")
            } else {
                append("用户当时说的原话是：「").append(hook.quote.trim().take(MAX_QUOTE)).append("」\n")
            }
        }
        if (context.isNotBlank()) {
            append("当时你们聊到的是：\n").append(context).append("\n")
        }
        append("现在自然地把这事问回来：像刚想起来一样，不要像在翻本子。\n")
        append("硬规矩：\n")
        append("- 只能问上面出现过的事；上面没有的细节不要提，也不要编造你们一起做过的事。\n")
        append("- 不要说「我记得」「你之前说过」「我答应过你」「我记着」；也不要明知故问「你还记得吗」。\n")
        append("- 不用愧疚或施压话术，不索要隐私，不诱导付费。\n")
        if (neutral) append("- 用中性、礼貌的语气。\n")
        if (address.isNotBlank()) append("称呼用户：").append(address).append("。\n")
        append("\n\n").append(dev.lily.agent.Prompts.NOW_HEADER).append("\n")
        append(dev.lily.agent.LocalTimeContext.describe(now))
        append("\n").append(dev.lily.agent.LocalTimeContext.RULES)
    }

    /** 用户原话最多留这么多字（记在登记簿里的上限）。 */
    const val MAX_QUOTE = 200

    /** 兜底句里引用的原话最多这么多字；再长就不像一句话了。 */
    const val MAX_QUOTE_IN_FALLBACK = 40

    /** 钩子标题最多这么多字。 */
    const val MAX_TOPIC = 40
}
