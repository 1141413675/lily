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
