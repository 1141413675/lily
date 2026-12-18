package dev.lily.app

import dev.lily.app.persona.AgentDirectory
import dev.lily.app.wellbeing.OrphanData
import dev.lily.app.wellbeing.UserData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

/** 角色生命周期：回收站、拉黑、过期清理。 */
internal fun AppGraph.trashAgent(id: String): Boolean = agentDirectory.trash(id)

/** 从「最近删除」捞回来。 */
internal fun AppGraph.restoreAgent(id: String): Boolean = agentDirectory.restore(id)

/** 拉黑 / 解除：不隐藏回音，只断回音的主动消息、来电与推送。 */
internal fun AppGraph.setAgentBlocked(id: String, blocked: Boolean): Boolean =
    agentDirectory.setBlocked(id, blocked)

/**
 * 删除的第二段：物理意义上清空回音的一切 ——
 * 索引、会话记录、相册与画像、记忆与向量、关系、梦境、通话记录。
 * 先摘索引 —— 索引写不进去就什么都不删，避免"人没了记录还在"。
 */
@Synchronized
internal fun AppGraph.purgeAgent(id: String): Boolean {
    val old = conversations.remove(id)
    if (id == AgentDirectory.PRIMARY_ID) {
        // 主角色不能从索引里摘掉：档案回到出厂，数据全清。
        if (!agentDirectory.resetPrimary()) return false
    } else if (!agentDirectory.remove(id)) {
        return false
    }
    // 回音的示例池也跟着走：人没了，语气也不该留着。
    styleSampleStores.remove(id)
    // 记着要问的那件事也不留：人没了，没人去问。
    hookStores.remove(id)
    dreamStores.remove(id)
    // 数据按清单里的每角色位置清：主角色在根目录，其余在 agents/<id>，技能与配置不在其中。
    UserData.rolePaths(id, app.filesDir, externalRoot).forEach { runCatching { it.deleteRecursively() } }
    if (id == AgentDirectory.PRIMARY_ID) {
        // 动态（含配图）与收藏也属于回音；这是整台设备唯一的一条流。
        runCatching { File(externalRoot, "feed").deleteRecursively() }
        runCatching { File(app.filesDir, "saved_posts.json").delete() }
        feedStore.reset()
        savedPosts.reset()
    }

    // 会话外壳丢弃：内存里的消息行、关系、头像、发图配额与 Agent 缓存一起换新，
    // 下次取用时按空档案重建，不会挂着回音删之前的记录。
    runCatching { old?.session?.resetConversation() }
    scope.launch(Dispatchers.IO) { runCatching { old?.relationship?.reset() } }
    return true
}

/**
 * 启动时按引用关系清一次孤儿目录。
 *
 * 单角色下主角色不自动清理「最近删除」——留在那里等用户自己决定；
 * 旧版多角色的目录则由 [purgeLegacyMultiRole] 在启动时一并清掉。
 */
internal fun AppGraph.purgeExpiredAgents(keepDays: Int) {
    // 档案读不出来（列表为空）时清扫函数会自行跳过，避免把所有人删光。
    val known = agentDirectory.profiles.value.map { it.id }.toSet()
    runCatching { OrphanData.sweepRoleDirs(app.filesDir, externalRoot, known) }
}

/** 单角色迁移：清掉旧版多角色与群聊数据，只保留主角色。 */
internal fun AppGraph.purgeLegacyMultiRole() {
    File(app.filesDir, "agents").deleteRecursively()
    File(externalRoot, "agents").deleteRecursively()
    File(app.filesDir, "group-chats.json").delete()
    File(app.filesDir, "chat").listFiles { f -> f.isFile && f.name.startsWith("group-") }
        ?.forEach { it.delete() }
    agentDirectory.profiles.value.filter { it.id != AgentDirectory.PRIMARY_ID }
        .forEach { runCatching { agentDirectory.remove(it.id) } }
}
