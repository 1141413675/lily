package dev.lily.app.home

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * 自定义模型按角色存放在 home/avatar，文件名只允许是内容 SHA-256。
 * 不使用原始文件名，也不把 ContentResolver URI 暴露给 WebView。
 */
class VrmAvatarStore(private val filesDir: File) {
    data class Imported(val reference: VrmAvatarReference)

    sealed interface ImportResult {
        data class Success(val reference: VrmAvatarReference) : ImportResult
        data class Rejected(val issue: VrmAvatarValidator.Issue) : ImportResult
        data object IoFailure : ImportResult
    }

    private val locks = HashMap<String, Any>()
    private val disposable = HashMap<String, MutableMap<String, MutableSet<String>>>()

    fun directoryFor(roleId: String): File {
        require(HomeRoomCodec.isValidRoleId(roleId)) { "非法 roleId" }
        val base = if (roleId == HomeRoomStore.PRIMARY_ID) filesDir else File(filesDir, "agents/$roleId")
        return File(File(base, "home"), "avatar")
    }

    fun fileFor(roleId: String, sha256: String): File {
        require(VrmAvatarReference.isValidHash(sha256)) { "非法 avatar hash" }
        return File(directoryFor(roleId), "$sha256.vrm")
    }

    fun import(roleId: String, input: InputStream): ImportResult = synchronized(lockFor(roleId)) {
        val directory = directoryFor(roleId)
        if (!directory.isDirectory && !directory.mkdirs()) return ImportResult.IoFailure
        val temp = File(directory, ".import-${System.nanoTime()}.tmp")
        try {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            temp.outputStream().use { output ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    size += read
                    if (size > VrmAvatarValidator.MAX_BYTES) {
                        return ImportResult.Rejected(VrmAvatarValidator.Issue.TOO_LARGE)
                    }
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
                output.fd.sync()
            }
            when (val validation = VrmAvatarValidator.validate(temp)) {
                is VrmAvatarValidator.Result.Invalid -> return ImportResult.Rejected(validation.issue)
                is VrmAvatarValidator.Result.Valid -> {
                    if (size <= 0) return ImportResult.Rejected(VrmAvatarValidator.Issue.EMPTY)
                    val hash = digest.digest().joinToString("") { "%02x".format(it) }
                    val reference = VrmAvatarReference(hash, size, validation.specVersion)
                    val destination = fileFor(roleId, hash)
                    if (!destination.isFile) {
                        try {
                            Files.move(
                                temp.toPath(), destination.toPath(),
                                StandardCopyOption.ATOMIC_MOVE,
                            )
                        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                            Files.move(temp.toPath(), destination.toPath())
                        }
                    }
                    return ImportResult.Success(reference)
                }
            }
        } catch (_: Exception) {
            return ImportResult.IoFailure
        } finally {
            runCatching { temp.delete() }
        }
    }

    fun verify(roleId: String, reference: VrmAvatarReference): Boolean =
        synchronized(lockFor(roleId)) {
            val file = fileFor(roleId, reference.sha256)
            if (!file.isFile || file.length() != reference.bytes) return false
            try {
                file.inputStream().use { input ->
                    val digest = MessageDigest.getInstance("SHA-256")
                    val buffer = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                    }
                    digest.digest().joinToString("") { "%02x".format(it) } == reference.sha256
                }
            } catch (_: Exception) {
                false
            }
        }

    /** Web 请求只允许当前/待预览哈希；调用方必须先做允许列表检查。 */
    fun openVerified(roleId: String, sha256: String): InputStream? {
        if (!VrmAvatarReference.isValidHash(sha256)) return null
        val file = fileFor(roleId, sha256)
        if (!file.isFile) return null
        return try {
            file.inputStream()
        } catch (_: Exception) {
            null
        }
    }

    fun export(roleId: String, reference: VrmAvatarReference, output: OutputStream): Boolean =
        synchronized(lockFor(roleId)) {
            if (!verify(roleId, reference)) return false
            try {
                fileFor(roleId, reference.sha256).inputStream().use { input ->
                    input.copyTo(output, 16 * 1024)
                    output.flush()
                }
                true
            } catch (_: Exception) {
                false
            }
        }

    /**
     * 删除未被任何活跃 ViewModel pin、也不在 additionalProtected 中的内容文件。
     * 只删除本目录内符合哈希命名的 .vrm，绝不跟随用户文件名或路径。
     */
    fun cleanup(roleId: String, additionalProtected: Set<String> = emptySet()) =
        synchronized(lockFor(roleId)) {
            val protectedHashes = additionalProtected.filterTo(HashSet()) {
                VrmAvatarReference.isValidHash(it)
            }
            protectedHashes += pinnedHashes(roleId)
            val directory = directoryFor(roleId)
            val files = directory.listFiles() ?: return@synchronized
            // 只回收明确处于“临时/可丢弃”状态的文件。当前实现无法枚举其他进程
            // 尚未提交的 URI 导入，因此采用保守策略：无法确认时保留，避免误删。
            val disposable = disposableHashes(roleId)
            for (file in files) {
                val name = file.name
                if (!file.isFile || !name.endsWith(".vrm")) continue
                val hash = name.removeSuffix(".vrm")
                if (!VrmAvatarReference.isValidHash(hash) || hash in protectedHashes) continue
                if (hash !in disposable) continue
                runCatching { file.delete() }
            }
            Unit
        }

    /** 由 ViewModel 在成功保存并确认旧引用可丢弃后标记；默认永不主动删除。 */
    fun markDisposable(roleId: String, sha256: String) {
        if (!VrmAvatarReference.isValidHash(sha256)) return
        synchronized(disposableLock) {
            disposable.getOrPut(pinKey(roleId)) { HashMap() }
                .getOrPut("global") { HashSet() }.add(sha256)
        }
    }

    private fun disposableHashes(roleId: String): Set<String> = synchronized(disposableLock) {
        disposable[pinKey(roleId)].orEmpty().values.flatten().toSet()
    }

    /** 每个 ViewModel/会话使用独立 token；同一 token 对同一哈希只计一次。 */
    fun pin(roleId: String, sha256: String, token: String) {
        if (!VrmAvatarReference.isValidHash(sha256) || token.isBlank()) return
        val key = pinKey(roleId)
        synchronized(pinLock) {
            val sessions = pins.getOrPut(key) { HashMap() }
            sessions.getOrPut(token) { HashSet() }.add(sha256)
        }
    }

    fun unpin(roleId: String, sha256: String, token: String) {
        val key = pinKey(roleId)
        synchronized(pinLock) {
            val sessions = pins[key] ?: return
            val hashes = sessions[token] ?: return
            hashes.remove(sha256)
            if (hashes.isEmpty()) sessions.remove(token)
            if (sessions.isEmpty()) pins.remove(key)
        }
    }

    private fun pinnedHashes(roleId: String): Set<String> = synchronized(pinLock) {
        pins[pinKey(roleId)].orEmpty().values.flatten().toSet()
    }

    private fun pinKey(roleId: String): String = directoryFor(roleId).canonicalFile.path

    private fun lockFor(roleId: String): Any {
        val key = directoryFor(roleId).canonicalFile.path
        synchronized(locks) { return locks.getOrPut(key) { Any() } }
    }

    companion object {
        private val pinLock = Any()
        private val disposableLock = Any()
        private val pins = HashMap<String, MutableMap<String, MutableSet<String>>>()
    }
}
