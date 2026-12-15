package dev.lily.api

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonObject

/** Which job a model is configured for. The chat model talks; the operator model reads screens. */
@Serializable
enum class ModelRole { CHAT, OPERATOR }

/**
 * 上层只表达「要多用力想」，具体字段由厂商适配层翻译。
 *
 * 方舟只有开关（enabled/disabled），OpenAI 系是 `reasoning_effort`，
 * Anthropic 是思考预算；DeepSeek 这类不提供开关的厂商不下发。
 */
enum class ThinkingEffort { OFF, LOW, MEDIUM, HIGH }

/**
 * 图片精细度：看清大意还是读小字。
 *
 * [AUTO] 不下发任何字段，沿用厂商默认；低精细度省 token，适合截图、随手拍。
 */
enum class ImageDetail { AUTO, LOW, HIGH }

/**
 * 厂商的接口方言。能力表按它决定下发哪些字段，而不是在每个调用点写厂商分支。
 *
 * [COMPATIBLE] 是「只保证 OpenAI 兼容的对话接口」的兜底：只下发最保守的字段。
 */
enum class LlmVendorFamily { ARK, OPENAI, ANTHROPIC, DEEPSEEK, GEMINI, COMPATIBLE }

/**
 * How a vendor speaks HTTP. [OPENAI] is the `/chat/completions` shape used by most vendors
 * (Volcano Ark, DeepSeek, Kimi, GLM, Bailian, MiniMax, SiliconFlow, OpenRouter, Gemini's
 * compatibility endpoint, …). [ANTHROPIC] is Anthropic's own `/messages` shape, which is not
 * OpenAI-compatible and therefore needs its own client.
 */
@Serializable
enum class ApiProtocol { OPENAI, ANTHROPIC }

/**
 * An OpenAI-compatible endpoint, e.g. Volcano Ark `https://ark.cn-beijing.volces.com/api/v3`,
 * Alibaba Bailian, OpenRouter, or a local vLLM/Ollama server; or an Anthropic `/messages`
 * endpoint when [protocol] is [ApiProtocol.ANTHROPIC].
 */
@Serializable
data class ModelConfig(
    val role: ModelRole,
    val baseUrl: String,
    val model: String,
    /** Never logged or written to traces. */
    val apiKey: String,
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    val timeoutSeconds: Long = 120,
    val extraHeaders: Map<String, String> = emptyMap(),
    val protocol: ApiProtocol = ApiProtocol.OPENAI,
    /**
     * 厂商方言；为空时由适配层按 [baseUrl] 推断。
     *
     * 默认空是为了不强迫旧调用点改：App 的设置会显式写，测试与三方构造可以留空。
     */
    val family: LlmVendorFamily? = null,
    /**
     * 目录里查到的真实能力；为空时按厂商规则猜测。
     *
     * 远程目录失败不影响请求：能力表会把空值当作「没查到」，继续用内置规则。
     * 只是运行时上下文，不参与序列化。
     */
    @Transient
    val capabilities: ModelCapabilities? = null,
) {
    override fun toString() = "ModelConfig(role=$role, baseUrl=$baseUrl, model=$model, protocol=$protocol, apiKey=***)"
}

@Serializable
enum class ChatRole { SYSTEM, USER, ASSISTANT, TOOL }

sealed class ContentPart {
    data class Text(val text: String) : ContentPart()
    data class ImagePng(val bytes: ByteArray) : ContentPart()
    /** 摄像头取到的静帧：体积比 PNG 小得多，适合按秒采样上传。 */
    data class ImageJpeg(val bytes: ByteArray) : ContentPart()
}

data class ChatMessage(
    val role: ChatRole,
    val parts: List<ContentPart>,
    /** Set on ASSISTANT messages that requested tools. */
    val toolCalls: List<ToolCall> = emptyList(),
    /** Set on TOOL messages: the id of the call this message answers. */
    val toolCallId: String? = null,
) {
    val text: String get() = parts.filterIsInstance<ContentPart.Text>().joinToString("") { it.text }

    companion object {
        fun system(text: String) = ChatMessage(ChatRole.SYSTEM, listOf(ContentPart.Text(text)))
        fun user(text: String) = ChatMessage(ChatRole.USER, listOf(ContentPart.Text(text)))
        fun assistant(text: String) = ChatMessage(ChatRole.ASSISTANT, listOf(ContentPart.Text(text)))
        fun tool(callId: String, text: String) = ChatMessage(ChatRole.TOOL, listOf(ContentPart.Text(text)), toolCallId = callId)
    }
}

/** A function the chat model may call. [parameters] is a JSON Schema object. */
data class ToolSpec(val name: String, val description: String, val parameters: JsonObject)

data class ToolCall(val id: String, val name: String, val argumentsJson: String)

data class ChatRequest(
    val messages: List<ChatMessage>,
    val tools: List<ToolSpec> = emptyList(),
    /** Ask for a JSON object reply (`response_format: json_object`) when the endpoint supports it. */
    val jsonMode: Boolean = false,
    /** 思考强度；null 表示不表达意图，沿用厂商默认。 */
    val thinking: ThinkingEffort? = null,
    /** 图片精细度；[ImageDetail.AUTO] 不下发。 */
    val imageDetail: ImageDetail = ImageDetail.AUTO,
    /** 同一会话固定的缓存路由键；不支持缓存键的厂商会忽略它。 */
    val cacheKey: String? = null,
    /**
     * 第一条 system 消息里「稳定前缀」的字符数（人设 / 技能 / 规则）。
     * 支持显式前缀缓存的厂商（Anthropic）在这里下缓存断点；其余厂商忽略。
     * 0 表示不声明边界。
     */
    val cachePrefixChars: Int = 0,
)

/** 流式输出的两种事件：增量文本，以及最终完整的响应（含 usage 与工具调用）。 */
sealed class ChatStreamEvent {
    data class Delta(val text: String) : ChatStreamEvent()
    data class Completed(val response: ChatResponse) : ChatStreamEvent()
}

data class Usage(
    val promptTokens: Int,
    val completionTokens: Int,
    /**
     * 输入里命中上下文缓存的 token 数。
     *
     * 缓存命中比普通输入便宜好几倍（方舟是 1/5），不算进来花费会高估一大截
     * ——实测真实账号的输入里七成以上是缓存命中。
     */
    val cachedPromptTokens: Int = 0,
    /** 推理模型花在思考上的 token；已包含在 completionTokens 里。 */
    val reasoningTokens: Int = 0,
)

data class ChatResponse(
    val text: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val finishReason: String? = null,
    val usage: Usage? = null,
)

class LlmException(
    message: String,
    val statusCode: Int? = null,
    val retryable: Boolean = false,
    cause: Throwable? = null,
    val providerCode: String? = null,
    /** 服务端原始 message（已脱敏、已限长），用于界面分开显示「服务端」与「建议」。 */
    val serverMessage: String? = null,
    /** 一句可操作的下一步；和 [message] 内容一致，便于界面单独排版。 */
    val advice: String? = null,
) :
    Exception(message, cause)

interface LlmClient {
    val config: ModelConfig

    /** @throws LlmException on transport or API errors, after the client's own retries. */
    suspend fun complete(request: ChatRequest): ChatResponse

    /**
     * 真流式：逐块吐出 [ChatStreamEvent.Delta]，最后吐一次 [ChatStreamEvent.Completed]。
     *
     * 默认实现退化为一次 [complete]（只发 Completed），这样不支持流式的实现
     * 和测试里的 fake 都不用改；支持流式的客户端覆写它。
     *
     * @throws LlmException 首块之前可按客户端策略重试；首块之后不应重试（会造成重复文本），
     * 只报错让界面保留已显示内容。
     */
    fun stream(request: ChatRequest): Flow<ChatStreamEvent> = flow {
        emit(ChatStreamEvent.Completed(complete(request)))
    }
}
