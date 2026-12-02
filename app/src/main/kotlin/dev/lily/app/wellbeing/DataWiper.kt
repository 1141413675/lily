package dev.lily.app.wellbeing

import android.content.Context
import java.io.File

/**
 * 彻底删除本机的交互数据。
 *
 * 规则是「除了明确保留的，全删」：设置（SharedPreferences）、技能、模型 / MCP 配置留下，
 * 其余整棵文件树都当作用户数据清掉。这样新增的目录（语音、导出、主动开口的结论……）
 * 不需要有人记得往删除清单里补一行。
 *
 * 删除完用同一份枚举规则再扫一遍自检，返回的 [Result.removed] 和 [Result.remaining]
 * 与磁盘上的事实一致，界面直接显示这两个数字即可。
 *
 * 调用前必须让用户二次确认；这里不做任何提示。
 */
object DataWiper {

    data class Result(
        val removed: Int,
        val remaining: List<String>,
    ) {
        val ok: Boolean get() = remaining.isEmpty()
    }

    /** 内部存储里明确保留的：内置技能与技能目录是程序资源 / 技能，不算用户数据。 */
    internal val KEEP_INTERNAL = UserData.keepNames(DataArea.INTERNAL)

    /** 外部存储里明确保留的：用户技能、MCP / 模型配置。 */
    internal val KEEP_EXTERNAL = UserData.keepNames(DataArea.EXTERNAL)

    /** 缓存里需要一起清掉的：导出的快照、合成的语音、封面。 */
    internal val CACHE_ENTRIES = UserData.cacheNames()

    fun wipe(context: Context): Result =
        wipe(context.filesDir, context.getExternalFilesDir(null), context.cacheDir)

    /** 不依赖 Context 的版本，方便单测。 */
    fun wipe(filesDir: File, externalRoot: File?, cacheDir: File? = null): Result {
        val targets = targets(filesDir, externalRoot, cacheDir)
        targets.forEach { it.file.deleteRecursively() }
        // 自检和删除用同一份枚举：删掉几项按「原来有、现在没了」算，和磁盘上的事实一致。
        val remaining = targets(filesDir, externalRoot, cacheDir).map { it.label }
        return Result(removed = targets.size - remaining.size, remaining = remaining)
    }

    private data class Target(val file: File, val label: String)

    /**
     * 该删的东西只有这一种算法：列目录，去掉保留名单，剩下的一律删。
     *
     * 外部存储回退到 `filesDir/external` 时，把整个目录从内层扫除里摘出来，
     * 再按外层的保留名单单独扫，避免把技能当成用户数据一起删掉。
     */
    private fun targets(filesDir: File, externalRoot: File?, cacheDir: File?): List<Target> {
        val out = mutableListOf<Target>()
        val sameAsFiles = externalRoot != null &&
            runCatching { externalRoot.canonicalPath == filesDir.canonicalPath }.getOrDefault(false)
        val nestedExternal = externalRoot?.let { external ->
            runCatching { external.parentFile?.canonicalPath == filesDir.canonicalPath }.getOrDefault(false)
        } ?: false
        val internalKeep = externalRoot?.let { external ->
            when {
                // 外部目录回退成同一个目录时，两套保留名单都得生效。
                sameAsFiles -> KEEP_INTERNAL + KEEP_EXTERNAL
                // 回退成 filesDir/external 时，整个目录留给外层的保留名单去扫，避免误删技能。
                nestedExternal -> KEEP_INTERNAL + external.name
                else -> KEEP_INTERNAL
            }
        } ?: KEEP_INTERNAL

        filesDir.listFiles()
            ?.filter { it.name !in internalKeep }
            ?.forEach { out += Target(it, it.name) }

        if (externalRoot != null && !sameAsFiles) {
            externalRoot.listFiles()
                ?.filter { it.name !in KEEP_EXTERNAL }
                ?.forEach { out += Target(it, "external/${it.name}") }
        }

        if (cacheDir != null) {
            CACHE_ENTRIES.forEach { name ->
                File(cacheDir, name).takeIf { it.exists() }?.let { out += Target(it, "cache/$name") }
            }
        }
        return out
    }
}
