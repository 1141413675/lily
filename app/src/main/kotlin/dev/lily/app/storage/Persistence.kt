package dev.lily.app.storage

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * 一次落盘的统一写法：临时文件 + fsync + 原子替换。
 *
 * 写不进去就返回 false——调用方必须把 false 当回事，不能让上层以为存成功了。
 * 临时文件无论成败都会清掉，不会在目录里留垃圾。
 */
object AtomicFile {

    fun write(file: File, text: String): Boolean = write(file, text.toByteArray(Charsets.UTF_8))

    fun write(file: File, bytes: ByteArray): Boolean {
        val directory = file.parentFile ?: return false
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
        var temp: File? = null
        return try {
            val staging = File.createTempFile(".${file.name}-", ".tmp", directory)
            temp = staging
            FileOutputStream(staging).use { stream ->
                stream.write(bytes)
                stream.fd.sync()
            }
            try {
                Files.move(
                    staging.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                // 个别文件系统不支持原子替换，退回普通替换；仍然是整份快照，不会留半截。
                Files.move(staging.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            temp?.let { staging -> runCatching { staging.delete() } }
        }
    }
}

/**
 * 全 App 的落盘健康状态。
 *
 * 写失败的 store 把「哪个文件、叫什么、怎么重试」报到这里，界面统一显示一条提示。
 * 这是最后一层兜底：就算某个调用方仍然没检查返回值，用户也能当场知道存不进去，
 * 而不是重启后才发现记录没了。同一个 key 只保留一条；持续失败不重复刷新界面，
 * 用户关闭后有短暂冷却，真正写成功时清除冷却。
 */
object Persistence {

    /** 用户关闭同一条健康提示后，多久内不再被相同故障打扰。 */
    const val DISMISS_COOLDOWN_MS = 30 * 60_000L

    data class Issue(
        val key: String,
        /** 给用户看的名字，例如「聊天记录」。 */
        val label: String,
        val detail: String? = null,
        /** 由报错方提供：重新写一次，成功时调用 [resolved]。 */
        val retry: (() -> Unit)? = null,
    )

    private val _issues = MutableStateFlow<List<Issue>>(emptyList())
    val issues: StateFlow<List<Issue>> = _issues.asStateFlow()
    private val dismissedAt = HashMap<String, Long>()

    val current: Issue? get() = _issues.value.lastOrNull()

    fun failed(
        key: String,
        label: String,
        cause: Throwable? = null,
        retry: (() -> Unit)? = null,
        now: Long = System.currentTimeMillis(),
    ) {
        // 持续失败时不要让每次心跳/自动保存都重弹。已有条目保持原位；
        // 只在原先没有重试动作时补上最新的重试回调。
        val existing = _issues.value.firstOrNull { it.key == key }
        if (existing != null) {
            if (existing.retry == null && retry != null) {
                _issues.update { current -> current.map { if (it.key == key) it.copy(retry = retry) else it } }
            }
            return
        }
        // 用户关闭后的冷却期内，同一故障不再插入；恢复一次后冷却清零。
        val dismissed = dismissedAt[key]
        if (dismissed != null && now - dismissed < DISMISS_COOLDOWN_MS) return
        dismissedAt.remove(key)
        val detail = cause?.message?.takeIf { it.isNotBlank() } ?: cause?.javaClass?.simpleName
        val issue = Issue(key, label, detail, retry)
        _issues.update { current -> current + issue }
    }

    fun resolved(key: String) {
        _issues.update { current -> current.filterNot { it.key == key } }
        dismissedAt.remove(key)
    }

    /** 用户点「重试」：逐个调用重试动作；成功的一方自己调用 [resolved]。 */
    fun retryAll() {
        _issues.value.mapNotNull { it.retry }.forEach { action -> runCatching { action() } }
    }

    fun dismiss(key: String, now: Long = System.currentTimeMillis()) {
        dismissedAt[key] = now
        _issues.update { current -> current.filterNot { it.key == key } }
    }

    /** 测试之间清干净，避免上一个用例的失败串到下一个。 */
    fun clearForTest() {
        _issues.value = emptyList()
        dismissedAt.clear()
    }
}
