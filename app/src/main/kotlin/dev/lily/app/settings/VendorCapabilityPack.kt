package dev.lily.app.settings

/**
 * 一体化厂商包覆盖的六项能力。
 *
 * 一次选服务方，整套跟着走：对话、看图、联网搜索、读链接、语音、生图各有一项，
 * 用户在设置里不用逐项配地址、密钥与模型。
 */
enum class VendorCapability(val displayName: String) {
    CHAT("对话"),
    VISION("看图"),
    WEB_SEARCH("联网搜索"),
    READ_URL("读链接"),
    VOICE("语音"),
    IMAGE("生图"),
}

/** 这一项由谁实现。 */
enum class CapabilitySource {
    /** 厂商自己的接口。 */
    NATIVE,

    /** 厂商没有原生接口，用通用抓取之类的兼容实现补上。 */
    COMPATIBLE,

    /** 不跟着这家换，继续用另一套（语音固定走豆包）。 */
    SHARED,

    /** 这家没有，也不补；设置页直接说「不接管」。 */
    NONE,
}

/** 客户端该怎么发这一项的请求。 */
enum class CapabilityTransport {
    /** OpenAI 兼容的 `/chat/completions`，看图也走这条。 */
    OPENAI_CHAT,

    /** Anthropic 原生 `/messages`。 */
    ANTHROPIC_MESSAGES,

    /** DeepSeek `POST /v1/tools/search`。 */
    DEEPSEEK_SEARCH,

    /** DeepSeek `POST /v1/tools/fetch`。 */
    DEEPSEEK_FETCH,

    /** 方舟 Chat API 的 `web_search_options`。 */
    ARK_WEB_SEARCH,

    /** 兼容实现：直接抓网页正文。 */
    HTTP_FETCH,

    /** DeepSeek 语音（朗读、识别，非流式）。 */
    DEEPSEEK_VOICE,

    /** 豆包语音（朗读、识别、实时通话）。 */
    DOUBAO_VOICE,

    /** OpenAI 风格的 `/images/generations`。 */
    IMAGE_GENERATION,

    NONE,
}

/**
 * 一项能力指向的实现。
 *
 * [model] 只在需要单独模型的项上填（比如看图固定用能看图的模型）；
 * 聊天与操作的真实模型仍以设置里选的那份为准。
 */
data class CapabilityBinding(
    val capability: VendorCapability,
    val source: CapabilitySource = CapabilitySource.NONE,
    val transport: CapabilityTransport = CapabilityTransport.NONE,
    val baseUrl: String = "",
    val model: String = "",
    /** 这项能力归谁，用于设置页显示与排查。 */
    val provider: String = "",
    /** 一句说明：为什么用兼容实现、还需要另填什么。 */
    val note: String = "",
) {
    val available: Boolean get() = source != CapabilitySource.NONE
}

/**
 * 一个厂商的整包：六项能力各指向一套实现。
 *
 * 切换服务方时换的就是这一整个包，不是逐项去改。
 */
data class VendorCapabilityPack(
    val vendor: ModelVendor,
    private val bindings: Map<VendorCapability, CapabilityBinding>,
) {
    fun of(capability: VendorCapability): CapabilityBinding =
        bindings[capability] ?: CapabilityBinding(capability)

    val capabilities: List<CapabilityBinding>
        get() = VendorCapability.entries.map(::of)

    companion object {
        /** DeepSeek 看图的模型：`deepseek-v4-pro` 不带图，能看图的是 flash。 */
        const val DEEPSEEK_VISION_MODEL = "deepseek-flash"

        /**
         * 某一家的整包。
         *
         * [chatModel] 是用户当前选的聊天模型；方舟的看图与联网搜索沿用同一个模型，
         * DeepSeek 的看图固定换成能看图的 flash。
         */
        fun of(vendor: ModelVendor, chatModel: String = ""): VendorCapabilityPack {
            val selected = chatModel.trim().takeIf { vendor.ownsModel(it) } ?: vendor.defaultModel
            return when (vendor) {
                ModelVendor.ARK -> volcano(selected)
                ModelVendor.DEEPSEEK -> deepSeek(selected)
                else -> generic(vendor, selected)
            }
        }

        /**
         * DeepSeek 全家桶。
         *
         * 四个接口都核对过官方文档（2026-12 抓取）：
         * - 对话/看图：`https://api.deepseek.com/chat/completions`
         * - 搜索：`POST https://api.deepseek.com/v1/tools/search`
         * - 读链接：`POST https://api.deepseek.com/v1/tools/fetch`
         *
         * DeepSeek 没有生图接口，生图这一项不接管；语音也换成它自家的 TTS/ASR。
         */
        private fun deepSeek(chatModel: String) = VendorCapabilityPack(
            ModelVendor.DEEPSEEK,
            mapOf(
                VendorCapability.CHAT to CapabilityBinding(
                    capability = VendorCapability.CHAT,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.OPENAI_CHAT,
                    baseUrl = ModelVendor.DEEPSEEK.baseUrl,
                    model = chatModel,
                    provider = "DeepSeek",
                ),
                VendorCapability.VISION to CapabilityBinding(
                    capability = VendorCapability.VISION,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.OPENAI_CHAT,
                    baseUrl = ModelVendor.DEEPSEEK.baseUrl,
                    model = DEEPSEEK_VISION_MODEL,
                    provider = "DeepSeek",
                ),
                VendorCapability.WEB_SEARCH to CapabilityBinding(
                    capability = VendorCapability.WEB_SEARCH,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.DEEPSEEK_SEARCH,
                    baseUrl = ModelVendor.DEEPSEEK.baseUrl,
                    provider = "DeepSeek",
                ),
                VendorCapability.READ_URL to CapabilityBinding(
                    capability = VendorCapability.READ_URL,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.DEEPSEEK_FETCH,
                    baseUrl = ModelVendor.DEEPSEEK.baseUrl,
                    provider = "DeepSeek",
                ),
                VendorCapability.VOICE to CapabilityBinding(
                    capability = VendorCapability.VOICE,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.DEEPSEEK_VOICE,
                    baseUrl = ModelVendor.DEEPSEEK.baseUrl,
                    provider = "DeepSeek",
                    note = "朗读与识别也用 DeepSeek；音色在人设页选，失败时回退豆包。",
                ),
                VendorCapability.IMAGE to CapabilityBinding(
                    capability = VendorCapability.IMAGE,
                    // DeepSeek 本身没有生图接口，但允许单独指定一家；
                    // 默认火山 Seedream，设置页那三项填了别的就按填的走。
                    source = CapabilitySource.COMPATIBLE,
                    transport = CapabilityTransport.IMAGE_GENERATION,
                    baseUrl = ModelVendor.ARK.baseUrl,
                    model = ImageSettings.DEFAULT_MODEL,
                    provider = "单独指定（默认火山 Seedream）",
                    note = "地址、模型、Key 可在下面单独填；留空默认火山 Seedream。",
                ),
            ),
        )

        /**
         * 火山引擎包：复用现有的方舟对话、豆包语音、Seedream 生图。
         *
         * 搜索走方舟 Chat API 的 `web_search_options`；单页解析没有原生 REST，
         * 用通用抓取补上（兼容实现）。
         */
        private fun volcano(chatModel: String) = VendorCapabilityPack(
            ModelVendor.ARK,
            mapOf(
                VendorCapability.CHAT to CapabilityBinding(
                    capability = VendorCapability.CHAT,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.OPENAI_CHAT,
                    baseUrl = ModelVendor.ARK.baseUrl,
                    model = chatModel,
                    provider = "火山方舟",
                ),
                VendorCapability.VISION to CapabilityBinding(
                    capability = VendorCapability.VISION,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.OPENAI_CHAT,
                    baseUrl = ModelVendor.ARK.baseUrl,
                    model = chatModel,
                    provider = "火山方舟",
                ),
                VendorCapability.WEB_SEARCH to CapabilityBinding(
                    capability = VendorCapability.WEB_SEARCH,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.ARK_WEB_SEARCH,
                    baseUrl = ModelVendor.ARK.baseUrl,
                    // 联网插件要能调用工具的模型；聊天选的不是豆包时退回默认豆包。
                    model = chatModel.takeIf { it.startsWith("doubao", ignoreCase = true) }
                        ?: ArkCatalog.DEFAULT_CHAT_MODEL,
                    provider = "火山方舟",
                ),
                VendorCapability.READ_URL to CapabilityBinding(
                    capability = VendorCapability.READ_URL,
                    source = CapabilitySource.COMPATIBLE,
                    transport = CapabilityTransport.HTTP_FETCH,
                    provider = "通用抓取",
                    note = "方舟没有单页解析的 REST 接口，这里直接抓网页正文。",
                ),
                VendorCapability.VOICE to CapabilityBinding(
                    capability = VendorCapability.VOICE,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.DOUBAO_VOICE,
                    baseUrl = VoiceSettings.DOUBAO3_BASE_URL,
                    provider = "豆包语音",
                    note = "语音默认走豆包 3.0（失败自动回落 2.0）；方舟的 ark- 密钥调不了，需要另填语音密钥。",
                ),
                VendorCapability.IMAGE to CapabilityBinding(
                    capability = VendorCapability.IMAGE,
                    source = CapabilitySource.NATIVE,
                    transport = CapabilityTransport.IMAGE_GENERATION,
                    baseUrl = ModelVendor.ARK.baseUrl,
                    model = ModelVendor.ARK.imageModels.firstOrNull().orEmpty(),
                    provider = "Seedream",
                ),
            ),
        )

        /** 其余厂商：对话与看图照旧，联网与生图按它自己的能力来。 */
        private fun generic(vendor: ModelVendor, chatModel: String) = VendorCapabilityPack(
            vendor,
            buildMap {
                val protocol = if (vendor.protocol == dev.lily.api.ApiProtocol.ANTHROPIC) {
                    CapabilityTransport.ANTHROPIC_MESSAGES
                } else {
                    CapabilityTransport.OPENAI_CHAT
                }
                put(
                    VendorCapability.CHAT,
                    CapabilityBinding(
                        capability = VendorCapability.CHAT,
                        source = CapabilitySource.NATIVE,
                        transport = protocol,
                        baseUrl = vendor.baseUrl,
                        model = chatModel,
                        provider = vendor.displayName,
                    ),
                )
                put(
                    VendorCapability.VISION,
                    CapabilityBinding(
                        capability = VendorCapability.VISION,
                        source = CapabilitySource.NATIVE,
                        transport = protocol,
                        baseUrl = vendor.baseUrl,
                        model = chatModel,
                        provider = vendor.displayName,
                    ),
                )
                put(
                    VendorCapability.WEB_SEARCH,
                    CapabilityBinding(
                        capability = VendorCapability.WEB_SEARCH,
                        source = CapabilitySource.NONE,
                        note = "这一家还没接入联网搜索；需要时请在自定义里单配。",
                    ),
                )
                put(
                    VendorCapability.READ_URL,
                    CapabilityBinding(
                        capability = VendorCapability.READ_URL,
                        source = CapabilitySource.NONE,
                        note = "这一家还没接入读链接。",
                    ),
                )
                put(
                    VendorCapability.VOICE,
                    CapabilityBinding(
                        capability = VendorCapability.VOICE,
                        source = CapabilitySource.SHARED,
                        transport = CapabilityTransport.DOUBAO_VOICE,
                        provider = "按「语音朗读」设置",
                        note = "语音不跟着聊天厂商换。",
                    ),
                )
                put(
                    VendorCapability.IMAGE,
                    if (vendor.supportsImage) {
                        CapabilityBinding(
                            capability = VendorCapability.IMAGE,
                            source = CapabilitySource.NATIVE,
                            transport = CapabilityTransport.IMAGE_GENERATION,
                            baseUrl = vendor.baseUrl,
                            model = vendor.imageModels.firstOrNull().orEmpty(),
                            provider = vendor.displayName,
                        )
                    } else {
                        CapabilityBinding(
                            capability = VendorCapability.IMAGE,
                            source = CapabilitySource.NONE,
                            note = "这一家没有生图接口，发图仍用「发图」页的设置。",
                        )
                    },
                )
            },
        )
    }
}
