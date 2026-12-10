package dev.lily.app.wellbeing

import java.io.File

/** 数据落在哪一块存储。 */
enum class DataArea { INTERNAL, EXTERNAL, CACHE }

/** 数据属于什么类别；界面与审查按这一列看「这是聊天还是配置」。 */
enum class DataCategory { CHAT, MEMORY, FEED, MEDIA, PROFILE, USAGE, SAFETY, SKILLS, CONFIG, TRACE }

/**
 * 一份用户数据位置的完整说明。
 *
 * 以前「彻底删除」维护一份保留名单、「导出」维护一份白名单、删角色又维护一份路径列表，
 * 新增目录总有一处漏改：删了不该删的、导出漏掉、或者把带密钥的配置带出去。
 * 现在这些位置只在这里登记一次，三个消费者都从 [UserData.ALL] 取。
 */
data class UserDataEntry(
    /** 相对路径：内部/外部存储相对根目录，缓存相对 cacheDir。 */
    val path: String,
    val area: DataArea,
    val category: DataCategory,
    /** 彻底删除时保留：技能、模型 / MCP 配置这类程序资源。 */
    val keepOnWipe: Boolean = false,
    /** 导出时带上。 */
    val export: Boolean = false,
    /** 含密钥：永远不导出，只允许保留或删除。 */
    val secrets: Boolean = false,
    /** 每个角色一套：主角色在根目录，其余在 `agents/<id>/` 下。 */
    val perRole: Boolean = false,
)

/**
 * 唯一的用户数据清单。
 *
 * - 「彻底删除」按 [DataArea] 取保留项，其余整棵目录树清掉（新目录默认被删，不需要补名单）；
 * - 「导出」按 [UserDataEntry.export] 取白名单，[UserDataEntry.secrets] 的条目直接排除；
 * - 「清理孤儿文件」按 [UserDataEntry.perRole] 与角色目录判断引用关系，只删没有角色引用的那份。
 */
object UserData {

    const val PRIMARY_ID = "primary"

    internal val ALL: List<UserDataEntry> = listOf(
        // 内部存储：交互数据与索引。
        UserDataEntry("chat", DataArea.INTERNAL, DataCategory.CHAT, export = true),
        UserDataEntry("agents", DataArea.INTERNAL, DataCategory.PROFILE, export = true),
        UserDataEntry("photos", DataArea.INTERNAL, DataCategory.MEDIA, export = true, perRole = true),
        UserDataEntry("images", DataArea.INTERNAL, DataCategory.MEDIA, export = true, perRole = true),
        UserDataEntry("portrait", DataArea.INTERNAL, DataCategory.MEDIA, export = true, perRole = true),
        UserDataEntry("audio", DataArea.INTERNAL, DataCategory.MEDIA, export = true, perRole = true),
        UserDataEntry("calls", DataArea.INTERNAL, DataCategory.CHAT, export = true, perRole = true),
        UserDataEntry("proactive", DataArea.INTERNAL, DataCategory.CHAT, export = true, perRole = true),
        // 角色经历事件流：按天 JSONL，跟着角色一起删、一起导出。
        UserDataEntry("events", DataArea.INTERNAL, DataCategory.MEMORY, export = true, perRole = true),
        // 角色自己排的日程与作息：按天一份 JSON，跟着角色一起删、一起导出。
        UserDataEntry("schedule", DataArea.INTERNAL, DataCategory.MEMORY, export = true, perRole = true),
        // 角色心率的长期偏移：只存 E 与锁，跟着角色一起删、一起导出。
        UserDataEntry("heart", DataArea.INTERNAL, DataCategory.MEMORY, export = true, perRole = true),
        UserDataEntry("profile", DataArea.INTERNAL, DataCategory.PROFILE, export = true),
        UserDataEntry("voices", DataArea.INTERNAL, DataCategory.MEDIA, export = true),
        UserDataEntry("memory-vectors", DataArea.INTERNAL, DataCategory.MEMORY, export = true),
        UserDataEntry("chat-bg", DataArea.INTERNAL, DataCategory.MEDIA, export = true),
        UserDataEntry("wellbeing.json", DataArea.INTERNAL, DataCategory.USAGE, export = true),
        UserDataEntry("usage.json", DataArea.INTERNAL, DataCategory.USAGE, export = true),
        UserDataEntry("group-chats.json", DataArea.INTERNAL, DataCategory.CHAT, export = true),
        UserDataEntry("saved_posts.json", DataArea.INTERNAL, DataCategory.FEED, export = true),
        UserDataEntry("agent-directory.json", DataArea.INTERNAL, DataCategory.PROFILE, export = true),
        // 老版本的角色档案；迁移后会删，但仍算用户资料。
        UserDataEntry("primary-state.json", DataArea.INTERNAL, DataCategory.PROFILE, export = true),
        // 明确保留：技能是程序资源 / 用户技能，不属于交互数据。
        UserDataEntry("bundled-skills", DataArea.INTERNAL, DataCategory.SKILLS, keepOnWipe = true),
        UserDataEntry("skills", DataArea.INTERNAL, DataCategory.SKILLS, keepOnWipe = true),

        // 外部存储：记忆与媒体库。
        UserDataEntry("memory", DataArea.EXTERNAL, DataCategory.MEMORY, export = true, perRole = true),
        UserDataEntry("agents", DataArea.EXTERNAL, DataCategory.PROFILE, export = true),
        UserDataEntry("feed", DataArea.EXTERNAL, DataCategory.FEED, export = true),
        UserDataEntry("stickers", DataArea.EXTERNAL, DataCategory.MEDIA, export = true),
        UserDataEntry("scenery", DataArea.EXTERNAL, DataCategory.MEDIA, export = true, perRole = true),
        UserDataEntry("dream", DataArea.EXTERNAL, DataCategory.MEMORY, export = true, perRole = true),
        UserDataEntry("safety", DataArea.EXTERNAL, DataCategory.SAFETY, export = true),
        // 明确保留：技能与模型 / MCP 配置，配置里带鉴权头。
        UserDataEntry("skills", DataArea.EXTERNAL, DataCategory.SKILLS, keepOnWipe = true),
        UserDataEntry("mcp.json", DataArea.EXTERNAL, DataCategory.CONFIG, keepOnWipe = true, secrets = true),
        // 调试轨迹既不是交互数据，也不保留。
        UserDataEntry("traces", DataArea.EXTERNAL, DataCategory.TRACE),

        // 缓存：可以随时重建，彻底删除时一并清掉。
        UserDataEntry("exports", DataArea.CACHE, DataCategory.CHAT),
        UserDataEntry("tts", DataArea.CACHE, DataCategory.MEDIA),
        UserDataEntry("music-covers", DataArea.CACHE, DataCategory.MEDIA),
    )

    /** 彻底删除时的保留名单：只按名字匹配目录下一层。 */
    fun keepNames(area: DataArea): Set<String> =
        ALL.filter { it.area == area && it.keepOnWipe }.map { it.path }.toSet()

    /** 缓存里要一起清掉的条目。 */
    fun cacheNames(): List<String> =
        ALL.filter { it.area == DataArea.CACHE }.map { it.path }

    /** 导出白名单；带密钥的条目即使误标了 export 也不会进入。 */
    fun exportNames(area: DataArea): List<String> =
        ALL.filter { it.area == area && it.export && !it.secrets }.map { it.path }

    /**
     * 一个角色的全部落盘位置：删角色时只清这些，不会碰到技能与配置。
     *
     * 主角色在根目录，其余在 `agents/<id>` 下；历史与向量按 id 命名。
     */
    fun rolePaths(id: String, filesDir: File, externalRoot: File): List<File> {
        val internalRole = if (id == PRIMARY_ID) filesDir else File(filesDir, "agents/$id")
        val externalRole = if (id == PRIMARY_ID) externalRoot else File(externalRoot, "agents/$id")
        return buildList {
            ALL.filter { it.perRole && it.area == DataArea.INTERNAL }
                .forEach { add(File(internalRole, it.path)) }
            ALL.filter { it.perRole && it.area == DataArea.EXTERNAL }
                .forEach { add(File(externalRole, it.path)) }
            add(File(filesDir, "chat/$id.json"))
            // 会话上下文快照与「这一轮还没走完」的标记：主角色和记录放在同一个 chat 目录下，
            // 非主角色的那份在 agents/<id>/chat/ 里，会随下面的角色目录一起删掉。
            add(File(filesDir, "chat/$id.memory.json"))
            add(File(filesDir, "chat/$id.json.turn"))
            add(File(filesDir, "memory-vectors/$id.bin"))
            // 每角色的档案与设置（示例池、钩子等）都在这个目录里。
            add(File(filesDir, "agents/$id"))
            add(File(externalRoot, "agents/$id"))
        }.distinct()
    }
}
