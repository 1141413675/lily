package dev.lily.app

import dev.lily.app.experience.EventAction
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog

/** 发动态、读动态与互动记录；从 AppGraph 主文件拆出。 */
internal suspend fun AppGraph.postDynamic(
    text: String,
    photoKind: String? = null,
    photoDescription: String? = null,
    explicit: Boolean = false,
    agentId: String = AgentDirectory.PRIMARY_ID,
): String {
    val experience = conversation(agentId)?.experience
    val session = conversation(agentId)?.session
    val body = text.trim()
    if (body.isEmpty()) {
        recordDynamic(experience, null, EventOutcome.FAILED, "内容为空", null, explicit)
        session?.postFailure("动态没有发出去：内容是空的。")
        return "要发的内容是空的，没发出去。"
    }
    val rawKind = photoKind?.trim().orEmpty()
    val description = photoDescription?.trim().orEmpty()
    val spec = when {
        rawKind.isEmpty() && description.isEmpty() -> null
        rawKind.isEmpty() -> {
            recordDynamic(experience, null, EventOutcome.FAILED, "只给了画面描述，没给配图类型", body, explicit)
            session?.postFailure("动态没有发出去：配了图就要给 photo_kind。")
            return "配了图就要给 photo_kind（selfie / candid / scene），这次没发出去。"
        }
        description.isEmpty() -> {
            recordDynamic(experience, null, EventOutcome.FAILED, "配图缺少画面描述", body, explicit)
            session?.postFailure("动态没有发出去：配图缺少 photo_description。")
            return "配了图就要给 photo_description，这次没发出去。"
        }
        else -> {
            val kind = dev.lily.app.image.FeedPhotoKind.of(rawKind)
            if (kind == null) {
                recordDynamic(experience, null, EventOutcome.FAILED, "不认识的配图类型：$rawKind", body, explicit)
                session?.postFailure("动态没有发出去：配图类型「$rawKind」不认识。")
                return "配图类型只认 selfie / candid / scene，这次没发出去。"
            }
            dev.lily.app.feed.FeedEngine.PhotoSpec(kind, description)
        }
    }
    val at = System.currentTimeMillis()
    return when (val result = feed.post(body, spec, explicit, at)) {
        is dev.lily.app.feed.FeedEngine.PostResult.Saved -> {
            recordDynamic(
                experience = experience,
                postId = result.post.id,
                outcome = EventOutcome.SUCCESS,
                reason = null,
                body = body,
                explicit = explicit,
                photoKind = result.photo?.kind?.name?.lowercase(),
            )
            buildString {
                append(if (result.photo == null) "动态已经发出去了。" else "动态和配图已经发出去了。")
                result.photo?.note?.let { append("配图改成了场景图：").append(it).append("。") }
            }
        }
        is dev.lily.app.feed.FeedEngine.PostResult.Rejected -> {
            recordDynamic(experience, null, EventOutcome.BLOCKED, result.reason, body, explicit)
            session?.postFailure("动态没有发出去：${result.reason}。")
            if (explicit) "今天已经发到上限了，明天再发。" else "今天已经发得够多了，过一会儿再说。"
        }
        is dev.lily.app.feed.FeedEngine.PostResult.Failed -> {
            recordDynamic(experience, null, EventOutcome.FAILED, result.reason, body, explicit)
            session?.postFailure("动态没有发出去：${result.reason}。")
            "动态没有发出去：${result.reason}。"
        }
    }
}

/** 动态读不出来时，除了把原因给模型，也在聊天里留一行可见结果。 */
internal fun AppGraph.feedRead(agentId: String, limit: Int): String {
    val text = feedReactions.read(limit)
    if (feedStore.loadFailed.value) conversation(agentId)?.session?.postFailure(text)
    return text
}

/** 动态互动工具的公共出口：用这个角色自己的名字落库；失败同时写进聊天，不静默吞掉。 */
internal fun AppGraph.feedAction(
    agentId: String,
    action: (name: String, experience: ExperienceLog?) -> dev.lily.app.feed.FeedReactions.Result,
): String {
    val conv = conversation(agentId)
    val fallback = app.getString(R.string.app_name)
    val name = conv?.current()?.persona?.nameOr(fallback)?.takeIf { it.isNotBlank() } ?: fallback
    val result = action(name, conv?.experience)
    if (!result.ok) conv?.session?.postFailure(result.message)
    return result.message
}

/** 发动态出口的事件：成功带动态 id，失败/被拦都写原因。 */
internal fun AppGraph.recordDynamic(
    experience: ExperienceLog?,
    postId: String?,
    outcome: String,
    reason: String?,
    body: String?,
    explicit: Boolean,
    photoKind: String? = null,
) {
    val log = experience ?: return
    val what = body?.trim()?.take(120).orEmpty()
    val summary = when (outcome) {
        EventOutcome.SUCCESS -> if (what.isBlank()) "发了一条动态" else "发了一条动态：$what"
        else -> "这次没发动态：${reason ?: "未知原因"}"
    }
    log.record(
        actor = EventActor.SELF,
        channel = EventChannel.FEED,
        action = EventAction.POST_DYNAMIC,
        target = postId,
        summary = summary,
        outcome = outcome,
        reason = reason,
        artifacts = listOfNotNull(postId),
        meta = buildMap {
            put("explicit", explicit.toString())
            photoKind?.let { put("photoKind", it) }
        },
    )
}
