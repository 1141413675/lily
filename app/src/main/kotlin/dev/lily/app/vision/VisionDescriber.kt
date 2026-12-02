package dev.lily.app.vision

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ChatRole
import dev.lily.api.ContentPart
import dev.lily.api.ImageDetail
import dev.lily.api.LlmClient
import dev.lily.api.ModelConfig
import dev.lily.app.settings.ModelTuning
import dev.lily.llm.LlmClients
import dev.lily.app.text.TextPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 「给角色看」的视觉链路：一张压缩静帧 + 用户想问的话 → 一句角色自己口吻的描述。
 *
 * 独立于聊天/通话的 Agent 回合，不写记忆、不调工具；失败一律返回 null，
 * 调用方据此静默降级成文字回复，绝不抛异常卡住通话。
 */
class VisionDescriber(
    private val config: () -> ModelConfig?,
    private val clientFor: (ModelConfig) -> LlmClient = { LlmClients.default.create(it) },
    private val timeoutMs: Long = 20_000,
    /** 人设前缀，由界面层从当前设置里取；为空时只用通用说明。 */
    private val systemPrompt: () -> String = { "" },
) {
    /**
     * 看一张图并回一句。
     *
     * [detail] 默认只看大意：通话里的镜头、随手拍都以省 token 为先；
     * 需要读小字（菜单、聊天截图）时由界面传 [ImageDetail.HIGH]。
     * 不支持图片精细度的厂商会由能力表忽略这个意图，不会报错。
     */
    suspend fun describe(
        jpeg: ByteArray,
        question: String,
        previous: String? = null,
        detail: ImageDetail = ImageDetail.LOW,
    ): String? {
        val model = config() ?: return null
        val line = ask(model, sightInstructions(previous), question, jpeg, detail)
        return line
    }

    /**
     * 降级：图像没能送出去时，只用文字回一句。
     * 提示词里不写「图片没了」，避免角色把内部状态说给用户听。
     */
    suspend fun answerTextOnly(question: String): String? {
        val model = config() ?: return null
        return ask(model, textInstructions(), question, jpeg = null)
    }

    private suspend fun ask(
        model: ModelConfig,
        system: String,
        question: String,
        jpeg: ByteArray?,
        detail: ImageDetail = ImageDetail.LOW,
    ): String? = withContext(Dispatchers.IO) {
        val text = withTimeoutOrNull(timeoutMs) {
            runCatching {
                val parts = buildList {
                    add(ContentPart.Text(question.ifBlank { DEFAULT_QUESTION }))
                    if (jpeg != null) add(ContentPart.ImageJpeg(jpeg))
                }
                clientFor(
                    model.copy(
                        maxTokens = (model.maxTokens ?: MAX_TOKENS).coerceAtMost(MAX_TOKENS),
                        temperature = ModelTuning.VISION,
                    ),
                )
                    .complete(
                        ChatRequest(
                            messages = listOf(
                                ChatMessage(ChatRole.SYSTEM, listOf(ContentPart.Text(system))),
                                ChatMessage(ChatRole.USER, parts),
                            ),
                            imageDetail = detail,
                        ),
                    ).text
            }.getOrNull()
        } ?: return@withContext null
        clean(text)
    }

    private fun sightInstructions(previous: String?): String = buildString {
        append(base())
        append("\n\n## 现在\n你正透过手机摄像头看用户递过来的画面。")
        append("\n- 只说你真的看见的东西；看不清就直说没看清，不要猜画面以外的事。")
        append("\n- 用你自己的口吻，口语，两三句，不要写成说明文，不要提「图片」「摄像头」「模型」这些词。")
        if (!previous.isNullOrBlank()) {
            append("\n- 刚才你已经说过：「").append(previous.take(120)).append("」。")
            append("如果画面差不多，就补一个新的细节或换个说法，不要原样重复。")
        }
    }

    private fun textInstructions(): String = buildString {
        append(base())
        append("\n\n## 现在\n用户在跟你说话。你没有看到画面，只根据这句话回一句。")
        append("\n- 直接回应，不要提画面、图片、摄像头或任何内部状态。")
    }

    private fun base(): String = buildString {
        val persona = systemPrompt().trim()
        if (persona.isNotEmpty()) append(persona).append("\n\n")
        append(HEAD)
    }

    private fun clean(raw: String): String? {
        val text = TextPolicy.display(raw.trim()).take(MAX_CHARS).trim()
        return text.takeIf { it.isNotEmpty() && TextPolicy.readableDisplay(it) }
    }

    companion object {
        private const val MAX_TOKENS = 220
        private const val MAX_CHARS = 500
        const val DEFAULT_QUESTION = "看看这个，跟我说说你看到了什么。"

        val HEAD = """
            ## 你怎么说话
            你是用户正在通话/聊天的那个角色，不是助手。不用列点、不用总结、不用问「还需要我做什么」。
            说短句，像真的在旁边看到一样。
        """.trimIndent()
    }
}
