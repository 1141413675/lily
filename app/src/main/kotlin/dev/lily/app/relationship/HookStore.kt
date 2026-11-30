package dev.lily.app.relationship

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 一件她记下来、以后要回头追问的事。
 *
 * [quote] 是用户的原话——兑现时照着它问，而不是重新编一句像样的话。
 * 交给别的角色时，这句话由登记的一方一起带过去：别的角色不用（也不该）去翻
 * 别人的对话记录。
 */
@Serializable
data class Hook(
    val id: String,
    /** 要问的那件事：一句话。 */
    val topic: String,
    /** 用户的原话（照抄，不改写）；核对不上时留空。 */
    val quote: String = "",
    /**
     * 指向对话日志里的那一行（记下这件事的那句原话）。
     *
     * 只有同一个角色的钩子才带着它——别人的对话记录，别的角色翻不着。
     */
    val anchorLineId: String = "",
    /** 谁记的；交给别的角色时是登记方的 id。 */
    val fromAgentId: String = "",
    val createdAt: Long = 0,
    /** 什么时候可以再问；0 = 有空就问。 */
    val dueAt: Long = 0,
    /** pending | done | dropped */
    val state: String = PENDING,
    /** 提过几次了；提不出来就不该一直提。 */
    val attempts: Int = 0,
) {
    val pending: Boolean get() = state == PENDING

    /**
     * 最早什么时候可以问。
     *
     * 用户没说时间就是「有空就问」——但不是立刻：刚记下就追着问，
     * 用户会觉得她在盯着自己。所以没定时间的要等一会儿。
     */
    fun effectiveDueAt(): Long = if (dueAt > 0) dueAt else createdAt + MIN_DELAY_MS

    companion object {
        const val PENDING = "pending"
        const val DONE = "done"
        const val DROPPED = "dropped"

        /** 没定时间的话，至少过这么久才问。 */
        const val MIN_DELAY_MS = 60 * 60 * 1000L

        /** 一个不会撞车的 id：内容 + 时间的哈希。 */
        fun newId(topic: String, quote: String, at: Long, agentId: String): String {
            val digest = MessageDigest.getInstance("SHA-1")
                .digest("$at|$agentId|$topic|$quote".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }.take(16)
        }
    }
}

/**
 * 到期要兑现的一条钩子（判定用，不带文件细节）。
 *
 * 判定是纯逻辑，所以它只带够判断的东西；「当时那几句对话」另由应用层取。
 */
data class HookDue(
    val id: String,
    val topic: String,
    val quote: String = "",
    val dueAt: Long = 0,
    /** 记下这件事的时间；找原话时用它定位。 */
    val createdAt: Long = 0,
    /** 谁记的。 */
    val fromAgentId: String = "",
    /** 指向对话日志里的那一行；兑现时回头重读。 */
    val anchorLineId: String = "",
)

/**
 * 钩子登记簿：每个角色一份，谁记的只有谁能兑现。
 *
 * 存在本机（`<files>/agents/<id>/hooks.json`），跟角色一起被删——
 * 人没了，她记着的那件事也不该留着。
 */
class HookStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private val lock = Any()
    private var hooks: MutableList<Hook> = load()

    /** 全部钩子，最新的在前。 */
    fun list(): List<Hook> = synchronized(lock) { hooks.sortedByDescending { it.createdAt } }

    /** 还没兑现的。 */
    fun pending(): List<Hook> = list().filter { it.pending }

    /**
     * 到期该问的；不到期的先放着。
     *
     * 没定时间的钩子（[Hook.dueAt] 为 0）也算「有空就问」，但不是立刻：
     * 用户刚说完「你记着回头问我」，半小时后她就追着问，这不像话。
     * 所以没定时间的要等 [MIN_DELAY_MS] 之后。
     */
    fun due(now: Long): List<HookDue> = pending()
        .map { it to it.effectiveDueAt() }
        .filter { (_, dueAt) -> dueAt <= now }
        .sortedBy { (_, dueAt) -> dueAt }
        .map { (hook, dueAt) -> hook.toDue(dueAt) }

    /** 记下一件要追问的事。写不进去就返回 null。 */
    fun add(hook: Hook): Hook? {
        synchronized(lock) {
            val next = (hooks + hook).takeLast(MAX_HOOKS)
            if (!save(next)) return null
            hooks = next.toMutableList()
            return hook
        }
    }

    /** 兑现过了：留着记录，但不再问。 */
    fun markDone(id: String): Boolean = update(id) { it.copy(state = Hook.DONE, dueAt = 0) }

    /** 作废：用户不要她问了。 */
    fun drop(id: String): Boolean = update(id) { it.copy(state = Hook.DROPPED, dueAt = 0) }

    /**
     * 这一趟没问出去：过一会儿再来。
     *
     * 不记这个时刻的话，闹钟会一直定在「现在」：响一次、问不出去、
     * 再定在「现在」——一晚上能响几百次。所以要明确写下「下次再来是什么时候」。
     *
     * 这不是「问不出来」（那个会消耗尝试次数），只是「现在不方便问」。
     */
    fun defer(id: String, until: Long): Boolean = update(id) { hook ->
        hook.copy(dueAt = maxOf(hook.dueAt, until))
    }

    /** 提过一次但没提出来：记一次，超过次数就不再提了。 */
    fun markAttempted(id: String, now: Long): Boolean = update(id) { hook ->
        val attempts = hook.attempts + 1
        hook.copy(
            attempts = attempts,
            state = if (attempts >= MAX_ATTEMPTS) Hook.DROPPED else hook.state,
            dueAt = if (attempts >= MAX_ATTEMPTS) 0 else now + RETRY_DELAY_MS,
        )
    }

    /**
     * 扔掉太老的钩子。
     *
     * 已经兑现（done/dropped）的只留个把月：再往前的记录没人会翻。
     * 还挂着的（pending）留着——那是一件还没兑现的事，不该因为日子久了就消失；
     * 真正上限是 [MAX_HOOKS]。
     *
     * @return 扔掉了多少条。
     */
    fun expire(olderThan: Long): Int {
        synchronized(lock) {
            val kept = hooks.filter { it.pending || it.createdAt >= olderThan }
            val removed = hooks.size - kept.size
            if (removed == 0) return 0
            if (!save(kept)) return 0
            hooks = kept.toMutableList()
            return removed
        }
    }

    private fun update(id: String, transform: (Hook) -> Hook): Boolean = synchronized(lock) {
        val index = hooks.indexOfFirst { it.id == id }
        if (index < 0) return false
        val next = hooks.toMutableList()
        next[index] = transform(next[index])
        if (!save(next)) return false
        hooks = next
        true
    }

    private fun load(): MutableList<Hook> {
        if (!file.isFile) return mutableListOf()
        return try {
            json.decodeFromString(ListSerializer(Hook.serializer()), file.readText(Charsets.UTF_8)).toMutableList()
        } catch (e: Exception) {
            // 读不出来就当没有；宁可少记几件，也不让整个登记簿坏掉。
            mutableListOf()
        }
    }

    private fun save(next: List<Hook>): Boolean {
        val directory = file.parentFile ?: return false
        var staging: File? = null
        return try {
            if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return false
            val snapshot = json.encodeToString(ListSerializer(Hook.serializer()), next).toByteArray(Charsets.UTF_8)
            val temp = File.createTempFile("hooks-", ".tmp", directory)
            staging = temp
            FileOutputStream(temp).use { stream ->
                stream.write(snapshot)
                stream.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (e: Exception) {
            false
        } finally {
            staging?.let { runCatching { it.delete() } }
        }
    }

    companion object {
        /** 一个角色最多记这么多件；再多就记不下了，登记簿不能无限长。 */
        const val MAX_HOOKS = 50

        /** 提不出来几次就不再提了：同一件事追着不放会让人烦。 */
        const val MAX_ATTEMPTS = 3

        /**
         * 提不出来之后过多久再试。
         *
         * 立刻再试只会再失败一次，还把闹钟搅成一个不停响的循环。
         */
        const val RETRY_DELAY_MS = 30 * 60 * 1000L

        /** 钩子留多久；跟对话原文的保留期一样长。 */
        const val KEEP_DAYS = 30L

        /** 钩子留多久（毫秒）。 */
        val KEEP_MILLIS: Long = TimeUnit.DAYS.toMillis(KEEP_DAYS)

        fun fileFor(filesDir: File, agentId: String): File = File(filesDir, "agents/$agentId/hooks.json")
    }
}

/** 判定用的样子：只带够判断的东西。 */
internal fun Hook.toDue(effectiveDueAt: Long = dueAt): HookDue = HookDue(
    id = id,
    topic = topic,
    quote = quote,
    dueAt = effectiveDueAt,
    createdAt = createdAt,
    fromAgentId = fromAgentId,
    anchorLineId = anchorLineId,
)
