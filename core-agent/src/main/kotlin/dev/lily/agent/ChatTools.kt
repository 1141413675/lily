package dev.lily.agent

import dev.lily.api.AgentEvent
import dev.lily.api.MemoryStore
import dev.lily.api.Note
import dev.lily.api.Observation
import dev.lily.api.Relation
import dev.lily.api.ReminderScheduler
import dev.lily.api.Skill
import dev.lily.api.SkillRepository
import dev.lily.api.ToolCall
import dev.lily.api.ToolProvider
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

internal class ToolArgumentException(message: String) : Exception(message)

/**
 * 角色记下一件事的请求。
 *
 * [currentUser] 是这一轮用户刚说的话——用来核对 [quote] 是不是用户真说过的
 * （群聊里的话不留档，只能拿这一轮的话对）。
 */
data class FollowUpNote(
    val topic: String,
    val quote: String,
    val currentUser: String,
    val dueAt: Long?,
    /** 交给谁去问（角色名）；空 = 角色自己问。 */
    val forRole: String?,
)

/**
 * 角色发动态时自己指定的配图。
 *
 * [kind] 是 selfie / candid / scene（也接受中文）；[description] 是画面内容。
 * 没指定配图时整条动态就是纯文字，系统不补图。
 */
data class DynamicPhoto(val kind: String, val description: String)

/** Runs the chat model's tool calls. Argument and runtime errors become `{"error": ...}` tool results. */
internal class ChatTools(
    private val memory: MemoryStore,
    private val skills: SkillRepository,
    private val clock: () -> Long,
    private val reminders: ReminderScheduler,
    private val external: ToolProvider?,
    private val phoneTasks: Boolean = true,
    private val phoneTask: suspend (goal: String, skill: String?) -> AgentEvent.PhoneTaskFinished,
    /**
     * 专注锁；null 表示这台设备没有这项能力（工具不会出现在清单里）。
     *
     * 参数依次是 action、允许的应用、分钟数、退回目标。
     */
    private val focusLock: (suspend (action: String, apps: List<String>, minutes: Int, returnTo: String?) -> String)? = null,
    /** 生成并发出一张图；null 表示这台设备没有这项能力（工具不会出现在清单里）。 */
    private val sendImage: (suspend (description: String, selfie: Boolean?) -> String)? = null,
    /** 发一条动态；null 表示这台设备没有这项能力。 */
    private val postDynamic: (suspend (text: String, photo: DynamicPhoto?) -> String)? = null,
    /** 看动态页；null 表示这台设备没有动态。 */
    private val feedRead: (suspend (limit: Int) -> String)? = null,
    /** 给动态点赞；null 表示这台设备没有动态。 */
    private val feedLike: (suspend (postId: String) -> String)? = null,
    /** 在动态下评论；null 表示这台设备没有动态。 */
    private val feedComment: (suspend (postId: String, text: String) -> String)? = null,
    /** 回复动态下的评论；null 表示这台设备没有动态。 */
    private val feedReply: (suspend (postId: String, commentId: String, text: String) -> String)? = null,
    /** 查健康数据；null 表示这台设备没接健康数据，工具不会出现在清单里。 */
    private val healthQuery: (suspend (metric: String, date: String?) -> String)? = null,
    /** 查日程；null 表示没授权读日历。 */
    private val calendarQuery: (suspend (scope: String) -> String)? = null,
    /** 控制音乐播放；null 表示这台设备不能控制。 */
    private val mediaControl: (suspend (action: String) -> String)? = null,
    /** 点歌：搜到并播；null 表示这台设备不能点歌。 */
    private val playSong: (suspend (query: String) -> String)? = null,
    /** 搜歌但不播；null 表示这台设备不能搜歌。 */
    private val searchSong: (suspend (query: String) -> String)? = null,
    /** 联网搜索；null 表示当前厂商包没接这一项，工具不会出现在清单里。 */
    private val webSearch: (suspend (query: String) -> String)? = null,
    /** 读一个网页链接；null 表示当前厂商包没接这一项。 */
    private val readUrl: (suspend (url: String) -> String)? = null,
    /**
     * 记下一件以后要回头问的事；null 表示这台设备没有登记簿（工具不会出现在清单里）。
     */
    private val noteFollowUp: (suspend (FollowUpNote) -> String)? = null,
    /** 这一轮用户刚说的话；核对原话时用。 */
    private val currentUser: String = "",
    /**
     * 这一回合已经成功执行过的副作用。
     *
     * 重试/重新生成时由 [LilyAgent] 传回上一次的记录：同一个动作直接复用上次的结果，
     * 不再发图、再发动态或再把手机任务跑一遍。
     */
    private val effects: TurnEffects? = null,
) {
    /**
     * 这一轮里已经用过的「身体」能力。
     *
     * 模型可能在一轮里连着调好几次发图或发动态；同一轮里每项只该生效一次，
     * 否则角色能一口气刷出好几条动态。这个集合是每轮新建的（[ChatTools] 每次 handle 都新建），
     * 所以不影响下一轮。
     */
    private val usedCompanionTools = HashSet<String>()

    /** 本轮 send_image 的真实执行结果，供最终回复做事实校验。 */
    @Volatile
    var imageReceipt: String? = effects?.previous(AgentTools.SEND_IMAGE)
        private set

    val imageSent: Boolean get() = imageReceipt?.let { result ->
        result.contains("\"status\":\"sent\"") ||
            result == IMAGE_SENT ||
            result.contains("已经发出去了")
    } == true

    /**
     * 这一轮记下几件事了。
     *
     * 跟「身体」能力分开算：角色可以发完图再记一件事，但别一口气记十条。
     */
    private var notedFollowUps = 0

    suspend fun execute(call: ToolCall, taskId: String, emit: (AgentEvent) -> Unit): String = try {
        val args = parseArgs(call.argumentsJson)
        when (call.name) {
            AgentTools.MEMORY_SEARCH -> search(args)
            AgentTools.MEMORY_READ -> read(args)
            AgentTools.MEMORY_WRITE -> write(args, taskId, emit)
            AgentTools.MEMORY_FORGET -> forget(args, taskId, emit)
            AgentTools.LIST_SKILLS -> listSkills()
            AgentTools.REMINDER_SET -> reminder(args)
            AgentTools.PHONE_TASK -> if (phoneTasks) phone(args) else error("这里不能操作手机，请用其他工具或告诉用户自己操作")
            AgentTools.FOCUS_LOCK -> focusLock?.let { focus(args, it) }
                ?: error("这台设备现在锁不了手机，请告诉用户这件事你做不到")
            AgentTools.SEND_IMAGE -> sendImage?.let { image(args, it) }
                ?: error("这里发不出图片，请告诉用户你现在没法发图")
            AgentTools.POST_DYNAMIC -> postDynamic?.let { dynamic(args, it) }
                ?: error("这里发不了动态，请告诉用户你没法现在发一条")
            AgentTools.FEED_READ -> feedRead?.let { readFeed(args, it) }
                ?: error("这里看不了动态，请告诉用户你现在看不到动态页")
            AgentTools.FEED_LIKE -> feedLike?.let { likeFeed(args, it) }
                ?: error("这里看不了动态，请告诉用户你现在没法点赞")
            AgentTools.FEED_COMMENT -> feedComment?.let { commentFeed(args, it) }
                ?: error("这里看不了动态，请告诉用户你现在没法评论")
            AgentTools.FEED_REPLY -> feedReply?.let { replyFeed(args, it) }
                ?: error("这里看不了动态，请告诉用户你现在没法回复评论")
            AgentTools.NOTE_FOLLOWUP -> noteFollowUp?.let { followUp(args, currentUser, it) }
                ?: error("这里记不住要问的事，请告诉用户你没法现在记下来")
            AgentTools.HEALTH_QUERY -> healthQuery?.let { health(args, it) }
                ?: error("这里还读不到健康数据，请告诉用户先在设置里接上健康数据")
            AgentTools.CALENDAR_QUERY -> calendarQuery?.let { calendar(args, it) }
                ?: error("这里还读不到日历，请告诉用户先在设置里授权读取日历")
            AgentTools.MEDIA_CONTROL -> {
                if (mediaControl == null && playSong == null) {
                    error("这里还控制不了手机上的音乐")
                }
                media(
                    args,
                    control = mediaControl ?: { "这里还控制不了手机上的音乐" },
                    playSong = playSong ?: { "这里还不能点歌" },
                    searchSong = searchSong ?: { "这里还不能搜歌" },
                )
            }
            AgentTools.WEB_SEARCH -> webSearch?.let { webSearchTool(args, it) }
                ?: error("这里还不能联网搜索，请告诉用户你现在查不了网上的事")
            AgentTools.READ_URL -> readUrl?.let { readPageTool(args, it) }
                ?: error("这里还读不了网页，请告诉用户你现在打不开链接")
            else -> external(call, taskId, emit)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: ToolArgumentException) {
        error("参数错误：${e.message}")
    } catch (e: Exception) {
        error("工具执行失败：${e.message ?: e::class.simpleName}")
    }

    private fun error(message: String) = buildJsonObject { put("error", message) }.toString()

    /**
     * 查健康数据。
     *
     * 返回的是能直接读的句子，不是原始记录——角色要回答的是「你今天走了多少步」，
     * 不是把 8000 条心率记录念一遍。
     */
    private suspend fun calendar(
        args: JsonObject,
        query: suspend (String) -> String,
    ): String {
        val scope = args["scope"]?.let { (it as? JsonPrimitive)?.content }?.trim().orEmpty()
        return buildJsonObject { put("result", query(scope.ifBlank { "today" })) }.toString()
    }

    private suspend fun media(
        args: JsonObject,
        control: suspend (String) -> String,
        playSong: suspend (String) -> String,
        searchSong: suspend (String) -> String,
    ): String {
        val action = args["action"]?.let { (it as? JsonPrimitive)?.content }?.trim().orEmpty()
        if (action.isEmpty()) throw ToolArgumentException("缺少 action")
        // 点歌和搜歌都要带歌名
        if (action.equals("play_song", ignoreCase = true) ||
            action.equals("search_song", ignoreCase = true)
        ) {
            val query = args["query"]?.let { (it as? JsonPrimitive)?.content }?.trim().orEmpty()
            if (query.isEmpty()) throw ToolArgumentException("缺少 query（要搜的歌名）")
            val text = if (action.equals("play_song", ignoreCase = true)) {
                playSong(query)
            } else {
                searchSong(query)
            }
            return buildJsonObject { put("result", text) }.toString()
        }
        return buildJsonObject { put("result", control(action)) }.toString()
    }

    private suspend fun health(
        args: JsonObject,
        query: suspend (String, String?) -> String,
    ): String {
        val metric = args["metric"]?.let { (it as? JsonPrimitive)?.content }?.trim().orEmpty()
        if (metric.isEmpty()) throw ToolArgumentException("缺少 metric")
        val date = args["date"]?.let { (it as? JsonPrimitive)?.content }?.trim()?.takeIf { it.isNotEmpty() }
        val text = query(metric, date)
        return buildJsonObject { put("result", text) }.toString()
    }

    private fun parseArgs(raw: String): JsonObject {
        if (raw.isBlank()) return JsonObject(emptyMap())
        return try {
            JsonText.json.parseToJsonElement(raw) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: throw ToolArgumentException("arguments 不是合法的 JSON 对象")
    }

    private fun required(o: JsonObject, key: String): String =
        JsonText.string(o, key) ?: throw ToolArgumentException("缺少 $key")

    private suspend fun search(args: JsonObject): String {
        val query = required(args, "query")
        val limit = ((args["limit"] as? JsonPrimitive)?.intOrNull ?: 5).coerceIn(1, 20)
        val hits = memory.search(query, limit)
        return buildJsonObject {
            putJsonArray("hits") {
                hits.forEach { h -> addJsonObject { put("permalink", h.permalink); put("title", h.title); put("snippet", h.snippet) } }
            }
        }.toString()
    }

    private suspend fun webSearchTool(args: JsonObject, search: suspend (String) -> String): String {
        val query = required(args, "query").trim()
        if (query.isEmpty()) throw ToolArgumentException("query 不能为空")
        return buildJsonObject { put("result", search(query)) }.toString()
    }

    private suspend fun readPageTool(args: JsonObject, read: suspend (String) -> String): String {
        val url = required(args, "url").trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            throw ToolArgumentException("url 必须是 http 或 https 链接")
        }
        return buildJsonObject { put("result", read(url)) }.toString()
    }

    private suspend fun read(args: JsonObject): String {
        val note = memory.read(required(args, "identifier")) ?: return buildJsonObject { put("found", false) }.toString()
        return buildJsonObject {
            put("found", true)
            put("title", note.title)
            put("permalink", note.permalink)
            put("type", note.type)
            putJsonArray("tags") { note.tags.forEach { add(it) } }
            putJsonArray("observations") { note.observations.forEach { add(NoteText.observationLine(it)) } }
            putJsonArray("relations") { note.relations.forEach { add(NoteText.relationLine(it)) } }
            put("body", note.body)
        }.toString()
    }

    private suspend fun write(args: JsonObject, taskId: String, emit: (AgentEvent) -> Unit): String {
        val title = required(args, "title")
        val observations = objects(args, "observations").map {
            Observation(required(it, "category"), required(it, "content"), JsonText.stringList(it, "tags"), JsonText.string(it, "context"))
        }
        val relations = objects(args, "relations").map {
            Relation(required(it, "type"), required(it, "target"), JsonText.string(it, "context"))
        }
        if (observations.isEmpty() && relations.isEmpty()) throw ToolArgumentException("observations 不能为空")

        // 同一回合重试时不再重复写：按「这一个工具 + 这次要记的内容」缓存结果。
        val writeKey = "memory_write:" + title + "|" +
            observations.joinToString(";") { "${it.category}=${it.content}" } + "|" +
            relations.joinToString(";") { "${it.type}>${it.target}" }
        effects?.previous(writeKey)?.let { return it }

        val existing = memory.read(JsonText.string(args, "permalink") ?: title)
        val permalink = JsonText.string(args, "permalink") ?: existing?.permalink ?: title
        val mergedObs = ((existing?.observations ?: emptyList()) + observations).distinctBy { it.category to it.content }
        val mergedRels = ((existing?.relations ?: emptyList()) + relations).distinctBy { it.type to it.target }
        val note = Note(
            title = title,
            permalink = permalink,
            type = JsonText.string(args, "type") ?: existing?.type ?: "note",
            tags = existing?.tags ?: emptyList(),
            extraFrontmatter = existing?.extraFrontmatter ?: emptyMap(),
            body = NoteText.body(title, mergedObs, mergedRels, existing?.body?.let { NoteText.preamble(it) } ?: ""),
            observations = mergedObs,
            relations = mergedRels,
            updatedAtMillis = clock(),
        )
        val stored = memory.write(note)
        emit(AgentEvent.MemoryUpdated(taskId, stored.permalink))
        return buildJsonObject {
            put("ok", true)
            put("permalink", stored.permalink)
            put("created", existing == null)
            put("observations", mergedObs.size)
        }.toString().also { effects?.record(writeKey, it) }
    }

    private fun objects(args: JsonObject, key: String): List<JsonObject> = when (val e = args[key]) {
        null -> emptyList()
        is JsonArray -> e.map { it as? JsonObject ?: throw ToolArgumentException("$key 的每一项必须是对象") }
        is JsonObject -> listOf(e)
        else -> if (e is JsonPrimitive && e.content == "null") emptyList() else throw ToolArgumentException("$key 必须是数组")
    }

    private suspend fun forget(args: JsonObject, taskId: String, emit: (AgentEvent) -> Unit): String {
        val identifier = required(args, "identifier")
        val permalink = memory.read(identifier)?.permalink ?: identifier
        val deleted = memory.delete(identifier)
        if (deleted) emit(AgentEvent.MemoryUpdated(taskId, permalink))
        return buildJsonObject { put("deleted", deleted) }.toString()
    }

    private suspend fun listSkills(): String {
        val list = skills.list()
        return listSkillsJson(list)
    }

    private fun listSkillsJson(list: List<Skill>): String = buildJsonObject {
        putJsonArray("skills") {
            list.forEach { s ->
                addJsonObject {
                    put("name", s.name)
                    put("description", s.description)
                    put("channel", s.channel.wire)
                    put("apps", buildJsonArray { s.apps.forEach { add(it) } })
                    put("hasFlow", s.flow != null)
                }
            }
        }
    }.toString()

    private fun reminder(args: JsonObject): String {
        val text = required(args, "text")
        val raw = required(args, "at")
        val atMillis = ReminderTimes.parseAtMillis(raw)
            ?: throw ToolArgumentException("at 不是合法的 ISO-8601 本地时间，应为 2026-11-03T08:00 这样的形式")
        if (atMillis <= clock()) throw ToolArgumentException("提醒时间 $raw 已经过去，请向用户确认一个将来的时间")
        // 重试同一句时不再二次排提醒。
        val key = "reminder_set:${text.trim()}|${raw.trim()}"
        effects?.previous(key)?.let { return it }
        reminders.schedule(text, atMillis)
        return buildJsonObject {
            put("ok", true)
            put("text", text)
            put("at", raw)
        }.toString().also { effects?.record(key, it) }
    }

    private suspend fun external(call: ToolCall, taskId: String, emit: (AgentEvent) -> Unit): String {
        val result = external?.call(taskId, call.name, call.argumentsJson) ?: return error("未知工具 ${call.name}")
        emit(AgentEvent.ToolCalled(taskId, call.name, result.ok, result.summary))
        return result.text
    }

    private suspend fun focus(
        args: JsonObject,
        run: suspend (String, List<String>, Int, String?) -> String,
    ): String {
        val action = JsonText.string(args, "action")?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: "start"
        if (action !in setOf("start", "stop", "status")) {
            return "action 只认 start、stop、status，收到的是「$action」。"
        }
        val apps = JsonText.string(args, "apps")
            ?.split(',', '，', ';', ' ', '、')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        // 模型偶尔把数字写成字符串，两种都收。
        val minutes = (JsonText.string(args, "minutes") ?: args["minutes"]?.toString()?.trim('"'))
            ?.toIntOrNull() ?: 30
        val returnTo = JsonText.string(args, "return_to")?.trim()?.takeIf { it.isNotEmpty() }
        return run(action, apps, minutes, returnTo)
    }

    private suspend fun phone(args: JsonObject): String {
        val goal = required(args, "goal")
        val skill = JsonText.string(args, "skill")
        // 同一个目标重试时不再跑一遍：把上次成功的 tool 结果原样交回模型。
        val key = "phone_task:${goal.trim()}|${skill?.trim().orEmpty()}"
        effects?.previous(key)?.let { return it }
        val finished = phoneTask(goal, skill)
        val result = buildJsonObject {
            put("success", finished.success)
            put("summary", finished.summary)
            put("steps", finished.steps)
        }.toString()
        if (finished.success) effects?.record(key, result)
        return result
    }

    /** 角色主动发图：描述可以留空，由 App 按当前语境决定拍什么。 */
    private suspend fun image(args: JsonObject, send: suspend (String, Boolean?) -> String): String {
        if (!usedCompanionTools.add(AgentTools.SEND_IMAGE)) {
            return "这一轮已经发过一张了，不用再发。"
        }
        effects?.previous(AgentTools.SEND_IMAGE)?.let { previous ->
            imageReceipt = previous
            return previous
        }
        val description = JsonText.string(args, "description").orEmpty()
        val selfie = when (val raw = JsonText.string(args, "selfie")?.trim()?.lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
        val result = send(description.trim(), selfie)
        imageReceipt = result
        // 成功和失败都写回回合状态：重试时模型必须看到上次到底发没发，不能靠猜。
        effects?.record(AgentTools.SEND_IMAGE, result)
        return result
    }

    /** 角色主动发动态：正文必须由角色自己写；配图也由她在这一次调用里决定。 */
    private suspend fun dynamic(args: JsonObject, post: suspend (String, DynamicPhoto?) -> String): String {
        if (!usedCompanionTools.add(AgentTools.POST_DYNAMIC)) {
            return "这一轮已经发过一条了，不用再发。"
        }
        effects?.previous(AgentTools.POST_DYNAMIC)?.let { return it }
        val text = required(args, "text").trim()
        if (text.isEmpty()) throw ToolArgumentException("text 不能为空")
        val kind = JsonText.string(args, "photo_kind").orEmpty().trim()
        val description = JsonText.string(args, "photo_description").orEmpty().trim()
        val photo = when {
            kind.isEmpty() && description.isEmpty() -> null
            kind.isEmpty() -> throw ToolArgumentException("配了图就要给 photo_kind（selfie / candid / scene）")
            description.isEmpty() -> throw ToolArgumentException("配了图就要给 photo_description")
            else -> DynamicPhoto(kind, description)
        }
        val result = post(text, photo)
        // 与 PostResult.Saved 的出口一致；被拦/失败不记，重试时还能再试。
        if (result.startsWith("动态") && result.contains("已经发出去了")) {
            effects?.record(AgentTools.POST_DYNAMIC, result)
        }
        return result
    }

    /** 看动态页：返回给模型的是可读的动态与评论全文，id 也在里面。 */
    private suspend fun readFeed(args: JsonObject, read: suspend (Int) -> String): String {
        val limit = ((args["limit"] as? JsonPrimitive)?.intOrNull ?: 10).coerceIn(1, 20)
        return buildJsonObject { put("result", read(limit)) }.toString()
    }

    private suspend fun likeFeed(args: JsonObject, like: suspend (String) -> String): String {
        val postId = required(args, "post_id").trim()
        if (postId.isEmpty()) throw ToolArgumentException("post_id 不能为空")
        // 一条动态赞一次；重试不再重复执行。
        val key = "feed_like:$postId"
        effects?.previous(key)?.let { return it }
        val result = buildJsonObject { put("result", like(postId)) }.toString()
        if (result.contains("已经赞") || result.contains("赞过")) effects?.record(key, result)
        return result
    }

    private suspend fun commentFeed(
        args: JsonObject,
        comment: suspend (String, String) -> String,
    ): String {
        val postId = required(args, "post_id").trim()
        if (postId.isEmpty()) throw ToolArgumentException("post_id 不能为空")
        val text = required(args, "text").trim()
        if (text.isEmpty()) throw ToolArgumentException("text 不能为空")
        // 同一回合对同一条动态只评论一次：重试换了措辞也不该再发一条。
        val key = "feed_comment:$postId"
        effects?.previous(key)?.let { return it }
        val result = buildJsonObject { put("result", comment(postId, text)) }.toString()
        if (result.contains("已经发出去了")) effects?.record(key, result)
        return result
    }

    private suspend fun replyFeed(
        args: JsonObject,
        reply: suspend (String, String, String) -> String,
    ): String {
        val postId = required(args, "post_id").trim()
        if (postId.isEmpty()) throw ToolArgumentException("post_id 不能为空")
        val commentId = required(args, "comment_id").trim()
        if (commentId.isEmpty()) throw ToolArgumentException("comment_id 不能为空")
        val text = required(args, "text").trim()
        if (text.isEmpty()) throw ToolArgumentException("text 不能为空")
        // 同一回合对同一条评论只回复一次。
        val key = "feed_reply:$postId:$commentId"
        effects?.previous(key)?.let { return it }
        val result = buildJsonObject { put("result", reply(postId, commentId, text)) }.toString()
        if (result.contains("已经发出去了")) effects?.record(key, result)
        return result
    }

    /**
     * 角色记下一件以后要回头问的事。
     *
     * [quote] 是用户的原话——角色得照抄，不能改写：兑现的时候要照着原话问回来。
     * [currentUser] 是这一轮用户刚说的话，用来核对那句原话。
     */
    private suspend fun followUp(
        args: JsonObject,
        currentUser: String,
        note: suspend (FollowUpNote) -> String,
    ): String {
        if (notedFollowUps >= MAX_FOLLOWUPS_PER_TURN) {
            return "这一轮已经记过 $MAX_FOLLOWUPS_PER_TURN 件了，不用再记。"
        }
        val topic = required(args, "topic").trim()
        if (topic.isEmpty()) throw ToolArgumentException("topic 不能为空")
        val quote = JsonText.string(args, "quote").orEmpty().trim()
        val raw = JsonText.string(args, "at")?.trim()?.takeIf { it.isNotEmpty() }
        val dueAt = raw?.let {
            ReminderTimes.parseAtMillis(it)
                ?: throw ToolArgumentException("at 不是合法的 ISO-8601 本地时间，应为 2026-12-01T09:00 这样的形式")
        }
        if (dueAt != null && dueAt <= clock()) {
            throw ToolArgumentException("那个时间已经过去了，想让我什么时候问？")
        }
        val forRole = JsonText.string(args, "for")?.trim()?.takeIf { it.isNotEmpty() }
        // 重试同一件：登记簿里的 id 带时间戳，重跑必然生成新 hook，所以先按内容查上一次的结果。
        val key = "note_followup:$topic|$quote|${dueAt ?: 0}|${forRole.orEmpty()}"
        effects?.previous(key)?.let { return it }
        notedFollowUps += 1
        val result = note(FollowUpNote(topic, quote, currentUser, dueAt, forRole))
        if (!result.startsWith("没记下")) effects?.record(key, result)
        return result
    }

    companion object {
        /** 一轮里最多记几件；再多就是角色在原地打转，不是真的有事要问。 */
        const val MAX_FOLLOWUPS_PER_TURN = 3
        /** [dev.lily.app.image.ChatImages.generateAndPost] 成功时的返回文本；只有它算副作用已完成。 */
        private const val IMAGE_SENT = "已经发出去了。"
    }
}
