package dev.lily.llm

import dev.lily.api.ApiProtocol
import dev.lily.api.ImageDetail
import dev.lily.api.LlmVendorFamily
import dev.lily.api.ModelConfig
import dev.lily.api.ThinkingEffort

/**
 * 请求层的可选能力。
 *
 * 上层只说「要流式 / 要思考 / 要读小字 / 要缓存键」，这一层负责翻译成各家字段。
 */
enum class LlmFeature(val label: String) {
    STREAMING("流式输出"),
    THINKING("思考强度"),
    IMAGE_DETAIL("图片精细度"),
    PROMPT_CACHE_KEY("上下文缓存键"),
    PROMPT_CACHE("提示词前缀缓存"),
    MAX_COMPLETION_TOKENS("回答长度上限"),
}

/** 一项能力在某个厂商里的字段名与说明。不支持时 [field] 为空。 */
data class CapabilitySupport(
    val supported: Boolean,
    val field: String = "",
    val note: String = "",
)

/** 给界面看的单行状态：支持与否、对应字段、灰置时显示的原因。 */
data class FeatureState(
    val feature: LlmFeature,
    val label: String,
    val supported: Boolean,
    val field: String,
    val note: String,
)

/** 一个厂商方言声明支持的能力与字段名。 */
data class VendorProfile(
    val family: LlmVendorFamily,
    val displayName: String,
    private val features: Map<LlmFeature, CapabilitySupport>,
) {
    fun of(feature: LlmFeature): CapabilitySupport =
        features[feature] ?: CapabilitySupport(false, note = "这一家还没有声明这项能力。")
}

/**
 * 温度怎么发。
 *
 * - [Free]：用户填多少发多少；
 * - [Clamped]：夹到这个区间再发；
 * - [Fixed]：模型只接受固定值，界面上应灰置输入框；
 * - [Unsupported]：这个模型忽略温度，界面上应灰置并说明。
 */
sealed class TemperatureRule {
    data object Free : TemperatureRule()
    data class Clamped(val range: ClosedFloatingPointRange<Double>) : TemperatureRule()
    data class Fixed(val value: Double, val note: String) : TemperatureRule()
    data class Unsupported(val note: String) : TemperatureRule()
}

/**
 * 能力表 + 字段映射的唯一事实源。
 *
 * 客户端只消费这里的结果，不再写 `if (vendor == ARK)`；设置界面也用它
 * （[report]、[temperatureRule]）来灰置并说明，而不是自己猜。
 */
object LlmCapabilities {

    /** 显式声明的方言优先；没声明就按地址推断，旧调用点不用改。 */
    fun familyOf(config: ModelConfig): LlmVendorFamily {
        config.family?.let { return it }
        if (config.protocol == ApiProtocol.ANTHROPIC) return LlmVendorFamily.ANTHROPIC
        val host = runCatching { java.net.URI(config.baseUrl.trim()).host.orEmpty() }.getOrDefault("")
            .lowercase()
        return when {
            "volces.com" in host -> LlmVendorFamily.ARK
            "api.openai.com" in host -> LlmVendorFamily.OPENAI
            "anthropic.com" in host -> LlmVendorFamily.ANTHROPIC
            "deepseek.com" in host -> LlmVendorFamily.DEEPSEEK
            "googleapis.com" in host -> LlmVendorFamily.GEMINI
            else -> LlmVendorFamily.COMPATIBLE
        }
    }

    fun profile(family: LlmVendorFamily): VendorProfile = when (family) {
        LlmVendorFamily.ARK -> VendorProfile(
            family = family,
            displayName = "火山方舟",
            features = mapOf(
                LlmFeature.STREAMING to CapabilitySupport(true, "stream + stream_options.include_usage"),
                LlmFeature.THINKING to CapabilitySupport(
                    true,
                    "thinking.type",
                    "方舟只有开关（enabled/disabled），不区分思考档位。",
                ),
                LlmFeature.IMAGE_DETAIL to CapabilitySupport(
                    true,
                    "messages[].content[].image_url.image_pixel_limit",
                    "低精细度 max_pixels≈1M，高精细度≈4M。",
                ),
                LlmFeature.PROMPT_CACHE_KEY to CapabilitySupport(
                    true,
                    "prompt_cache_key",
                    "同一会话固定一个键，长人设/长记忆的前缀更容易命中缓存。",
                ),
                LlmFeature.MAX_COMPLETION_TOKENS to CapabilitySupport(true, "max_completion_tokens"),
            ),
        )

        LlmVendorFamily.OPENAI -> VendorProfile(
            family = family,
            displayName = "OpenAI",
            features = mapOf(
                LlmFeature.STREAMING to CapabilitySupport(true, "stream + stream_options.include_usage"),
                LlmFeature.THINKING to CapabilitySupport(
                    true,
                    "reasoning_effort",
                    "只有推理模型（o 系列 / gpt-5 起）支持；普通模型会灰置。",
                ),
                LlmFeature.IMAGE_DETAIL to CapabilitySupport(true, "messages[].content[].image_url.detail"),
                LlmFeature.PROMPT_CACHE_KEY to CapabilitySupport(true, "prompt_cache_key"),
                LlmFeature.MAX_COMPLETION_TOKENS to CapabilitySupport(true, "max_completion_tokens"),
            ),
        )

        LlmVendorFamily.ANTHROPIC -> VendorProfile(
            family = family,
            displayName = "Anthropic",
            features = mapOf(
                LlmFeature.STREAMING to CapabilitySupport(true, "SSE /messages"),
                LlmFeature.THINKING to CapabilitySupport(
                    true,
                    "thinking.budget_tokens",
                    "按预算控制思考；开启时温度固定为 1。",
                ),
                LlmFeature.IMAGE_DETAIL to CapabilitySupport(
                    false,
                    note = "Anthropic 会自动缩放图片，不支持逐图精细度。",
                ),
                LlmFeature.PROMPT_CACHE_KEY to CapabilitySupport(
                    false,
                    note = "Anthropic 在前缀上打断点，不用缓存键。",
                ),
                LlmFeature.PROMPT_CACHE to CapabilitySupport(
                    true,
                    "system[].cache_control",
                    "人设与工具定义放在稳定前缀，命中后按缓存价计费。",
                ),
                LlmFeature.MAX_COMPLETION_TOKENS to CapabilitySupport(false, "max_tokens"),
            ),
        )

        LlmVendorFamily.DEEPSEEK -> VendorProfile(
            family = family,
            displayName = "DeepSeek",
            features = mapOf(
                LlmFeature.STREAMING to CapabilitySupport(true, "stream + stream_options.include_usage"),
                LlmFeature.THINKING to CapabilitySupport(
                    false,
                    note = "DeepSeek 由模型自己决定是否思考，接口没有开关。",
                ),
                LlmFeature.IMAGE_DETAIL to CapabilitySupport(
                    false,
                    note = "DeepSeek 的图片精细度由模型决定。",
                ),
                LlmFeature.PROMPT_CACHE_KEY to CapabilitySupport(
                    false,
                    note = "DeepSeek 是自动前缀缓存，没有缓存键。",
                ),
                LlmFeature.MAX_COMPLETION_TOKENS to CapabilitySupport(false, "max_tokens"),
            ),
        )

        LlmVendorFamily.GEMINI -> VendorProfile(
            family = family,
            displayName = "Google Gemini",
            features = mapOf(
                LlmFeature.STREAMING to CapabilitySupport(true, "stream + stream_options.include_usage"),
                LlmFeature.THINKING to CapabilitySupport(
                    false,
                    note = "Gemini 兼容层的思考参数不统一，暂不下发。",
                ),
                LlmFeature.IMAGE_DETAIL to CapabilitySupport(
                    false,
                    note = "Gemini 兼容层不支持逐图精细度。",
                ),
                LlmFeature.PROMPT_CACHE_KEY to CapabilitySupport(
                    false,
                    note = "Gemini 是自动缓存，没有缓存键。",
                ),
                LlmFeature.MAX_COMPLETION_TOKENS to CapabilitySupport(false, "max_tokens"),
            ),
        )

        LlmVendorFamily.COMPATIBLE -> VendorProfile(
            family = family,
            displayName = "OpenAI 兼容端点",
            features = mapOf(
                LlmFeature.STREAMING to CapabilitySupport(
                    true,
                    "stream",
                    "只保证基础流式；端点若忽略 stream，会自动回退为整段返回。",
                ),
                LlmFeature.THINKING to CapabilitySupport(false, note = "该端点未声明思考参数。"),
                LlmFeature.IMAGE_DETAIL to CapabilitySupport(false, note = "该端点未声明图片精细度参数。"),
                LlmFeature.PROMPT_CACHE_KEY to CapabilitySupport(false, note = "该端点未声明缓存键。"),
                LlmFeature.MAX_COMPLETION_TOKENS to CapabilitySupport(false, "max_tokens"),
            ),
        )
    }

    /** 这项能力对当前模型是否真的可用（厂商 + 模型级规则）。 */
    fun supports(config: ModelConfig, feature: LlmFeature): Boolean = when (feature) {
        LlmFeature.STREAMING -> true
        LlmFeature.THINKING -> thinkingSupported(config)
        LlmFeature.IMAGE_DETAIL -> imageDetailSupported(config)
        LlmFeature.PROMPT_CACHE_KEY -> cacheKeySupported(config)
        LlmFeature.PROMPT_CACHE,
        LlmFeature.MAX_COMPLETION_TOKENS -> profile(familyOf(config)).of(feature).supported
    }

    fun fieldName(config: ModelConfig, feature: LlmFeature): String =
        profile(familyOf(config)).of(feature).field

    /** 设置界面直接遍历：支持就显示字段名，不支持就灰置并显示 [FeatureState.note]。 */
    fun report(config: ModelConfig): List<FeatureState> = LlmFeature.entries.map { feature ->
        val support = profile(familyOf(config)).of(feature)
        val supported = supports(config, feature)
        FeatureState(
            feature = feature,
            label = feature.label,
            supported = supported,
            field = support.field,
            note = if (supported) support.note else unsupportedNote(config, feature) ?: support.note,
        )
    }

    fun temperatureRule(config: ModelConfig): TemperatureRule = when (familyOf(config)) {
        LlmVendorFamily.OPENAI ->
            if (isOpenAiReasoningModel(config.model)) {
                TemperatureRule.Fixed(1.0, "推理模型只接受默认温度 1.0，调了也不会生效。")
            } else {
                TemperatureRule.Clamped(0.0..2.0)
            }
        LlmVendorFamily.ARK -> TemperatureRule.Clamped(0.0..1.0)
        LlmVendorFamily.ANTHROPIC -> TemperatureRule.Clamped(0.0..1.0)
        LlmVendorFamily.DEEPSEEK ->
            if (isDeepSeekReasoningModel(config.model)) {
                TemperatureRule.Unsupported("推理模型会忽略温度设置。")
            } else {
                TemperatureRule.Clamped(0.0..2.0)
            }
        LlmVendorFamily.GEMINI, LlmVendorFamily.COMPATIBLE -> TemperatureRule.Clamped(0.0..2.0)
    }

    /** 思考开启时用 `max_completion_tokens`，避免思维链把可显示的回答挤短。 */
    fun useMaxCompletionTokens(config: ModelConfig, thinking: ThinkingEffort?): Boolean {
        if (!supports(config, LlmFeature.MAX_COMPLETION_TOKENS)) return false
        return when (familyOf(config)) {
            LlmVendorFamily.ARK -> thinking != null && thinking != ThinkingEffort.OFF
            LlmVendorFamily.OPENAI -> isOpenAiReasoningModel(config.model)
            else -> false
        }
    }

    // ---------------------------------------------------------------- 字段取值

    fun arkThinkingType(effort: ThinkingEffort): String =
        if (effort == ThinkingEffort.OFF) "disabled" else "enabled"

    fun openAiReasoningEffort(effort: ThinkingEffort): String = when (effort) {
        ThinkingEffort.OFF -> "minimal"
        ThinkingEffort.LOW -> "low"
        ThinkingEffort.MEDIUM -> "medium"
        ThinkingEffort.HIGH -> "high"
    }

    fun anthropicThinkingBudget(effort: ThinkingEffort): Int = when (effort) {
        ThinkingEffort.OFF -> 0
        ThinkingEffort.LOW -> 2_048
        ThinkingEffort.MEDIUM -> 4_096
        ThinkingEffort.HIGH -> 8_192
    }

    /** 方舟 `image_pixel_limit` 的取值：低=看清大意，高=读小字。 */
    fun arkImagePixelLimit(detail: ImageDetail): Pair<Int, Int>? = when (detail) {
        ImageDetail.AUTO -> null
        ImageDetail.LOW -> 3_136 to 1_048_576
        ImageDetail.HIGH -> 3_136 to 4_014_080
    }

    // ---------------------------------------------------------------- 模型级判断

    /** 上下文窗口：优先用方舟接口返回的真实值；没有就返回 null，由调用方用保守默认值。 */
    fun contextWindow(config: ModelConfig): Int? = config.capabilities?.contextWindow

    fun thinkingSupported(config: ModelConfig): Boolean {
        // 目录里的真实能力优先；没查到再按厂商+模型名猜。
        config.capabilities?.let { return it.thinking }
        return when (familyOf(config)) {
            LlmVendorFamily.ARK -> isArkThinkingModel(config.model)
            LlmVendorFamily.OPENAI -> isOpenAiReasoningModel(config.model)
            LlmVendorFamily.ANTHROPIC -> true
            LlmVendorFamily.GEMINI, LlmVendorFamily.DEEPSEEK, LlmVendorFamily.COMPATIBLE -> false
        }
    }

    fun imageDetailSupported(config: ModelConfig): Boolean = when (familyOf(config)) {
        LlmVendorFamily.ARK, LlmVendorFamily.OPENAI -> true
        else -> false
    }

    fun cacheKeySupported(config: ModelConfig): Boolean {
        config.capabilities?.let { return it.prefixCache }
        return when (familyOf(config)) {
            LlmVendorFamily.ARK, LlmVendorFamily.OPENAI -> true
            else -> false
        }
    }

    private fun unsupportedNote(config: ModelConfig, feature: LlmFeature): String? =
        if (feature == LlmFeature.THINKING && familyOf(config) != LlmVendorFamily.COMPATIBLE) {
            "这个模型不支持思考开关。"
        } else {
            null
        }

    private fun isOpenAiReasoningModel(model: String): Boolean {
        val id = model.trim().lowercase()
        return Regex("^(o[1-9]|gpt-5|gpt-6)").containsMatchIn(id)
    }

    private fun isDeepSeekReasoningModel(model: String): Boolean {
        val id = model.trim().lowercase()
        return "reasoner" in id || "v4-pro" in id
    }

    /** 方舟上带思考的模型系列；翻译、角色等专用小模型不在此列。 */
    private fun isArkThinkingModel(model: String): Boolean {
        val id = model.trim().lowercase()
        return id.startsWith("doubao-seed-2") ||
            id.startsWith("doubao-seed-3") ||
            id.startsWith("doubao-seed-evolving") ||
            id.startsWith("glm-5") ||
            id.startsWith("kimi-k3") ||
            id.startsWith("deepseek-v4")
    }
}
