package dev.lily.api

/**
 * 一个模型真正能做什么。
 *
 * 远程目录（方舟 `GET /api/v3/models`）拿到的真实值优先；
 * 拿不到时留空，由内置表和厂商规则兜底，界面不要因为空值就禁用功能。
 */
data class ModelCapabilities(
    /** 上下文窗口（输入 + 输出的总上限），拿不到时为 null。 */
    val contextWindow: Int? = null,
    val maxInputTokens: Int? = null,
    val maxOutputTokens: Int? = null,
    val inputModalities: Set<ModelModality> = setOf(ModelModality.TEXT),
    val outputModalities: Set<ModelModality> = setOf(ModelModality.TEXT),
    /** 是否支持显式思考开关 / 档位。 */
    val thinking: Boolean = false,
    val reasoningEfforts: List<String> = emptyList(),
    val defaultReasoningEffort: String? = null,
    val jsonSchema: Boolean = false,
    val functionCalling: Boolean = false,
    val webSearch: Boolean = false,
    val prefixCache: Boolean = false,
) {
    /** 能看图才能当操作模型（它要读屏）。 */
    val vision: Boolean get() = ModelModality.IMAGE in inputModalities
}

enum class ModelModality { TEXT, IMAGE, AUDIO, VIDEO }

/** 生命周期：下线的模型要给用户一句可读提示，而不是等调用失败。 */
enum class ModelLifecycle { PUBLISHED, RETIRING, RETIRED, UNKNOWN }

enum class ModelSource { BUILTIN, REMOTE }

/** 目录里的一个模型。内置表与远程接口使用同一种结构。 */
data class ModelInfo(
    val id: String,
    val displayName: String = id,
    val capabilities: ModelCapabilities = ModelCapabilities(),
    val lifecycle: ModelLifecycle = ModelLifecycle.UNKNOWN,
    val source: ModelSource = ModelSource.BUILTIN,
    val note: String = "",
) {
    val retiring: Boolean get() = lifecycle == ModelLifecycle.RETIRING || lifecycle == ModelLifecycle.RETIRED
}

/**
 * 模型能力目录。
 *
 * 上层只问「这个模型能做什么」，不关心数据来自内置表还是远程接口；
 * 远程失败时目录必须继续可用（内置兜底），不能影响任何现有流程。
 */
interface ModelDirectory {
    fun models(): List<ModelInfo>
    fun find(id: String): ModelInfo?
    fun byModality(modality: ModelModality): List<ModelInfo> =
        models().filter { modality in it.capabilities.outputModalities }

    /** 下线的可读提示；模型正常时返回 null。 */
    fun retiringNotice(id: String): String? {
        val info = find(id) ?: return null
        return when (info.lifecycle) {
            ModelLifecycle.RETIRING -> "「${info.displayName}」即将下线，建议尽快换用仍在售的模型。"
            ModelLifecycle.RETIRED -> "「${info.displayName}」已下线，调用会失败，请换一个模型。"
            else -> null
        }
    }
}

/** 只含内置表的目录；远程目录拿不到时用它兜底。 */
class StaticModelDirectory(private val entries: List<ModelInfo>) : ModelDirectory {
    private val byId = entries.associateBy { it.id }
    override fun models(): List<ModelInfo> = entries
    override fun find(id: String): ModelInfo? = byId[id]
}
