package dev.lily.llm

import dev.lily.api.ApiErrors
import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ChatResponse
import dev.lily.api.ChatRole
import dev.lily.api.ChatStreamEvent
import dev.lily.api.ContentPart
import dev.lily.api.ImageDetail
import dev.lily.api.LlmClient
import dev.lily.api.LlmException
import dev.lily.api.LlmVendorFamily
import dev.lily.api.ModelConfig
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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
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
 * [LlmClient] for any OpenAI-compatible `/chat/completions` endpoint.
 *
 * Retries 408/409/429/5xx and transport errors up to [maxRetries] times with exponential backoff
 * starting at [baseDelayMillis] (or the server's `Retry-After` seconds). If the endpoint rejects
 * `response_format`, the request is retried once without it and JSON mode stays off for this client.
 * Error messages never contain the API key.
 */
class OpenAiCompatibleClient(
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
    private val url = config.baseUrl.trimEnd('/') + "/chat/completions"

    @Volatile
    private var jsonModeUnsupported = false

    /** 端点拒过的可选字段；之后不再下发，避免每次请求都 400。 */
    private val failedFeatures = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** 端点不接受 `stream_options` 时关掉，流式本身保留。 */
    @Volatile
    private var useStreamUsage = true

    /** 设置界面的「灰置 + 说明」直接用能力表；这里只是转发，方便调用方拿同一个实例。 */
    val capabilities: List<FeatureState> get() = LlmCapabilities.report(config)

    override suspend fun complete(request: ChatRequest): ChatResponse {
        var attempt = 0
        var jsonMode = request.jsonMode && !jsonModeUnsupported
        while (true) {
            val result = try {
                send(buildBody(request, jsonMode))
            } catch (e: IOException) {
                if (attempt < maxRetries) {
                    sleep(backoff(attempt++, null))
                    continue
                }
                throw LlmException(
                    redact("请求模型失败：${e.message ?: e.javaClass.simpleName}。请检查网络、代理与 Base URL 是否可达。"),
                    retryable = true,
                    cause = e,
                )
            }
            if (result.code in 200..299) return parseResponse(result.body)
            if (result.code == 400 && jsonMode && result.body.contains("response_format")) {
                jsonModeUnsupported = true
                jsonMode = false
                continue
            }
            if (result.code == 400) {
                val feature = optionalFeatureFor(result.body)
                if (feature != null && disable(feature)) continue
            }
            val providerCode = providerCode(result.body)
            // A configured spending/inference limit needs an account change, not backoff.
            val retryable = isRetryable(result.code) && providerCode != "SetLimitExceeded"
            val failure = ApiErrors.explain(result.code, result.body, "模型服务")
            if (retryable && attempt < maxRetries) {
                sleep(backoff(attempt++, result.retryAfter))
                continue
            }
            throw LlmException(
                redact(failure.message("模型请求失败")),
                result.code,
                retryable,
                providerCode = providerCode,
                serverMessage = failure.serverMessage?.let(::redact),
                advice = failure.advice,
            )
        }
    }

    /**
     * 真流式：逐块吐出增量，最后吐一次 Completed。
     *
     * 重试只发生在**首块之前**；一旦已经发出文本，再重试会把同一句话重复显示，
     * 所以之后只报错，由界面保留已输出内容并提示手动重试。
     */
    override fun stream(request: ChatRequest): Flow<ChatStreamEvent> = channelFlow {
        var attempt = 0
        var jsonMode = request.jsonMode && !jsonModeUnsupported
        while (true) {
            var firstDeltaSent = false
            val call = try {
                newCall(buildBody(request, jsonMode, stream = true))
            } catch (e: IllegalArgumentException) {
                throw LlmException(redact("请求模型失败：${e.message ?: "参数不合法"}"), cause = e)
            }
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
                    if (r.code == 400 && jsonMode && body.contains("response_format")) {
                        jsonModeUnsupported = true
                        jsonMode = false
                        return@use
                    }
                    if (r.code == 400 && body.contains("stream_options")) {
                        // 端点不接受流式用量字段：关掉再试，流式本身保留。
                        if (useStreamUsage) {
                            useStreamUsage = false
                            return@use
                        }
                    }
                    if (r.code == 400) {
                        optionalFeatureFor(body)?.let { feature ->
                            if (disable(feature)) return@use
                        }
                    }
                    val providerCode = providerCode(body)
                    val retryable = isRetryable(r.code) && providerCode != "SetLimitExceeded"
                    if (retryable && attempt < maxRetries) {
                        sleep(backoff(attempt++, r.header("Retry-After")))
                        return@use
                    }
                    val failure = ApiErrors.explain(r.code, body, "模型服务")
                    throw LlmException(
                        redact(failure.message("模型请求失败")),
                        r.code,
                        retryable,
                        providerCode = providerCode,
                        serverMessage = failure.serverMessage?.let(::redact),
                        advice = failure.advice,
                    )
                }
                val contentType = r.header("Content-Type").orEmpty().lowercase()
                if ("text/event-stream" !in contentType) {
                    // 端点忽略了 stream：按普通响应处理，首字延迟换不来，但至少不报错。
                    val raw = withContext(Dispatchers.IO) { r.body?.string().orEmpty() }
                    send(ChatStreamEvent.Completed(parseResponse(raw)))
                    return@channelFlow
                }
                val source = r.body?.source() ?: throw LlmException(
                    redact("Response from $url has no body"),
                    200,
                )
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
                    // 没收到 [DONE]/finish_reason 就断流：已经显示的半句话不能再重来。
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
                redact("输出到一半连接断了。已经显示的内容不会自动重来，可以手动重试这一轮。"),
                retryable = false,
                cause = e,
            )
        } else {
            LlmException(
                redact("请求模型失败：${e.message ?: e.javaClass.simpleName}。请检查网络、代理与 Base URL 是否可达。"),
                retryable = true,
                cause = e,
            )
        }

    internal fun buildBody(request: ChatRequest, jsonMode: Boolean, stream: Boolean = false): JsonObject =
        buildJsonObject {
            put("model", config.model)
            putJsonArray("messages") { request.messages.forEach { add(encodeMessage(it, request.imageDetail)) } }
            if (request.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    request.tools.forEach { tool ->
                        addJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", tool.name)
                                put("description", tool.description)
                                put("parameters", tool.parameters)
                            }
                        }
                    }
                }
            }
            if (jsonMode) putJsonObject("response_format") { put("type", "json_object") }
            if (stream && !failed(LlmFeature.STREAMING)) {
                put("stream", true)
                if (useStreamUsage && LlmCapabilities.supports(config, LlmFeature.STREAMING)) {
                    putJsonObject("stream_options") { put("include_usage", true) }
                }
            }
            // 思考强度：上层说意图，这里按厂商字段翻译；不支持就不下发。
            thinkingFields(request)?.let { put("thinking", it) }
            request.thinking?.takeIf { !failed(LlmFeature.THINKING) }?.let { effort ->
                if (LlmCapabilities.supports(config, LlmFeature.THINKING)) {
                    when (LlmCapabilities.familyOf(config)) {
                        LlmVendorFamily.ARK -> Unit // 上面已写成 thinking.type
                        LlmVendorFamily.OPENAI ->
                            put("reasoning_effort", LlmCapabilities.openAiReasoningEffort(effort))
                        else -> Unit
                    }
                }
            }
            // 缓存路由键：只对支持的厂商下发。
            if (!failed(LlmFeature.PROMPT_CACHE_KEY) && LlmCapabilities.supports(config, LlmFeature.PROMPT_CACHE_KEY)) {
                request.cacheKey?.takeIf { it.isNotBlank() }?.let { put("prompt_cache_key", it) }
            }
            // 回答长度：思考模型用 max_completion_tokens，避免思维链把回答挤短。
            config.maxTokens?.let { limit ->
                val completion = LlmCapabilities.useMaxCompletionTokens(config, request.thinking)
                put(if (completion && !failed(LlmFeature.MAX_COMPLETION_TOKENS)) "max_completion_tokens" else "max_tokens", limit)
            }
            effectiveTemperature()?.let { put("temperature", it) }
        }

    /** 方舟的思考是 `thinking: {type: ...}`；其他家要么用别的字段，要么不下发。 */
    private fun thinkingFields(request: ChatRequest): JsonObject? {
        val effort = request.thinking ?: return null
        if (failed(LlmFeature.THINKING) || !LlmCapabilities.supports(config, LlmFeature.THINKING)) return null
        return when (LlmCapabilities.familyOf(config)) {
            LlmVendorFamily.ARK ->
                buildJsonObject { put("type", LlmCapabilities.arkThinkingType(effort)) }
            else -> null
        }
    }

    /** 温度按模型规则处理：固定值照发、不支持就不发、超范围夹住。 */
    private fun effectiveTemperature(): Double? {
        val requested = config.temperature ?: return null
        return when (val rule = LlmCapabilities.temperatureRule(config)) {
            is TemperatureRule.Free -> requested
            is TemperatureRule.Clamped -> requested.coerceIn(rule.range.start, rule.range.endInclusive)
            is TemperatureRule.Fixed -> rule.value
            is TemperatureRule.Unsupported -> null
        }
    }

    /** 端点明确拒绝的字段：之后不再下发，避免每次请求都 400。 */
    private fun failed(feature: LlmFeature): Boolean = failedFeatures.contains(feature.name)

    private fun disable(feature: LlmFeature): Boolean {
        if (feature == LlmFeature.STREAMING) return false
        return failedFeatures.add(feature.name)
    }

    /** 400 的 body 里点名了哪个可选字段——用字段名反查能力。 */
    private fun optionalFeatureFor(body: String): LlmFeature? {
        val lower = body.lowercase()
        return OPTIONAL_FIELDS.firstOrNull { (feature, name) ->
            feature != LlmFeature.STREAMING && name in lower
        }?.first
    }

    private fun encodeMessage(message: ChatMessage, imageDetail: ImageDetail): JsonObject = buildJsonObject {
        put("role", message.role.name.lowercase())
        val hasImage = message.parts.any { it is ContentPart.ImagePng || it is ContentPart.ImageJpeg }
        when {
            hasImage -> putJsonArray("content") {
                message.parts.forEach { part ->
                    addJsonObject {
                        when (part) {
                            is ContentPart.Text -> {
                                put("type", "text")
                                put("text", part.text)
                            }
                            is ContentPart.ImagePng -> putImagePart("image/png", part.bytes, imageDetail)
                            is ContentPart.ImageJpeg -> putImagePart("image/jpeg", part.bytes, imageDetail)
                        }
                    }
                }
            }
            message.toolCalls.isNotEmpty() && message.text.isEmpty() -> put("content", JsonNull)
            else -> put("content", message.text)
        }
        if (message.role == ChatRole.ASSISTANT && message.toolCalls.isNotEmpty()) {
            putJsonArray("tool_calls") {
                message.toolCalls.forEach { call ->
                    addJsonObject {
                        put("id", call.id)
                        put("type", "function")
                        putJsonObject("function") {
                            put("name", call.name)
                            put("arguments", call.argumentsJson)
                        }
                    }
                }
            }
        }
        message.toolCallId?.let { put("tool_call_id", it) }
    }

    /** 图片精细度按厂商字段下发；不支持的厂商什么都不写。 */
    private fun kotlinx.serialization.json.JsonObjectBuilder.putImagePart(
        mediaType: String,
        bytes: ByteArray,
        detail: ImageDetail,
    ) {
        put("type", "image_url")
        putJsonObject("image_url") {
            put("url", "data:$mediaType;base64," + Base64.getEncoder().encodeToString(bytes))
            if (detail != ImageDetail.AUTO && !failed(LlmFeature.IMAGE_DETAIL) &&
                LlmCapabilities.supports(config, LlmFeature.IMAGE_DETAIL)
            ) {
                when (LlmCapabilities.familyOf(config)) {
                    LlmVendorFamily.ARK ->
                        LlmCapabilities.arkImagePixelLimit(detail)?.let { (min, max) ->
                            putJsonObject("image_pixel_limit") {
                                put("min_pixels", min)
                                put("max_pixels", max)
                            }
                        }
                    LlmVendorFamily.OPENAI ->
                        put("detail", if (detail == ImageDetail.LOW) "low" else "high")
                    else -> Unit
                }
            }
        }
    }

    private fun parseResponse(body: String): ChatResponse {
        val root = try {
            json.parseToJsonElement(body) as JsonObject
        } catch (e: Exception) {
            throw LlmException(redact("Malformed response from $url: ${body.take(200)}"), 200, cause = e)
        }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject
            ?: throw LlmException(redact("Response from $url has no choices: ${errorDetail(body)}"), 200)
        val message = choice["message"] as? JsonObject ?: JsonObject(emptyMap())
        val toolCalls = (message["tool_calls"] as? JsonArray).orEmpty().mapNotNull { element ->
            val call = element as? JsonObject ?: return@mapNotNull null
            val function = call["function"] as? JsonObject ?: return@mapNotNull null
            val args = when (val a = function["arguments"]) {
                null, is JsonNull -> "{}"
                is JsonPrimitive -> a.content
                else -> a.toString()
            }
            ToolCall(call.string("id").orEmpty(), function.string("name").orEmpty(), args)
        }
        val usage = (root["usage"] as? JsonObject)?.let(::usageOf)
        return ChatResponse(contentText(message["content"]), toolCalls, choice.string("finish_reason"), usage)
    }

    /** Runs the HTTP call on [Dispatchers.IO]; cancelling the coroutine cancels the OkHttp call. */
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

    /** 构造一次请求；流式路径自己管理连接与取消，所以单独抽出来。 */
    private fun newCall(body: JsonObject): okhttp3.Call {
        val builder = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(jsonMediaType))
        config.extraHeaders.forEach { (name, value) -> builder.header(name, value) }
        return http.newCall(builder.build())
    }

    /**
     * SSE 累计器：把逐块 JSON 拼成完整的 [ChatResponse]。
     *
     * 只做解析，不碰网络；首块判定在外面做，重试语义不散落在解析里。
     */
    private inner class StreamAccumulator {
        private val text = StringBuilder()
        private val toolCalls = TreeMap<Int, MutableToolCall>()
        private var finishReason: String? = null
        private var usage: Usage? = null
        private var sawDone = false

        /** 消费一行 SSE；返回本行的文本增量（没有文本返回 null）。 */
        fun consume(line: String): String? {
            if (!line.startsWith("data:")) return null
            val data = line.removePrefix("data:").trim()
            if (data == "[DONE]") {
                sawDone = true
                return null
            }
            val root = runCatching { json.parseToJsonElement(data) as JsonObject }.getOrNull() ?: return null
            (root["usage"] as? JsonObject)?.let { usage = usageOf(it) }
            val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
            choice.string("finish_reason")?.let { finishReason = it }
            val delta = choice["delta"] as? JsonObject ?: choice["message"] as? JsonObject ?: return null
            (delta["tool_calls"] as? JsonArray)?.forEach { element ->
                val call = element as? JsonObject ?: return@forEach
                val index = call.int("index") ?: toolCalls.size
                val target = toolCalls.getOrPut(index) { MutableToolCall() }
                call.string("id")?.let { if (it.isNotBlank()) target.id = it }
                (call["function"] as? JsonObject)?.let { function ->
                    function.string("name")?.let { if (it.isNotBlank()) target.name = it }
                    function.string("arguments")?.let { target.arguments.append(it) }
                }
            }
            // 有的端点（或回退路径）在 delta 里塞完整 content，不是增量；这里按「有值就拼」处理。
            val piece = contentText(delta["content"]).takeIf { it.isNotEmpty() } ?: return null
            text.append(piece)
            return piece
        }

        fun isFinished(): Boolean = sawDone || finishReason != null

        fun response(): ChatResponse = ChatResponse(
            text.toString(),
            toolCalls.values.filter { it.name.isNotBlank() }
                .map { ToolCall(it.id, it.name, it.arguments.toString().ifBlank { "{}" }) },
            finishReason,
            usage,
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

    private fun errorDetail(body: String): String {
        val message = runCatching {
            val root = json.parseToJsonElement(body) as JsonObject
            when (val error = root["error"]) {
                is JsonObject -> error.string("message")
                is JsonPrimitive -> error.contentOrNull
                else -> root.string("message")
            }
        }.getOrNull()
        return (message ?: body).take(500).ifBlank { "<empty body>" }
    }

    /** Only carry a short provider identifier into user-facing events, never a raw error body. */
    private fun providerCode(body: String): String? = runCatching {
        val root = json.parseToJsonElement(body) as JsonObject
        val error = root["error"] as? JsonObject
        (error?.string("code") ?: root.string("code"))?.takeIf {
            it.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")) &&
                (config.apiKey.isBlank() || !it.contains(config.apiKey))
        }
    }.getOrNull()

    private fun redact(text: String): String =
        if (config.apiKey.isBlank()) text else text.replace(config.apiKey, "***")

    private class HttpResult(val code: Int, val body: String, val retryAfter: String?)

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        val jsonMediaType = "application/json; charset=utf-8".toMediaType()

        /** 400 的 body 会点名被拒的字段；按字段反查能力，之后不再下发。 */
        val OPTIONAL_FIELDS = listOf(
            LlmFeature.THINKING to "thinking",
            LlmFeature.THINKING to "reasoning_effort",
            LlmFeature.IMAGE_DETAIL to "image_pixel_limit",
            LlmFeature.IMAGE_DETAIL to "detail",
            LlmFeature.PROMPT_CACHE_KEY to "prompt_cache_key",
            LlmFeature.MAX_COMPLETION_TOKENS to "max_completion_tokens",
        )

        fun isRetryable(code: Int) = code == 408 || code == 409 || code == 429 || code in 500..599
        fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
        fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull

        fun usageOf(root: JsonObject): Usage = Usage(
            promptTokens = root.int("prompt_tokens") ?: 0,
            completionTokens = root.int("completion_tokens") ?: 0,
            cachedPromptTokens = (root["prompt_tokens_details"] as? JsonObject)?.int("cached_tokens") ?: 0,
            reasoningTokens = (root["completion_tokens_details"] as? JsonObject)?.int("reasoning_tokens") ?: 0,
        )

        fun contentText(content: JsonElement?): String = when (content) {
            null, is JsonNull -> ""
            is JsonPrimitive -> content.content
            is JsonArray -> content.joinToString("") { part ->
                when (part) {
                    is JsonPrimitive -> part.content
                    is JsonObject -> if (part.string("type") in setOf(null, "text")) part.string("text").orEmpty() else ""
                    else -> ""
                }
            }
            is JsonObject -> content.string("text").orEmpty()
        }
    }
}
