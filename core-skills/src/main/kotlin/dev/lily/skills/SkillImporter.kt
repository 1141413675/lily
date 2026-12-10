package dev.lily.skills

import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * 从用户选择的文件安装技能。
 *
 * 支持：
 * - ZIP 里恰好一个技能目录（可再包一层同名目录）；
 * - ZIP 根目录直接放 SKILL.md；
 * - 单独的 SKILL.md。
 *
 * 先解压到临时目录并完整解析，再原子地改名到用户技能目录；重名不覆盖。
 * 所有路径都必须落在目标目录内，并限制条目数与解压大小。
 */
object SkillImporter {
    private const val MAX_FILES = 200
    private const val MAX_UNCOMPRESSED_BYTES = 20L * 1024 * 1024
    private const val MAX_SKILL_MD_BYTES = 512L * 1024

    fun interface Opener {
        fun open(): InputStream?
    }

    data class Result(val name: String, val folder: File)

    class ImportException(message: String) : Exception(message)

    fun import(userRoot: File, fileName: String?, opener: Opener): Result {
        val staging = File(userRoot.parentFile ?: userRoot, ".skill-import-${System.currentTimeMillis()}")
        check(!staging.exists()) { "临时目录已存在，请重试" }
        try {
            if (!staging.mkdirs()) throw ImportException("无法创建技能临时目录")
            val lowerName = fileName.orEmpty().lowercase()
            opener.open()?.use { input ->
                when {
                    lowerName.endsWith(".zip") -> unzip(input, staging)
                    lowerName.endsWith(".md") || lowerName.endsWith(".markdown") -> {
                        val md = File(staging, "SKILL.md")
                        md.outputStream().use { out ->
                            copyLimited(input, out, MAX_SKILL_MD_BYTES)
                        }
                    }
                    else -> throw ImportException("请选择技能 ZIP 包或 SKILL.md")
                }
            } ?: throw ImportException("无法读取所选文件")

            val skillFolder = locateSkillFolder(staging)
                ?: throw ImportException("压缩包里没有唯一的 SKILL.md；请把一个技能目录打包后重试")
            val skillMd = File(skillFolder, "SKILL.md")
            val flowFile = File(skillFolder, "flow.yaml")
            val parsed = SkillParser.parseFolder(
                name = skillFolder.name,
                skillMd = skillMd.readText(),
                flowYaml = if (flowFile.isFile) flowFile.readText() else null,
                source = skillFolder.path,
            )
            val skill = parsed.first
            if (skill == null || parsed.second.isNotEmpty()) {
                // 单独一个 SKILL.md 放在临时根目录时，目录名只是占位；以 frontmatter 名为准。
                val retried = if (skillFolder == staging && skill != null) {
                    val named = File(staging, skill.name).apply { mkdirs() }
                    File(skillFolder, "SKILL.md").copyTo(File(named, "SKILL.md"))
                    SkillParser.parseFolder(
                        name = skill.name,
                        skillMd = File(named, "SKILL.md").readText(),
                        flowYaml = null,
                        source = named.path,
                    )
                } else {
                    null
                }
                if (retried?.first == null || retried.second.isNotEmpty()) {
                    throw ImportException(parsed.second.firstOrNull()?.message ?: "技能文件校验失败")
                }
            }
            val finalName = skill?.name ?: throw ImportException("技能文件校验失败")
            if (!SkillParser.NAME.matches(finalName)) throw ImportException("技能名只能包含小写字母、数字和短横线")
            val sourceFolder = if (skillFolder == staging) File(staging, finalName) else skillFolder
            userRoot.mkdirs()
            val destination = File(userRoot, finalName)
            if (destination.exists()) throw ImportException("已存在同名技能「$finalName」，为避免覆盖，本次未安装")
            if (!sourceFolder.renameTo(destination)) {
                // 跨文件系统时退回复制；仍然先确认目标不存在。
                sourceFolder.copyRecursively(destination, overwrite = false)
                sourceFolder.deleteRecursively()
            }
            return Result(finalName, destination)
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun copyLimited(input: InputStream, output: java.io.OutputStream, maxBytes: Long) {
        val buffer = ByteArray(8_192)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) throw ImportException("SKILL.md 超过 512 KB")
            output.write(buffer, 0, read)
        }
    }

    private fun locateSkillFolder(root: File): File? {
        val candidates = root.walkTopDown()
            .filter { it.isFile && it.name == "SKILL.md" }
            .map { it.parentFile }
            .distinct()
            .toList()
        if (candidates.size != 1) return null
        return candidates.single()
    }

    private fun unzip(input: InputStream, destination: File) {
        var files = 0
        var bytes = 0L
        ZipInputStream(input.buffered()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) {
                    resolve(destination, entry.name).mkdirs()
                    continue
                }
                if (++files > MAX_FILES) throw ImportException("技能包文件过多（最多 $MAX_FILES 个）")
                val target = resolve(destination, entry.name)
                target.parentFile?.mkdirs()
                target.outputStream().use { out ->
                    val buffer = ByteArray(8_192)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        bytes += read
                        if (bytes > MAX_UNCOMPRESSED_BYTES) {
                            throw ImportException("技能包解压后超过 20 MB")
                        }
                        out.write(buffer, 0, read)
                    }
                }
                zip.closeEntry()
            }
        }
    }

    private fun resolve(root: File, entryName: String): File {
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith('/') || normalized.contains('\u0000')) {
            throw ImportException("技能包包含非法路径")
        }
        val target = File(root, normalized)
        val rootPath = root.canonicalFile.toPath()
        if (!target.canonicalFile.toPath().startsWith(rootPath)) {
            throw ImportException("技能包包含越界路径")
        }
        return target
    }
}
