package dev.lily.app.wellbeing

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 导出交互数据：把本机这份聊天记录、记忆、动态、资料打成一份 JSON，交给系统分享。
 *
 * 收集范围是**白名单**：只列「用户和角色之间产生的东西」。配置文件（`mcp.json`）、
 * 凭据、技能包、调试轨迹、内置资源都不在其中——它们不属于交互数据，`mcp.json`
 * 里还带着鉴权头。文字类文件原样嵌入（出口再过一道 [maskSecrets]），
 * 图片/语音只登记路径和大小，不做 base64，免得导出一个几百 MB 的文件。
 */
object DataExporter {

    data class Result(
        val file: File,
        val entries: Int,
        val totalBytes: Long,
    )

    /** 要导出的范围只由 [UserData] 的清单决定；带密钥的条目永远不会被取到。 */
    internal val EXPORT_INTERNAL = UserData.exportNames(DataArea.INTERNAL)

    /** 外部存储里要导出的用户数据；`skills/` 与 `mcp.json` 的 export 标记是 false。 */
    internal val EXPORT_EXTERNAL = UserData.exportNames(DataArea.EXTERNAL)

    private val TEXT_EXTENSIONS = setOf("json", "txt", "md", "csv", "jsonl")

    /** 文字文件最多内联 1MB；再大就只登记。 */
    private const val MAX_INLINE_BYTES = 1_000_000L

    /**
     * 导出到 `cacheDir/exports/`。放在 cache 里是因为 FileProvider 只暴露了这个目录，
     * 分享出去之后系统清缓存也不会心疼。
     */
    fun export(context: Context): Result {
        val dest = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val target = File(dest, "lily-export-$stamp.json")
        val snapshot = buildSnapshot(context.filesDir, context.getExternalFilesDir(null))
        target.writeText(snapshot.toString(2))
        return Result(
            file = target,
            entries = snapshot.optInt("entryCount"),
            totalBytes = snapshot.optLong("totalBytes"),
        )
    }

    /** 生成快照。不依赖 Context，单测可以直接给两个临时目录。 */
    fun buildSnapshot(
        filesDir: File,
        externalRoot: File?,
        now: Long = System.currentTimeMillis(),
    ): JSONObject {
        val files = JSONArray()
        var entries = 0
        var totalBytes = 0L

        fun add(scope: String, base: File, file: File) {
            val row = JSONObject()
                .put("scope", scope)
                .put("path", file.relativeTo(base).path)
                .put("size", file.length())
                .put("modifiedAt", file.lastModified())
            val ext = file.extension.lowercase(Locale.US)
            if (ext in TEXT_EXTENSIONS && file.length() <= MAX_INLINE_BYTES) {
                val text = runCatching { file.readText() }.getOrNull()
                if (text != null) row.put("text", maskSecrets(text)) else row.put("unreadable", true)
            } else {
                row.put("binary", true)
            }
            files.put(row)
            entries++
            totalBytes += file.length()
        }

        fun collect(scope: String, base: File, target: File) {
            when {
                !target.exists() -> Unit
                target.isDirectory -> target.listFiles()?.sortedBy { it.name }?.forEach { child ->
                    collect(scope, base, child)
                }

                target.name.endsWith(".tmp") -> Unit
                else -> add(scope, base, target)
            }
        }

        EXPORT_INTERNAL.forEach { collect("internal", filesDir, File(filesDir, it)) }
        // 与 [dev.lily.app.AppGraph] 的取法保持一致：拿不到外部目录时退回 filesDir/external。
        val externalBase = externalRoot ?: File(filesDir, "external")
        if (externalBase.isDirectory) {
            EXPORT_EXTERNAL.forEach { collect("external", externalBase, File(externalBase, it)) }
        }

        return JSONObject()
            .put("app", "lily")
            .put("package", "dev.lily.app")
            .put("format", 1)
            .put("exportedAt", now)
            .put("entryCount", entries)
            .put("totalBytes", totalBytes)
            .put("files", files)
    }

    /**
     * 完整备份：聊天、记忆、照片、语音等二进制一起打成一个 tar.gz，可直接被「导入 / 恢复」读回。
     * 不包含技能包、mcp.json、调试轨迹和 `settings-secrets`（加密密钥换机后无法解密，需重新填写）。
     */
    fun exportBackup(context: Context, password: CharArray? = null): Result {
        val dest = File(context.cacheDir, "exports").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        val encrypted = password != null && password.isNotEmpty()
        val target = File(dest, if (encrypted) "lily-backup-$stamp.tar.gz.enc" else "lily-backup-$stamp.tar.gz")
        if (!encrypted) {
            val (entries, totalBytes) = writeArchive(context, target.outputStream())
            return Result(file = target, entries = entries, totalBytes = totalBytes)
        }
        // 先写明文 tar.gz，再整体加密；明文临时文件无论成败都删掉。
        val plain = File.createTempFile("lily-backup-", ".tar.gz", dest)
        return try {
            val (entries, totalBytes) = writeArchive(context, plain.outputStream())
            plain.inputStream().use { input ->
                target.outputStream().use { output ->
                    BackupCrypto.encrypt(input, output, password!!)
                }
            }
            Result(file = target, entries = entries, totalBytes = totalBytes)
        } finally {
            plain.delete()
        }
    }

    /** 把白名单里的文件打成 tar.gz；返回条目数与原始字节数。 */
    private fun writeArchive(context: Context, output: java.io.OutputStream): Pair<Int, Long> {
        val internalRoot = context.filesDir
        val externalRoot = context.getExternalFilesDir(null)
        var entries = 0
        var totalBytes = 0L

        java.util.zip.GZIPOutputStream(java.io.BufferedOutputStream(output)).use { gzip ->
            TarWriter(gzip).use { tar ->
                fun add(base: File, prefix: String, name: String) {
                    val file = File(base, name)
                    if (!file.exists()) return
                    val walk = java.util.ArrayDeque<Pair<File, String>>()
                    walk.add(file to name)
                    while (walk.isNotEmpty()) {
                        val (current, rel) = walk.removeFirst()
                        if (current.isDirectory) {
                            current.listFiles()?.sortedBy { it.name }?.forEach { child ->
                                walk.add(child to "$rel/${child.name}")
                            }
                        } else {
                            tar.addFile(current, "$prefix/$rel")
                            entries++
                            totalBytes += current.length()
                        }
                    }
                }
                EXPORT_INTERNAL.forEach { add(internalRoot, "files", it) }
                if (externalRoot != null) EXPORT_EXTERNAL.forEach { add(externalRoot, "external", it) }
                // 只带普通设置；加密的 API Key 不导出。
                val prefs = File(internalRoot.parentFile, "shared_prefs")
                prefs.listFiles { f -> f.isFile && f.name.endsWith(".xml") && f.name != "settings-secrets.xml" }
                    ?.sortedBy { it.name }
                    ?.forEach { file ->
                        tar.addFile(file, "shared_prefs/${file.name}")
                        entries++
                        totalBytes += file.length()
                    }
            }
        }
        return entries to totalBytes
    }

    /** 完整备份用 gzip / 加密二进制分享。 */
    fun backupShareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = if (file.name.endsWith(".enc")) "application/octet-stream" else "application/gzip"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** 交给系统分享面板；调用方要接住 ActivityNotFoundException。 */
    fun shareIntent(context: Context, file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * 导出前的脱敏：已知的凭据形态直接打码。
     *
     * 白名单已经排掉了 `mcp.json` 这类配置，但聊天、记忆里也可能出现用户粘贴的 key，
     * 出口再过一遍，保证导出的文件里不出现可用的 token。
     */
    internal fun maskSecrets(text: String): String {
        var out = text
        MASK_PATTERNS.forEach { pattern ->
            out = pattern.replace(out) { match -> match.groupValues[1] + "***" }
        }
        return out
    }

    /** 每条都从第 1 组开始保留（键名前缀），后面一整段替换成 `***`。 */
    private val MASK_PATTERNS = listOf(
        // Authorization: Bearer xxx / "Authorization": "Bearer xxx"
        Regex("""(?i)(authorization["']?\s*[:=]\s*["']?(?:bearer|basic)?\s*)([A-Za-z0-9._~+/=\-]{8,})"""),
        // OpenAI 形态的 sk- / sk-proj-
        Regex("""(?i)\b(sk-)[A-Za-z0-9_\-]{6,}"""),
        // api_key / token / secret / password 这类键值对
        Regex("""(?i)((?:api[_-]?key|access[_-]?token|secret|password|token)["']?\s*[:=]\s*["'])([^"'\s]{6,})"""),
        // JWT
        Regex("""\b(eyJ)[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}\.[A-Za-z0-9_\-]{8,}"""),
    )
}
