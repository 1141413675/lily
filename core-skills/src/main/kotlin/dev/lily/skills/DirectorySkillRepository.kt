package dev.lily.skills

import dev.lily.api.Skill
import dev.lily.api.SkillLoadResult
import dev.lily.api.SkillProblem
import dev.lily.api.SkillRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/**
 * Loads skills from folders `<root>/<name>/SKILL.md` (+ optional `flow.yaml`).
 *
 * Later [roots] override earlier ones by skill name, so pass bundled skills first and user skills
 * last. Missing roots are skipped silently (the user folder may not exist yet). A broken skill is
 * reported in [SkillLoadResult.problems] and never stops the others from loading; when a user skill
 * is broken, a bundled skill of the same name stays in place.
 *
 * [list] and [get] load lazily on first use; [reload] rescans. Safe to call from any thread.
 */
class DirectorySkillRepository(
    private val roots: List<File>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : SkillRepository {
    private val mutex = Mutex()

    @Volatile
    private var state: State? = null

    override suspend fun reload(): SkillLoadResult = mutex.withLock { load() }.result

    override suspend fun list(): List<Skill> = loaded().result.skills.filter { it.enabled }

    override suspend fun get(name: String): Skill? = loaded().byName[name]?.takeIf { it.enabled }

    /** 持久化启用状态并立即刷新内存；停用的技能不会再出现在代理清单里。 */
    suspend fun setEnabled(name: String, enabled: Boolean): SkillLoadResult = mutex.withLock {
        val current = state ?: load()
        if (current.byName[name] == null) return@withLock current.result
        val updated = if (enabled) disabled - name else disabled + name
        withContext(io) { writeDisabled(updated) }
        disabled = updated
        load().result
    }

    /** 最后一个 root 是可写的用户技能目录；内置技能目录不允许从设置页删除。 */
    val userRoot: File? get() = roots.lastOrNull()

    fun isUserSkill(skill: Skill): Boolean {
        val root = userRoot ?: return false
        return runCatching {
            val source = File(skill.source).canonicalFile
            source.parentFile == root.canonicalFile && File(source, "SKILL.md").isFile
        }.getOrDefault(false)
    }

    /** 删除用户技能整个目录；内置技能或路径不符时拒绝。 */
    suspend fun deleteUserSkill(name: String): SkillLoadResult = mutex.withLock {
        val current = state ?: load()
        val skill = current.byName[name] ?: throw IllegalArgumentException("技能不存在")
        if (!isUserSkill(skill)) throw IllegalArgumentException("内置技能不能删除，只能停用")
        val folder = File(skill.source).canonicalFile
        withContext(io) {
            if (!folder.deleteRecursively()) throw IOException("技能目录删除失败")
        }
        val updated = disabled - name
        disabled = updated
        withContext(io) { writeDisabled(updated) }
        load().result
    }

    /** 修改可选显示名；用户技能写回 SKILL.md，内置技能写本机覆盖表。 */
    suspend fun renameTitle(name: String, title: String): SkillLoadResult = mutex.withLock {
        val current = state ?: load()
        val skill = current.byName[name] ?: throw IllegalArgumentException("技能不存在")
        val cleanTitle = title.trim()
        if (cleanTitle.isNotEmpty() && (cleanTitle.length > 40 || !SkillParser.TITLE.matches(cleanTitle))) {
            throw IllegalArgumentException("显示名只支持中英文、数字和常用标点，最长 40 个字符")
        }
        withContext(io) {
            if (isUserSkill(skill)) {
                updateTitle(File(File(skill.source).canonicalFile, "SKILL.md"), cleanTitle)
            } else {
                writeTitleOverride(name, cleanTitle)
            }
        }
        load().result
    }

    private fun updateTitle(file: File, title: String) {
        val original = file.readText()
        val lines = original.lineSequence().toList().toMutableList()
        val end = lines.indexOfFirst { it.trimEnd() == "---" }.takeIf { it >= 0 }
            ?: throw IOException("SKILL.md 缺少 frontmatter 结束标记")
        val titleIndex = lines.indexOfFirst { it.startsWith("title:") }
        val yamlTitle = if (title.isEmpty()) "" else "title: ${yamlScalar(title)}"
        when {
            title.isBlank() && titleIndex in 1..end -> lines.removeAt(titleIndex)
            titleIndex in 1..end -> lines[titleIndex] = yamlTitle
            title.isNotBlank() -> lines.add(1, yamlTitle)
        }
        val tmp = File(file.parentFile, "SKILL.md.tmp")
        tmp.writeText(lines.joinToString("\n"))
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    private fun yamlScalar(value: String): String = buildString {
        append('"')
        value.forEach { c ->
            when (c) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                else -> append(c)
            }
        }
        append('"')
    }

    private val stateFile: File? get() = userRoot?.let { File(it, ".disabled-skills") }

    @Volatile
    private var disabled: Set<String> = emptySet()

    @Volatile
    private var titles: Map<String, String> = emptyMap()

    @Volatile
    private var preferencesLoaded = false

    private fun readDisabled(): Set<String> = runCatching {
        stateFile?.takeIf { it.isFile }?.readLines()
            ?.map { it.trim() }
            ?.filter { SkillParser.NAME.matches(it) }
            ?.toSet()
    }.getOrNull().orEmpty()

    private fun writeDisabled(names: Set<String>) {
        val file = stateFile ?: return
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".disabled-skills.tmp")
        tmp.writeText(names.sorted().joinToString("\n") + if (names.isEmpty()) "" else "\n")
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
    }

    private fun readTitleOverrides(): Map<String, String> = runCatching {
        val file = userRoot?.let { File(it, ".skill-titles.tsv") } ?: return@runCatching emptyMap()
        if (!file.isFile) return@runCatching emptyMap()
        file.readLines().mapNotNull { line ->
            val parts = line.split('\t', limit = 2)
            val name = parts.getOrNull(0)?.trim().orEmpty()
            val title = parts.getOrNull(1)?.trim().orEmpty()
            if (SkillParser.NAME.matches(name) && title.isNotEmpty()) name to title else null
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun writeTitleOverride(name: String, title: String) {
        val root = userRoot ?: return
        root.mkdirs()
        val updated = titles.toMutableMap().apply {
            if (title.isBlank()) remove(name) else put(name, title)
        }
        val file = File(root, ".skill-titles.tsv")
        val tmp = File(root, ".skill-titles.tsv.tmp")
        tmp.writeText(updated.toSortedMap().entries.joinToString("") { (n, t) -> "$n\t$t\n" })
        if (!tmp.renameTo(file)) {
            file.writeText(tmp.readText())
            tmp.delete()
        }
        titles = updated
    }

    private suspend fun loaded(): State = state ?: mutex.withLock { state ?: load() }

    /** Must hold [mutex]. */
    private suspend fun load(): State = withContext(io) {
        if (!preferencesLoaded) {
            disabled = readDisabled()
            titles = readTitleOverrides()
            preferencesLoaded = true
        }
        val merged = LinkedHashMap<String, Skill>()
        val problems = mutableListOf<SkillProblem>()
        for (root in roots) {
            val (skills, rootProblems) = loadRoot(root)
            problems += rootProblems
            skills.forEach { merged[it.name] = it }
        }
        val skills = merged.values.map {
            it.copy(
                enabled = it.name !in disabled,
                title = titles[it.name] ?: it.title,
            )
        }.sortedBy { it.title.ifBlank { it.name } }
        State(SkillLoadResult(skills, problems), skills.associateBy { it.name })
    }.also { state = it }

    private class State(val result: SkillLoadResult, val byName: Map<String, Skill>)

    companion object {
        /** Loads one root without overrides; duplicate skill names inside it are problems. */
        fun loadRoot(root: File): SkillLoadResult {
            if (!root.exists()) return SkillLoadResult(emptyList(), emptyList())
            val folders = root.listFiles()
                ?: return SkillLoadResult(emptyList(), listOf(SkillProblem(root.path, "not a readable directory")))
            val parsed = mutableListOf<Pair<File, Skill>>()
            val problems = mutableListOf<SkillProblem>()
            for (folder in folders.filter { it.isDirectory && !it.name.startsWith(".") }.sortedBy { it.name }) {
                val skillFile = File(folder, "SKILL.md")
                if (!skillFile.isFile) {
                    problems += SkillProblem(folder.path, "missing SKILL.md")
                    continue
                }
                val flowFile = File(folder, "flow.yaml")
                val (skill, skillProblems) = try {
                    SkillParser.parseFolder(
                        name = folder.name,
                        skillMd = skillFile.readText(),
                        flowYaml = if (flowFile.isFile) flowFile.readText() else null,
                        source = folder.path,
                    )
                } catch (e: IOException) {
                    null to listOf(SkillProblem(folder.path, "cannot read: ${e.message}"))
                }
                problems += skillProblems
                if (skill != null) parsed += folder to skill
            }
            val skills = parsed.groupBy({ it.second.name }) { it }.map { (name, candidates) ->
                // Prefer the folder whose name matches; report the rest.
                val keep = candidates.firstOrNull { it.first.name == name } ?: candidates.first()
                for ((folder, _) in candidates) if (folder != keep.first) {
                    problems += SkillProblem(folder.path, "duplicate skill name '$name' (also in ${keep.first.path}); ignored")
                }
                keep.second
            }
            return SkillLoadResult(skills, problems)
        }
    }
}
