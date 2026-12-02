package dev.lily.app.settings

import dev.lily.api.ModelCapabilities
import dev.lily.api.ModelDirectory
import dev.lily.api.ModelInfo
import dev.lily.api.ModelModality
import dev.lily.api.ModelSource
import dev.lily.llm.ArkModels
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 方舟模型目录：内置表 + 远程真实数据的可插拔数据源。
 *
 * 兜底原则：内置表永远可用；远程接口失败、没填 Key、离线、JSON 变形，
 * 都只是「这次不刷新」，不会抛出到调用方，也不会影响任何现有流程。
 *
 * 节流：成功一次 6 小时内不再请求；失败后 30 分钟内不再重试，避免每次启动都打接口。
 * 缓存：把接口原始 JSON 落盘，下次启动先读缓存，再按节流决定是否刷新。
 */
class ArkModelDirectory(
    private val cacheFile: File,
    private val builtin: List<ModelInfo>,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val successIntervalMs: Long = TimeUnit.HOURS.toMillis(6),
    private val failureIntervalMs: Long = TimeUnit.MINUTES.toMillis(30),
    /** 测试注入点：真实实现是 [ArkModels.fetchRaw]。 */
    private val fetchRaw: suspend (baseUrl: String, apiKey: String) -> String = { baseUrl, apiKey ->
        ArkModels.fetchRaw(baseUrl, apiKey, http)
    },
) : ModelDirectory {

    private val lock = Mutex()

    @Volatile
    private var remote: List<ModelInfo> = emptyList()

    @Volatile
    private var lastAttemptMs: Long = 0

    @Volatile
    private var lastSuccessMs: Long = 0

    @Volatile
    private var lastFailed: Boolean = false

    init {
        loadCache()
    }

    override fun models(): List<ModelInfo> = merge(remote, builtin)

    override fun find(id: String): ModelInfo? = models().firstOrNull { it.id == id }

    /** 上次成功刷新的时间；0 表示还没有成功过。 */
    val lastSuccess: Long get() = lastSuccessMs

    /**
     * 到点才刷新；任何失败都静默吞掉。
     *
     * 返回是否真的发起了请求，方便测试与日志；调用方不需要关心结果。
     */
    suspend fun refreshIfDue(
        baseUrl: String,
        apiKey: String,
        force: Boolean = false,
    ): Boolean = lock.withLock {
        if (apiKey.isBlank() || baseUrl.isBlank()) return false
        val now = clock()
        val interval = if (lastFailed) failureIntervalMs else successIntervalMs
        if (!force && lastAttemptMs > 0 && now - lastAttemptMs < interval) return false
        lastAttemptMs = now
        val raw = runCatching { fetchRaw(baseUrl, apiKey) }.getOrNull()
        if (raw.isNullOrBlank()) {
            lastFailed = true
            return false
        }
        val parsed = runCatching { ArkModels.parse(raw) }.getOrNull()
        if (parsed.isNullOrEmpty()) {
            lastFailed = true
            return false
        }
        remote = parsed
        lastSuccessMs = now
        lastFailed = false
        saveCache(now, raw)
        true
    }

    private fun loadCache() {
        val text = runCatching { cacheFile.takeIf { it.isFile }?.readText() }.getOrNull() ?: return
        val split = text.indexOf('\n')
        if (split <= 0) return
        val timestamp = text.substring(0, split).trim().toLongOrNull() ?: return
        val raw = text.substring(split + 1)
        val parsed = runCatching { ArkModels.parse(raw) }.getOrNull() ?: return
        if (parsed.isEmpty()) return
        remote = parsed
        lastSuccessMs = timestamp
        lastAttemptMs = timestamp
    }

    private fun saveCache(timestamp: Long, raw: String) {
        runCatching {
            cacheFile.parentFile?.mkdirs()
            val temp = File(cacheFile.path + ".tmp")
            temp.writeText("$timestamp\n$raw")
            if (!temp.renameTo(cacheFile)) {
                cacheFile.writeText("$timestamp\n$raw")
                temp.delete()
            }
        }
    }

    private fun merge(remote: List<ModelInfo>, builtin: List<ModelInfo>): List<ModelInfo> {
        if (remote.isEmpty()) return builtin
        val remoteById = remote.associateBy { it.id }
        val merged = builtin.map { base -> remoteById[base.id]?.fillFrom(base) ?: base }
        val builtinIds = builtin.mapTo(HashSet()) { it.id }
        return merged + remote.filter { it.id !in builtinIds }
    }

    /** 远程缺的字段用内置值补，但远程明确给出的能力/状态优先。 */
    private fun ModelInfo.fillFrom(base: ModelInfo): ModelInfo {
        val mine = capabilities
        val fallback = base.capabilities
        return copy(
            displayName = displayName.ifBlank { base.displayName },
            capabilities = ModelCapabilities(
                contextWindow = mine.contextWindow ?: fallback.contextWindow,
                maxInputTokens = mine.maxInputTokens ?: fallback.maxInputTokens,
                maxOutputTokens = mine.maxOutputTokens ?: fallback.maxOutputTokens,
                inputModalities = if (mine.inputModalities == setOf(ModelModality.TEXT)) {
                    fallback.inputModalities
                } else {
                    mine.inputModalities
                },
                outputModalities = if (mine.outputModalities == setOf(ModelModality.TEXT)) {
                    fallback.outputModalities
                } else {
                    mine.outputModalities
                },
                thinking = mine.thinking || fallback.thinking,
                reasoningEfforts = mine.reasoningEfforts.ifEmpty { fallback.reasoningEfforts },
                defaultReasoningEffort = mine.defaultReasoningEffort ?: fallback.defaultReasoningEffort,
                jsonSchema = mine.jsonSchema || fallback.jsonSchema,
                functionCalling = mine.functionCalling || fallback.functionCalling,
                webSearch = mine.webSearch || fallback.webSearch,
                prefixCache = mine.prefixCache || fallback.prefixCache,
            ),
            source = ModelSource.REMOTE,
            note = note.ifBlank { base.note },
        )
    }
}
