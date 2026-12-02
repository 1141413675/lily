package dev.lily.app.wellbeing

import java.io.File

/**
 * 清理孤儿文件：磁盘上属于「已经不存在的角色」的目录与文件。
 *
 * 判断依据是引用关系，不是另一份路径清单：`agents/<id>` 的 id 不在角色档案里才算孤儿；
 * `chat/<id>.json`、`memory-vectors/<id>.bin` 同理（群聊的 `group-*.json` 不在这个命名里）。
 * 技能、配置这类保留项根本不会被扫到——[UserData.rolePaths] 只登记每角色的位置。
 */
object OrphanData {

    private val ROLE_FILE = Regex("""^[A-Za-z0-9_-]{1,64}\.(?:json|bin)$""")

    /**
     * 删除没有角色引用的数据。返回删掉的条目数。
     *
     * [knownIds] 为空时直接返回：档案读不出来时宁可留着文件，也不能把所有人删光。
     */
    fun sweepRoleDirs(filesDir: File, externalRoot: File?, knownIds: Set<String>): Int {
        if (knownIds.isEmpty()) return 0
        val known = knownIds + UserData.PRIMARY_ID
        var removed = 0

        fun remove(file: File) {
            if (!file.exists()) return
            runCatching { file.deleteRecursively() }
            if (!file.exists()) removed++
        }

        fun sweepAgents(root: File) {
            File(root, "agents").listFiles()
                ?.filter { it.isDirectory && it.name !in known }
                ?.forEach(::remove)
        }

        sweepAgents(filesDir)
        externalRoot?.let(::sweepAgents)

        // chat 里还有群聊的 group-*.json，不按角色 id 处理。
        listOf(File(filesDir, "chat"), File(filesDir, "memory-vectors")).forEach { dir ->
            dir.listFiles()
                ?.filter { it.isFile && !it.name.startsWith("group-") && ROLE_FILE.matches(it.name) }
                ?.filter { it.name.substringBefore('.') !in known }
                ?.forEach(::remove)
        }
        return removed
    }
}
