package dev.lily.app.settings

/** 模型怎么接。 */
enum class ProvisioningMode {
    /**
     * 一体化：选一个服务方，一个 Key 打通它的全部模型。
     *
     * 适合那种「一个 Key 什么都有」的厂商——火山方舟就是典型：
     * 聊天、操作、发图、朗读、识别、通话都能用同一个账号。
     */
    UNIFIED,

    /**
     * 自定义：每一项各挑各的厂家。
     *
     * 比如语言模型用 A 家、语音用 B 家、通话用 C 家。
     */
    CUSTOM,
}

/**
 * 一体化接法下的那一个服务方。
 *
 * 填一个 Key，下面的模型都从这一家挑；能覆盖几项就覆盖几项——
 * 比如豆包语音只属于火山引擎，挑别家时语音就仍归自定义那边管。
 */
data class UnifiedProvider(
    /** 选的服务方。 */
    val vendor: ModelVendor = ModelVendor.ARK,
    /** 这家的 API Key（模型用；方舟的话是 `ark-` 开头那种）。 */
    val apiKey: String = "",
    /**
     * 语音用的 Key。
     *
     * 火山引擎的模型 Key（`ark-` 开头）**只对方舟内有效**，调不了豆包语音——
     * 语音要走火山引擎 IAM 控制台创建的账号级 Key。所以这里单独填一把，
     * 留空则不接管朗读与通话，你自己配好的那套照旧用。
     */
    val voiceApiKey: String = "",
    /** 朗读用哪一代豆包语音：默认 3.0（HTTP 流式）；失败不会自动换成 2.0。 */
    val ttsVendor: VoiceVendor = VoiceVendor.DOUBAO3,
    /** 聊天用哪个模型。 */
    val chatModel: String = ArkCatalog.DEFAULT_CHAT_MODEL,
    /** 操作模型用哪个模型：负责看屏幕、决定下一步动作。 */
    val operatorModel: String = ArkCatalog.DEFAULT_CHAT_MODEL,
    /** 后台任务模型：事实抽取、情绪判断、记忆整理；留空沿用聊天模型。 */
    val backgroundModel: String = "",
    /**
     * 发图用哪个模型；留空就按服务方自己的默认来。
     *
     * 这家没有生图接口时（大多数聚合平台都没有），发图仍归「发图」页自己那套，
     * 不能拿别家的模型名去发。
     */
    val imageModel: String = "",
    /** 朗读用哪个模型。 */
    val ttsModel: String = VoiceSettings.DOUBAO3_MODEL_ID,
    /** 语音识别用哪个模型。 */
    val asrModel: String = VoiceSettings.DOUBAO_ASR_RESOURCE_ID,
    /**
     * 火山引擎 Access Key ID。
     *
     * 只有它能让 App 调方舟的**管控面**接口：查官方价格、查官方用量。
     * 数据面（模型调用）仍然用上面的 API Key，两者是两套凭证。
     *
     * 注意主账号的 Access Key 权限很大，官方建议用 IAM 子账号。
     */
    val accessKeyId: String = "",
    /** 火山引擎 Secret Access Key。只在本机加密保存。 */
    val secretAccessKey: String = "",
) {
    /** 本机服务可以没有 Key；自定义厂商由聊天表单的完整连接配置判断。 */
    val enabled: Boolean get() = apiKey.isNotBlank() || vendor.keyOptional

    /** 填了语音 Key 才会接管朗读、识别与通话。 */
    val voiceEnabled: Boolean get() = voiceApiKey.isNotBlank()

    /** 能不能调管控面接口（查官方价格与用量）。只对方舟有意义。 */
    val hasAccount: Boolean get() = accessKeyId.isNotBlank() && secretAccessKey.isNotBlank()

    /** 这一家是不是火山方舟——只有它带豆包语音。 */
    val isVolcano: Boolean get() = vendor == ModelVendor.ARK

    /** 这一家是不是 DeepSeek——语音也用它自家的 TTS/ASR。 */
    val isDeepSeek: Boolean get() = vendor == ModelVendor.DEEPSEEK

    /** 语音是否走豆包：只有火山包这样；DeepSeek 包改成它自家语音。 */
    val usesDoubaoVoice: Boolean get() = isVolcano

    /** 语音是否走 DeepSeek 自家的非流式 TTS/ASR。 */
    val usesDeepSeekVoice: Boolean get() = isDeepSeek

    /**
     * 实际要发的聊天模型。
     *
     * 换服务方时旧厂商的模型名会留在表单里（比如 `doubao-*`）；
     * 它不属于这家就退回这家自己的默认，避免把别家的模型名发过去。
     */
    val effectiveChatModel: String
        get() = chatModel.trim().takeIf { vendor.ownsModel(it) } ?: vendor.defaultModel

    /** 后台任务实际要发的模型；没单独填或不属于这家时跟着聊天模型。 */
    val effectiveBackgroundModel: String
        get() = backgroundModel.trim().takeIf { vendor.ownsModel(it) } ?: effectiveChatModel

    /** 操作模型同上；DeepSeek 的操作模型必须是能看图的 flash。 */
    val effectiveOperatorModel: String
        get() = if (vendor == ModelVendor.DEEPSEEK) {
            vendor.modelsFor(ModelPurpose.OPERATOR).firstOrNull().orEmpty()
        } else {
            operatorModel.trim().takeIf { vendor.ownsModel(it) } ?: vendor.defaultModel
        }

    /** 聊天用的那套连接配置。 */
    fun chatSettings() = ModelSettings(
        baseUrl = vendor.baseUrl,
        model = effectiveChatModel,
        apiKey = apiKey,
        vendor = vendor,
        protocol = vendor.protocol,
    )

    /** 操作模型用的那套连接配置。 */
    fun operatorSettings() = ModelSettings(
        baseUrl = vendor.baseUrl,
        model = effectiveOperatorModel,
        apiKey = apiKey,
        vendor = vendor,
        protocol = vendor.protocol,
    )

    /**
     * 看着像方舟的 Key（`ark-` 开头）。
     *
     * 这种 Key 只能用于方舟的模型，**调不了豆包语音**——用户开了语音又填了
     * 这种 Key 时，设置页要提醒一句，否则会白等一场认证失败。
     */
    val looksLikeArkOnlyKey: Boolean get() = apiKey.trim().startsWith("ark-", ignoreCase = true)

    /** 这一家能不能生图。 */
    val supportsImage: Boolean get() = vendor.supportsImage

    /** 语音密钥填成了方舟密钥——那把钥匙调不了豆包语音。 */
    val voiceKeyLooksArkOnly: Boolean get() = voiceApiKey.trim().startsWith("ark-", ignoreCase = true)

    /**
     * 朗读这代语音自己的模型：存着的模型必须属于当前这一代，否则换回这一代的默认。
     *
     * 2.0 的模型同时是资源头（`seed-tts-2.0`），3.0 的模型是 `doubao-seed-tts-3.0`，
     * 两者不能串用。
     */
    val ttsModelForVendor: String
        get() = when (ttsVendor) {
            VoiceVendor.DOUBAO -> ttsModel.takeIf { it.startsWith("seed-tts-2") }
                ?: VoiceSettings.DOUBAO_RESOURCE_ID
            VoiceVendor.DOUBAO3 -> ttsModel.takeIf { it.startsWith("doubao-seed-tts-3") }
                ?: VoiceSettings.DOUBAO3_MODEL_ID
            else -> ttsModel.ifBlank { ttsVendor.ttsModels.firstOrNull().orEmpty() }
        }

    override fun toString() =
        "UnifiedProvider(vendor=$vendor, enabled=$enabled, chatModel=$chatModel, " +
            "operatorModel=$operatorModel, imageModel=$imageModel, ttsModel=$ttsModel, " +
            "asrModel=$asrModel, ttsVendor=$ttsVendor, " +
            "apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"}, " +
            "voiceApiKey=${if (voiceApiKey.isEmpty()) "<unset>" else "***"})"
}
