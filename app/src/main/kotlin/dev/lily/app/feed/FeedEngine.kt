package dev.lily.app.feed

import dev.lily.agent.DayPart
import dev.lily.agent.LocalTimeContext
import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ModelRole
import dev.lily.app.image.FeedImagePrompt
import dev.lily.app.image.FeedPhotoKind
import dev.lily.app.life.FeedTexts
import dev.lily.app.life.LifeSettings
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.runtime
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 角色的文字动态：按自己的生活设定 + 设备本地时间生一条（模型可用就用模型），
 * 模型没配 / 调用失败 / 返回不合规时退回模板，永远不空着、不报错。
 *
 * 模型能同时给出配图规格（自拍 / 他拍 / 景物），按规格生成一张真实照片随动态发出；
 * 生图不可用或失败时退回纯文字，不挡发布。
 *
 * 时间一律取本机时区；不按钟点挡发布，模板仍按当前时段选词，避免「凌晨说早安」。
 */
class FeedEngine(
    private val store: FeedStore,
    private val settings: () -> RoleSettings,
    private val llm: LlmClientFactory,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** 昵称为空时的回退名（当前应用名）。 */
    private val appName: String = "",
    /** 角色的头像：没有外貌参考图时拿它当身份锚点。 */
    private val portraitFile: () -> File? = { null },
    /** 角色的外貌参考图：有就优先用它们锁脸。 */
    private val appearanceRefs: () -> List<File> = { emptyList() },
    /** 生图链路：返回图片字节；null 表示未配置或失败，调用方退回纯文字。 */
    private val generate: (suspend (prompt: String, references: List<File>, size: String) -> ByteArray?)? = null,
) {
    /** 一条待发布的动态：正文 + 可选的画面规格；[planned] 表示模型确实按 JSON 给过画面决定。 */
    internal data class Draft(val text: String, val photo: PhotoSpec? = null, val planned: Boolean = true)

    internal data class PhotoSpec(val kind: FeedPhotoKind, val description: String)

    companion object {
        const val MAX_PER_DAY = 3
        const val MIN_GAP_MILLIS = 4 * 60 * 60 * 1000L
        const val MAX_LENGTH = 80

        /**
         * 现场有别人在场，才轮得到「他拍」。
         *
         * 一个人吃饭、一个人走路时硬塞一张第三人称照片，会像有个隐形人跟着——
         * 这类线索只在生活设定和画面描述里找，找不到就退回自拍。
         */
        internal val COMPANION_CUE = Regex(
            "(朋友|同事|同学|家人|闺蜜|男友|女友|对象|伴侣|室友|一起|聚会|约会|同行|大家|我们|" +
                "和.{0,4}(吃|喝|逛|看|聊|玩)|(帮|替|给).{0,2}拍)",
        )
    }

    private val refreshLock = Mutex()
    private val _writing = MutableStateFlow(false)
    val writing: StateFlow<Boolean> = _writing.asStateFlow()

    /** 打开动态页时调用；已有一条够新的动态就什么都不做。 */
    fun refresh() {
        if (_writing.value) return
        scope.launch(Dispatchers.IO) { runCatching { refreshNow() } }
    }

    /** 可等待版本，便于单测。 */
    suspend fun refreshNow(): FeedStore.Post? {
        if (!refreshLock.tryLock()) return null
        try {
            if (store.loadFailed.value) return null
            val current = settings()
            val life = current.life.trimmed()
            if (life.isEmpty) return null
            val now = clock()
            if (!shouldPost(now, store.posts.value)) return null
            _writing.value = true
            val part = partAt(now)
            val fromModel = if (current.runtime.chat().available) {
                try {
                    modelDraft(current, life, part, now)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            currentCoroutineContext().ensureActive()
            val draft = fromModel ?: Draft(FeedTexts.template(life, part, now), planned = false)
            // 模型没按格式给画面决定时追一句「这条配什么图」，免得整条链路永远没有图。
            val canIllustrate = generate != null && current.image.enabled
            val spec = draft.photo ?: if (!draft.planned && fromModel != null && canIllustrate) {
                runCatching { photoSpecFromModel(current, draft.text) }.getOrNull()
            } else {
                null
            }
            // 先落文字，再补图：生图失败、超时或提交失败都不能让整条动态消失。
            currentCoroutineContext().ensureActive()
            val post = store.addHer(
                draft.text,
                now,
                if (fromModel != null) FeedStore.SOURCE_MODEL else FeedStore.SOURCE_TEMPLATE,
            ) ?: return null
            if (spec != null) {
                val path = photoFor(spec, life, now).firstOrNull()
                // 补图失败时由 store 负责删掉这张没人引用的文件，这里不用再记清理顺序。
                if (path != null) store.attachImage(post.id, path)
            }
            return store.posts.value.firstOrNull { it.id == post.id } ?: post
        } finally {
            _writing.value = false
            refreshLock.unlock()
        }
    }

    fun shouldPost(now: Long, posts: List<FeedStore.Post>): Boolean {
        val zoned = Instant.ofEpochMilli(now).atZone(zone)
        val today = zoned.toLocalDate()
        val characterPosts = posts.filter { it.author == FeedStore.AUTHOR_HER }
        val todayCount = characterPosts.count { localDate(it.at) == today }
        if (todayCount >= MAX_PER_DAY) return false
        val last = characterPosts.maxOfOrNull { it.at } ?: 0L
        return last == 0L || now - last >= MIN_GAP_MILLIS
    }

    /**
     * 用户明确让角色发一条时用：只守每天上限，不再被「刚自动发过一条」的 4 小时间隔挡住。
     *
     * 自动发动态仍走 [shouldPost]；否则角色会在用户开口前刚发完一条，然后拒绝用户的要求，
     * 表面看就像照片发不出去。
     */
    fun shouldPostExplicit(now: Long, posts: List<FeedStore.Post>): Boolean {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val todayCount = posts.count { it.author == FeedStore.AUTHOR_HER && localDate(it.at) == today }
        return todayCount < MAX_PER_DAY
    }

    fun partAt(now: Long): DayPart = LocalTimeContext.dayPart(Instant.ofEpochMilli(now).atZone(zone).hour)

    private fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    private suspend fun modelDraft(settings: RoleSettings, life: LifeSettings, part: DayPart, now: Long): Draft? {
        val request = ChatRequest(
            listOf(
                ChatMessage.system(
                    "你在写一条只给自己看的日常动态，会显示在「动态」页。只输出一个 JSON 对象，不要解释：" +
                        "{\"text\":\"动态正文\",\"photo\":{\"kind\":\"selfie|candid|scene\",\"description\":\"画面内容\"}}；" +
                        "不想配图时 photo 写 null。" +
                        "正文要求：中文，1–2 句，不超过 45 字；写今天做了什么、看了什么、心情如何；用第一人称；" +
                        "不写问候语（不要出现早安、晚安、早点睡）；不编造设定里没有的地点、宠物或事件；" +
                        "严格按给出的时段写。" +
                        "配图要求：大约一半的动态值得配一张照片，必须是真实生活照而不是插画。" +
                        "selfie 是手机前置摄像头自拍（手持近景、轻微广角），不是对镜自拍，画面里不能有镜子和反光；" +
                        "脸严格保持头像的样子，只换衣服、场景和动作。" +
                        "candid 是别人替你拍，只有现场确实有另一个人能替你拍时才用（有同伴、有人帮忙），" +
                        "独自一人时不要用 candid。" +
                        "拍景物、小动物、宠物、日常物件时用 scene，正常拍摄视角，画面里不要有你的正脸。" +
                        "description 用一句中文说清镜头里有什么。",
                ),
                ChatMessage.user(userPrompt(life, part, now)),
            ),
        )
        val text = llm.create(settings.runtime.chatModel(ModelRole.CHAT).copy(temperature = ModelTuning.FEED)).complete(request).text
        return parseDraft(text)
    }

    /** 解析模型的 JSON；老模型只给正文时按纯文字处理，解析不出正文返回 null 交给模板。 */
    internal fun parseDraft(raw: String): Draft? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start >= 0 && end > start) {
            val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull()
            val body = obj?.let { sanitize(it.optString("text")) }
            // 有 JSON 外壳但解析不出正文：别把花括号和字段名当成动态发出去。
            return if (obj != null && body != null) Draft(body, parsePhoto(obj.opt("photo"))) else null
        }
        return sanitize(raw)?.let { Draft(it, planned = false) }
    }

    private fun parsePhoto(value: Any?): PhotoSpec? {
        val obj = value as? JSONObject ?: return null
        val kind = FeedPhotoKind.of(obj.optString("kind")) ?: return null
        return PhotoSpec(kind, obj.optString("description").trim().take(80))
    }

    /** 生活设定或画面描述里有没有「另有一个人在场」的线索。 */
    internal fun hasCompanion(life: LifeSettings, description: String): Boolean =
        COMPANION_CUE.containsMatchIn(listOf(life.doing, life.bio, description).joinToString(" "))

    /** 按规格生成一张并落进 `feed/images`；任何一步失败都返回空列表，动态照常发文字。 */
    private suspend fun photoFor(spec: PhotoSpec, life: LifeSettings, now: Long): List<String> {
        val current = settings()
        val image = current.image
        val generator = generate ?: return emptyList()
        if (!image.enabled) return emptyList()
        // 和 referenceImages 同一口径：只看真实存在的图，索引里残留的失效路径不算。
        val hasReference = dev.lily.app.image.ImageReferences.usable(appearanceRefs()).isNotEmpty() ||
            dev.lily.app.image.ImageReferences.usable(listOfNotNull(portraitFile())).isNotEmpty()
        // 自拍/他拍要参考图锁长相；没有参考图或不许露脸时改拍景物，别硬塞一张没有脸的自拍。
        val kind = when {
            spec.kind != FeedPhotoKind.SCENE && (!hasReference || !image.includeSelfie) ->
                FeedPhotoKind.SCENE
            // 他拍必须有第二个人在场：设定和画面描述里都找不到同伴，就按自拍处理。
            spec.kind == FeedPhotoKind.CANDID && !hasCompanion(life, spec.description) ->
                FeedPhotoKind.SELFIE
            else -> spec.kind
        }
        // 参考图：有外貌参考图就以它们为准，没有才用头像。
        val references = referenceImages(kind)
        val prompt = FeedImagePrompt.build(
            kind = kind,
            description = spec.description,
            name = current.persona.nameOr(appName),
            life = life,
            at = Instant.ofEpochMilli(now).atZone(zone).toLocalDateTime(),
            referenceCount = references.size,
        )
        val bytes = try {
            generator.invoke(
                prompt,
                references,
                // 人像竖图 4:5（1536×1920）；景物横图 4:3（2048×1536）。
                if (kind == FeedPhotoKind.SCENE) "2048x1536" else "1536x1920",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val path = bytes?.let { store.saveImage(it) } ?: return emptyList()
        return listOf(path)
    }

    /**
     * 景物照不需要人像参考图；其余有角色外貌参考图就以它们为准（可多张），
     * 没有才用头像。用户自己发的动态照片不参与，免得把角色锁成另一个人的长相。
     */
    private fun referenceImages(kind: FeedPhotoKind): List<File> {
        if (kind == FeedPhotoKind.SCENE) return emptyList()
        val appearance = dev.lily.app.image.ImageReferences.usable(appearanceRefs())
        if (appearance.isNotEmpty()) return appearance
        return dev.lily.app.image.ImageReferences.usable(listOfNotNull(portraitFile()))
    }

    /**
     * 工具发出的动态是模型在聊天里写好的文字，没有画面规格；
     * 发布后再异步问一句「这条该配什么图」，补一张上去，失败就保持纯文字。
     */
    fun attachPhoto(postId: String) {
        scope.launch(Dispatchers.IO) { runCatching { attachPhotoNow(postId) } }
    }

    suspend fun attachPhotoNow(postId: String): String? {
        val current = settings()
        if (!current.image.enabled || generate == null) return null
        val post = store.posts.value.firstOrNull {
            it.id == postId && it.author == FeedStore.AUTHOR_HER && it.images.isEmpty()
        } ?: return null
        val body = post.text.trim()
        if (body.isEmpty()) return null
        val spec = if (current.runtime.chat().available) {
            runCatching { photoSpecFromModel(current, body) }.getOrNull()
        } else {
            null
        } ?: PhotoSpec(FeedPhotoKind.SCENE, body)
        val path = photoFor(spec, current.life.trimmed(), post.at).firstOrNull() ?: return null
        // 动态已经不在了或已经有图：store 会顺手删掉这张，不留孤儿图。
        if (!store.attachImage(postId, path)) return null
        return path
    }

    private suspend fun photoSpecFromModel(settings: RoleSettings, body: String): PhotoSpec? {
        val request = ChatRequest(
            listOf(
                ChatMessage.system(
                    "为一条生活动态配一张照片。只输出 JSON：{\"kind\":\"selfie|candid|scene\",\"description\":\"画面内容\"}。" +
                        "selfie 是手机前置自拍（手持近景、轻微广角），不是对镜自拍；" +
                        "candid 是别人替你拍，只有现场确实有另一个人时才用，独自一人不要用；" +
                        "拍景物、小动物、宠物、日常物件时用 scene，正常拍摄视角，画面里不要有你的正脸。" +
                        "description 用一句中文说清镜头里有什么，不超过 40 字。",
                ),
                ChatMessage.user("动态正文：$body"),
            ),
        )
        val raw = llm.create(settings.runtime.chatModel(ModelRole.CHAT).copy(temperature = ModelTuning.FEED)).complete(request).text
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val obj = runCatching { JSONObject(raw.substring(start, end + 1)) }.getOrNull() ?: return null
        return parsePhoto(obj)
    }

    private fun userPrompt(life: LifeSettings, part: DayPart, now: Long): String = buildString {
        append("现在：").append(LocalTimeContext.describe(now, zone)).append("（只为区分时段，不要把时间写进正文）。\n")
        append("我的生活设定：\n")
        if (life.city.isNotBlank()) append("- 城市：").append(life.city).append('\n')
        if (life.doing.isNotBlank()) append("- 在做什么：").append(life.doing).append('\n')
        if (life.routine.isNotBlank()) append("- 作息：").append(life.routine).append('\n')
        if (life.pet.isNotBlank()) append("- 宠物：").append(life.pet).append('\n')
        if (life.media.isNotBlank()) append("- 在读 / 在追：").append(life.media).append('\n')
        if (life.bio.isNotBlank()) append("- 一句自述：").append(life.bio).append('\n')
        append("时段：").append(part.label).append("（").append(part.range).append("）。")
    }

    /** 只留第一行正文；含错时段问候或过长时判为不合规，交给模板。 */
    fun sanitize(raw: String): String? {
        val line = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return null
        if (FeedTexts.FORBIDDEN.any { line.contains(it) }) return null
        val cleaned = line.trim('"', '“', '”', '\'', '「', '」', ' ').replace(Regex("^动态[:：]"), "").trim()
        if (cleaned.isEmpty() || cleaned.length > MAX_LENGTH) return null
        return cleaned.ifBlank { null }
    }
}
