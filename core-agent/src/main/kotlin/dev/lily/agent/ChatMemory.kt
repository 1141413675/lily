package dev.lily.agent

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRole

/**
 * 一次会话的模型上下文：最近的原始消息、更早对话的滚动摘要，以及每个回合已执行的副作用记录。
 *
 * 由会话持有、传给每个新建的 [LilyAgent]。改设定重建 Agent 时上下文还在原地，
 * 不会因为换了一个实例就当场失忆；聊天记录（[dev.lily.app.session.ChatThread]）只负责界面与落盘，
 * 不反向灌进这里，避免同一句话进上下文两次。
 */
class ChatMemory(
    private val historyLimit: Int = HISTORY_LIMIT,
    private val summaryMaxChars: Int = SUMMARY_MAX_CHARS,
    private val summaryLineChars: Int = SUMMARY_LINE_CHARS,
) {
    private val lock = Any()
    private val history = ArrayDeque<ChatMessage>()
    /** 被裁剪出窗口的更早对话，压成一段滚动摘要；不额外调用模型。 */
    private val earlier = StringBuilder()
    /** 最近几个回合的副作用记录；重试同一句话时按它跳过已执行过的动作。 */
    private val effects = LinkedHashMap<String, TurnEffects>()

    /** 历史与滚动摘要一起取，保证同一轮看到的窗口一致。 */
    fun snapshot(): Pair<List<ChatMessage>, String> = synchronized(lock) {
        history.toList() to earlier.toString()
    }

    /** 记下一轮：用户那句 + 角色最终说出口的那句（没有就只记用户）。 */
    fun remember(userMessage: String, reply: String?) = synchronized(lock) {
        history.addLast(ChatMessage.user(userMessage))
        if (!reply.isNullOrBlank()) history.addLast(ChatMessage.assistant(reply))
        trim()
    }

    /** 用户给角色贴了表情：记一行备注，下一轮模型看得见；不触发回复。 */
    fun noteReaction(line: String) = synchronized(lock) {
        history.addLast(ChatMessage.user(line))
        trim()
    }

    /**
     * 重新生成：把上一轮（用户那句话 + 角色紧接着的回复）一起从历史里删掉。
     *
     * 副作用记录**不删**：重试时正是靠它避免重复执行的。
     */
    fun forgetTurn(userMessage: String) = synchronized(lock) {
        val message = userMessage.trim()
        if (message.isEmpty()) return@synchronized
        val index = history.indexOfLast { it.role == ChatRole.USER && it.text == message }
        if (index >= 0) {
            history.removeAt(index)
            // 紧跟其后的那条助手回复也删掉。
            if (index < history.size && history[index].role == ChatRole.ASSISTANT) {
                history.removeAt(index)
            }
        }
        removeSummaryLine(message)
    }

    /** 用户撤回了一条消息：把它从对话历史里删掉，后面的请求不再带上这句话。 */
    fun forget(userMessage: String) = synchronized(lock) {
        val message = userMessage.trim()
        if (message.isEmpty()) return@synchronized
        val index = history.indexOfLast { it.role == ChatRole.USER && it.text == message }
        if (index >= 0) history.removeAt(index)
        removeSummaryLine(message)
        effects.remove(message)
    }

    /** 用户改了一条已经发出去的消息：历史与摘要里的旧正文换成新的。 */
    fun reviseUser(oldMessage: String, newMessage: String) = synchronized(lock) {
        val old = oldMessage.trim()
        val new = newMessage.trim()
        if (old.isEmpty() || new.isEmpty() || old == new) return@synchronized
        val index = history.indexOfLast { it.role == ChatRole.USER && it.text == old }
        if (index >= 0) history[index] = ChatMessage.user(new)
        val oldLine = summaryLine("用户", old)
        val newLine = summaryLine("用户", new)
        val kept = earlier.toString().lines().map { if (it == oldLine) newLine else it }
        earlier.setLength(0)
        earlier.append(kept.joinToString("\n"))
        // 改完正文再重试时，仍按同一回合复用副作用记录。
        effects.remove(old)?.let { effects[new] = it }
    }

    /**
     * 这一回合的副作用记录。
     *
     * [reuse] 为 true（重试/重新生成）时沿用这句用户消息已有的记录；
     * 普通新回合总是新建一份，避免很久以后再说同一句话被当成重试。
     */
    fun effectsFor(userMessage: String, reuse: Boolean): TurnEffects = synchronized(lock) {
        if (reuse) effects[userMessage]?.let { return@synchronized it }
        val fresh = TurnEffects()
        effects.remove(userMessage)
        effects[userMessage] = fresh
        while (effects.size > MAX_TURNS) effects.remove(effects.keys.first())
        fresh
    }

    private fun trim() {
        while (history.size > historyLimit) foldIntoSummary(history.removeFirst())
        // Never start the window with an assistant message.
        while (history.firstOrNull()?.role == ChatRole.ASSISTANT) history.removeFirst()
    }

    /** 把滑出窗口的一条消息压进滚动摘要：单行、截断，整体只保留最近 [summaryMaxChars] 字。 */
    private fun foldIntoSummary(message: ChatMessage) {
        val text = message.text.trim().replace('\n', ' ').take(summaryLineChars)
        if (text.isEmpty()) return
        val line = (if (message.role == ChatRole.USER) "用户：" else "角色：") + text
        if (earlier.isNotEmpty()) earlier.append('\n')
        earlier.append(line)
        if (earlier.length > summaryMaxChars) {
            // 从最旧的一行开始丢，保持摘要始终贴着最近的对话。
            val cut = earlier.length - summaryMaxChars
            val nextLine = earlier.indexOf("\n", cut)
            earlier.delete(0, if (nextLine < 0) earlier.length else nextLine + 1)
        }
    }

    private fun removeSummaryLine(message: String) {
        val line = summaryLine("用户", message)
        val kept = earlier.toString().lines().filterNot { it == line }
        earlier.setLength(0)
        earlier.append(kept.joinToString("\n"))
    }

    private fun summaryLine(prefix: String, message: String) =
        "$prefix：" + message.replace('\n', ' ').take(summaryLineChars)

    companion object {
        /** 最近 8 轮原始消息；更早的压进滚动摘要。 */
        const val HISTORY_LIMIT = 16
        private const val SUMMARY_MAX_CHARS = 800
        private const val SUMMARY_LINE_CHARS = 60
        /** 最多保留几个回合的副作用记录。 */
        private const val MAX_TURNS = 8
    }
}

/**
 * 一回合里已经成功执行过的副作用。
 *
 * 只记结果、不重放动作：重试时把上次的结果原样交回模型，
 * 让它可以继续往下说，但不会再发一张图、再发一条动态或再把手机任务跑一遍。
 */
class TurnEffects {
    private val results = HashMap<String, String>()

    @Synchronized
    fun previous(key: String): String? = results[key]

    @Synchronized
    fun record(key: String, result: String) {
        results[key] = result
    }
}
