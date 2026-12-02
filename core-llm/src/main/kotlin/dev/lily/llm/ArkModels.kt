package dev.lily.llm

import dev.lily.api.LlmException
import dev.lily.api.ModelCapabilities
import dev.lily.api.ModelInfo
import dev.lily.api.ModelLifecycle
import dev.lily.api.ModelModality
import dev.lily.api.ModelSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/**
 * 方舟模型目录：`GET /api/v3/models`。
 *
 * 接口在不同版本/兼容层下字段名并不统一，所以这里做宽容解析：
 * 能认出来的字段就用真实值，认不出来的留空，交给内置表兜底。
 * 解析失败不抛异常，返回空列表，调用方继续用内置表。
 */
object ArkModels {

    private val json = Json { ignoreUnknownKeys = true }

    /** 拉取并解析；网络/HTTP 失败抛 [LlmException]，由调用方静默回退。 */
    suspend fun fetch(
        baseUrl: String,
        apiKey: String,
        http: OkHttpClient,
        timeoutSeconds: Long = 15,
    ): List<ModelInfo> = parse(fetchRaw(baseUrl, apiKey, http, timeoutSeconds))

    /** 原始 JSON 交给调用方做磁盘缓存，下次启动直接解析，不用重新请求。 */
    suspend fun fetchRaw(
        baseUrl: String,
        apiKey: String,
        http: OkHttpClient,
        timeoutSeconds: Long = 15,
    ): String = withContext(Dispatchers.IO) {
        val url = baseUrl.trimEnd('/') + "/models"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "application/json")
            .get()
            .build()
        val client = http.newBuilder()
            .callTimeout(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw LlmException(
                        "读取模型目录失败（HTTP ${response.code}）：请检查 Key 是否有效、是否有模型列表权限。",
                        response.code,
                    )
                }
                body
            }
        } catch (e: IOException) {
            throw LlmException("读取模型目录失败：${e.message ?: "网络不可达"}", retryable = true, cause = e)
        }
    }

    /** 纯函数，便于单测。兼容 `data` / `Items` / `models` / `result` 几种包裹。 */
    fun parse(body: String): List<ModelInfo> {
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return emptyList()
        val items = ARRAY_WRAPPERS.mapNotNull { root.value(it) as? JsonArray }.firstOrNull() ?: return emptyList()
        return items.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val id = item.text("id") ?: item.text("name") ?: item.text("model_id") ?: return@mapNotNull null
            normalize(id, item)
        }
    }

    private val ARRAY_WRAPPERS = listOf("data", "items", "models", "result")

    private fun normalize(id: String, item: JsonObject): ModelInfo {
        val features = item.strings("features") + item.strings("capabilities_array") + item.strings("tags")
        val caps = item["capabilities"] as? JsonObject
        val tokenLimits = item["token_limits"] as? JsonObject

        fun capFlag(vararg names: String): Boolean =
            names.any { name -> item.bool(name) == true || caps?.bool(name) == true || features.any { it.contains(name) } }

        val inputModalities = modalities(
            item["input_modalities"] ?: item["input_modality"] ?: (item["modalities"] as? JsonObject)?.get("input"),
            fallbackVision = capFlag("image_input", "vision") || features.any { it.contains("image") },
        )
        val outputModalities = modalities(
            item["output_modalities"] ?: item["output_modality"] ?: (item["modalities"] as? JsonObject)?.get("output"),
            fallbackVision = false,
        )
        val efforts = item.strings("reasoning_efforts") + item.strings("thinking_efforts") +
            item.strings("reasoning_effort") + item.strings("thinking_effort_levels")
        val thinking = capFlag("thinking", "reasoning") || efforts.isNotEmpty() || caps?.bool("thinking") == true
        val lifecycle = lifecycle(item)
        val note = if (lifecycle == ModelLifecycle.UNKNOWN) "能力数据来自远程目录，状态未标注。" else ""

        return ModelInfo(
            id = id,
            displayName = item.text("display_name") ?: item.text("name") ?: id,
            capabilities = ModelCapabilities(
                contextWindow = item.int("context_window") ?: item.int("context_length")
                    ?: item.int("contextWindow") ?: item.int("max_context_tokens")
                    ?: ((tokenLimits ?: item)["context_window"] as? JsonPrimitive)?.intOrNull,
                maxInputTokens = item.int("max_input_tokens")
                    ?: ((tokenLimits ?: item)["max_input_tokens"] as? JsonPrimitive)?.intOrNull,
                maxOutputTokens = item.int("max_output_tokens") ?: item.int("max_completion_tokens")
                    ?: item.int("max_answer_tokens") ?: item.int("max_tokens"),
                inputModalities = inputModalities,
                outputModalities = outputModalities,
                thinking = thinking,
                reasoningEfforts = efforts,
                defaultReasoningEffort = item.text("default_reasoning_effort") ?: item.text("default_effort"),
                jsonSchema = capFlag("json_schema", "structured_output", "json_mode"),
                functionCalling = capFlag("function_calling", "tool_calling", "tools", "function_call"),
                webSearch = capFlag("web_search", "websearch", "search"),
                prefixCache = capFlag("prefix_cache", "prompt_cache", "context_cache", "cache"),
            ),
            lifecycle = lifecycle,
            source = ModelSource.REMOTE,
            note = note,
        )
    }

    private fun lifecycle(item: JsonObject): ModelLifecycle {
        if (item["retired_at"] != null || item["offline_at"] != null) return ModelLifecycle.RETIRED
        if (item["retiring_at"] != null || item["deprecated_at"] != null) return ModelLifecycle.RETIRING
        val raw = (item.text("lifecycle") ?: item.text("lifecycle_status") ?: item.text("status")
            ?: item.text("state")).orEmpty().lowercase()
        return when {
            raw.isEmpty() -> ModelLifecycle.UNKNOWN
            // 「即将下线」里也含「下线」，先判即将下线；"RETIRED" 要先于 "retir" 判断。
            raw.contains("即将") || raw.contains("to be offline") || raw.contains("sunset") ||
                raw.contains("deprecat") -> ModelLifecycle.RETIRING
            raw.contains("retired") || raw.contains("offline") || raw.contains("eol") || raw.contains("下线") ->
                ModelLifecycle.RETIRED
            raw.contains("retir") -> ModelLifecycle.RETIRING
            raw.contains("publish") || raw.contains("online") || raw.contains("active") ||
                raw.contains("available") || raw.contains("正常") -> ModelLifecycle.PUBLISHED
            else -> ModelLifecycle.UNKNOWN
        }
    }

    private fun modalities(element: JsonElement?, fallbackVision: Boolean): Set<ModelModality> {
        val result = mutableSetOf<ModelModality>()
        when (element) {
            is JsonArray -> element.forEach { item ->
                modalityOf(item.stringValue())?.let(result::add)
            }
            is JsonPrimitive -> element.contentOrNull.orEmpty().split(',', '|', '/', ' ')
                .mapNotNull(::modalityOf).forEach(result::add)
            is JsonObject -> element.forEach { (key, value) ->
                if (value.boolValue() == true) modalityOf(key)?.let(result::add)
            }
            else -> Unit
        }
        if (fallbackVision) result += ModelModality.IMAGE
        // 文本是所有对话模型的共同项；接口没写也补上，避免把模型误判成不能说话。
        result += ModelModality.TEXT
        return result
    }

    private fun modalityOf(raw: String?): ModelModality? = when (raw?.trim()?.lowercase()) {
        "text" -> ModelModality.TEXT
        "image", "vision", "image_url" -> ModelModality.IMAGE
        "audio", "speech", "voice" -> ModelModality.AUDIO
        "video" -> ModelModality.VIDEO
        else -> null
    }

    private fun JsonObject.value(key: String): JsonElement? =
        this[key] ?: entries.firstOrNull { it.key.equals(key, ignoreCase = true) }?.value

    private fun JsonObject.text(key: String): String? =
        (value(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.int(key: String): Int? = (value(key) as? JsonPrimitive)?.intOrNull

    private fun JsonObject.bool(key: String): Boolean? =
        (value(key) as? JsonPrimitive)?.booleanOrNull
            ?: ((value(key) as? JsonObject)?.value("supported") as? JsonPrimitive)?.booleanOrNull

    private fun JsonObject.strings(key: String): List<String> {
        val element = value(key) ?: return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { it.stringValue() }
            is JsonPrimitive -> element.contentOrNull.orEmpty().split(',', '|', '/', ' ')
                .map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    private fun JsonElement.stringValue(): String? = when (this) {
        is JsonPrimitive -> contentOrNull
        is JsonObject -> text("type") ?: text("name") ?: text("id")
        else -> null
    }

    private fun JsonElement.boolValue(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
}
