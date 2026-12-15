package dev.lily.agent

import dev.lily.api.ToolSpec
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Tool definitions offered to the chat model. */
object AgentTools {
    const val MEMORY_SEARCH = "memory_search"
    const val MEMORY_READ = "memory_read"
    const val MEMORY_WRITE = "memory_write"
    const val MEMORY_FORGET = "memory_forget"
    const val LIST_SKILLS = "list_skills"
    const val REMINDER_SET = "reminder_set"
    const val PHONE_TASK = "phone_task"
    const val FOCUS_LOCK = "focus_lock"
    const val SEND_IMAGE = "send_image"
    const val POST_DYNAMIC = "post_dynamic"
    const val FEED_READ = "feed_read"
    const val FEED_LIKE = "feed_like"
    const val FEED_COMMENT = "feed_comment"
    const val FEED_REPLY = "feed_reply"
    const val NOTE_FOLLOWUP = "note_followup"
    const val HEALTH_QUERY = "health_query"
    const val CALENDAR_QUERY = "calendar_query"
    const val MEDIA_CONTROL = "media_control"
    const val WEB_SEARCH = "web_search"
    const val READ_URL = "read_url"

    val specs: List<ToolSpec> = listOf(
        ToolSpec(
            WEB_SEARCH,
            "联网搜索：查眼下的事、新闻、价格、天气、事实核对。需要外部最新信息时用；" +
                "查到就依据结果回答，并把来源链接带上。不要连着搜同一个问题。",
            schema(
                listOf("query"),
                "query" to str("搜索词，尽量具体；用户问什么就搜什么"),
            ),
        ),
        ToolSpec(
            READ_URL,
            "读取一个网页链接的正文。用户发来链接、或搜索结果里需要打开某一条细读时用。一次只读一个链接。",
            schema(
                listOf("url"),
                "url" to str("要读的 http 或 https 链接"),
            ),
        ),
        ToolSpec(
            CALENDAR_QUERY,
            "查用户的日程（今天/明天有什么安排、要不要迟到了）。问起安排、几点有空时用它。",
            schema(
                listOf("scope"),
                "scope" to str("要查哪天：today 今天、tomorrow 明天、week 未来七天；默认今天"),
            ),
        ),
        ToolSpec(
            MEDIA_CONTROL,
            "控制手机上的音乐播放（继续/暂停/下一首/上一首），或者按歌名点歌。用户放歌、说别放了时用。",
            schema(
                listOf("action"),
                "action" to str(
                    "play 播放、pause 暂停、toggle 播放暂停切换、next 下一首、previous 上一首、" +
                        "now 现在在放什么、" +
                        "play_song 点歌（要带 query）、search_song 只搜不播（要带 query）",
                ),
                "query" to str("要点或要搜的歌名，可以带歌手，比如「稻香 周杰伦」"),
            ),
        ),
        ToolSpec(
            HEALTH_QUERY,
            "查用户的健康数据（步数、心率、睡眠、血压等）。问起用户今天走了多少步、睡得好不好时用它。",
            schema(
                listOf("metric"),
                "metric" to str("要查什么：steps 步数、sleep 睡眠、heart_rate 心率、blood_pressure 血压、weight 体重、calories 消耗、all 全部"),
                "date" to str("可选，要查的日期，yyyy-MM-dd；默认今天"),
            ),
        ),
        ToolSpec(
            MEMORY_SEARCH, "在用户的记忆笔记中全文搜索（支持中文）。",
            schema(listOf("query"), "query" to str("搜索词"), "limit" to int("最多返回条数，默认 5")),
        ),
        ToolSpec(
            MEMORY_READ, "读取一条记忆笔记的全文。",
            schema(listOf("identifier"), "identifier" to str("笔记的 permalink（如 places/家）或标题")),
        ),
        ToolSpec(
            MEMORY_WRITE,
            "新建或更新一条记忆笔记；已有同名笔记时追加观察和关系（相同内容不会重复）。",
            schema(
                listOf("title", "observations"),
                "title" to str("笔记标题，如 家"),
                "permalink" to str("可选，路径形式的唯一键，如 places/家；默认用标题"),
                "type" to str("可选，笔记类型，如 place、person、preference；默认 note"),
                "observations" to arr(
                    "观察条目",
                    schema(
                        listOf("category", "content"),
                        "category" to str("类别，如 address、preference"),
                        "content" to str("内容"),
                        "tags" to arr("标签，不带 #", str("标签")),
                        "context" to str("可选，来源或补充说明"),
                    ),
                ),
                "relations" to arr(
                    "可选，与其他笔记的关系",
                    schema(listOf("type", "target"), "type" to str("关系类型，如 lives_in"), "target" to str("目标笔记标题")),
                ),
            ),
        ),
        ToolSpec(
            MEMORY_FORGET, "删除一条记忆笔记（真正删除文件）。仅在用户明确要求忘记时使用。",
            schema(listOf("identifier"), "identifier" to str("笔记的 permalink 或标题")),
        ),
        ToolSpec(LIST_SKILLS, "列出所有可用的手机操作技能。", schema(emptyList())),
        ToolSpec(
            REMINDER_SET,
            "设置一条定时提醒：到点后Lily会在手机上弹出通知。",
            schema(
                listOf("text", "at"),
                "text" to str("提醒内容，如 喝水、带伞"),
                "at" to str("触发时间，ISO-8601 本地时间（设备时区，不带时区后缀），如 2026-11-03T08:00"),
            ),
        ),
        ToolSpec(
            PHONE_TASK, "在用户的手机上完成一个操作任务，返回结果摘要。",
            schema(
                listOf("goal"),
                "goal" to str("具体目标，包含关键参数，如 用高德打车回家（北京市海淀区某某路 1 号），选快车"),
                "skill" to str("可选，使用的技能名"),
            ),
        ),
        ToolSpec(
            FOCUS_LOCK,
            "把手机锁住一段时间：只允许用户用指定的应用，切到别处就自动退回。" +
                "用户说「我要专心写东西」「别让我刷手机了」「陪我一起把这章看完」时用。",
            schema(
                listOf("minutes"),
                "minutes" to str("锁多少分钟，1 到 480"),
                "apps" to str("允许继续使用的应用名或包名，逗号分隔；留空表示只允许聊天"),
                "action" to str("start 开始、stop 结束、status 查看，默认 start"),
                "return_to" to str("拦住之后退回哪个应用，留空则回到对话"),
            ),
        ),
        ToolSpec(
            SEND_IMAGE,
            "生成并发出一张图，让用户看到你此刻的样子或你眼前的东西。" +
                "用户要照片、自拍、「发张图」「拍一张」「给我看看你现在什么样」，或让你画图、生成图片时，" +
                "这一轮必须实际调用本工具；只回一句话、发 emoji、发表情包或贴表情都不算发图，不能代替。" +
                "其它时候也可以主动调用，不用等用户开口。",
            schema(
                emptyList(),
                "description" to str("这张图的内容，一句中文描述，如 窗外的雨和一杯热茶"),
                "selfie" to str("可选，是否要你本人出镜（true/false）；不填按内容自己判断"),
            ),
        ),
        ToolSpec(
            POST_DYNAMIC,
            "发一条动态到「动态」页，写你今天做了什么、看到了什么、心情如何。可以主动调用，不用等用户要求。" +
                "配不配图由你决定：想配就在同一次调用里给 photo_kind 与 photo_description；不填就是纯文字动态。",
            schema(
                listOf("text"),
                "text" to str("动态正文，一到两句中文，不超过 45 字；用第一人称，不写问候语"),
                "photo_kind" to str(
                    "可选配图类型：selfie 自拍、candid 别人拍、scene 景物。" +
                        "要露脸但当前没有外貌参考图、或设置里不许露脸时，只能生成 scene；这是生图能力限制，会如实告诉你",
                ),
                "photo_description" to str("配了图时必填，一句中文说明画面内容，如 窗边的热茶和一本翻开的书"),
            ),
        ),
        ToolSpec(
            FEED_READ,
            "看「动态」页最近的动态：用户发的、你自己发的内容，以及每条下面的评论。想了解对方近况、或用户提到动态时用。",
            schema(
                emptyList(),
                "limit" to int("最多看几条，默认 10"),
            ),
        ),
        ToolSpec(
            FEED_LIKE,
            "给动态页里的一条动态点赞。要不要赞、赞哪条，都由你判断；不调这个工具就是没赞。",
            schema(
                listOf("post_id"),
                "post_id" to str("动态 id，先用 feed_read 看到"),
            ),
        ),
        ToolSpec(
            FEED_COMMENT,
            "在动态页的一条动态下留一句评论。说什么、评不评，都由你判断；不调这个工具就是没评论。",
            schema(
                listOf("post_id", "text"),
                "post_id" to str("动态 id，先用 feed_read 看到"),
                "text" to str("评论内容，一句中文，不超过 120 字"),
            ),
        ),
        ToolSpec(
            FEED_REPLY,
            "回复动态下面的一条评论（通常是用户在你动态下的评论）。回不回、说什么，都由你判断。",
            schema(
                listOf("post_id", "comment_id", "text"),
                "post_id" to str("评论所在动态的 id"),
                "comment_id" to str("要回复的那条评论 id，先用 feed_read 看到"),
                "text" to str("回复内容，一句中文，不超过 120 字"),
            ),
        ),
        ToolSpec(
            NOTE_FOLLOWUP,
            "记下一件以后要回来问用户的事：用户说过一件还没聊完的事、你答应过之后要问的。" +
                "记下来以后，你自己会找个时候把这事问回来。",
            schema(
                listOf("topic"),
                "topic" to str("要问的那件事，一句话，20 字以内"),
                "quote" to str("用户当时的原话，照抄别改写；没有把握就留空"),
                "at" to str("可选，最早什么时候问：ISO-8601 本地时间，如 2026-12-01T09:00；不填就是下次有空时"),
                "for" to str("可选，交给谁去问：写角色的名字；不填就是你自己问"),
            ),
        ),
    )

    private fun schema(required: List<String>, vararg props: Pair<String, JsonObject>): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        putJsonArray("required") { required.forEach { add(it) } }
    }

    private fun str(description: String) = buildJsonObject { put("type", "string"); put("description", description) }
    private fun int(description: String) = buildJsonObject { put("type", "integer"); put("description", description) }
    private fun arr(description: String, items: JsonObject) = buildJsonObject {
        put("type", "array"); put("description", description); put("items", items)
    }
}
