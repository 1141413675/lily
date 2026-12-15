package dev.lily.llm

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ChatResponse
import dev.lily.api.ChatRole
import dev.lily.api.ChatStreamEvent
import dev.lily.api.ContentPart
import dev.lily.api.LlmClient
import dev.lily.api.LlmException
import dev.lily.api.ModelConfig
import dev.lily.api.ThinkingEffort
import dev.lily.api.ToolCall
import dev.lily.api.Usage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.Base64
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * [LlmClient] for Anthropic's native `/messages` API (`x-api-key` + `anthropic-version`).
 *
 * Anthropic does not expose an OpenAI-compatible `/chat/completions`, so this client maps the
 * shared [ChatRequest] shape (system messages, images, tool calls, tool results) onto Anthropic's
 * content blocks. Retries 408/409/429/5xx and transport errors like [OpenAiCompatibleClient].
 * Error messages never contain the API key.
 */
class AnthropicClient(
    override val config: ModelConfig,
    http: OkHttpClient = LlmClients.sharedHttp,
    private val maxRetries: Int = 2,
    private val baseDelayMillis: Long = 500,
    /** Backoff sleep; replace in tests to avoid real waiting. */
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) : LlmClient {
    private val http = http.newBuilder()
        .callTimeout(config.timeoutSeconds, TimeUnit.SECONDS)
        .readTimeout(config.timeoutSeconds, TimeUnit.SECONDS)
        .build()
    private val url = config.baseUrl.trimEnd('/') + "/messages"

    /** 端点拒过 thinking 之后不再下发，避免每次请求都 400。 */
    @Volatile
    private var thinkingRejected = false

    /** 端点拒过 cache_control（多见于兼容代理）之后退回纯字符串 system。 */
    @Volatile
    private var cacheRejected = false

    override suspend fun complete(request: ChatRequest): ChatResponse {
        var attempt = 0
        while (true) {
            val result = try {
                send(buildBody(request))
            } catch (e: IOException) {
                if (attempt < maxRetries) {
                    sleep(backoff(attempt++, null))
                    continue
                }
                throw LlmException(redact("Request to $url failed: ${e.message ?: e.javaClass.simpleName}"), retryable = true, cause = e)
            }
            if (result.code in 200..299) return parseResponse(result.body)
            if (result.code == 400 && !thinkingRejected && result.body.contains("thinking") && request.thinking != null) {
                thinkingRejected = true
                continue
            }
            if (result.code == 400 && !cacheRejected && rejectsCacheControl(result.body)) {
                cacheRejected = true
                continue
            }
            val providerCode = providerCode(result.body)
            val retryable = isRetryable(result.code) && providerCode != "rate_limit_exceeded_billing"
            if (retryable && attempt < maxRetries) {
                sleep(backoff(attempt++, result.retryAfter))
                continue
            }
            throw LlmException(redact("HTTP ${result.code} from $url: ${errorDetail(result.body)}"), result.code, retryable,
                providerCode = providerCode)
        }
    }

    /**
     * 真流式：Anthropic 的 SSE 事件里 `content_block_delta` 是增量，
     * `message_delta` 带结束原因与输出用量。重试只在首块之前。
     */
    override fun stream(request: ChatRequest): Flow<ChatStreamEvent> = channelFlow {
        var attempt = 0
        while (true) {
            var firstDeltaSent = false
            val call = newCall(buildBody(request, stream = true))
            val job = currentCoroutineContext()[Job]
            job?.invokeOnCompletion { cause -> if (cause != null) call.cancel() }
            val response = try {
                withContext(Dispatchers.IO) { call.execute() }
            } catch (e: IOException) {
                if (!firstDeltaSent && attempt < maxRetries) {
                    sleep(backoff(attempt++, null))
                    continue
                }
                throw partialOrTransportError(e, firstDeltaSent)
            }
            response.use { r ->
                if (r.code !in 200..299) {
                    val body = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
                    if (r.code == 400 && !thinkingRejected && body.contains("thinking") && request.thinking != null) {
                        thinkingRejected = true
                        return@use
                    }
                    if (r.code == 400 && !cacheRejected && rejectsCacheControl(body)) {
                        cacheRejected = true
                        return@use
                    }
                    val providerCode = providerCode(body)
                    val retryable = isRetryable(r.code) && providerCode != "rate_limit_exceeded_billing"
                    if (retryable && attempt < maxRetries) {
                        sleep(backoff(attempt++, r.header("Retry-After")))
                        return@use
                    }
                    throw LlmException(redact("HTTP ${r.code} from $url: ${errorDetail(body)}"), r.code, retryable,
                        providerCode = providerCode)
                }
                val contentType = r.header("Content-Type").orEmpty().lowercase()
                if ("text/event-stream" !in contentType) {
                    val raw = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
                    send(ChatStreamEvent.Completed(parseResponse(raw)))
                    return@channelFlow
                }
                val source = r.body?.source() ?: throw LlmException(redact("Response from $url has no body"), 200)
                val acc = StreamAccumulator()
                try {
                    withContext(Dispatchers.IO) {
                        while (true) {
                            val line = source.readUtf8Line() ?: break
                            val delta = acc.consume(line) ?: continue
                            firstDeltaSent = true
                            send(ChatStreamEvent.Delta(delta))
                        }
                    }
                } catch (e: IOException) {
                    throw partialOrTransportError(e, firstDeltaSent)
                }
                if (!acc.isFinished()) {
                    throw partialOrTransportError(IOException("上游提前结束"), firstDeltaSent)
                }
                send(ChatStreamEvent.Completed(acc.response()))
                return@channelFlow
            }
        }
    }

    private fun partialOrTransportError(e: IOException, afterFirstChunk: Boolean): LlmException =
        if (afterFirstChunk) {
            LlmException(
                "输出到一半连接断了。已经显示的内容不会自动重来，可以手动重试这一轮。",
                retryable = false,
                cause = e,
            )
        } else {
            LlmException(redact("Request to $url failed: ${e.message ?: e.javaClass.simpleName}"), retryable = true, cause = e)
        }

    internal fun buildBody(request: ChatRequest, stream: Boolean = false): JsonObject = buildJsonObject {
        put("model", config.model)
        // Anthropic requires max_tokens. 2048 covers normal replies; callers can lower it.
        val budget = request.thinking
            ?.takeIf { it != ThinkingEffort.OFF && LlmCapabilities.supports(config, LlmFeature.THINKING) }
            ?.let(LlmCapabilities::anthropicThinkingBudget)
        val limit = config.maxTokens ?: DEFAULT_MAX_TOKENS
        // 思考预算算在输出里，上限必须比预算大，否则思考会把回答挤没。
        put("max_tokens", if (budget != null) maxOf(limit, budget + THINKING_HEADROOM) else limit)
        if (stream) put("stream", true)
        val system = request.messages
            .filter { it.role == ChatRole.SYSTEM }
            .joinToString("\n\n") { it.text }
            .trim()
        if (system.isNotEmpty()) {
            val prefixChars = request.cachePrefixChars.coerceIn(0, system.length)
            val prefix = system.take(prefixChars).trimEnd()
            if (prefix.isNotEmpty() && !cacheRejected && LlmCapabilities.supports(config, LlmFeature.PROMPT_CACHE)) {
                // 显式断点：缓存 tools + 人设/技能/规则这一整段，易变上下文放在断点之后。
                val rest = system.drop(prefixChars).trimStart()
                put("system", buildJsonArray {
                    addJsonObject {
                        put("type", "text")
                        put("text", prefix)
                        putJsonObject("cache_control") { put("type", "ephemeral") }
                    }
                    if (rest.isNotEmpty()) {
                        addJsonObject {
                            put("type", "text")
                            put("text", rest)
                        }
                    }
                })
            } else {
                put("system", system)
            }
        }
        putJsonArray("messages") {
            anthropicMessages(request.messages).forEach { (role, blocks) ->
                addJsonObject {
                    put("role", role)
                    put("content", JsonArray(blocks))
                }
            }
        }
        if (request.tools.isNotEmpty()) {
            putJsonArray("tools") {
                request.tools.forEach { tool ->
                    addJsonObject {
                        put("name", tool.name)
                        put("description", tool.description)
                        put("input_schema", tool.parameters)
                    }
                }
            }
        }
        if (budget != null) {
            putJsonObject("thinking") {
                put("type", "enabled")
                put("budget_tokens", budget)
            }
        } else {
            // 开启思考时温度必须是 1；这里按模型规则处理，避免服务端 400。
            temperature().let { if (it != null) put("temperature", it) }
        }
    }

    /** 温度走能力表：固定值照发、不支持就不发、超范围夹住。 */
    private fun temperature(): Double? {
        val requested = config.temperature ?: return null
        return when (val rule = LlmCapabilities.temperatureRule(config)) {
            is TemperatureRule.Free -> requested
            is TemperatureRule.Clamped -> requested.coerceIn(rule.range.start, rule.range.endInclusive)
            is TemperatureRule.Fixed -> rule.value
            is TemperatureRule.Unsupported -> null
        }
    }

    /** Converts chat messages to Anthropic messages, merging adjacent same-role turns. */
    private fun anthropicMessages(messages: List<ChatMessage>): List<Pair<String, List<JsonObject>>> {
        val merged = mutableListOf<Pair<String, MutableList<JsonObject>>>()
        for (message in messages) {
            if (message.role == ChatRole.SYSTEM) continue
            val role = if (message.role == ChatRole.ASSISTANT) "assistant" else "user"
            val blocks = blocksOf(message)
            if (blocks.isEmpty()) continue
            val last = merged.lastOrNull()
            if (last != null && last.first == role) last.second.addAll(blocks) else merged += role to blocks.toMutableList()
        }
        return merged
    }

    private fun blocksOf(message: ChatMessage): List<JsonObject> = when (message.role) {
        ChatRole.TOOL -> listOf(
            buildJsonObject {
                put("type", "tool_result")
                put("tool_use_id", message.toolCallId.orEmpty())
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "text")
                        put("text", message.text)
                    }
                }
            },
        )
        ChatRole.ASSISTANT -> buildList {
            if (message.text.isNotEmpty()) add(textBlock(message.text))
            message.toolCalls.forEach { call ->
                add(
                    buildJsonObject {
                        put("type", "tool_use")
                        put("id", call.id)
                        put("name", call.name)
                        put("input", arguments(call.argumentsJson))
                    },
                )
            }
        }
        else -> message.parts.mapNotNull { part ->
            when (part) {
                is ContentPart.Text -> textBlock(part.text)
                is ContentPart.ImagePng -> buildJsonObject {
                    put("type", "image")
                    putJsonObject("source") {
                        put("type", "base64")
                        put("media_type", "image/png")
                        put("data", Base64.getEncoder().encodeToString(part.bytes))
                    }
                }
                is ContentPart.ImageJpeg -> buildJsonObject {
                    put("type", "image")
                    putJsonObject("source") {
                        put("type", "base64")
                        put("media_type", "image/jpeg")
                        put("data", Base64.getEncoder().encodeToString(part.bytes))
                    }
                }
            }
        }
    }

    private fun textBlock(text: String): JsonObject = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    /** Anthropic expects `input` as a JSON object; an unparsable argument string becomes `{}`. */
    private fun arguments(raw: String): JsonObject = try {
        json.parseToJsonElement(raw) as? JsonObject ?: JsonObject(emptyMap())
    } catch (e: Exception) {
        JsonObject(emptyMap())
    }

    private fun parseResponse(body: String): ChatResponse {
        val root = try {
            json.parseToJsonElement(body) as JsonObject
        } catch (e: Exception) {
            throw LlmException(redact("Malformed response from $url: ${body.take(200)}"), 200, cause = e)
        }
        val blocks = root["content"] as? JsonArray ?: JsonArray(emptyList())
        val text = blocks.mapNotNull { element ->
            val block = element as? JsonObject ?: return@mapNotNull null
            if (block.string("type") == "text") block.string("text") else null
        }.joinToString("")
        val toolCalls = blocks.mapNotNull { element ->
            val block = element as? JsonObject ?: return@mapNotNull null
            if (block.string("type") != "tool_use") return@mapNotNull null
            ToolCall(
                id = block.string("id").orEmpty(),
                name = block.string("name").orEmpty(),
                argumentsJson = (block["input"] as? JsonObject)?.toString() ?: "{}",
            )
        }
        val usage = (root["usage"] as? JsonObject)?.let {
            Usage(
                promptTokens = it.int("input_tokens") ?: 0,
                completionTokens = it.int("output_tokens") ?: 0,
                // Anthropic 的缓存命中是单独一项
                cachedPromptTokens = it.int("cache_read_input_tokens") ?: 0,
            )
        }
        return ChatResponse(text, toolCalls, root.string("stop_reason"), usage)
    }

    private suspend fun send(body: JsonObject): HttpResult = withContext(Dispatchers.IO) {
        val call = newCall(body)
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { call.cancel() }
            try {
                val result = call.execute().use { response ->
                    HttpResult(response.code, response.body?.string().orEmpty(), response.header("Retry-After"))
                }
                cont.resume(result)
            } catch (e: IOException) {
                cont.resumeWithException(e)
            }
        }
    }

    private fun newCall(body: JsonObject): okhttp3.Call {
        val builder = Request.Builder()
            .url(url)
            .header("x-api-key", config.apiKey)
            .header("anthropic-version", ANTHROPIC_VERSION)
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMediaType))
        config.extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        return http.newCall(builder.build())
    }

    /** Anthropic SSE 累计器：增量文本直接返回，工具参数按块拼接。 */
    private inner class StreamAccumulator {
        private val text = StringBuilder()
        private val tools = TreeMap<Int, MutableToolCall>()
        private var stopReason: String? = null
        private var inputTokens = 0
        private var outputTokens = 0
        private var cachedTokens = 0
        private var sawStop = false

        fun isFinished(): Boolean = sawStop || stopReason != null

        fun consume(line: String): String? {
            if (!line.startsWith("data:")) return null
            val data = line.removePrefix("data:").trim()
            if (data.isEmpty() || data == "[DONE]") return null
            val root = runCatching { json.parseToJsonElement(data) as JsonObject }.getOrNull() ?: return null
            when (root.string("type")) {
                "message_stop" -> sawStop = true
                "message_start" -> {
                    val usage = (root["message"] as? JsonObject)?.get("usage") as? JsonObject
                    usage?.let {
                        inputTokens = it.int("input_tokens") ?: inputTokens
                        cachedTokens = it.int("cache_read_input_tokens") ?: cachedTokens
                        outputTokens = it.int("output_tokens") ?: outputTokens
                    }
                }
                "content_block_start" -> {
                    val index = root.int("index") ?: 0
                    val block = root["content_block"] as? JsonObject
                    if (block?.string("type") == "tool_use") {
                        val tool = tools.getOrPut(index) { MutableToolCall() }
                        tool.id = block.string("id").orEmpty()
                        tool.name = block.string("name").orEmpty()
                    }
                }
                "content_block_delta" -> {
                    val index = root.int("index") ?: 0
                    val delta = root["delta"] as? JsonObject ?: return null
                    when (delta.string("type")) {
                        "text_delta" -> {
                            val piece = delta.string("text").orEmpty()
                            if (piece.isEmpty()) return null
                            text.append(piece)
                            return piece
                        }
                        "input_json_delta" ->
                            tools.getOrPut(index) { MutableToolCall() }
                                .arguments.append(delta.string("partial_json").orEmpty())
                    }
                }
                "message_delta" -> {
                    (root["delta"] as? JsonObject)?.string("stop_reason")?.let { stopReason = it }
                    (root["usage"] as? JsonObject)?.int("output_tokens")?.let { outputTokens = it }
                }
            }
            return null
        }

        fun response(): ChatResponse = ChatResponse(
            text.toString(),
            tools.values.filter { it.name.isNotBlank() }
                .map { ToolCall(it.id, it.name, it.arguments.toString().ifBlank { "{}" }) },
            stopReason,
            Usage(inputTokens, outputTokens, cachedTokens),
        )

        private inner class MutableToolCall(
            var id: String = "",
            var name: String = "",
            val arguments: StringBuilder = StringBuilder(),
        )
    }

    private fun backoff(attempt: Int, retryAfter: String?): Long =
        retryAfter?.trim()?.toLongOrNull()?.takeIf { it >= 0 }?.let { it * 1000 }
            ?: (baseDelayMillis shl attempt.coerceAtMost(20))

    /** Extracts `error.message` when the body is Anthropic's error envelope. */
    private fun errorDetail(body: String): String {
        val message = runCatching {
            val error = (json.parseToJsonElement(body) as? JsonObject)?.get("error") as? JsonObject
            error?.string("message")
        }.getOrNull()
        return message?.takeIf { it.isNotBlank() } ?: body.take(300)
    }

    private fun providerCode(body: String): String? = runCatching {
        val error = (json.parseToJsonElement(body) as? JsonObject)?.get("error") as? JsonObject
        error?.string("type")
    }.getOrNull()

    private fun rejectsCacheControl(body: String): Boolean =
        body.contains("cache_control", ignoreCase = true) || body.contains("prompt caching", ignoreCase = true)

    private fun redact(text: String): String =
        if (config.apiKey.isBlank()) text else text.replace(config.apiKey, "***")

    private class HttpResult(val code: Int, val body: String, val retryAfter: String?)

    private companion object {
        const val ANTHROPIC_VERSION = "2023-06-01"
        const val DEFAULT_MAX_TOKENS = 2048

        /** 思考预算之外还要留出真正回答的空间。 */
        const val THINKING_HEADROOM = 512
        val json = Json { ignoreUnknownKeys = true }
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()

        fun isRetryable(code: Int) = code == 408 || code == 409 || code == 429 || code in 500..599
        fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    }
}
