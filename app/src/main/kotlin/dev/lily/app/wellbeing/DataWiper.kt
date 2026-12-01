package dev.lily.app.wellbeing

import android.content.Context
import java.io.File

/**
 * 彻底删除本机的交互数据。
 *
 * 只删「用户和她之间产生的东西」：聊天、记忆、照片、语音、动态、资料、使用统计。
 * 不删模型配置、外观设置、内置技能与价格缓存——删了 App 会变得没法用，那不是「删数据」。
 *
 * 调用前必须让用户二次确认；这里不做任何提示。
 */
object DataWiper {

    data class Result(
        val removed: Int,
        val failed: List<String>,
    ) {
        val ok: Boolean get() = failed.isEmpty()
    }

    /** 内部存储里的用户数据。 */
    internal val INTERNAL_ENTRIES = listOf(
        "chat",
        "agents",
        "calls",
        "photos",
        "images",
        "portrait",
        "profile",
        "voices",
        "memory-vectors",
        "chat-bg",
        "wellbeing.json",
        "usage.json",
        "group-chats.json",
        "saved_posts.json",
    )

    /** 外部存储（`getExternalFilesDir`）里的用户数据。 */
    internal val EXTERNAL_ENTRIES = listOf(
        "memory",
        "agents",
        "feed",
        "stickers",
        "scenery",
        "dream",
        "safety",
    )

    fun wipe(context: Context): Result =
        wipe(context.filesDir, context.getExternalFilesDir(null))

    /** 不依赖 Context 的版本，方便单测。 */
    fun wipe(filesDir: File, externalRoot: File?): Result {
        var removed = 0
        val failed = mutableListOf<String>()

        fun remove(base: File, name: String) {
            val target = File(base, name)
            if (!target.exists()) return
            val deleted = if (target.isDirectory) target.deleteRecursively() else target.delete()
            if (deleted) removed++ else failed += name
        }

        INTERNAL_ENTRIES.forEach { remove(filesDir, it) }
        if (externalRoot != null) EXTERNAL_ENTRIES.forEach { remove(externalRoot, it) }
        return Result(removed = removed, failed = failed)
    }
}
