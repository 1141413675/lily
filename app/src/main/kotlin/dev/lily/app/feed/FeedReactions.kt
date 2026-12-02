package dev.lily.app.feed

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ModelRole
import dev.lily.app.MessageSource
import dev.lily.app.life.FeedTexts
import dev.lily.app.session.AgentSession
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.runtime
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * 你发动态后，角色过一会儿再来看：点赞、留一句短评论，或者什么都不做。
 *
 * 不是立刻回——隔一段时间才像真的刷到了；到点的时间落进动态本身，
 * 进程被杀掉也不会忘，下次打开 App、开动态页或主动检查时补上。
 *
 * 你评论角色的动态时，角色可以选择在评论区接话，也可以直接私聊找你。
 */
class FeedReactions(
    private val store: FeedStore,
    private val settings: () -> RoleSettings,
    private val llm: LlmClientFactory,
    private val scope: CoroutineScope,
    /** 私聊走它；null 表示这台设备发不出聊天消息。 */
    private val session: AgentSession? = null,
    /** App 不可见时的提示（点赞 / 评论 / 私信）。 */
    private val notify: (String) -> Unit = {},
    private val appVisible: () -> Boolean = { true },
    /** 昵称为空时的回退名（当前应用名）。 */
    private val appName: String = "",
    /** 到点的时间变了：让闹钟跟着重排（进程被杀掉也不忘）。 */
    private val reschedule: () -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    /** 两次「刷到」之间的间隔；测试可固定。 */
    private val delayFor: () -> Long = { MIN_DELAY_MS + kotlin.random.Random.nextLong(MAX_DELAY_MS - MIN_DELAY_MS) },
) {
    companion object {
        const val MAX_LENGTH = 30
        const val MAX_DM_LENGTH = 60
        const val MIN_DELAY_MS = 6 * 60 * 1000L
        const val MAX_DELAY_MS = 35 * 60 * 1000L
        /** 这一趟失败（网络/额度）时往后挪，别让闹钟一秒一响。 */
        const val RETRY_DELAY_MS = 10 * 60 * 1000L
        private const val USER = "你"
    }

    internal data class Plan(val like: Boolean, val comment: String)

    internal enum class ReplyAction { REPLY, DM, NONE }

    internal data class Reply(val action: ReplyAction, val text: String)

    private val mutex = Mutex()

    /** 最近一次排上的闹点；更早的已经在跑，不用再排一次。 */
    private var armedAt = 0L

    /** 用户刚发完动态：先记下到点时间，到点再来看。 */
    fun schedule(postId: String) {
        val due = clock() + delayFor().coerceIn(MIN_DELAY_MS, MAX_DELAY_MS)
        if (!store.setReactionDue(postId, due)) return
        arm(due)
        reschedule()
    }

    private fun arm(due: Long) {
        if (armedAt != 0L && armedAt <= due) return
        armedAt = due
        scope.launch(Dispatchers.IO) {
            delay((due - clock()).coerceAtLeast(0))
            armedAt = 0L
            runCatching { processDueNow() }
        }
    }

    /** 启动、开动态页、主动检查时补跑：进程被杀掉也不会把这件事忘掉。 */
    fun processDue() {
        scope.launch(Dispatchers.IO) { runCatching { processDueNow() } }
    }

    suspend fun processDueNow() {
        val now = clock()
        store.posts.value
            .filter { it.author == FeedStore.AUTHOR_ME && it.reactionDueAt in 1..now }
            .forEach { post ->
                try {
                    reactNow(post.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 一条失败不影响别的动态；把这条往后挪一会儿再试。
                    store.setReactionDue(post.id, clock() + RETRY_DELAY_MS)
                }
            }
        reschedule()
    }

    suspend fun reactNow(postId: String): FeedStore.Comment? = mutex.withLock {
        val post = store.posts.value.firstOrNull { it.id == postId } ?: return@withLock null
        if (post.author != FeedStore.AUTHOR_ME) return@withLock null
        // 角色留过言就不再重复；到点标记一并清掉。
        if (post.comments.any { it.who != USER }) {
            store.setReactionDue(postId, 0L)
            return@withLock null
        }
        val name = settings().persona.nameOr(appName).ifBlank { "角色" }
        val plan = try {
            planReaction(post, name)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: Plan(like = true, comment = FeedTexts.reaction(post.text, post.images.isNotEmpty(), post.at))
        store.setReactionDue(postId, 0L)
        if (plan.like) store.likeByHer(postId)
        val comment = if (plan.comment.isNotBlank()) {
            store.addComment(postId, name, plan.comment, clock())?.comments?.lastOrNull()
        } else {
            null
        }
        if (!appVisible()) {
            val hint = when {
                comment != null && plan.like -> "赞了你的动态，还留了一句：${comment.text}"
                comment != null -> "评论了你的动态：${comment.text}"
                plan.like -> "赞了你的动态"
                else -> ""
            }
            if (hint.isNotEmpty()) notify(hint)
        }
        comment
    }

    private suspend fun planReaction(post: FeedStore.Post, name: String): Plan? {
        val current = settings()
        if (!current.runtime.chat().available) return null
        val body = buildString {
            append(post.text)
            if (post.images.isNotEmpty()) append(if (post.text.isBlank()) "（只发了一张图）" else "（还配了图）")
        }
        val request = ChatRequest(
            listOf(
                ChatMessage.system(
                    "你是$name，过一会儿才刷到对方刚发的动态。你可以点个赞、留一句短评论，或者什么都不做。" +
                        "只输出一个 JSON 对象：{\"like\":true,\"comment\":\"评论内容\"}；不想说就把 comment 留空。" +
                        "评论中文，不超过 20 字，一句话；像熟人随口接话，可以问一个具体的小问题；" +
                        "不写早安、晚安、早点睡这类问候；不说教，不用感叹号堆情绪。",
                ),
                ChatMessage.user("对方的动态：$body"),
            ),
        )
        val raw = llm.create(current.runtime.chatModel(ModelRole.CHAT).copy(temperature = ModelTuning.FEED)).complete(request).text
        return parsePlan(raw)
    }

    /** 解析点赞/评论决定；格式不对返回 null 交给模板兜底；模型只给一句话时当作评论。 */
    internal fun parsePlan(raw: String): Plan? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
                ?: return null
            val comment = sanitize(obj.optString("comment")).orEmpty().take(MAX_LENGTH)
            val like = obj.optBoolean("like", true)
            return Plan(like, comment)
        }
        return sanitize(raw)?.let { Plan(like = true, comment = it.take(MAX_LENGTH)) }
    }

    /** 你评论了角色的动态：角色在评论区回，或者直接私聊找你；失败时退回评论区接一句。 */
    fun respondToComment(postId: String, commentId: String?, commentText: String) {
        scope.launch(Dispatchers.IO) { runCatching { respondNow(postId, commentId, commentText) } }
    }

    suspend fun respondNow(postId: String, commentId: String?, commentText: String): Boolean {
        val post = store.posts.value.firstOrNull { it.id == postId } ?: return false
        if (post.author != FeedStore.AUTHOR_HER) return false
        val name = settings().persona.nameOr(appName).ifBlank { "角色" }
        val reply = decideReply(post, commentText, name)
            ?: Reply(ReplyAction.REPLY, FeedTexts.commentBack(commentText, clock()))
        return when (reply.action) {
            ReplyAction.REPLY -> store.addComment(postId, name, reply.text, clock(), commentId) != null
            ReplyAction.DM -> {
                val chat = session ?: return store.addComment(postId, name, reply.text, clock(), commentId) != null
                chat.postAssistant(reply.text, MessageSource.PROACTIVE)
                if (!appVisible()) notify(reply.text)
                true
            }
            ReplyAction.NONE -> false
        }
    }

    private suspend fun decideReply(post: FeedStore.Post, commentText: String, name: String): Reply? {
        val current = settings()
        if (!current.runtime.chat().available) return null
        val body = buildString {
            append("我发的动态：")
            append(post.text.ifBlank { "一张照片" })
            append("\n用户在下面评论：")
            append(commentText)
        }
        val request = ChatRequest(
            listOf(
                ChatMessage.system(
                    "你是$name。用户在你自己发的动态下留了一条评论，你要决定怎么接：" +
                        "在评论区直接回（reply）、私聊找对方（dm），或者先不回（none）。" +
                        "只输出一个 JSON 对象：{\"action\":\"reply|dm|none\",\"text\":\"要发的内容\"}。" +
                        "reply 不超过 30 字，顺着评论区的话头；dm 像主动找人说话，不超过 40 字；" +
                        "不想接就 none。不写早安、晚安、早点睡这类问候。",
                ),
                ChatMessage.user(body),
            ),
        )
        val raw = llm.create(current.runtime.chatModel(ModelRole.CHAT).copy(temperature = ModelTuning.FEED)).complete(request).text
        return parseReply(raw)
    }

    internal fun parseReply(raw: String): Reply? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        val action = when (obj.optString("action").trim().lowercase()) {            "reply", "回复", "comment" -> ReplyAction.REPLY
            "dm", "私聊", "chat", "message" -> ReplyAction.DM
            "none", "不回", "skip" -> ReplyAction.NONE
            else -> return null
        }
        val text = sanitize(obj.optString("text")).orEmpty().take(MAX_DM_LENGTH)
        if (action != ReplyAction.NONE && text.isEmpty()) return null
        return Reply(action, text)
    }

    /** 只留第一行，去掉引号与「评论：」前缀；含错时段问候或过长时判为不合规。 */
    fun sanitize(raw: String): String? {
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        if (FeedTexts.FORBIDDEN.any { line.contains(it) }) return null
        val cleaned = line.trim('"', '“', '”', '\'', '「', '」', ' ').replace(Regex("^(评论|回复)[:：]"), "").trim()
        if (cleaned.isEmpty() || cleaned.length > MAX_DM_LENGTH) return null
        return cleaned.ifBlank { null }
    }
}
