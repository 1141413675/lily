package dev.lily.app.persona

import android.content.Context
import dev.lily.app.appearance.ChatBackground
import dev.lily.app.chat.EmojiStyle
import dev.lily.app.life.LifeSettings
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.RelationSettings
import dev.lily.app.settings.VoiceSettings
import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * 一个角色的全部设定。
 *
 * 主角色和加进来的人用的是同一条记录：[AgentDirectory.PRIMARY_ID] 只是主角色那条的 id。
 * 连接信息（模型、语音、隐私）属于整台设备，留在 [AppSettings] 里；除此之外的一切——
 * 人设、生活、关系频率、语速、表情尺度、发图开关、聊天背景——都归角色自己。
 */
@Serializable
data class AgentProfile(
    val id: String,
    val persona: PersonaSettings,
    val life: LifeSettings = LifeSettings(),
    val emojiStyle: EmojiStyle = EmojiStyle.NATURAL,
    val speechSpeed: Float = VoiceSettings().speed,
    /** 和默认角色同一套默认值：新建的人也能主动找你，不存在先天的低一等。 */
    val relation: RelationSettings = RelationSettings(),
    /**
     * 进「最近删除」的时刻。null 表示角色还在列表里；
     * 有值时只是从列表隐藏，角色的对话、照片、记忆一样没删，所以随时能恢复。
     */
    val deletedAt: Long? = null,
    /** 拉黑：角色的主动消息、来电、做梦推送都停掉，但历史与我的发言都还在。 */
    val blocked: Boolean = false,
    /** 收藏：排在会话列表最前面，并留一个记号。 */
    val starred: Boolean = false,
    /**
     * 允许角色发图吗。
     *
     * null 表示跟随全局默认（「我的 → 发图设置 → 新角色默认允许发图」）；
     * true/false 表示这个角色单独定过，不受别人影响。
     */
    val imagesEnabled: Boolean? = null,
    /**
     * 这个角色自己的聊天背景；null 表示跟随全局。
     *
     * 明暗主题是全局的（整个 App 一起变），背景可以是每个角色各自的——
     * 「跟小安聊天用暖色壁纸、跟 Momo 用暗色」是合理的。
     */
    val chatBackground: ChatBackground? = null,
) {
    /** 这一刻生效的设置：全局基础设施 + 这个角色自己的那一份。 */
    fun effective(shared: AppSettings) = dev.lily.app.settings.RoleSettings(shared, this)
}

/**
 * 所有角色的档案。主角色和加进来的人存在同一份列表里，只是视图不同：
 * - [profiles] 是全部（含主角色）；
 * - [agents] 是会话列表里的「加进来的人」，不含主角色；
 * - [primary] 是主角色那一条。
 */
class AgentDirectory internal constructor(
    private val file: File,
    private val seed: () -> AgentProfile = { AgentProfile(id = PRIMARY_ID, persona = PersonaSettings()) },
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var loadFailed = false
    private var seededPrimary = false
    private val _profiles = MutableStateFlow(load())
    val profiles: StateFlow<List<AgentProfile>> = _profiles.asStateFlow()
    private val _agents = MutableStateFlow(addedOf(_profiles.value))
    val agents: StateFlow<List<AgentProfile>> = _agents.asStateFlow()
    private val _primary = MutableStateFlow(primaryOf(_profiles.value))
    val primary: StateFlow<AgentProfile> = _primary.asStateFlow()

    init {
        // 首次升级：旧版本的主角色不在索引里，角色的设定住在全局设置或 primary-state.json。
        // 这里把种子写回同一份档案，之后角色只认这一条记录。
        if (!loadFailed && seededPrimary) save(_profiles.value)
    }

    fun primaryState(): AgentProfile = _primary.value

    fun find(id: String): AgentProfile? = _profiles.value.firstOrNull { it.id == id }

    /**
     * 导入 / 恢复后重新读盘。
     *
     * 文件刚被整体替换过，内存里的旧列表已经过期；读不出来时保持旧值不动，
     * 宁可继续显示原来的角色，也不要在界面上把所有人清空。
     */
    @Synchronized
    fun reload() {
        val previousProfiles = _profiles.value
        val previousAgents = _agents.value
        val previousPrimary = _primary.value
        loadFailed = false
        seededPrimary = false
        val loaded = load()
        if (loadFailed) {
            _profiles.value = previousProfiles
            _agents.value = previousAgents
            _primary.value = previousPrimary
            return
        }
        _profiles.value = loaded
        _agents.value = addedOf(loaded)
        _primary.value = primaryOf(loaded)
        if (seededPrimary) save(loaded)
    }

    @Synchronized
    fun create(persona: PersonaSettings): AgentProfile? {
        val name = persona.nickname.trim()
        if (name.isEmpty() || name.length > PersonaSettings.MAX_NAME) return null
        val agent = AgentProfile(UUID.randomUUID().toString(), persona.copy(nickname = name))
        return agent.takeIf { save(_profiles.value + agent) }
    }

    /** 改一个角色的档案；不存在就返回 false。 */
    @Synchronized
    fun update(id: String, transform: (AgentProfile) -> AgentProfile): Boolean {
        val existing = find(id) ?: return false
        val updated = transform(existing)
        if (updated == existing) return true
        return replace(updated)
    }

    @Synchronized
    fun updateRelation(id: String, relation: RelationSettings): Boolean =
        update(id) { it.copy(relation = relation) }

    /**
     * 删除的第一段：移入「最近删除」。
     * 只打时间戳，一个字节都不删 —— 恢复就是把时间戳抹掉。
     * 主角色走同一套语义，没有例外。
     */
    @Synchronized
    fun trash(id: String, now: Long = System.currentTimeMillis()): Boolean =
        update(id) { if (it.deletedAt != null) it else it.copy(deletedAt = now) }

    /** 从「最近删除」捞回来。 */
    @Synchronized
    fun restore(id: String): Boolean =
        update(id) { if (it.deletedAt == null) it else it.copy(deletedAt = null) }

    /**
     * 允许角色发图吗（每个角色单独定）。
     *
     * 传 null 表示回到「跟随全局默认」。
     */
    @Synchronized
    fun setImagesEnabled(id: String, enabled: Boolean?): Boolean =
        update(id) { if (it.imagesEnabled == enabled) it else it.copy(imagesEnabled = enabled) }

    /** 设置这个角色自己的聊天背景；null 表示回到跟随全局。 */
    @Synchronized
    fun setChatBackground(id: String, background: ChatBackground?): Boolean =
        update(id) { if (it.chatBackground == background) it else it.copy(chatBackground = background) }

    /** 收藏或取消收藏一个会话。 */
    @Synchronized
    fun setStarred(id: String, starred: Boolean): Boolean =
        update(id) { if (it.starred == starred) it else it.copy(starred = starred) }

    /** 某个会话当前是不是收藏着。 */
    fun starred(id: String): Boolean = find(id)?.starred == true

    /** 拉黑 / 解除拉黑。拉黑不隐藏角色，只断主动。 */
    @Synchronized
    fun setBlocked(id: String, blocked: Boolean): Boolean =
        update(id) { if (it.blocked == blocked) it else it.copy(blocked = blocked) }

    /** 主角色回到出厂人设；生活、关系、音色这些偏好保留，角色还会以同一种方式回来。 */
    @Synchronized
    fun resetPrimary(): Boolean = update(PRIMARY_ID) {
        it.copy(persona = PersonaSettings(), deletedAt = null)
    }

    /** 已经过了保留期的那些，供启动时清理。 */
    fun expired(keepMillis: Long, now: Long = System.currentTimeMillis()): List<AgentProfile> =
        _profiles.value.filter { profile ->
            val since = profile.deletedAt ?: return@filter false
            now - since >= keepMillis
        }

    /** 到期的 id，供启动清理。主角色不进自动清理：角色留在「最近删除」里等用户自己处理。 */
    fun expiredIds(keepMillis: Long, now: Long = System.currentTimeMillis()): List<String> =
        _agents.value
            .filter { profile ->
                val since = profile.deletedAt ?: return@filter false
                now - since >= keepMillis
            }
            .map { it.id }

    /** 「最近删除」页只列加进来的人；主角色那一行由调用方单独显示。 */
    fun inTrash(): List<AgentProfile> =
        _agents.value.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }

    /**
     * 删除的第二段：真正从索引里摘掉。
     * 只在「彻底删除」与过期清理时调用，之后由 AppGraph 去清文件。
     * 主角色不能从索引里摘掉——角色的档案要留着，由 [resetPrimary] 回到出厂。
     */
    @Synchronized
    fun remove(id: String): Boolean {
        if (id == PRIMARY_ID) return false
        val remaining = _profiles.value.filterNot { it.id == id }
        if (remaining.size == _profiles.value.size) return false
        return save(remaining)
    }

    private fun replace(agent: AgentProfile): Boolean =
        save(_profiles.value.map { if (it.id == agent.id) agent else it })

    private fun load(): List<AgentProfile> {
        val stored = try {
            if (file.exists()) {
                json.decodeFromString<List<AgentProfile>>(file.readText()).also { list ->
                    val ids = list.map { it.id }
                    require(ids.distinct().size == ids.size)
                    require(ids.all { it == PRIMARY_ID || UUID.fromString(it).toString() == it })
                }
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            loadFailed = true
            // 读不回来时下面的每一次保存都会失败；先在界面上说清楚，别让人以为改成功了。
            Persistence.failed(ISSUE_KEY, "角色档案读取", e)
            return emptyList()
        }
        if (stored.any { it.id == PRIMARY_ID }) return stored.map { it.withoutLegacyBio() }
        // 升级：把旧的主角色标记并进同一条档案。
        seededPrimary = true
        return (listOf(primaryFromLegacy()) + stored).map { it.withoutLegacyBio() }
    }

    /** 旧版把四个控件拼成默认人设写进 bio；清掉它，避免与新的人设提示重复。 */
    private fun AgentProfile.withoutLegacyBio(): AgentProfile {
        val cleaned = persona.withoutGeneratedLegacyBio()
        return if (cleaned == persona) this else copy(persona = cleaned)
    }

    private fun primaryFromLegacy(): AgentProfile {
        val seeded = seed().copy(id = PRIMARY_ID)
        val legacy = loadLegacyPrimaryState() ?: return seeded
        return seeded.copy(
            deletedAt = legacy.deletedAt,
            blocked = legacy.blocked,
            starred = legacy.starred,
            imagesEnabled = legacy.imagesEnabled,
            chatBackground = legacy.chatBackground,
        )
    }

    /** 旧版本的 primary-state.json；只在升级时读一次。 */
    private fun loadLegacyPrimaryState(): LegacyPrimaryState? {
        val legacyFile = File(file.parentFile, "primary-state.json")
        if (!legacyFile.isFile) return null
        return runCatching { json.decodeFromString<LegacyPrimaryState>(legacyFile.readText()) }.getOrNull()
    }

    @Serializable
    private data class LegacyPrimaryState(
        val deletedAt: Long? = null,
        val blocked: Boolean = false,
        val starred: Boolean = false,
        val imagesEnabled: Boolean? = null,
        val chatBackground: ChatBackground? = null,
    )

    private fun save(profiles: List<AgentProfile>): Boolean {
        if (loadFailed) {
            Persistence.failed(ISSUE_KEY, "角色档案保存")
            return false
        }
        val snapshot = runCatching { json.encodeToString(profiles).toByteArray(Charsets.UTF_8) }.getOrNull()
        if (snapshot == null || !AtomicFile.write(file, snapshot)) {
            // 内存保持旧值，界面上的改动不会假装成功；用户可点重试用同一份快照再写。
            Persistence.failed(ISSUE_KEY, "角色档案保存", retry = { save(profiles) })
            return false
        }
        _profiles.value = profiles
        _agents.value = addedOf(profiles)
        _primary.value = primaryOf(profiles)
        Persistence.resolved(ISSUE_KEY)
        return true
    }

    private fun addedOf(profiles: List<AgentProfile>) = profiles.filter { it.id != PRIMARY_ID }

    private fun primaryOf(profiles: List<AgentProfile>) =
        profiles.firstOrNull { it.id == PRIMARY_ID } ?: seed().copy(id = PRIMARY_ID)

    companion object {
        private const val ISSUE_KEY = "agent-directory"
        const val PRIMARY_ID = "primary"

        fun create(context: Context, seed: () -> AgentProfile = { AgentProfile(PRIMARY_ID, PersonaSettings()) }): AgentDirectory =
            AgentDirectory(File(context.filesDir, "agent-directory.json"), seed)
    }
}
