package dev.lily.app.wellbeing

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** 导入过程中可以展示给用户的错误；抛出时不会留下任何已写入的数据。 */
class ImportException(
    message: String,
    cause: Throwable? = null,
    /** 加密备份需要密码；界面据此弹出密码框，而不是把错误当成最终失败。 */
    val needsPassword: Boolean = false,
) : Exception(message, cause)

/**
 * 导入 / 恢复：把应用内导出的 JSON 或原始 tar/tar.gz 备份读回来。
 *
 * 分两段：
 * 1. [inspect] 把选中的文件完整解到 `cache/import-stage/` 并做校验，返回预览；
 *    这一步失败只会清掉临时目录，不碰任何现有数据。
 * 2. [restore] 先给当前数据打一份 zip 备份，再逐个文件原子替换；
 *    中途任何异常都会用这份备份回滚，不留半截状态。
 *
 * 文件范围沿用 [UserData] 的导出白名单：技能、MCP 配置、调试轨迹、缓存都不导入。
 * 图片/语音等二进制只有 tar 备份里才有；JSON 导出只内联文本，二进制会被如实跳过。
 */
object DataImporter {

    enum class Source { JSON, TAR }

    enum class Mode {
        /** 保留现有数据，只覆盖归档里出现的同名文件。 */
        MERGE,

        /** 先清掉现有交互数据（技能与配置保留），再按归档重建。 */
        REPLACE,
    }

    data class Targets(
        val filesDir: File,
        val externalRoot: File,
        val cacheDir: File?,
    ) {
        val prefsDir: File?
            get() = filesDir.parentFile?.let { File(it, "shared_prefs") }

        companion object {
            fun of(context: Context): Targets = Targets(
                filesDir = context.filesDir,
                externalRoot = context.getExternalFilesDir(null) ?: File(context.filesDir, "external"),
                cacheDir = context.cacheDir,
            )
        }
    }

    data class Preview(
        val displayName: String,
        val source: Source,
        val bytes: Long,
        /** 已解好的暂存目录；[restore] 直接从这里写目标，避免重复解压。 */
        val stageDir: File,
        val entries: Int,
        val filesToWrite: Int,
        val textFiles: Int,
        val binaryFiles: Int,
        val chatFiles: Int,
        val chatMessages: Int,
        val roleCount: Int,
        val memoryFiles: List<String>,
        val memoryCount: Int,
        val prefNames: List<String>,
        val conflicts: Int,
        val skippedBinaries: Int,
        val skippedEntries: Int,
        val warnings: List<String>,
    ) {
        val hasData: Boolean get() = filesToWrite > 0 || prefNames.isNotEmpty()
    }

    data class Result(
        val ok: Boolean,
        val written: Int = 0,
        val overwritten: Int = 0,
        val skipped: Int = 0,
        val prefsApplied: Int = 0,
        val backup: File? = null,
        val warnings: List<String> = emptyList(),
        val error: String? = null,
        val rolledBack: Boolean = false,
    )

    private const val MAX_ENTRIES = 20_000
    private const val MAX_TOTAL_BYTES = 1_500_000_000L
    private const val MAX_DISPLAY_MEMORY = 12

    private val INTERNAL_NAMES = UserData.exportNames(DataArea.INTERNAL).toSet()
    private val EXTERNAL_NAMES = UserData.exportNames(DataArea.EXTERNAL).toSet()

    /** 备份里有、但清单还没登记的历史目录：角色外貌参考图。 */
    private val EXTRA_INTERNAL_NAMES = setOf("appearance")

    /** 外部存储里 `agents/<id>/` 下的这些子目录属于外部区，其余属于内部区。 */
    private val EXTERNAL_AGENT_DIRS = setOf("memory", "dream", "scenery")

    private val TEXT_EXTENSIONS = setOf("json", "txt", "md", "csv", "jsonl", "yaml", "yml", "xml")

    // ---------------------------------------------------------------- inspect

    /** 用户从文件选择器选了一份文件：先复制到 cache，再交给不依赖 Context 的 [inspect]。 */
    fun inspect(context: Context, uri: Uri, password: CharArray? = null): Preview {
        val cache = context.cacheDir
        val tempRoot = File(cache, "import-tmp")
        cleanupOld(tempRoot)
        cleanupOld(File(cache, "import-stage"))
        val dir = File(tempRoot, UUID.randomUUID().toString()).apply { mkdirs() }
        val name = displayName(context, uri) ?: "import"
        val safeName = name.replace(Regex("[^A-Za-z0-9._\\-\\u4e00-\\u9fa5]"), "_")
            .take(80)
            .ifBlank { "import" }
        val temp = File(dir, safeName)
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            } ?: throw ImportException("读不到选中的文件")
            val preview = inspect(Targets.of(context), temp, name, password)
            return preview
        } finally {
            // 暂存已经解完，原始副本不再需要；失败时也一并清掉。
            dir.deleteRecursively()
        }
    }

    fun inspect(
        targets: Targets,
        sourceFile: File,
        displayName: String,
        password: CharArray? = null,
    ): Preview {
        if (!sourceFile.isFile) throw ImportException("文件不存在或无法读取")
        val stageBase = targets.cacheDir ?: File(System.getProperty("java.io.tmpdir"), "lily-import")
        var decrypted: File? = null
        var working = sourceFile
        val encrypted = BackupCrypto.isEncrypted(sourceFile)
        if (encrypted) {
            if (password == null || password.isEmpty()) {
                throw ImportException("这份备份已加密，请输入密码", needsPassword = true)
            }
            decrypted = File.createTempFile("lily-decrypted-", ".tar.gz", stageBase)
            try {
                sourceFile.inputStream().use { input ->
                    decrypted.outputStream().use { output ->
                        BackupCrypto.decrypt(input, output, password)
                    }
                }
            } catch (e: BackupPasswordException) {
                decrypted.delete()
                throw ImportException(e.message ?: "密码不正确或备份已损坏", e, needsPassword = true)
            }
            working = decrypted
        }
        val source = detectSource(working, displayName.removeSuffix(".enc"))
        val stageDir = File(File(stageBase, "import-stage"), UUID.randomUUID().toString())
        if (!stageDir.mkdirs() && !stageDir.isDirectory) throw ImportException("无法创建临时目录")

        var skippedEntries = 0
        var skippedBinaries = 0
        var secretsSkipped = false
        var duplicates = 0
        var entries = 0
        var truncated = false
        val seen = HashSet<String>()
        val warnings = mutableListOf<String>()

        try {
            when (source) {
                Source.JSON -> {
                    val result = stageJson(sourceFile, stageDir, seen, onSkip = { skippedEntries++ }, onBinary = { skippedBinaries++ })
                    entries = result.entries
                    duplicates = result.duplicates
                    warnings += "导出 JSON 只内联文本，图片/语音等二进制没有写进去；它们不会从这份文件恢复。"
                    warnings += "导出的文本经过脱敏（敏感串显示为 ***），导入后不会自动还原原文。"
                }

                Source.TAR -> {
                    val result = stageTar(working, stageDir, seen, onSkip = { skippedEntries++ }, onSecret = { secretsSkipped = true })
                    entries = result.entries
                    duplicates = result.duplicates
                    truncated = result.truncated
                    if (truncated) {
                        warnings += "压缩包尾部不完整（像是设备断开时被截断）：已经读出的完整条目会恢复，剩余部分无法恢复。"
                    }
                    if (encrypted) warnings += "这份备份已加密，已用你输入的密码解密。"
                }
            }

            val plans = plansFromStage(stageDir)
            val prefNames = prefNamesFromStage(stageDir)
            if (plans.isEmpty() && prefNames.isEmpty()) {
                throw ImportException("这份文件里没有可恢复的 Lily 数据")
            }
            validateJson(plans)
            prefNames.forEach { name ->
                val file = File(File(stageDir, "prefs"), "$name.xml")
                try {
                    SharedPrefsXml.parse(file)
                } catch (e: Exception) {
                    throw ImportException("设置文件 $name.xml 无法解析：${e.message ?: "格式错误"}", e)
                }
            }

            if (skippedEntries > 0) warnings += "有 $skippedEntries 个条目不在用户数据范围内（技能、配置、缓存等），已跳过。"
            if (secretsSkipped) warnings += "settings-secrets.xml 是加密凭据，未导入；API Key 需要在设置里重新填写。"
            if (skippedBinaries > 0) warnings += "有 $skippedBinaries 个图片/语音在 JSON 里没有内容，无法恢复。"
            if (duplicates > 0) warnings += "有 $duplicates 个重复路径，后出现的覆盖了先出现的。"

            val memoryFiles = plans
                .filter { it.area == Area.EXTERNAL && isMemoryMarkdown(it.path) }
                .map { it.path }
                .sorted()

            return Preview(
                displayName = displayName,
                source = source,
                bytes = sourceFile.length(),
                stageDir = stageDir,
                entries = entries,
                filesToWrite = plans.size,
                textFiles = plans.count { isText(it.path) },
                binaryFiles = plans.count { !isText(it.path) },
                chatFiles = plans.count { isChatHistory(it.area, it.path) },
                chatMessages = countMessages(plans),
                roleCount = countRoles(plans),
                memoryFiles = memoryFiles.take(MAX_DISPLAY_MEMORY),
                memoryCount = memoryFiles.size,
                prefNames = prefNames,
                conflicts = countConflicts(targets, plans, prefNames),
                skippedBinaries = skippedBinaries,
                skippedEntries = skippedEntries,
                warnings = warnings,
            )
        } catch (t: Throwable) {
            stageDir.deleteRecursively()
            throw t
        } finally {
            decrypted?.delete()
        }
    }

    /** 取消选择时清掉暂存。 */
    fun cleanup(preview: Preview) {
        runCatching { preview.stageDir.deleteRecursively() }
    }

    // ---------------------------------------------------------------- restore

    fun restore(context: Context, preview: Preview, mode: Mode): Result =
        restore(Targets.of(context), AndroidPrefSink(context), preview, mode)

    internal fun restore(targets: Targets, prefs: PrefSink, preview: Preview, mode: Mode): Result {
        if (!preview.stageDir.isDirectory) {
            return Result(ok = false, error = "暂存数据已经失效，请重新选择文件")
        }
        val plans = plansFromStage(preview.stageDir)
        val prefFiles = prefFilesFromStage(preview.stageDir)
        val prefValues = LinkedHashMap<String, Map<String, PrefValue>>()
        runCatching {
            prefFiles.forEach { (name, file) -> prefValues[name] = SharedPrefsXml.parse(file) }
        }.onFailure {
            preview.stageDir.deleteRecursively()
            return Result(ok = false, error = "设置文件解析失败：${it.message ?: "格式错误"}")
        }

        val warnings = preview.warnings.toMutableList()
        var backup: File? = null
        try {
            backup = createBackup(targets, plans, prefValues.keys.toList(), mode)
            if (mode == Mode.REPLACE) {
                // 技能、MCP 配置、缓存不在这里面；导入前的 zip 已经留好。
                val wiped = DataWiper.wipe(targets.filesDir, targets.externalRoot, cacheDir = null)
                if (!wiped.ok) {
                    throw ImportException("清空现有数据失败：${wiped.remaining.joinToString("、")}")
                }
            }

            var written = 0
            var overwritten = 0
            var skipped = 0
            plans.forEach { plan ->
                val target = targetOf(targets, plan.area, plan.path)
                if (target == null) {
                    skipped++
                    return@forEach
                }
                val existed = target.isFile
                if (!copyAtomic(plan.file, target)) {
                    throw IOException("写入失败：${plan.path}")
                }
                written++
                if (existed) overwritten++
            }

            var prefsApplied = 0
            prefValues.forEach { (name, values) ->
                if (prefs.replace(name, values)) {
                    prefsApplied++
                } else {
                    warnings += "设置 $name 写入失败；聊天与记忆已恢复，这一项需要手动重设。"
                }
            }

            return Result(
                ok = true,
                written = written,
                overwritten = overwritten,
                skipped = skipped,
                prefsApplied = prefsApplied,
                backup = backup,
                warnings = warnings,
            )
        } catch (t: Throwable) {
            val rolledBack = rollback(targets, prefs, backup, plans, prefValues.keys)
            return Result(
                ok = false,
                skipped = 0,
                backup = backup,
                warnings = warnings,
                error = t.message ?: t.javaClass.simpleName,
                rolledBack = rolledBack,
            )
        } finally {
            preview.stageDir.deleteRecursively()
        }
    }

    // ---------------------------------------------------------------- staging

    private data class AreaResult(val entries: Int, val duplicates: Int, val truncated: Boolean = false)

    private fun stageJson(
        file: File,
        stageDir: File,
        seen: MutableSet<String>,
        onSkip: () -> Unit,
        onBinary: () -> Unit,
    ): AreaResult {
        val root = runCatching { JSONObject(file.readText()) }
            .getOrElse { throw ImportException("不是有效的 JSON：${it.message ?: "无法解析"}", it) }
        val app = root.optString("app")
        if (app.isNotBlank() && app != "lily") throw ImportException("不是 Lily 导出的文件（app=$app）")
        val rows = root.optJSONArray("files") ?: throw ImportException("JSON 里没有 files 列表")
        var duplicates = 0
        var stagedBytes = 0L
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i)
            if (row == null) {
                onSkip()
                continue
            }
            val area = when (row.optString("scope")) {
                "internal" -> Area.INTERNAL
                "external" -> Area.EXTERNAL
                else -> null
            }
            val path = normalizeRel(row.optString("path"))
            if (path == null || area == null || !isAllowed(area, path)) {
                onSkip()
                continue
            }
            if (!row.has("text")) {
                onBinary()
                continue
            }
            if (rows.length() > MAX_ENTRIES) throw ImportException("JSON 条目超过 $MAX_ENTRIES 个，已中止")
            val text = row.optString("text")
            val bytes = text.toByteArray(Charsets.UTF_8).size
            stagedBytes += bytes
            if (stagedBytes > MAX_TOTAL_BYTES) throw ImportException("JSON 展开后超过 1.5GB，已中止")
            val dest = stageFile(stageDir, area, path)
            writeTextAtomic(dest, text)
            val key = "${area.name}:$path"
            if (!seen.add(key)) duplicates++
        }
        return AreaResult(rows.length(), duplicates)
    }

    private fun stageTar(
        file: File,
        stageDir: File,
        seen: MutableSet<String>,
        onSkip: () -> Unit,
        onSecret: () -> Unit,
    ): AreaResult {
        var duplicates = 0
        var total = 0L
        val result = try {
            TarArchive.scan(file) { entry, input ->
                if (entry.directory) return@scan
                total += entry.size
                if (total > MAX_TOTAL_BYTES) throw ImportException("备份展开后超过 1.5GB，已中止")
                if (seen.size >= MAX_ENTRIES) throw ImportException("备份条目超过 $MAX_ENTRIES 个，已中止")

                when (val target = classifyTar(entry.name)) {
                    null -> onSkip()

                    is TarTarget.Pref -> {
                        if (!SharedPrefsXml.isImportable(target.name)) {
                            onSecret()
                        } else {
                            val dest = File(File(stageDir, "prefs"), "${target.name}.xml")
                            writeStreamAtomicOrThrow(dest, input)
                            val key = "PREFS:${target.name}"
                            if (!seen.add(key)) duplicates++
                        }
                    }

                    is TarTarget.Data -> {
                        val dest = stageFile(stageDir, target.area, target.path)
                        writeStreamAtomicOrThrow(dest, input)
                        val key = "${target.area.name}:${target.path}"
                        if (!seen.add(key)) duplicates++
                    }
                }
            }
        } catch (t: ImportException) {
            throw t
        } catch (t: IOException) {
            throw ImportException(t.message ?: "压缩包损坏", t)
        }
        return AreaResult(result.entries, duplicates, result.truncated)
    }

    private fun plansFromStage(stageDir: File): List<PlannedFile> {
        val out = mutableListOf<PlannedFile>()
        fun walk(area: Area, dir: File) {
            if (!dir.isDirectory) return
            dir.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = file.relativeTo(dir).path.replace(File.separatorChar, '/')
                out += PlannedFile(area, rel, file, file.length())
            }
        }
        walk(Area.INTERNAL, File(stageDir, "files-internal"))
        walk(Area.EXTERNAL, File(stageDir, "files-external"))
        return out.sortedWith(compareBy({ it.area }, { it.path }))
    }

    private fun prefNamesFromStage(stageDir: File): List<String> {
        val dir = File(stageDir, "prefs")
        return dir.listFiles()
            ?.filter { it.isFile }
            ?.mapNotNull { SharedPrefsXml.prefName(it.name) }
            ?.filter { SharedPrefsXml.isImportable(it) }
            ?.sorted()
            ?: emptyList()
    }

    private fun prefFilesFromStage(stageDir: File): Map<String, File> {
        val dir = File(stageDir, "prefs")
        return dir.listFiles()
            ?.filter { it.isFile }
            ?.mapNotNull { file -> SharedPrefsXml.prefName(file.name)?.let { it to file } }
            ?.toMap()
            ?: emptyMap()
    }

    // ---------------------------------------------------------------- validation

    private fun validateJson(plans: List<PlannedFile>) {
        plans.forEach { plan ->
            if (!plan.path.endsWith(".json", ignoreCase = true)) return@forEach
            val text = runCatching { plan.file.readText() }.getOrElse {
                throw ImportException("读不到 ${plan.path}")
            }
            if (text.isBlank()) throw ImportException("${plan.path} 是空文件，不能恢复")
            try {
                JSONTokener(text).nextValue()
            } catch (e: Exception) {
                throw ImportException("${plan.path} 不是有效的 JSON：${e.message ?: "格式错误"}", e)
            }
        }
    }

    private fun countMessages(plans: List<PlannedFile>): Int {
        return plans.filter { isChatHistory(it.area, it.path) }.sumOf { plan ->
            runCatching { JSONArray(plan.file.readText()).length() }.getOrDefault(0)
        }
    }

    /** 主角色 `memory/` 下的 Markdown；其他角色 `agents/<id>/memory/` 下的 Markdown。 */
    private fun isMemoryMarkdown(path: String): Boolean {
        if (!path.endsWith(".md", ignoreCase = true)) return false
        if (path.startsWith("memory/")) return true
        val parts = path.split('/')
        return parts.size >= 4 && parts[0] == "agents" && parts[2] == "memory"
    }

    /** `chat/<id>.json` / `chat/group-*.json` / `agents/<id>/chat/history.json`；不含上下文快照。 */
    private fun isChatHistory(area: Area, path: String): Boolean {
        if (area != Area.INTERNAL) return false
        if (path.startsWith("chat/") && path.endsWith(".json", ignoreCase = true) &&
            !path.endsWith(".memory.json", ignoreCase = true)
        ) {
            return true
        }
        val parts = path.split('/')
        return parts.size >= 4 && parts[0] == "agents" && parts[2] == "chat" && parts[3] == "history.json"
    }

    private fun countRoles(plans: List<PlannedFile>): Int {
        val directory = plans.firstOrNull { it.area == Area.INTERNAL && it.path == "agent-directory.json" }
        if (directory != null) {
            val count = runCatching { JSONArray(directory.file.readText()).length() }.getOrDefault(0)
            if (count > 0) return count
        }
        val ids = linkedSetOf<String>()
        ids += UserData.PRIMARY_ID
        plans.filter { it.area == Area.INTERNAL }.forEach { plan ->
            val parts = plan.path.split('/')
            if (parts.size >= 2 && parts[0] == "chat" && parts[1].endsWith(".json")) {
                val name = parts[1].removeSuffix(".json")
                if (!name.startsWith("group-") && !name.endsWith(".memory") && name != "history") ids += name
            }
            if (parts.size >= 2 && parts[0] == "agents") ids += parts[1]
        }
        return ids.size
    }

    private fun countConflicts(targets: Targets, plans: List<PlannedFile>, prefNames: List<String>): Int {
        var count = plans.count { plan ->
            targetOf(targets, plan.area, plan.path)?.isFile == true
        }
        val prefsDir = targets.prefsDir
        if (prefsDir != null) {
            count += prefNames.count { name -> File(prefsDir, "$name.xml").isFile }
        }
        return count
    }

    // ---------------------------------------------------------------- locations

    private enum class Area { INTERNAL, EXTERNAL }

    private data class PlannedFile(val area: Area, val path: String, val file: File, val size: Long)

    private sealed interface TarTarget {
        data class Data(val area: Area, val path: String) : TarTarget
        data class Pref(val name: String) : TarTarget
    }

    private fun detectSource(file: File, displayName: String): Source {
        val lower = displayName.lowercase(Locale.US)
        if (lower.endsWith(".json")) return Source.JSON
        if (lower.endsWith(".tar") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) return Source.TAR
        BufferedInputStream(file.inputStream()).use { input ->
            input.mark(512)
            val head = ByteArray(512)
            val n = input.read(head)
            input.reset()
            if (n >= 2 && head[0] == 0x1f.toByte() && head[1] == 0x8b.toByte()) return Source.TAR
            val text = head.copyOf(n.coerceAtLeast(0)).toString(Charsets.UTF_8).trimStart()
            if (text.startsWith("{")) return Source.JSON
            if (n >= 262 && String(head, 257, 5, Charsets.US_ASCII) == "ustar") return Source.TAR
        }
        throw ImportException("只支持应用内导出的 JSON，或 tar / tar.gz 原始备份")
    }

    private fun classifyTar(raw: String): TarTarget? {
        var name = raw.replace('\\', '/')
        while (name.startsWith("./")) name = name.removePrefix("./")
        name = name.trimStart('/')
        val pkg = "dev.lily.app"
        var forcedExternal = false
        val prefixes = listOf(
            "data/user/0/$pkg/",
            "data/data/$pkg/",
        )
        prefixes.forEach { prefix ->
            if (name.startsWith(prefix)) name = name.removePrefix(prefix)
        }
        val externalPrefixes = listOf(
            "storage/emulated/0/Android/data/$pkg/files/",
            "sdcard/Android/data/$pkg/files/",
            "Android/data/$pkg/files/",
        )
        externalPrefixes.forEach { prefix ->
            if (name.startsWith(prefix)) {
                name = name.removePrefix(prefix)
                forcedExternal = true
            }
        }
        if (name.startsWith("cache/") || name.startsWith("code_cache/")) return null
        if (name.startsWith("shared_prefs/")) {
            val fileName = name.removePrefix("shared_prefs/")
            if (fileName.contains('/')) return null
            val pref = SharedPrefsXml.prefName(fileName) ?: return null
            return TarTarget.Pref(pref)
        }
        if (name.startsWith("external/")) {
            val rel = normalizeRel(name.removePrefix("external/")) ?: return null
            return if (isAllowed(Area.EXTERNAL, rel)) TarTarget.Data(Area.EXTERNAL, rel) else null
        }
        if (name.startsWith("files/")) {
            val rel = normalizeRel(name.removePrefix("files/")) ?: return null
            val area = if (forcedExternal) Area.EXTERNAL else classifyArea(rel) ?: return null
            return if (isAllowed(area, rel)) TarTarget.Data(area, rel) else null
        }
        val rel = normalizeRel(name) ?: return null
        val area = if (forcedExternal) Area.EXTERNAL else classifyArea(rel) ?: return null
        return if (isAllowed(area, rel)) TarTarget.Data(area, rel) else null
    }

    /**
     * 两份备份都以 `files/` 开头：内部是 `/data/user/0/.../files`，外部是
     * `/sdcard/Android/data/.../files`。按第一层目录名区分；`agents/` 两边都有，
     * 再看第三层（`memory` / `dream` / `scenery` 只属于外部）。
     */
    private fun classifyArea(rel: String): Area? {
        val parts = rel.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        val first = parts[0]
        return when {
            first == "agents" && parts.size >= 3 &&
                parts[2] in EXTERNAL_AGENT_DIRS -> Area.EXTERNAL

            first == "agents" -> Area.INTERNAL
            first in INTERNAL_NAMES -> Area.INTERNAL
            first in EXTERNAL_NAMES -> Area.EXTERNAL
            first in EXTRA_INTERNAL_NAMES -> Area.INTERNAL
            else -> null
        }
    }

    private fun isAllowed(area: Area, rel: String): Boolean {
        val parts = rel.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." }) return false
        val first = parts[0]
        return when (area) {
            Area.INTERNAL -> first in INTERNAL_NAMES || first in EXTRA_INTERNAL_NAMES
            Area.EXTERNAL -> first in EXTERNAL_NAMES
        }
    }

    private fun normalizeRel(raw: String): String? {
        var value = raw.replace('\\', '/')
        while (value.startsWith("./")) value = value.removePrefix("./")
        value = value.trimStart('/')
        val parts = value.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." }) return null
        return parts.joinToString("/")
    }

    private fun stageFile(stageDir: File, area: Area, rel: String): File {
        val base = File(stageDir, if (area == Area.INTERNAL) "files-internal" else "files-external")
        val dest = File(base, rel)
        val canonicalBase = base.canonicalFile
        val canonical = dest.canonicalFile
        if (canonical != canonicalBase && !canonical.path.startsWith(canonicalBase.path + File.separator)) {
            throw ImportException("路径越界：$rel")
        }
        return dest
    }

    private fun targetOf(targets: Targets, area: Area, rel: String): File? {
        val base = if (area == Area.INTERNAL) targets.filesDir else targets.externalRoot
        val target = File(base, rel)
        return runCatching {
            val canonicalBase = base.canonicalFile
            val canonical = target.canonicalFile
            if (canonical != canonicalBase && !canonical.path.startsWith(canonicalBase.path + File.separator)) {
                null
            } else {
                target
            }
        }.getOrNull()
    }

    // ---------------------------------------------------------------- write / backup

    private fun writeTextAtomic(file: File, text: String) {
        writeStreamAtomicOrThrow(file, text.byteInputStream(Charsets.UTF_8))
    }

    /** 写暂存文件；失败（包括 tar 在文件中途被截断）直接抛出，由调用方决定整单失败还是跳过。 */
    private fun writeStreamAtomicOrThrow(file: File, input: InputStream) {
        val parent = file.parentFile ?: throw ImportException("无法创建临时文件：${file.name}")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw ImportException("无法创建目录：${parent.path}")
        }
        val temp = File.createTempFile(".${file.name}-", ".tmp", parent)
        try {
            temp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            move(temp, file)
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun copyAtomic(source: File, target: File): Boolean {
        val parent = target.parentFile ?: return false
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) return false
        val temp = File.createTempFile(".${target.name}-", ".import", parent)
        return try {
            source.inputStream().use { input ->
                temp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
            }
            move(temp, target)
            true
        } catch (e: Exception) {
            false
        } finally {
            runCatching { temp.delete() }
        }
    }

    private fun move(source: File, target: File) {
        try {
            Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun createBackup(
        targets: Targets,
        plans: List<PlannedFile>,
        prefNames: List<String>,
        mode: Mode,
    ): File {
        val base = targets.cacheDir ?: File(System.getProperty("java.io.tmpdir"), "lily-import")
        val dir = File(base, "import-backups").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val file = File(dir, "lily-pre-import-$stamp-${UUID.randomUUID().toString().take(4)}.zip")
        try {
            ZipOutputStream(BufferedOutputStream(FileOutputStream(file))).use { zip ->
                val added = HashSet<String>()
                fun add(entryName: String, source: File) {
                    if (!source.isFile || !added.add(entryName)) return
                    zip.putNextEntry(ZipEntry(entryName))
                    source.inputStream().use { it.copyTo(zip, 64 * 1024) }
                    zip.closeEntry()
                }

                // 整体替换时把 DataWiper 会删的顶层目录/文件全部备份；保留项不动。
                fun addTree(prefix: String, base: File, keep: Set<String>) {
                    base.listFiles()
                        ?.filter { it.name !in keep && !it.name.endsWith(".tmp") }
                        ?.forEach { entry ->
                            if (entry.isFile) {
                                add("$prefix/${entry.name}", entry)
                            } else if (entry.isDirectory) {
                                entry.walkTopDown()
                                    .filter { it.isFile && !it.name.endsWith(".tmp") }
                                    .forEach { child ->
                                        val rel = child.relativeTo(base).path.replace(File.separatorChar, '/')
                                        add("$prefix/$rel", child)
                                    }
                            }
                        }
                }

                if (mode == Mode.REPLACE) {
                    // 整体替换会把 DataWiper 认定的一切用户数据都删掉；
                    // 备份必须覆盖同样的范围，否则失败回滚时无法恢复非白名单里的旧文件。
                    val external = targets.externalRoot
                    val sameAsFiles = runCatching {
                        external.canonicalPath == targets.filesDir.canonicalPath
                    }.getOrDefault(false)
                    val nestedExternal = runCatching {
                        external.parentFile?.canonicalPath == targets.filesDir.canonicalPath
                    }.getOrDefault(false)
                    val internalKeep = when {
                        sameAsFiles -> DataWiper.KEEP_INTERNAL + DataWiper.KEEP_EXTERNAL
                        nestedExternal -> DataWiper.KEEP_INTERNAL + external.name
                        else -> DataWiper.KEEP_INTERNAL
                    }
                    addTree("internal", targets.filesDir, internalKeep)
                    if (!sameAsFiles) addTree("external", external, DataWiper.KEEP_EXTERNAL)
                } else {
                    plans.forEach { plan ->
                        val target = targetOf(targets, plan.area, plan.path) ?: return@forEach
                        val prefix = if (plan.area == Area.INTERNAL) "internal" else "external"
                        add("$prefix/${plan.path}", target)
                    }
                }
                targets.prefsDir?.let { prefsDir ->
                    prefNames.forEach { name ->
                        add("prefs/$name.xml", File(prefsDir, "$name.xml"))
                    }
                }
            }
        } catch (t: Throwable) {
            runCatching { file.delete() }
            throw ImportException("导入前的备份失败，已取消本次导入：${t.message ?: "无法写入备份"}", t)
        }
        return file
    }

    private fun rollback(
        targets: Targets,
        prefs: PrefSink,
        backup: File?,
        plans: List<PlannedFile>,
        appliedPrefs: Set<String>,
    ): Boolean {
        if (backup == null || !backup.isFile) return false
        return runCatching {
            val backedUp = HashSet<String>()
            ZipFile(backup).use { zip ->
                zip.entries().asSequence().forEach { entry ->
                    if (!entry.isDirectory) backedUp += entry.name
                }
            }
            // 用备份里有没有这个路径判断它原本存在不存在：
            // 原本不存在、这次新写进去的文件要删掉；原本存在的等下面用备份覆盖回去。
            plans.forEach { plan ->
                val prefix = if (plan.area == Area.INTERNAL) "internal" else "external"
                if ("$prefix/${plan.path}" !in backedUp) {
                    targetOf(targets, plan.area, plan.path)?.delete()
                }
            }
            ZipFile(backup).use { zip ->
                zip.entries().asSequence().forEach { entry ->
                    if (entry.isDirectory) return@forEach
                    when {
                        entry.name.startsWith("internal/") -> {
                            val rel = entry.name.removePrefix("internal/")
                            val target = targetOf(targets, Area.INTERNAL, rel) ?: return@forEach
                            writeZipEntry(zip, entry, target)
                        }

                        entry.name.startsWith("external/") -> {
                            val rel = entry.name.removePrefix("external/")
                            val target = targetOf(targets, Area.EXTERNAL, rel) ?: return@forEach
                            writeZipEntry(zip, entry, target)
                        }

                        entry.name.startsWith("prefs/") -> {
                            val name = SharedPrefsXml.prefName(entry.name.removePrefix("prefs/")) ?: return@forEach
                            val values = zip.getInputStream(entry).use { SharedPrefsXml.parse(it) }
                            prefs.replace(name, values)
                        }
                    }
                }
            }
            // 这次写过、但导入前根本不存在的偏好：回到「没有」。备份里没有对应 XML，
            // 所以从 appliedPrefs 里排除已经恢复过的。
            appliedPrefs.forEach { name ->
                if (!backedUp.contains("prefs/$name.xml")) prefs.replace(name, emptyMap())
            }
            true
        }.getOrDefault(false)
    }

    private fun writeZipEntry(zip: ZipFile, entry: ZipEntry, target: File) {
        val parent = target.parentFile
        if (parent != null && !parent.isDirectory) parent.mkdirs()
        val temp = File.createTempFile(".${target.name}-", ".rollback", parent ?: return)
        try {
            temp.outputStream().use { output -> zip.getInputStream(entry).use { it.copyTo(output, 64 * 1024) } }
            move(temp, target)
        } finally {
            runCatching { temp.delete() }
        }
    }

    // ---------------------------------------------------------------- misc

    private fun isText(path: String): Boolean {
        val ext = path.substringAfterLast('.', "").lowercase(Locale.US)
        return ext in TEXT_EXTENSIONS
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }.getOrNull()

    private fun cleanupOld(root: File) {
        val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { runCatching { it.deleteRecursively() } }
    }
}
