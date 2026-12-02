package dev.lily.app.relationship

import dev.lily.agent.FollowUpNote
import dev.lily.app.dream.DreamStore

/**
 * 把「角色记下一件事」变成登记簿里的一条钩子。
 *
 * 记的时候做两件事：
 * 1. 拿用户当时的原话去核对——找得到那句原话，才知道这不是角色自己编的；
 * 2. 定下什么时候可以问。
 *
 * 交给别的角色时只带原话，不带锚点：别人的对话记录，别的角色翻不着。
 */
class HookRegistrar(
    /** 我是谁。 */
    private val agentId: String,
    /** 我自己的登记簿。 */
    private val store: HookStore,
    /** 我自己的对话日志，用来核对原话、兑现时重读上下文。 */
    private val dream: DreamStore,
    /** 别人的登记簿；用来把事情转交给另一个角色。 */
    private val storeOf: (String) -> HookStore?,
    /** 名字 → 角色 id。 */
    private val resolveRole: (String) -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /**
     * 记下一件事。返回给模型看的话：记下了，还是没记成。
     */
    fun note(note: FollowUpNote): String {
        val text = note.topic.trim().take(HookPrompt.MAX_TOPIC)
        if (text.isEmpty()) return "没记下：得说清楚要问什么。"
        val words = note.quote.trim().take(HookPrompt.MAX_QUOTE)
        val wanted = note.forRole?.trim().orEmpty()
        if (wanted.isEmpty()) {
            return record(text, words, note.currentUser, note.dueAt, owner = store, anchorAllowed = true)
        }
        val target = resolveRole(wanted)
        if (target == null) {
            // 名字对不上就记在自己名下——答应了的事不能因为叫错名字就不算数。
            val answer = record(text, words, note.currentUser, note.dueAt, owner = store, anchorAllowed = true)
            return "这里没有叫「$wanted」的人，这件事记在我自己名下。" + answer
        }
        if (target == agentId) {
            // 交给自己跟没交一样：锚点还在自己手里。
            return record(text, words, note.currentUser, note.dueAt, owner = store, anchorAllowed = true)
        }
        val other = storeOf(target)
        if (other == null) {
            val answer = record(text, words, note.currentUser, note.dueAt, owner = store, anchorAllowed = true)
            return "找不到那个人的登记簿，这件事记在我自己名下。" + answer
        }
        return record(text, words, note.currentUser, note.dueAt, owner = other, anchorAllowed = false)
    }

    private fun record(
        topic: String,
        quote: String,
        currentUser: String,
        dueAt: Long?,
        owner: HookStore,
        anchorAllowed: Boolean,
    ): String {
        val now = clock()
        // 原话得是真的：找得到那句原话才算数；找不到就当没引用过，
        // 兑现时宁可只问这件事，也不把一句没说过的话当成用户说的。
        val matched = if (quote.isNotEmpty()) dream.findUserLine(quote, now) else null
        val said = when {
            matched != null -> quote
            // 群聊里的话不留档，只能拿这一轮的对话核对——核对上了至少证明用户真说过。
            saidThisTurn(quote, currentUser) -> quote
            else -> ""
        }
        // 锚点只指向自己日志里的那一行：别的角色翻不着别人的对话记录。
        // 找不到原话时退回最近一条用户消息——那句话多半就是角色正在回的那句。
        val anchor = if (anchorAllowed) {
            (matched ?: dream.latestUserLine(now))?.id.orEmpty()
        } else {
            ""
        }
        val hook = Hook(
            id = Hook.newId(topic, quote, now, agentId),
            topic = topic,
            quote = said,
            anchorLineId = anchor,
            fromAgentId = agentId,
            createdAt = now,
            dueAt = dueAt ?: 0,
        )
        return if (owner.add(hook) != null) "记下了。" else "没记下：这台设备写不进去。"
    }

    /**
     * 这一轮用户刚说的话里有没有那句原话。
     *
     * 群聊里的话不留档，只能拿这一轮的对话核对。太短的原话容易撞上
     * （谁都说「好」），所以太短的不算——宁可没有原话，也不记一句似是而非的。
     */
    private fun saidThisTurn(quote: String, currentUser: String): Boolean =
        quote.length >= MIN_QUOTE_LENGTH && currentUser.isNotEmpty() && currentUser.contains(quote)

    companion object {
        /** 原话至少这么长才算「用户真说过」。 */
        const val MIN_QUOTE_LENGTH = 4
    }
}
