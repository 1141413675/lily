package dev.lily.app.feed

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 动态页上的手动互动：看、点赞、评论、回复评论。
 *
 * 只在回音真的调用工具时执行。系统不再定时替回音来看，也不再自动决定点赞还是评论；
 * 看不看、赞不赞、说什么，都由回音自己判断。
 */
class FeedReactions(
    private val store: FeedStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    /** 一次互动的结果：消息同时回给模型，也要能直接给用户看。 */
    data class Result(val ok: Boolean, val message: String)

    companion object {
        const val MAX_TEXT = 120
        const val MAX_LIMIT = 20
        private const val USER = "你"
        private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    }

    /** 动态页给角色看的样子：动态 id、作者、时间、正文、点赞与评论都在。 */
    fun read(limit: Int = 10): String {
        if (store.loadFailed.value) return "动态没有读出来：本机存档损坏。"
        val posts = store.posts.value.take(limit.coerceIn(1, MAX_LIMIT))
        if (posts.isEmpty()) return "动态页还没有动态。"
        return buildString {
            append("动态页最近 ").append(posts.size).append(" 条：\n")
            posts.forEach { post ->
                append('[').append(post.id).append("] ")
                append(if (post.author == FeedStore.AUTHOR_ME) "用户" else "你")
                append(" · ").append(time(post.at))
                append(" · 赞 ").append(post.likes)
                if (post.images.isNotEmpty()) append(" · 配图 ").append(post.images.size).append(" 张")
                append('\n')
                append("  ").append(singleLine(post.text).ifBlank { "（没有文字）" }).append('\n')
                if (post.comments.isNotEmpty()) {
                    append("  评论：\n")
                    post.comments.forEach { comment ->
                        append("  - [").append(comment.id).append("] ")
                        append(if (comment.who == USER) "用户" else comment.who)
                        append("：").append(singleLine(comment.text)).append('\n')
                    }
                }
            }
        }.trimEnd()
    }

    /** 回音决定给某条动态点赞；已经赞过就如实说，不重复计数。 */
    fun like(postId: String, experience: ExperienceLog?): Result {
        if (store.loadFailed.value) return fail(experience, EventAction.LIKE, postId, "点赞", "动态没有读出来：本机存档损坏")
        val post = store.posts.value.firstOrNull { it.id == postId }
            ?: return fail(experience, EventAction.LIKE, postId, "点赞", "没有这条动态：$postId")
        if (post.likedByHer) {
            record(experience, EventAction.LIKE, postId, "这条动态已经赞过，没有重复", EventOutcome.SUCCESS)
            return Result(true, "这条动态你已经赞过了。")
        }
        val liked = store.likeByHer(postId)
        record(
            experience,
            EventAction.LIKE,
            postId,
            if (liked) "赞了动态：${singleLine(post.text).take(20)}" else "点赞没有落库",
            if (liked) EventOutcome.SUCCESS else EventOutcome.FAILED,
            if (liked) null else "点赞没有落库",
        )
        return if (liked) Result(true, "已经赞了这条动态。") else Result(false, "点赞没有成功。")
    }

    /** 回音决定在某条动态下评论。 */
    fun comment(postId: String, text: String, herName: String, experience: ExperienceLog?): Result {
        if (store.loadFailed.value) return fail(experience, EventAction.COMMENT, postId, "评论", "动态没有读出来：本机存档损坏")
        val body = text.trim()
        if (body.isEmpty()) return fail(experience, EventAction.COMMENT, postId, "评论", "评论是空的")
        if (body.length > MAX_TEXT) {
            return fail(experience, EventAction.COMMENT, postId, "评论", "评论太长，最多 $MAX_TEXT 字")
        }
        if (store.posts.value.none { it.id == postId }) {
            return fail(experience, EventAction.COMMENT, postId, "评论", "没有这条动态：$postId")
        }
        val updated = store.addComment(postId, herName, body, clock())
        record(
            experience,
            EventAction.COMMENT,
            postId,
            if (updated != null) "在动态下评论：$body" else "评论没有落库",
            if (updated != null) EventOutcome.SUCCESS else EventOutcome.FAILED,
            if (updated != null) null else "评论没有落库",
        )
        return if (updated != null) Result(true, "评论已经发出去了。") else Result(false, "评论没有发出去。")
    }

    /** 回音决定回复动态下面的一条评论；父评论找不到就失败，不偷偷改成普通评论。 */
    fun reply(postId: String, commentId: String, text: String, herName: String, experience: ExperienceLog?): Result {
        if (store.loadFailed.value) {
            return fail(experience, EventAction.REPLY_COMMENT, postId, "回复评论", "动态没有读出来：本机存档损坏")
        }
        val body = text.trim()
        if (body.isEmpty()) return fail(experience, EventAction.REPLY_COMMENT, postId, "回复评论", "回复是空的")
        if (body.length > MAX_TEXT) {
            return fail(experience, EventAction.REPLY_COMMENT, postId, "回复评论", "回复太长，最多 $MAX_TEXT 字")
        }
        val post = store.posts.value.firstOrNull { it.id == postId }
            ?: return fail(experience, EventAction.REPLY_COMMENT, postId, "回复评论", "没有这条动态：$postId")
        if (post.comments.none { it.id == commentId }) {
            return fail(experience, EventAction.REPLY_COMMENT, postId, "回复评论", "没有这条评论：$commentId")
        }
        val updated = store.addComment(postId, herName, body, clock(), commentId)
        record(
            experience,
            EventAction.REPLY_COMMENT,
            postId,
            if (updated != null) "回复了动态下的评论：$body" else "回复没有落库",
            if (updated != null) EventOutcome.SUCCESS else EventOutcome.FAILED,
            if (updated != null) null else "回复没有落库",
            meta = buildMap { put("commentId", commentId) },
        )
        return if (updated != null) Result(true, "回复已经发出去了。") else Result(false, "回复没有发出去。")
    }

    private fun time(at: Long): String = Instant.ofEpochMilli(at).atZone(zone).format(TIME)

    private fun singleLine(text: String): String = text.replace('\n', ' ').trim()

    private fun fail(
        experience: ExperienceLog?,
        action: String,
        postId: String,
        what: String,
        reason: String,
    ): Result {
        record(experience, action, postId, "这次没能$what：$reason", EventOutcome.FAILED, reason)
        return Result(false, "没能$what：$reason。")
    }

    private fun record(
        experience: ExperienceLog?,
        action: String,
        postId: String,
        summary: String,
        outcome: String,
        reason: String? = null,
        meta: Map<String, String> = emptyMap(),
    ) {
        experience?.record(
            actor = EventActor.SELF,
            channel = EventChannel.FEED,
            action = action,
            target = postId,
            summary = summary,
            outcome = outcome,
            reason = reason,
            meta = meta,
        )
    }
}
