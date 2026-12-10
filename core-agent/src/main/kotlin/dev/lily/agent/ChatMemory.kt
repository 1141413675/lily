package dev.lily.agent

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRole
import dev.lily.api.ContentPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 会话上下文的落盘接口；由 App 用文件实现，CLI/网页不需要就传 null。
 *
 * 存的是整份快照（最近窗口 + 滚动摘要 + 各回合副作用），进程被杀后能原样接上。
 */
interface ChatMemoryStore {
    fun load(): String?
    fun save(snapshot: String)
}

/**
 * 一次会话的模型上下文：最近的原始消息、更早对话的滚动摘要，以及每个回合已执行的副作用记录。
 *
 * 由会话持有、传给每个新建的 [LilyAgent]。改设定重建 Agent 时上下文还在原地，
 * 不会因为换了一个实例就当场失忆。
 *
 * 传入 [store] 时会把整份快照写盘并在构造时读回：进程被杀后模型不再从空历史开始，
 * 重试去重用的副作用记录也跟着一起活下来。没有快照的旧安装由 [seed] 从聊天气泡补齐一次。
 */
class ChatMemory(
    private val historyLimit: Int = HISTORY_LIMIT,
    private val summaryMaxChars: Int = SUMMARY_MAX_CHARS,
    private val summaryLineChars: Int = SUMMARY_LINE_CHARS,
    private val store: ChatMemoryStore? = null,
) {
    private val lock = Any()
    private val history = ArrayDeque<ChatMessage>()
    /** 被裁剪出窗口的更早对话，压成一段滚动摘要；不额外调用模型。 */
    private val earlier = StringBuilder()
    /** 最近几个回合的副作用记录；重试同一句话时按它跳过已执行过的动作。 */
    private val effects = LinkedHashMap<String, TurnEffects>()
    /** 回合键 → 这一回合写进历史的用户原话；重试时按它把旧条目删掉。 */
    private val turnMessages = HashMap<String, String>()
    /** 回合键 → 该回合写入的工具状态；重新生成时先移除，避免新旧回执互相矛盾。 */
    private val turnToolStatus = HashMap<String, String>()

    init {
        restore()
    }

    /** 历史与滚动摘要一起取，保证同一轮看到的窗口一致。 */
    fun snapshot(): Pair<List<ChatMessage>, String> = synchronized(lock) {
        history.toList() to earlier.toString()
    }

    /**
     * 记下一轮：用户那句 + 角色最终说出口的那句（没有就只记用户）。
     *
     * [turnKey] 是这一条用户消息的稳定标识（App 里用消息 id）。带上它时，
     * 同一回合的重试/重新生成会先删掉上一次写进历史的条目再加，不会出现两遍；
     * 不传时退回按正文定位，保持旧调用方式不变。
     */
    fun remember(userMessage: String, reply: String?, turnKey: String? = null) = synchronized(lock) {
        if (turnKey != null) {
            turnMessages.remove(turnKey)?.let(::removeTurnFromHistory)
        }
        history.addLast(ChatMessage.user(userMessage))
        if (!reply.isNullOrBlank()) history.addLast(ChatMessage.assistant(reply))
        trim()
        if (turnKey != null) turnMessages[turnKey] = userMessage
        persist()
    }

    /**
     * 首次把聊天记录里的最近对话灌进来。
     *
     * 只在上下文还空着时生效：已经有落盘快照的就以快照为准，避免同一句话进两次。
     * 供升级后第一次启动（还没有快照）时接上界面上恢复出来的历史。
     */
    fun seed(messages: List<ChatMessage>) = synchronized(lock) {
        if (history.isNotEmpty() || earlier.isNotEmpty()) return@synchronized
        messages.forEach { message ->
            if (message.text.isBlank()) return@forEach
            if (message.role == ChatRole.USER || message.role == ChatRole.ASSISTANT) history.addLast(message)
        }
        trim()
        persist()
    }

    /** 用户给角色贴了表情：记一行备注，下一轮模型看得见；不触发回复。 */
    fun noteReaction(line: String) = synchronized(lock) {
        history.addLast(ChatMessage.user(line))
        trim()
        persist()
    }

    /**
     * 角色自己说了一句不在模型回合里的话（主动开口等）：只记一条 assistant，
     * 下一轮模型能看到自己刚说了什么，不会像失忆一样重复开口。
     */
    fun noteAssistant(line: String) = synchronized(lock) {
        val text = line.trim()
        if (text.isEmpty()) return@synchronized
        history.addLast(ChatMessage.assistant(text))
        trim()
        persist()
    }

    /**
     * 工具动作的真实状态：只给模型看，不进入聊天气泡。
     * 例：图片已生成并发送 / 发送失败。下一轮不能只凭上一轮文本猜发送状态。
     */
    fun noteToolStatus(line: String, turnKey: String? = null) = synchronized(lock) {
        val text = line.trim()
        if (text.isEmpty()) return@synchronized
        val marked = "[系统状态] $text"
        if (turnKey != null) {
            turnToolStatus.remove(turnKey)?.let(::removeStatusFromHistory)
            turnToolStatus[turnKey] = marked
        }
        history.addLast(ChatMessage.user(marked))
        trim()
        persist()
    }

    private fun removeStatusFromHistory(text: String) {
        val index = history.indexOfLast { it.role == ChatRole.USER && it.text == text }
        if (index >= 0) history.removeAt(index)
    }

    /**
     * 重新生成：把上一轮（用户那句话 + 角色紧接着的回复）一起从历史里删掉。
     *
     * 副作用记录**不删**：重试时正是靠它避免重复执行的。
     */
    fun forgetTurn(userMessage: String, turnKey: String? = null) = synchronized(lock) {
        // 优先按回合键找回上一次真正写进历史的那句（可能比用户原话多了图片备注）。
        val recorded = turnKey?.let { turnMessages[it] }
        val message = recorded?.takeIf { it.isNotBlank() } ?: userMessage.trim()
        if (message.isEmpty()) return@synchronized
        removeTurnFromHistory(message)
        removeSummaryLine(message)
        turnToolStatus.remove(turnKey)?.let(::removeStatusFromHistory)
        turnMessages.remove(turnKey)
        persist()
    }

    /** 用户撤回了一条消息：把它从对话历史里删掉，后面的请求不再带上这句话。 */
    fun forget(userMessage: String) = synchronized(lock) {
        val message = userMessage.trim()
        if (message.isEmpty()) return@synchronized
        removeTurnFromHistory(message)
        removeSummaryLine(message)
        // 按正文记账的旧回合，以及指向这句原话的回合键，一起清掉。
        val keys = turnMessages.filterValues { it == message }.keys.toList()
        keys.forEach {
            turnMessages.remove(it)
            turnToolStatus.remove(it)?.let(::removeStatusFromHistory)
            effects.remove(it)
        }
        effects.remove(message)
        persist()
    }

    /**
     * 按稳定回合键改写批次输入；撤回其中一段后，模型看到的仍是同一条用户消息。
     * 新文本为空表示整批撤回：删掉这一轮用户输入与紧接着的角色回复。
     */
    fun reviseTurn(turnKey: String, newUserMessage: String) = synchronized(lock) {
        val old = turnMessages[turnKey]
        if (old != null) {
            val oldLine = summaryLine("用户", old)
            val newLine = newUserMessage.takeIf { it.isNotBlank() }?.let { summaryLine("用户", it) }
            val kept = earlier.toString().lines().mapNotNull { line ->
                when (line) {
                    oldLine -> newLine
                    else -> line
                }
            }
            earlier.setLength(0)
            earlier.append(kept.joinToString("\n"))
            if (newUserMessage.isBlank()) {
                removeTurnFromHistory(old)
                turnMessages.remove(turnKey)
            } else {
                val index = history.indexOfLast { it.role == ChatRole.USER && it.text == old }
                if (index >= 0) history[index] = ChatMessage.user(newUserMessage)
                turnMessages[turnKey] = newUserMessage
            }
        } else if (newUserMessage.isBlank()) {
            turnMessages.remove(turnKey)
        }
        persist()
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
        turnMessages.replaceAll { _, value -> if (value == old) new else value }
        persist()
    }

    /**
     * 这一回合的副作用记录。
     *
     * [reuse] 为 true（重试/重新生成）时沿用这个回合已有的记录；
     * 普通新回合总是新建一份，避免很久以后再说同一句话被当成重试。
     * [turnKey] 是稳定回合键；不传时退回按用户正文记账（CLI / 网页端）。
     */
    fun effectsFor(userMessage: String, reuse: Boolean, turnKey: String? = null): TurnEffects = synchronized(lock) {
        val key = turnKey ?: userMessage
        if (reuse) effects[key]?.let { return@synchronized it }
        val fresh = TurnEffects(::persist)
        effects.remove(key)
        effects[key] = fresh
        while (effects.size > MAX_TURNS) effects.remove(effects.keys.first())
        persist()
        fresh
    }

    private fun trim() {
        while (history.size > historyLimit) foldIntoSummary(history.removeFirst())
        // 注意：不强行删掉开头的 assistant。主动开口就是她先说的那一句，
        // 下一轮必须看见；反过来的「她继续说」由系统提示词约束。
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

    /** 从历史里删掉一句用户话和紧跟其后的那条回复；找不到就什么都不做。 */
    private fun removeTurnFromHistory(message: String) {
        if (message.isEmpty()) return
        val index = history.indexOfLast { it.role == ChatRole.USER && it.text == message }
        if (index < 0) return
        history.removeAt(index)
        if (index < history.size && history[index].role == ChatRole.ASSISTANT) {
            history.removeAt(index)
        }
    }

    private fun summaryLine(prefix: String, message: String) =
        "$prefix：" + message.replace('\n', ' ').take(summaryLineChars)

    // —— 落盘 ——

    /** 整份快照写盘：最近窗口、滚动摘要、回合键与副作用。 */
    private fun persist() {
        val target = store ?: return
        synchronized(lock) {
            val messages = JsonArray(history.map { message ->
                buildJsonObject {
                    put("role", message.role.name)
                    put("text", message.text)
                }
            })
            val turns = buildJsonObject { turnMessages.forEach { (key, text) -> put(key, text) } }
            val toolStatuses = buildJsonObject { turnToolStatus.forEach { (key, text) -> put(key, text) } }
            val saved = buildJsonObject {
                effects.forEach { (turn, effect) ->
                    put(turn, buildJsonObject { effect.snapshot().forEach { (action, result) -> put(action, result) } })
                }
            }
            target.save(
                buildJsonObject {
                    put("history", messages)
                    put("earlier", earlier.toString())
                    put("turns", turns)
                    put("toolStatuses", toolStatuses)
                    put("effects", saved)
                }.toString(),
            )
        }
    }

    private fun restore() {
        val raw = store?.load() ?: return
        val root = try {
            Json.parseToJsonElement(raw) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return
        synchronized(lock) {
            (root["earlier"] as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let(earlier::append)
            (root["history"] as? JsonArray)?.forEach { element ->
                val row = element as? JsonObject ?: return@forEach
                val text = (row["text"] as? JsonPrimitive)?.content.orEmpty()
                if (text.isEmpty()) return@forEach
                val role = when ((row["role"] as? JsonPrimitive)?.content) {
                    ChatRole.ASSISTANT.name -> ChatRole.ASSISTANT
                    ChatRole.USER.name -> ChatRole.USER
                    else -> return@forEach
                }
                history.addLast(ChatMessage(role, listOf(ContentPart.Text(text))))
            }
            (root["turns"] as? JsonObject)?.forEach { (key, value) ->
                (value as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { turnMessages[key] = it }
            }
            (root["toolStatuses"] as? JsonObject)?.forEach { (key, value) ->
                (value as? JsonPrimitive)?.content?.takeIf { it.isNotEmpty() }?.let { turnToolStatus[key] = it }
            }
            (root["effects"] as? JsonObject)?.forEach { (turn, value) ->
                val effect = TurnEffects(::persist)
                (value as? JsonObject)?.forEach { (action, result) ->
                    (result as? JsonPrimitive)?.content?.let { effect.restore(action, it) }
                }
                effects[turn] = effect
            }
            while (effects.size > MAX_TURNS) effects.remove(effects.keys.first())
        }
    }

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
class TurnEffects(
    /** 有新的副作用落账时通知会话把快照写盘；null 表示不落盘（CLI / 测试）。 */
    private val onChange: (() -> Unit)? = null,
) {
    private val results = HashMap<String, String>()

    @Synchronized
    fun previous(key: String): String? = results[key]

    fun record(key: String, result: String) {
        synchronized(this) { results[key] = result }
        // 在锁外通知：落盘要回过头来读这份快照，别在持锁时反向加锁。
        onChange?.invoke()
    }

    @Synchronized
    fun snapshot(): Map<String, String> = results.toMap()

    /** 读回快照时用；不触发落盘通知。 */
    @Synchronized
    fun restore(key: String, result: String) {
        results[key] = result
    }
}
