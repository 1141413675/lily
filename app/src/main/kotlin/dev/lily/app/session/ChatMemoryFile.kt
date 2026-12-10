package dev.lily.app.session

import dev.lily.agent.ChatMemoryStore
import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import java.io.File

/**
 * 会话上下文（最近窗口 + 摘要 + 回合副作用）的落盘实现。
 *
 * 整份快照原子替换：进程写到一半被杀也不会把上下文读坏；
 * 写失败报到 [Persistence]，界面能像聊天记录一样提示并重试。
 */
class ChatMemoryFile(private val file: File) : ChatMemoryStore {
    private val issueKey = "chat-memory:${file.absolutePath}"

    override fun load(): String? =
        runCatching { if (file.isFile) file.readText(Charsets.UTF_8) else null }.getOrNull()

    override fun save(snapshot: String) {
        if (AtomicFile.write(file, snapshot)) {
            Persistence.resolved(issueKey)
        } else {
            Persistence.failed(issueKey, "对话上下文保存", retry = { save(snapshot) })
        }
    }
}
