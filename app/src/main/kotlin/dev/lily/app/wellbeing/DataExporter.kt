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
 * 全是用户可以自己看的内容——文字类文件原样嵌入，图片/语音只登记路径和大小，
 * 不做 base64，免得导出一个几百 MB 的文件。
 *
 * 技能包（`skills/`）、调试轨迹（`traces/`）和内置资源不导出：它们不是用户聊出来的东西。
 */
object DataExporter {

    data class Result(
        val file: File,
        val entries: Int,
        val totalBytes: Long,
    )

    /** 这些目录是程序资源或调试产物，不是用户数据。 */
    private val SKIP_DIRS = setOf("skills", "traces", "bundled-skills")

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

        fun visit(scope: String, base: File, dir: File) {
            val children = dir.listFiles() ?: return
            children.sortedBy { it.name }.forEach { child ->
                when {
                    child.isDirectory -> {
                        if (child.name in SKIP_DIRS) return@forEach
                        visit(scope, base, child)
                    }

                    child.name.endsWith(".tmp") -> return@forEach

                    else -> {
                        val row = JSONObject()
                            .put("scope", scope)
                            .put("path", child.relativeTo(base).path)
                            .put("size", child.length())
                            .put("modifiedAt", child.lastModified())
                        val ext = child.extension.lowercase(Locale.US)
                        if (ext in TEXT_EXTENSIONS && child.length() <= MAX_INLINE_BYTES) {
                            val text = runCatching { child.readText() }.getOrNull()
                            if (text != null) row.put("text", text) else row.put("unreadable", true)
                        } else {
                            row.put("binary", true)
                        }
                        files.put(row)
                        entries++
                        totalBytes += child.length()
                    }
                }
            }
        }

        if (filesDir.isDirectory) visit("internal", filesDir, filesDir)
        if (externalRoot != null && externalRoot.isDirectory) visit("external", externalRoot, externalRoot)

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
}
