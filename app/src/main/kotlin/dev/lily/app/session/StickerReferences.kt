package dev.lily.app.session

import org.json.JSONArray
import java.io.File

/**
 * 本机聊天记录里对某张表情图片的引用条数。
 *
 * 表情气泡落盘时只存文件路径（`sticker` / `assistant-sticker` 行），所以删除表情前
 * 按路径扫一遍真正会用到它的记录：主角色 `chat/<id>.json`、群聊 `chat/group-*.json`、
 * 其他角色 `agents/<id>/chat/history.json`。上下文快照（`.memory.json`）不算聊天记录。
 *
 * 只用于给出真实的影响条数和判断文件能不能删；读不出来时返回 0，调用方仍需按保守策略处理。
 */
object StickerReferences {

    private val STICKER_KINDS = setOf("sticker", "assistant-sticker")
    private const val MEMORY_SUFFIX = ".memory.json"

    fun count(filesDir: File, stickerPath: String): Int {
        if (stickerPath.isBlank()) return 0
        return chatHistoryFiles(filesDir).sumOf { countIn(it, stickerPath) }
    }

    /** 所有会引用表情的聊天记录文件。 */
    fun chatHistoryFiles(filesDir: File): List<File> {
        val files = mutableListOf<File>()
        File(filesDir, "chat").listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".json", ignoreCase = true) &&
                !file.name.endsWith(MEMORY_SUFFIX, ignoreCase = true)
            ) {
                files += file
            }
        }
        File(filesDir, "agents").listFiles()?.forEach { role ->
            if (!role.isDirectory) return@forEach
            val history = File(File(role, "chat"), "history.json")
            if (history.isFile) files += history
        }
        return files
    }

    private fun countIn(file: File, stickerPath: String): Int {
        val rows = runCatching { JSONArray(file.readText()) }.getOrNull() ?: return 0
        var count = 0
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            if (row.optString("kind") !in STICKER_KINDS) continue
            if (row.optString("file") == stickerPath) count++
        }
        return count
    }
}
