package dev.lily.app.session

import dev.lily.api.Action
import dev.lily.api.AgentEvent
import dev.lily.api.ScrollDirection
import dev.lily.app.MessageSource

/** One row of the chat list. */
sealed class ChatItem {
    abstract val id: Long

    /**
     * 这条消息发出的时刻（epoch ms）；0 表示不知道（旧数据没有记）。
     *
     * 会话页用它插日期分隔与时间戳。早期版本没存，读回来是 0，界面上就不显示时间——
     * 宁可空着，也不要按加载时刻编一个。
     */
    open val at: Long get() = 0

    /** 被回复那条消息的摘要；[fromMe] 决定引用块用谁的颜色。 */
    data class Quote(val fromMe: Boolean, val text: String)

    data class User(
        override val id: Long,
        val text: String,
        val quote: Quote? = null,
        val reaction: String? = null,
        /** 撤回后原位置只留一行提示，且不再进入后续上下文。 */
        val recalled: Boolean = false,
        /** 这一条没送出去：气泡下方显示「没发出去」和重试。 */
        val failed: Boolean = false,
        /** 发出后改过正文；只在界面上留一个「已编辑」的记号。 */
        val edited: Boolean = false,
        /** 所属的连续输入批次；旧消息为 null，按单条回合处理。 */
        val turnId: String? = null,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /** 用户从表情库发来的表情：无底色、不套文字气泡，[file] 为本地图片路径。 */
    data class UserSticker(
        override val id: Long,
        val file: String,
        /** 素材 id 与中文名/标签：重启后还能把这一条还原成模型看得懂的一句话。 */
        val stickerId: String? = null,
        val name: String? = null,
        val tags: List<String> = emptyList(),
        /** 这一条没触发成功（模型没配好等）：气泡下方给重试。 */
        val failed: Boolean = false,
        /** 角色给这条表情贴的反应。 */
        val reaction: String? = null,
        val turnId: String? = null,
        val quote: Quote? = null,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /** 用户从相册或相机发来的照片：按最长边 190dp、最高 240dp 等比裁切显示，点开可看大图。 */
    data class UserImage(
        override val id: Long,
        val file: String,
        /** 角色给这张照片贴的反应。 */
        val reaction: String? = null,
        val turnId: String? = null,
        /** 视觉模型对这张图的描述；为空表示还在识别或识别失败。 */
        val description: String? = null,
        val quote: Quote? = null,
        /** 模型回合失败时与同批消息一起显示重试；图片识别失败本身不算发送失败。 */
        val failed: Boolean = false,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /** 转发到聊天里的动态：保留原作者、正文与图片，按帖子卡片展示，不退化成一句文字。 */
    data class UserFeedShare(
        override val id: Long,
        val postId: String,
        val authorName: String,
        val authorIsMe: Boolean,
        val text: String,
        val images: List<String>,
        override val at: Long,
        val reaction: String? = null,
    ) : ChatItem()

    data class Assistant(
        override val id: Long,
        val text: String,
        val reaction: String? = null,
        /** 群聊里这句是谁说的；私聊恒为 null，读旧数据也安全。 */
        val from: String? = null,
        /** 这句是角色回话、主动开口，还是追一件没聊完的事；旧数据按回话算。 */
        val source: MessageSource = MessageSource.REPLY,
        /** 还在逐字输出、没有收到完整回复：落盘后若进程被杀，重启时按「没说完」处理。 */
        val streaming: Boolean = false,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /** 角色分享的生活/景区图：左对齐，与用户照片同一套尺寸与看图流程。 */
    data class AssistantImage(
        override val id: Long,
        val file: String,
        /** 用户给这张图贴的反应。 */
        val reaction: String? = null,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /** 角色发来的表情：与用户表情同一尺寸，无气泡；[from] 只在群聊里用来标是谁发的。 */
    data class AssistantSticker(
        override val id: Long,
        val file: String,
        val from: String? = null,
        /** 用户给这条表情贴的反应。 */
        val reaction: String? = null,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /**
     * What the user said as audio: the bubble plays [file] (their own recording) and shows
     * [durationMs]; [transcript] only goes to the agent and is never rendered.
     */
    data class UserVoice(
        override val id: Long,
        val file: String,
        val durationMs: Int,
        val transcript: String,
        val reaction: String? = null,
        val turnId: String? = null,
        /** 转写尚未完成；此时 transcript 为空，批次会等待该状态。 */
        val transcribing: Boolean = false,
        /** 识别失败原因；非空时该段不送入模型，可单独重试。 */
        val transcriptionError: String? = null,
        val quote: Quote? = null,
        /** 除转写失败外，模型回合失败也会显示重试；重试时重新使用已识别文本。 */
        val failed: Boolean = false,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /**
     * 普通语音只显示播放条；短清唱额外显示歌词与情绪。Empty [file] until the TTS is ready.
     * [spokenText] 是这条语音实际朗读的文本，只给通话页的自回声比对用，不渲染。
     */
    data class AssistantVoice(
        override val id: Long,
        val file: String,
        val durationMs: Int,
        val songLyrics: String? = null,
        val songEmotion: String? = null,
        val spokenText: String? = null,
        val reaction: String? = null,
        /** 发出时刻；见 [ChatItem.at]。 */
        override val at: Long = 0,
    ) : ChatItem()

    /** Compact progress line: steps, skill chosen, memory updated, task result. */
    data class Progress(override val id: Long, val text: String, val ok: Boolean? = null) : ChatItem()

    /**
     * 微信式通话事件：聊天页只保留一条居中的通话记录，不展示逐句通话正文。
     * 完整逐句明细仍在通话记录页。
     */
    data class CallRecord(
        override val id: Long,
        val startedAt: Long,
        val connectedAt: Long,
        val endedAt: Long,
        val outcome: CallOutcome,
        val reason: String? = null,
        val incoming: Boolean = false,
    ) : ChatItem() {
        val durationMs: Long
            get() = if (outcome == CallOutcome.CONNECTED && connectedAt > 0) (endedAt - connectedAt).coerceAtLeast(0) else 0
    }

    data class Question(override val id: Long, val text: String, val takeover: Boolean) : ChatItem()

    data class Error(override val id: Long, val text: String) : ChatItem()
}

enum class CallOutcome { CONNECTED, MISSED, CANCELED, FAILED }

/** 这条消息上贴的反应；没有就返回 null。文字、图片、语音、表情、动态卡都算。 */
internal fun ChatItem.reactionOrNull(): String? = when (this) {
    is ChatItem.User -> reaction
    is ChatItem.Assistant -> reaction
    is ChatItem.UserSticker -> reaction
    is ChatItem.UserImage -> reaction
    is ChatItem.AssistantImage -> reaction
    is ChatItem.AssistantSticker -> reaction
    is ChatItem.UserFeedShare -> reaction
    is ChatItem.UserVoice -> reaction
    is ChatItem.AssistantVoice -> reaction
    else -> null
}

/** 把反应贴到这条消息上；不支持反应的行原样返回。 */
internal fun ChatItem.withReaction(emoji: String?): ChatItem = when (this) {
    is ChatItem.User -> copy(reaction = emoji)
    is ChatItem.Assistant -> copy(reaction = emoji)
    is ChatItem.UserSticker -> copy(reaction = emoji)
    is ChatItem.UserImage -> copy(reaction = emoji)
    is ChatItem.AssistantImage -> copy(reaction = emoji)
    is ChatItem.AssistantSticker -> copy(reaction = emoji)
    is ChatItem.UserFeedShare -> copy(reaction = emoji)
    is ChatItem.UserVoice -> copy(reaction = emoji)
    is ChatItem.AssistantVoice -> copy(reaction = emoji)
    else -> this
}

/** 只有文字消息可以复制；图片、语音、表情、动态卡没有可复制的正文。 */
internal fun ChatItem.copyableText(): String? = when (this) {
    is ChatItem.User -> text
    is ChatItem.Assistant -> text
    else -> null
}

/** 引用块里给这条消息的摘要：图片/语音/表情/动态不把整段内容塞进一行。 */
internal fun ChatItem.quoteText(): String = when (this) {
    is ChatItem.User -> text
    is ChatItem.Assistant -> text
    is ChatItem.UserImage, is ChatItem.AssistantImage -> "图片"
    is ChatItem.UserSticker, is ChatItem.AssistantSticker -> "表情"
    is ChatItem.UserFeedShare -> "动态"
    is ChatItem.UserVoice -> voiceQuote(durationMs)
    is ChatItem.AssistantVoice -> voiceQuote(durationMs)
    else -> ""
}

private fun voiceQuote(durationMs: Int): String = "语音 ${maxOf(1, durationMs / 1000)}″"

/**
 * 用户发来的表情转成模型能接住的一句话。
 *
 * 不是「用户贴了个表情」，而是「用户说了这句话」：名字是回音的本意，标签是情绪 / 场景，
 * 角色据此决定安慰、被夸、撒娇还是接梗。旧记录没有名字时退回一句中性说明。
 */
internal fun ChatItem.UserSticker.promptText(): String = stickerPrompt(name, tags)

/** 仅用户输入行有批次 id；助手回复、进度和错误行不参与批次重建。 */
internal fun ChatItem.turnIdOfUser(): String? = when (this) {
    is ChatItem.User -> turnId
    is ChatItem.UserVoice -> turnId
    is ChatItem.UserSticker -> turnId
    is ChatItem.UserImage -> turnId
    else -> null
}

/** 表情的名字与标签 → 模型能接住的一句话；没有名字时用中性说明。 */
internal fun stickerPrompt(name: String?, tags: List<String>): String {
    val label = name?.trim().orEmpty()
    if (label.isEmpty()) return "（我发了一个表情包。按我说了一句话来理解，接着聊。）"
    val scene = tags.filter { it.isNotBlank() && it != label }
    return buildString {
        append("（我发了一个表情包「").append(label).append("」")
        if (scene.isNotEmpty()) append("。它的情绪/场景：").append(scene.joinToString("、"))
        append("。按我说了一句话来理解，接着聊，不要只当成无意义的附和。）")
    }
}

/** Human-readable (Chinese) text for agent events, used by the chat list and the status overlay. */
object StepText {
    fun action(action: Action): String = when (action) {
        is Action.Tap -> "点击" + where(action.target, action.nodeId)
        is Action.LongPress -> "长按" + where(action.target, action.nodeId)
        is Action.Swipe -> "滑动" + where(action.target, null)
        is Action.Scroll -> "滚动" + when (action.direction) {
            ScrollDirection.UP -> "往上看"
            ScrollDirection.DOWN -> "往下看"
            ScrollDirection.LEFT -> "往左看"
            ScrollDirection.RIGHT -> "往右看"
        } + where(action.target, action.nodeId)
        is Action.ScrollTo -> "滑到" + where(action.target ?: action.text, action.nodeId)
        is Action.TypeText -> "输入「${action.text}」" + where(action.target, action.nodeId)
        is Action.Back -> "返回"
        is Action.Home -> "回到桌面"
        is Action.LaunchApp -> "打开 ${action.packageName}"
        is Action.OpenDeeplink -> "打开链接 ${action.uri.substringBefore('?')}"
        is Action.Wait -> "等待 ${action.millis} 毫秒"
        is Action.AskUser -> "询问：${action.question}"
        is Action.Finish -> "结束：${action.summary}"
    }

    private fun where(target: String?, nodeId: Int?): String = when {
        !target.isNullOrBlank() -> " $target"
        nodeId != null -> " #$nodeId"
        else -> ""
    }

    /** Overlay / notification status for [event], or null to keep the previous one. */
    fun status(event: AgentEvent): String? = when (event) {
        is AgentEvent.PhoneTaskStarted -> "开始：${event.goal}"
        is AgentEvent.StepPlanned -> "第 ${event.stepIndex + 1} 步：${action(event.action)}"
        is AgentEvent.StepBlocked -> "第 ${event.stepIndex + 1} 步已拦截"
        is AgentEvent.NeedsUser -> if (event.takeover) "请接管手机，完成后回来继续" else "等待你回答：${event.question}"
        is AgentEvent.PhoneTaskFinished -> if (event.success) "已完成" else "未完成"
        else -> null
    }

    /** The chat row for [event], or null when it only updates the status. */
    fun chatItem(event: AgentEvent, id: Long): ChatItem? = when (event) {
        is AgentEvent.Reply -> ChatItem.Assistant(id, event.text)
        is AgentEvent.Notice -> ChatItem.Progress(id, event.text)
        is AgentEvent.SkillChosen -> ChatItem.Progress(id, "使用技能 ${event.skillName}")
        is AgentEvent.PhoneTaskStarted -> ChatItem.Progress(id, "开始手机任务：${event.goal}")
        is AgentEvent.StepPlanned -> null
        is AgentEvent.StepExecuted -> {
            val failure = event.result.message?.takeIf { !event.result.ok }?.let { "（$it）" }.orEmpty()
            ChatItem.Progress(id, "${event.stepIndex + 1}. ${action(event.action)}$failure", event.result.ok)
        }
        is AgentEvent.StepBlocked -> ChatItem.Progress(id, "${event.stepIndex + 1}. ${action(event.action)}：已拦截（${event.decision.reason}）", false)
        is AgentEvent.NeedsUser -> ChatItem.Question(id, event.question, event.takeover)
        is AgentEvent.MemoryUpdated -> ChatItem.Progress(id, "已更新记忆 ${event.permalink}")
        is AgentEvent.ToolCalled -> ChatItem.Progress(id, event.summary, event.ok)
        is AgentEvent.PhoneTaskFinished -> ChatItem.Progress(
            id,
            (if (event.success) "任务完成" else "任务未完成") + "（${event.steps} 步）：${event.summary}",
            event.success,
        )
        is AgentEvent.Failed -> ChatItem.Error(id, event.message)
    }
}

// 呈现标记、贴表情、彩蛋、表情包、清唱等协议标记统一由 dev.lily.app.text.ReplyParser 解析，
// 这里不再各自保留一份正则。
