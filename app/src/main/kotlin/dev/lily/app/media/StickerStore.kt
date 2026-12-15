package dev.lily.app.media

import android.content.res.AssetManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/**
 * 本机表情素材库：`<files>/stickers/<id>.<ext>` 存图片，`index.json` 存分组、名称、标签、用量。
 * 不联网、不同步；删除只影响本机素材库，聊天记录里的旧消息不受影响。
 *
 * 聊天记录里的表情气泡直接引用素材文件路径，所以删除时要把这个路径的引用数算进来：
 * 还有历史消息在用时只摘索引、保留文件，没有引用时才连文件一起删。
 */
class StickerStore(
    private val dir: File,
    /** 某个素材文件在本机聊天记录里被引用的条数；装配时注入，单测可传假实现。 */
    private val references: (path: String) -> Int = { 0 },
) {

    data class Sticker(
        val id: String,
        val file: String,
        val name: String,
        val tags: List<String>,
        val animated: Boolean,
        val uses: Int,
        /** 所属分组；旧 index 没有这个字段时回落到 [DEFAULT_GROUP_ID]。 */
        val groupId: String = DEFAULT_GROUP_ID,
        /** 这一张的含义：一句话说明什么时候用它。旧 index 没有这个字段时为空。 */
        val meaning: String = "",
    )

    /**
     * 一个表情分组。id 稳定，改名只改 [name]，已归组的表情不受影响。
     * [parentId] 非空表示这是官方大组下的子组；用户自建组与默认组都是顶级组。
     */
    data class Group(val id: String, val name: String, val parentId: String? = null) {
        /** Unicode 官方分组由素材目录带进来，不允许在表情管理里改名。 */
        val official: Boolean get() = id.startsWith(OFFICIAL_GROUP_PREFIX)
    }

    /** 随包内置的一张表情：id 固定，asset 是 APK 内路径，name 兼作提示词里的情绪说明。 */
    data class Bundled(
        val id: String,
        val asset: String,
        val name: String,
        val tags: List<String>,
        val groupId: String = DEFAULT_GROUP_ID,
    )

    private data class Catalog(val groups: List<Group>, val stickers: List<Bundled>)

    companion object {
        /** 设计稿里的四个发送标签；导入默认进 [UNSORTED]。 */
        val PRESET_TAGS = listOf("常用", "安抚", "开心", "晚安")
        const val UNSORTED = "未分组"
        const val ALL = "全部"

        /**
         * 默认分组：内置表情、导入的表情和旧数据都落在这里。
         * id 固定，改名不影响已归组的表情；这个组永远存在且排在最前。
         */
        const val DEFAULT_GROUP_ID = "grp-default"
        const val DEFAULT_GROUP_NAME = "默认"
        const val MAX_GROUP_NAME = 10
        /** 一张表情的含义最多 30 个字：够说清「什么时候用它」，再多就不是标注了。 */
        const val MAX_MEANING = 30

        /** 内置表情只种一次；用户删掉后不会再复活。v2 = 全量 Fluent 表情。 */
        const val BUNDLED_MARKER = ".bundled-v2"

        /** 旧版只随包带了 12 个 Fluent 表情；有这个标记说明用户可能已经删过其中一些。 */
        private const val LEGACY_MARKER = ".bundled-v1"

        /** Unicode 官方分组 id 前缀；带这个前缀的组只读，不能改名。 */
        const val OFFICIAL_GROUP_PREFIX = "grp-unicode-"

        /** 官方分组迁移只做一次：用户之后把内置表情挪回默认组，也不会被再次搬走。 */
        private const val GROUP_MIGRATION_MARKER = ".unicode-groups-v1"

        /** 旧版内置的情绪分组 id；这些组里的内置表情迁到官方子组，空组随后移除。 */
        val LEGACY_BUILTIN_GROUP_IDS = setOf(
            "grp-fluent-joy", "grp-fluent-love", "grp-fluent-sad", "grp-fluent-angry",
            "grp-fluent-surprise", "grp-fluent-tired", "grp-fluent-playful", "grp-fluent-comfort",
            "grp-fluent-praise", "grp-fluent-food", "grp-fluent-animal", "grp-fluent-nature",
            "grp-fluent-travel", "grp-fluent-activity", "grp-fluent-object", "grp-fluent-symbol",
            "grp-fluent-flag", "grp-fluent-hand", "grp-fluent-people", "grp-fluent-other",
        )

        /** 旧情绪组转成标签后，打「安抚」「夸夸」仍然能命中联想。 */
        private val LEGACY_EMOTION_GROUP_NAMES = mapOf(
            "grp-fluent-joy" to "开心",
            "grp-fluent-love" to "爱意",
            "grp-fluent-sad" to "难过",
            "grp-fluent-angry" to "生气",
            "grp-fluent-surprise" to "惊讶",
            "grp-fluent-tired" to "疲惫",
            "grp-fluent-playful" to "调皮",
            "grp-fluent-comfort" to "安抚",
            "grp-fluent-praise" to "夸夸",
        )

        /** 随包目录：中文名、标签、分组与素材路径都在这里，Kotlin 侧不再硬编码上千条。 */
        const val CATALOG_ASSET = "stickers/fluent/catalog.json"

        /** 旧版 12 个内置表情的 id：升级时原地改分组，不换 id、不动文件。 */
        val LEGACY_FLUENT_IDS = setOf(
            "st-fluent-happy", "st-fluent-shy", "st-fluent-speechless", "st-fluent-hug",
            "st-fluent-sleep", "st-fluent-angry", "st-fluent-curious", "st-fluent-wronged",
            "st-fluent-proud", "st-fluent-tired", "st-fluent-miss", "st-fluent-eat",
        )
    }

    private val indexFile = File(dir, "index.json")
    private val _stickers = MutableStateFlow<List<Sticker>>(emptyList())
    val stickers: StateFlow<List<Sticker>> = _stickers.asStateFlow()
    private val _groups = MutableStateFlow(List(1) { Group(DEFAULT_GROUP_ID, DEFAULT_GROUP_NAME) })
    /** 默认组永远在第一个，其余按创建顺序。 */
    val groups: StateFlow<List<Group>> = _groups.asStateFlow()

    init {
        reload()
    }

    /** 导入 / 恢复后重新读 index；素材文件已经由导入器落地。 */
    fun reload() {
        val loaded = read()
        _stickers.value = loaded.stickers
        _groups.value = loaded.groups
    }

    /**
     * 首次启动（或恢复旧备份后）把内置表情复制进素材库，并把官方分组落到本机。
     *
     * 内置素材只在 [BUNDLED_MARKER] 不存在时种入；已存在的 id 不覆盖，用户删掉的内置表情
     * 也不会在下次启动时复活。整批资源都成功才写标记，缺资源时下次启动会重试。
     * 分组迁移（旧情绪组 → Unicode 官方子组）只做一次，写入 [GROUP_MIGRATION_MARKER] 后不再执行。
     * 返回本次新增的表情数量。
     */
    @Synchronized
    fun seedBundled(assets: AssetManager): Int {
        if (!dir.exists() && !dir.mkdirs()) return 0
        val catalog = runCatching { readCatalog(assets) }.getOrNull() ?: return 0
        val hadLegacy = File(dir, LEGACY_MARKER).isFile
        // 官方组每次启动都按目录补齐并排到默认组之后；用户自建组原样跟在后面。
        val aliases = bindGroups(catalog.groups)
        var added = 0
        if (!File(dir, BUNDLED_MARKER).isFile) {
            val existing = _stickers.value.associateBy { it.id }.toMutableMap()
            val next = _stickers.value.toMutableList()
            var failed = false
            catalog.stickers.forEach { seed ->
                if (existing[seed.id] != null) return@forEach
                // 旧版里被用户删掉的内置表情，升级成全量时不要复活。
                if (hadLegacy && seed.id in LEGACY_FLUENT_IDS) return@forEach
                val extension = seed.asset.substringAfterLast('.', "png").lowercase()
                val target = File(dir, "${seed.id}.$extension")
                val ok = target.isFile || runCatching {
                    assets.open(seed.asset).use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                }.isSuccess
                if (!ok) {
                    failed = true
                    return@forEach
                }
                val sticker = Sticker(
                    id = seed.id,
                    file = target.absolutePath,
                    name = seed.name.take(10),
                    tags = seed.tags,
                    animated = false,
                    uses = 0,
                    groupId = aliases[seed.groupId] ?: DEFAULT_GROUP_ID,
                )
                next += sticker
                existing[seed.id] = sticker
                added++
            }
            if (added > 0) {
                _stickers.value = next
                persist()
            }
            if (!failed) runCatching { File(dir, BUNDLED_MARKER).writeText("1") }
        }
        if (!File(dir, GROUP_MIGRATION_MARKER).isFile) {
            migrateOfficialGroups(catalog.stickers.associateBy { it.id })
            runCatching { File(dir, GROUP_MIGRATION_MARKER).writeText("1") }
        }
        return added
    }

    /**
     * 把旧内置组里的内置表情搬到官方子组。只在 [GROUP_MIGRATION_MARKER] 不存在时执行：
     * id、文件名、中文名、用量都不动；用户自己挪进自建组的表情也保持原样。
     * 旧情绪组名追加成标签，让「安抚」「夸夸」这类词继续能命中联想。
     */
    private fun migrateOfficialGroups(bundled: Map<String, Bundled>) {
        var changed = false
        val next = _stickers.value.map { sticker ->
            val seed = bundled[sticker.id] ?: return@map sticker
            val legacyGroup = sticker.groupId in LEGACY_BUILTIN_GROUP_IDS || sticker.groupId == DEFAULT_GROUP_ID
            if (!legacyGroup) return@map sticker
            val target = seed.groupId
            val extra = LEGACY_EMOTION_GROUP_NAMES[sticker.groupId]
            val tags = if (extra != null && extra !in sticker.tags) sticker.tags + extra else sticker.tags
            if (target == sticker.groupId && tags == sticker.tags) sticker else {
                changed = true
                sticker.copy(groupId = target, tags = tags)
            }
        }
        if (changed) _stickers.value = next
        // 旧内置组搬空后移除；如果用户往里放过自己的表情，保留这个组。
        val used = _stickers.value.mapTo(HashSet()) { it.groupId }
        val groups = _groups.value.filterNot { it.id in LEGACY_BUILTIN_GROUP_IDS && it.id !in used }
        if (groups != _groups.value) {
            _groups.value = groups
            changed = true
        }
        if (changed) persist()
    }

    /**
     * 随包分组按 id 落到本机，并按「默认组 → 9 个官方大组（目录顺序）→ 用户自建组」重排。
     * 官方组 id 是稳定的，绝不按名字合并，免得用户自建的同名组把官方层级拆散。
     */
    private fun bindGroups(bundled: List<Group>): Map<String, String> {
        val known = _groups.value.associateBy { it.id }.toMutableMap()
        bundled.forEach { group -> known.putIfAbsent(group.id, group) }
        val officialIds = bundled.mapTo(HashSet()) { it.id }
        val default = known[DEFAULT_GROUP_ID] ?: Group(DEFAULT_GROUP_ID, DEFAULT_GROUP_NAME)
        val official = bundled.mapNotNull { known[it.id] }
        val rest = known.values.filter { it.id != DEFAULT_GROUP_ID && it.id !in officialIds }
        _groups.value = listOf(default) + official + rest
        return bundled.associate { it.id to it.id }
    }

    private fun readCatalog(assets: AssetManager): Catalog {
        val text = assets.open(CATALOG_ASSET).bufferedReader().use { it.readText() }
        val root = JSONObject(text)
        val groups = mutableListOf<Group>()
        root.optJSONArray("groups")?.let { array ->
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim().take(MAX_GROUP_NAME)
                if (id.isBlank() || name.isBlank()) continue
                if (groups.any { it.id == id }) continue
                val parentId = o.optString("parentId").trim().takeIf { it.isNotBlank() }
                groups += Group(id, name, parentId)
            }
        }
        val stickers = mutableListOf<Bundled>()
        root.optJSONArray("stickers")?.let { array ->
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val asset = o.optString("asset").trim()
                val name = o.optString("name").trim()
                if (id.isBlank() || asset.isBlank() || name.isBlank()) continue
                val tags = o.optJSONArray("tags")?.let { a ->
                    (0 until a.length()).map { a.optString(it).trim() }.filter { it.isNotBlank() }
                }.orEmpty()
                stickers += Bundled(id, asset, name, tags, o.optString("groupId").ifBlank { DEFAULT_GROUP_ID })
            }
        }
        return Catalog(groups, stickers)
    }

    /** 把所有出现过的标签按预设顺序排前面，其余按字母序。 */
    fun tags(): List<String> {
        val seen = _stickers.value.flatMap { it.tags }.toSet()
        val preset = PRESET_TAGS.filter { it in seen }
        val rest = (seen - preset.toSet()).sorted()
        return preset + rest
    }

    /** 按分组整理，默认组永远在前；空组也保留，管理页要能继续往里放表情。 */
    fun sections(): List<Pair<Group, List<Sticker>>> =
        _groups.value.map { group -> group to _stickers.value.filter { it.groupId == group.id } }

    /** 面板和管理页显示的组名：官方子组带上大组前缀，例如「笑脸与情感 · 担忧」。 */
    fun groupLabel(group: Group): String =
        group.parentId
            ?.let { parent -> _groups.value.firstOrNull { it.id == parent }?.name }
            ?.let { "$it · ${group.name}" }
            ?: group.name

    /** 管理页可改名的组：官方大组/子组只读，默认组和用户自建组可管。 */
    fun editableGroups(): List<Group> = _groups.value.filterNot { it.official }

    /** 表情编辑里可选的组：官方子组 + 默认组 + 用户自建组，9 个大组只是容器不直接挂表情。 */
    fun selectableGroups(): List<Group> =
        _groups.value.filter { it.parentId != null || !it.official }

    /** 新建分组；名字去空白后为空、或与已有分组重名时返回 null。 */
    @Synchronized
    fun createGroup(rawName: String): Group? {
        val name = rawName.trim().take(MAX_GROUP_NAME)
        if (name.isEmpty() || _groups.value.any { it.name == name }) return null
        val group = Group("grp-" + UUID.randomUUID().toString().take(8), name)
        _groups.value = _groups.value + group
        persist()
        return group
    }

    /** 改分组名；id 不变，已归组的表情跟着显示新名字，不需要逐个改。 */
    @Synchronized
    fun renameGroup(id: String, rawName: String): Boolean {
        val name = rawName.trim().take(MAX_GROUP_NAME)
        val current = _groups.value.firstOrNull { it.id == id } ?: return false
        if (current.official) return false
        if (name.isEmpty()) return false
        if (name == current.name) return true
        if (_groups.value.any { it.id != id && it.name == name }) return false
        _groups.value = _groups.value.map { if (it.id == id) it.copy(name = name) else it }
        persist()
        return true
    }

    /** 把表情换到另一个组；目标组不存在时不动并返回 false。 */
    @Synchronized
    fun setGroup(stickerId: String, groupId: String): Boolean {
        if (_groups.value.none { it.id == groupId }) return false
        var changed = false
        _stickers.value = _stickers.value.map {
            if (it.id == stickerId && it.groupId != groupId) {
                changed = true
                it.copy(groupId = groupId)
            } else {
                it
            }
        }
        if (changed) persist()
        return changed
    }

    /**
     * 打字联想：按中文名与情绪/场景标签匹配，返回最像的几个表情。
     *
     * 名字精确命中排最前；「难过」「被夸」「晚安」这类标签命中同样算数，
     * 用户打一句「今天好难过」也能出对应表情。空串不联想。
     */
    fun suggest(text: String, limit: Int = 8): List<Sticker> {
        val query = text.trim()
        if (query.isEmpty() || query.length > 40) return emptyList()
        val ranked = _stickers.value
            .mapNotNull { sticker -> matchScore(sticker, query)?.let { sticker to it } }
            .sortedWith(
                compareByDescending<Pair<Sticker, Int>> { it.second }
                    .thenByDescending { it.first.uses }
                    .thenBy { it.first.name.length },
            )
        // 同一张表情的肤色变体最多出 3 个，避免候选条被一排「难过·浅肤」占满。
        val picked = mutableListOf<Sticker>()
        val perBase = HashMap<String, Int>()
        for ((sticker, _) in ranked) {
            val base = sticker.name.substringBefore('·')
            val count = perBase[base] ?: 0
            if (count >= 3) continue
            picked += sticker
            perBase[base] = count + 1
            if (picked.size >= limit) break
        }
        return picked
    }

    /** 名字 / 标签与输入的相关度；0 表示不相关。 */
    private fun matchScore(sticker: Sticker, query: String): Int? {
        var best = 0
        if (sticker.name == query) best = 100
        else if (query.length >= 2 && sticker.name.contains(query)) best = 70
        else if (sticker.name.length >= 2 && query.contains(sticker.name)) best = 65
        sticker.tags.forEach { tag ->
            best = maxOf(
                best,
                when {
                    tag == query -> 95
                    query.length >= 2 && tag.contains(query) -> 85
                    tag.length >= 2 && query.contains(tag) -> 78
                    else -> 0
                },
            )
        }
        return best.takeIf { it > 0 }
    }

    /**
     * 提示词里给模型看的精简目录：按分组组织，只挑和这一轮最相关的几组。
     *
     * 上千个表情不能全塞进系统提示：先用 [query] 给分组打分，命中情绪词 / 场景词的分组优先，
     * 每组只列少量代表；组名本身就是场景线索（难过、安抚、晚安…）。
     * 只有默认名「表情」且标签只有「未分组」的旧素材不列进目录（面板里仍然可用）；
     * 空库返回空串，不占提示词。
     */
    fun catalogNote(query: String = "", maxGroups: Int = 3, maxStickers: Int = 36): String {
        val all = _stickers.value
        val curated = all.filterNot { it.name == "表情" && it.tags.all { tag -> tag == UNSORTED } }
        val shown = curated.ifEmpty { all }
        if (shown.isEmpty()) return ""
        val allowed = shown.mapTo(HashSet()) { it.id }
        val sections = sections().mapNotNull { (group, items) ->
            val kept = items.filter { it.id in allowed }
            if (kept.isEmpty()) null else group to kept
        }
        if (sections.isEmpty()) return ""
        val q = query.trim()
        val scored = sections.map { (group, items) ->
            val label = groupLabel(group)
            val groupHit = when {
                q.isBlank() -> 0
                group.name == q || label == q -> 130
                group.name.length >= 2 && q.contains(group.name) -> 110
                label.length >= 2 && q.contains(label) -> 110
                else -> 0
            }
            val stickerBest = items.maxOfOrNull { matchScore(it, q) ?: 0 } ?: 0
            Triple(group, items, groupHit + stickerBest)
        }
        val selected = scored.filter { it.third > 0 }
            .sortedByDescending { it.third }
            .ifEmpty { scored }
            .take(maxGroups)
        if (selected.isEmpty()) return ""
        val perGroup = (maxStickers / selected.size).coerceIn(1, 14)
        return buildString {
            append("### 可用表情包（只补充语气，不能替代图片）\n")
            append("分组按 Unicode 官方 emoji 分类，只挑了和当前这句话最相关的几组；格式是 `id：名字（适合的场景/近义词）`：\n")
            selected.forEach { (group, items, _) ->
                append("【").append(groupLabel(group)).append("】\n")
                val picked = items.sortedWith(
                    compareByDescending<Sticker> { matchScore(it, q) ?: 0 }
                        .thenByDescending { it.uses },
                ).take(perGroup)
                picked.forEach { sticker ->
                    append("- ").append(sticker.id).append("：").append(sticker.name)
                    val tags = sticker.tags.filter { it != UNSORTED }
                    if (tags.isNotEmpty()) append("（").append(tags.joinToString("、")).append("）")
                    if (sticker.meaning.isNotBlank()) append("——").append(sticker.meaning)
                    append("\n")
                }
            }
            append("只在轻松闲聊里用；安慰、被夸、撒娇、晚安、吃饭这些场景最常见。正经事、求助、或者用户要图片时不要发表情。\n")
            append("想补一个表情时，才在正文里单独写 [[sticker:id]]，id 必须逐字照抄上面的列表，一条最多一个；客户端会从正文里去掉标记并发出表情。不要解释这个标记。\n")
            append("表情包不能当图片用：用户要照片、自拍、图，或让你画图时，先用 send_image 把图发出去；没有 send_image 就如实说发不了图。不要用表情包顶替图片，也不要在发图之前先发表情包。\n")
        }
    }

    /**
     * 复制 [source] 到素材库并归到默认分组。返回新增的表情；源文件不存在或复制失败时为 null。
     * [name] 取文件名（去掉扩展名），过长会截断到 10 个字；[meaning] 是这一张的含义，可留空。
     */
    @Synchronized
    fun add(source: File, name: String, animated: Boolean, meaning: String = ""): Sticker? {
        if (!source.isFile) return null
        if (!dir.exists() && !dir.mkdirs()) return null
        val ext = source.extension.lowercase().ifBlank { "png" }
        val id = "st-" + UUID.randomUUID().toString().take(8)
        val target = File(dir, "$id.$ext")
        try {
            source.copyTo(target, overwrite = true)
        } catch (e: Exception) {
            return null
        }
        val sticker = Sticker(
            id = id,
            file = target.absolutePath,
            name = name.trim().take(10).ifBlank { "表情" },
            tags = listOf(UNSORTED),
            animated = animated,
            uses = 0,
            meaning = meaning.trim().take(MAX_MEANING),
        )
        _stickers.value = _stickers.value + sticker
        persist()
        return sticker
    }

    /** 改这一张的名字和含义；空名字回落到「表情」。 */
    @Synchronized
    fun update(id: String, name: String, meaning: String) {
        _stickers.value = _stickers.value.map {
            if (it.id == id) {
                it.copy(name = name.trim().take(10).ifBlank { "表情" }, meaning = meaning.trim().take(MAX_MEANING))
            } else {
                it
            }
        }
        persist()
    }

    /** 每发送一次用量加一；面板的「常用」就是按用量排。 */
    @Synchronized
    fun bumpUse(id: String) {
        _stickers.value = _stickers.value.map { if (it.id == id) it.copy(uses = it.uses + 1) else it }
        persist()
    }

    /** 覆盖标签集合；空集合回落到「未分组」。 */
    @Synchronized
    fun setTags(id: String, tags: List<String>) {
        val clean = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        _stickers.value = _stickers.value.map {
            if (it.id == id) it.copy(tags = clean.ifEmpty { listOf(UNSORTED) }) else it
        }
        persist()
    }

    /** 这个表情在本机聊天记录里的引用条数；面板删除前用它如实告知影响。 */
    fun referenceCount(id: String): Int =
        _stickers.value.firstOrNull { it.id == id }?.let { refsTo(it.file) } ?: 0

    /**
     * 从表情库删除，返回删除前的聊天引用条数。
     *
     * 还有历史消息引用时只摘索引、保留文件：旧气泡继续显示原表情，聊天记录一条不少。
     * 没有引用时才连文件一起删。引用数算不出来时按「仍被引用」处理——宁可留下一个文件，
     * 也不能让聊天里的表情变成「已删除」。
     */
    @Synchronized
    fun remove(id: String): Int {
        val hit = _stickers.value.firstOrNull { it.id == id } ?: return 0
        val refs = refsToOrNull(hit.file)
        if (refs == 0) File(hit.file).delete()
        _stickers.value = _stickers.value.filterNot { it.id == id }
        persist()
        return refs ?: 0
    }

    private fun refsTo(path: String): Int = refsToOrNull(path) ?: 0

    /** null 表示引用数没算出来，调用方不能把它当成 0。 */
    private fun refsToOrNull(path: String): Int? = runCatching { references(path) }.getOrNull()

    private data class Loaded(val stickers: List<Sticker>, val groups: List<Group>)

    private fun read(): Loaded {
        val defaultGroup = Group(DEFAULT_GROUP_ID, DEFAULT_GROUP_NAME)
        if (!indexFile.isFile) return Loaded(emptyList(), listOf(defaultGroup))
        return try {
            val root = JSONObject(indexFile.readText())
            // 旧 index 没有 groups 字段：只保留默认组；有的话按写入顺序读，默认组仍排最前。
            val parsed = mutableListOf<Group>()
            root.optJSONArray("groups")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    val name = o.optString("name").trim().take(MAX_GROUP_NAME)
                    if (id.isBlank() || name.isBlank()) continue
                    if (parsed.any { it.id == id }) continue
                    val parentId = o.optString("parentId").trim().takeIf { it.isNotBlank() }
                    parsed += Group(id, name, parentId)
                }
            }
            // 父组不存在时把子组降级为顶级组，避免它在面板里彻底消失。
            val parsedIds = parsed.mapTo(HashSet()) { it.id }
            val cleaned = parsed.map { if (it.parentId != null && it.parentId !in parsedIds) it.copy(parentId = null) else it }
            val default = cleaned.firstOrNull { it.id == DEFAULT_GROUP_ID } ?: defaultGroup
            val groups = listOf(default) + cleaned.filter { it.id != DEFAULT_GROUP_ID }
            val groupIds = groups.mapTo(HashSet()) { it.id }

            val array = root.optJSONArray("stickers") ?: JSONArray()
            val stickers = (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val file = o.optString("file")
                if (file.isBlank() || !File(file).isFile) return@mapNotNull null
                val tags = o.optJSONArray("tags")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
                }.orEmpty().ifEmpty { listOf(UNSORTED) }
                // 旧条目的 groupId 缺失、或指向已经不存在的组时，统一回落到默认组。
                val groupId = o.optString("groupId").takeIf { it in groupIds } ?: DEFAULT_GROUP_ID
                Sticker(
                    id = o.optString("id").ifBlank { UUID.randomUUID().toString().take(8) },
                    file = file,
                    name = o.optString("name").ifBlank { "表情" },
                    tags = tags,
                    animated = o.optBoolean("animated"),
                    uses = o.optInt("uses"),
                    groupId = groupId,
                    meaning = o.optString("meaning").trim().take(MAX_MEANING),
                )
            }
            Loaded(stickers, groups)
        } catch (e: Exception) {
            Loaded(emptyList(), listOf(defaultGroup))
        }
    }

    private fun persist() {
        try {
            dir.mkdirs()
            val groups = JSONArray()
            _groups.value.forEach { g ->
                val o = JSONObject().put("id", g.id).put("name", g.name)
                g.parentId?.let { o.put("parentId", it) }
                groups.put(o)
            }
            val array = JSONArray()
            _stickers.value.forEach { s ->
                array.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("file", s.file)
                        .put("name", s.name)
                        .put("tags", JSONArray(s.tags))
                        .put("animated", s.animated)
                        .put("uses", s.uses)
                        .put("groupId", s.groupId)
                        .put("meaning", s.meaning),
                )
            }
            indexFile.writeText(JSONObject().put("groups", groups).put("stickers", array).toString())
        } catch (e: Exception) {
            // 写盘失败只影响下次启动；内存里仍可用。
        }
    }
}
