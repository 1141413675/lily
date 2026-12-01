package dev.lily.app.settings

import dev.lily.api.AgentConfig
import dev.lily.api.ApiProtocol
import dev.lily.api.ModelConfig
import dev.lily.api.ModelRole
import kotlinx.serialization.Serializable
import java.net.URI

/** One OpenAI-compatible endpoint as typed into Settings. [toString] never shows [apiKey]. */
data class ModelSettings(
    val baseUrl: String = ModelSettings.DEFAULT_BASE_URL,
    val model: String = "",
    val apiKey: String = "",
    val temperature: Double? = null,
    /** 选中的厂商预设；决定默认地址、常用模型与走哪套协议。 */
    val vendor: ModelVendor = ModelVendor.ARK,
    /** 实际协议；预设厂商固定，自定义时可声明 OpenAI 兼容或 Anthropic 原生。 */
    val protocol: ApiProtocol = ApiProtocol.OPENAI,
) {
    /** 本机服务（Ollama、LM Studio）没有厂商 Key，地址与模型填好就算配置好了。 */
    val configured: Boolean
        get() = baseUrl.isNotBlank() && model.isNotBlank() && (apiKey.isNotBlank() || vendor.keyOptional)


    fun toModelConfig(role: ModelRole) = ModelConfig(
        role = role,
        baseUrl = baseUrl.trim(),
        model = model.trim(),
        apiKey = apiKey.trim(),
        // Anthropic 只接受 0–1；旧版本存下的越界值在发出前夹住，避免服务端 400。
        temperature = temperature?.coerceIn(0.0, protocol.maxTemperature),
        protocol = protocol,
    )

    override fun toString() =
        "ModelSettings(vendor=$vendor, protocol=$protocol, baseUrl=$baseUrl, model=$model, " +
            "apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"}, temperature=$temperature)"

    companion object {
        /** Volcano Ark. */
        const val DEFAULT_BASE_URL = "https://ark.cn-beijing.volces.com/api/v3"
    }
}

/** The separate OpenAI-compatible endpoint for semantic memory search. */
data class MemoryEmbeddingSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
    val apiKey: String = "",
    /** 向量化用哪一家；选了就把地址与常用模型预填好。 */
    val vendor: ModelVendor = ModelVendor.CUSTOM,
) {
    /** 选厂商时的预设：地址与常用模型；Key 留空。 */
    fun preset(vendor: ModelVendor) = copy(
        baseUrl = vendor.embeddingBaseUrl,
        model = vendor.embeddingModels.firstOrNull().orEmpty(),
        vendor = vendor,
    )

    val requestUrl: String?
        get() {
            val base = baseUrl.trim().trimEnd('/')
            if (base.isEmpty() || base.length > MAX_BASE_URL) return null
            val uri = runCatching { URI(base) }.getOrNull() ?: return null
            val host = uri.host?.removeSurrounding("[", "]")?.lowercase() ?: return null
            val protocol = uri.scheme?.lowercase() ?: return null
            if (protocol != "https" && !(protocol == "http" && host in LOOPBACK_HOSTS)) return null
            if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null) return null
            if (uri.port != -1 && uri.port !in 1..65535) return null
            if (uri.rawPath.trimEnd('/').endsWith("/embeddings", ignoreCase = true)) return null
            return "${uri.toASCIIString()}/embeddings"
        }

    val modelValid: Boolean get() = model.isNotBlank() && model.length <= MAX_MODEL && model.none(Char::isISOControl)
    val keyValid: Boolean get() = apiKey.length <= MAX_API_KEY && apiKey.all { it in '!'..'~' }
    val configured: Boolean get() = requestUrl != null && modelValid && keyValid
    val active: Boolean get() = enabled && configured

    internal fun normalized(): MemoryEmbeddingSettings = copy(
        baseUrl = baseUrl.trim().trimEnd('/'),
        model = model.trim(),
        apiKey = apiKey.trim(),
    )

    // Form values can contain secrets pasted into the wrong field before validation.
    override fun toString(): String = "MemoryEmbeddingSettings(enabled=$enabled, configured=$configured)"

    companion object {
        const val MAX_BASE_URL = 2048
        const val MAX_MODEL = 256
        const val MAX_API_KEY = 4096
        private val LOOPBACK_HOSTS = setOf("127.0.0.1", "localhost", "::1")
    }
}

/**
 * 一个语音接口的设置。
 *
 * [vendor] 决定协议：
 * - OpenAI 兼容（硅基、OpenAI、Groq）：`POST {baseUrl}/audio/speech` 与 `/audio/transcriptions`；
 * - 豆包：WebSocket 双向流，鉴权用 [apiKey]（`X-Api-Key`）与 [resourceId]（`X-Api-Resource-Id`）；
 * - MiniMax：JSON 请求，`data.audio` 是 hex 编码；
 * - ElevenLabs：`xi-api-key` 头，音色 id 放在 URL 路径里。
 *
 * [voice] 是音色 id；各家不一样，豆包 2.0 是 `*_uranus_bigtts`。
 */
data class VoiceSettings(
    val baseUrl: String = DEFAULT_BASE_URL,
    val model: String = "",
    val apiKey: String = "",
    val voice: String = "",
    /**
     * 朗读语速；各家都有对应参数。默认 1.1 比原速略快，更接近日常说话的节奏；
     * 设置页的滑杆直接改这个值，逐句合成时每句都用同一个语速。
     */
    val speed: Float = 1.1f,
    /** 这一份配置属于哪家。 */
    val vendor: VoiceVendor = VoiceVendor.SILICONFLOW,
    /** 豆包才需要：模型版本，2.0 固定 `seed-tts-2.0`，放在 `X-Api-Resource-Id` 头里。 */
    val resourceId: String = "",
    /** MiniMax 部分账号要按组授权，缺了会 401；有就填。 */
    val groupId: String = "",
) {
    val configured: Boolean
        get() = when (vendor) {
            VoiceVendor.DOUBAO -> baseUrl.isNotBlank() && apiKey.isNotBlank() &&
                resourceId.isNotBlank()
            else -> baseUrl.isNotBlank() && model.isNotBlank() && apiKey.isNotBlank()
        }

    override fun toString() =
        "VoiceSettings(vendor=$vendor, baseUrl=$baseUrl, model=$model, " +
            "apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"}, voice=$voice, " +
            "speed=$speed, groupId=$groupId)"

    companion object {
        /** SiliconFlow: both audio endpoints are OpenAI-compatible. */
        const val DEFAULT_BASE_URL = "https://api.siliconflow.cn/v1"
        const val DEFAULT_ASR_MODEL = "FunAudioLLM/SenseVoiceSmall"
        const val DEFAULT_TTS_MODEL = "FunAudioLLM/CosyVoice2-0.5B"
        /** 不在安装时写入具体音色：留空，实际音色由性别决定（见 Voices.effective）。 */
        const val DEFAULT_TTS_VOICE = ""

        /** 豆包语音合成 2.0：WebSocket 双向流式（不是方舟 Ark，也不是 v1 的 api/v1/tts）。 */
        const val DOUBAO_BASE_URL = "wss://openspeech.bytedance.com/api/v3/tts/bidirection"
        const val DOUBAO_RESOURCE_ID = "seed-tts-2.0"

        /** 豆包流式语音识别 2.0（大模型双向流式），地址固定，不用旧 v2 的 AppID/Cluster。 */
        const val DOUBAO_ASR_BASE_URL = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async"
        // 豆包流式语音识别模型 1.0 · 小时版（2.0 是旧的一代，授权是分开的）。
        const val DOUBAO_ASR_RESOURCE_ID = "volc.bigasr.sauc.duration"

        /**
         * 豆包实时语音模型 3.0（Seeduplex）全双工端点。
         *
         * 豆包语音的接口都在 `openspeech.bytedance.com` 下，鉴权用 `X-Api-Key`，
         * 与豆包 TTS/ASR 是同一个 Key，不需要另外申请。
         *
         * 注意：这个 Key 不能用方舟控制台创建的 `ark-` Key——方舟的 Key 只管方舟内
         * 的模型与服务。要一把 Key 通吃，得用火山引擎 IAM 控制台创建的 Key，
         * 并给它绑上豆包语音的权限策略。
         */
        const val DEFAULT_REALTIME_BASE_URL = "wss://openspeech.bytedance.com/api/v3/duplex/realtime/dialogue"

        /** 全双工版本的模型固定值，由服务端按 `session.model` 判定，不随设置变化。 */
        const val DEFAULT_REALTIME_MODEL = "1.2.6.1"

        /** 兜底音色：官方 S2S 音色列表里的 Vivi 2.0。 */
        const val DEFAULT_REALTIME_VOICE = "zh_female_vv_uranus_bigtts"
    }
}

/**
 * 朗读设置：挑一家，每家一份配置都留在本机。
 *
 * 切换只改 [vendor]，各家的地址、Key、音色都还在，切回去不用重填。
 */
data class TtsSettings(
    val vendor: VoiceVendor = VoiceVendor.SILICONFLOW,
    /** 每家一份配置；没存过的用 [VoiceVendor.ttsPreset] 补。 */
    val byVendor: Map<VoiceVendor, VoiceSettings> = emptyMap(),
) {
    /** 某家的配置。 */
    fun configOf(vendor: VoiceVendor): VoiceSettings =
        byVendor[vendor] ?: vendor.ttsPreset()

    /** 当前这一家的原始配置。 */
    val active: VoiceSettings get() = configOf(vendor)

    val configured: Boolean get() = active.configured

    val speed: Float get() = active.speed

    /** 改语速：所有已存的配置一起改，当前这家即使没存过也要跟上。 */
    fun withSpeed(value: Float): TtsSettings {
        val updated = byVendor.mapValues { (_, c) -> c.copy(speed = value) }.toMutableMap()
        updated[vendor] = configOf(vendor).copy(speed = value)
        return copy(byVendor = updated)
    }

    /**
     * 发请求用的配置：只用角色自己的音色；角色没设过、或音色不属于当前引擎时，
     * 按性别取该引擎默认，不回落任何全局音色。
     */
    fun request(personaVoice: String, gender: dev.lily.app.persona.Gender): VoiceSettings {
        val picked = personaVoice.trim()
        return when (vendor) {
            VoiceVendor.DOUBAO -> {
                val voice = picked.takeIf { dev.lily.app.persona.Voices.vendorOf(it) == vendor }
                    ?: dev.lily.app.persona.Voices.doubaoDefault(gender)
                configOf(vendor).copy(voice = voice, vendor = vendor)
            }
            VoiceVendor.DOUBAO3 -> {
                // 3.0 的音色与 2.0 完全不通用，硅基复刻的 `speech:` 也不行。
                // 认不出来的 id 一律按 3.0 默认走，别把别的引擎的音色喂给它。
                val voice = picked.takeIf { dev.lily.app.persona.Voices.vendorOf(it) == vendor }
                    ?: dev.lily.app.persona.Voices.doubao3Default(gender)
                configOf(vendor).copy(voice = voice, vendor = vendor)
            }
            VoiceVendor.DEEPSEEK -> {
                // DeepSeek 只有 stella / tide 两个音色；人设里选的不属于它就按性别取默认。
                val voice = picked.takeIf { dev.lily.app.persona.Voices.vendorOf(it) == vendor }
                    ?: dev.lily.app.persona.Voices.deepseekDefault(gender)
                configOf(vendor).copy(voice = voice, vendor = vendor)
            }
            VoiceVendor.SILICONFLOW -> {
                val voice = picked.takeIf { dev.lily.app.persona.Voices.vendorOf(it) == vendor }
                    ?: dev.lily.app.persona.Voices.defaultVoice(gender)
                configOf(vendor).copy(voice = voice, vendor = vendor)
            }
            // 其它家音色 id 各不相同，人设里选的那个多半不属于它，就用这一家自己的默认。
            else -> configOf(vendor).copy(
                voice = picked.takeIf { it.isNotBlank() } ?: vendor.defaultVoice,
                vendor = vendor,
            )
        }
    }
}

/**
 * 语音识别设置：挑一家，每家一份配置都留在本机。
 *
 * 各家都放在 [byVendor] 里；切换只改 [vendor]。
 */
data class AsrSettings(
    val vendor: VoiceVendor = VoiceVendor.SILICONFLOW,
    val byVendor: Map<VoiceVendor, VoiceSettings> = emptyMap(),
) {
    /** 某家的配置。 */
    fun configOf(vendor: VoiceVendor): VoiceSettings =
        byVendor[vendor] ?: vendor.asrPreset()

    /** 当前这一家的原始配置。 */
    val active: VoiceSettings get() = configOf(vendor)

    /**
     * 豆包只要 API Key；Resource ID 留空时按官方默认小时版处理。
     * 不复用 [VoiceSettings.configured]：那套规则是朗读的（还要求音色）。
     */
    val configured: Boolean
        get() = when (vendor) {
            VoiceVendor.DOUBAO -> active.apiKey.isNotBlank()
            else -> active.configured
        }

    /** 实际发请求用的 Resource ID。 */
    val resourceId: String
        get() = active.resourceId.trim().ifBlank { VoiceSettings.DOUBAO_ASR_RESOURCE_ID }

    /** 豆包失败时用于兜底的硅基配置；没填就是 null。 */
    val siliconFallback: VoiceSettings?
        get() = configOf(VoiceVendor.SILICONFLOW).takeIf { it.configured }

    /**
     * DeepSeek 识别不通时的兜底顺序：先豆包，再硅基。
     *
     * DeepSeek 是一次性请求，失败就是整段没有文字；退回豆包至少还能继续这一轮。
     */
    fun voiceFallbacks(): List<VoiceSettings> = buildList {
        configOf(VoiceVendor.DOUBAO).takeIf { it.apiKey.isNotBlank() }?.let(::add)
        configOf(VoiceVendor.SILICONFLOW).takeIf { it.configured }?.let(::add)
    }

    /** 还缺哪些必填项（可读文字）；空表示当前引擎已配好。 */
    val missing: List<String>
        get() {
            val current = active
            return when (vendor) {
                VoiceVendor.DOUBAO -> if (current.apiKey.isBlank()) listOf("API Key") else emptyList()
                else -> buildList {
                    if (current.baseUrl.isBlank()) add("地址")
                    if (current.model.isBlank()) add("模型")
                    if (current.apiKey.isBlank()) add("密钥")
                }
            }
        }

    override fun toString() = "AsrSettings(vendor=$vendor, byVendor=${byVendor.keys})"
}

/**
 * How an assistant reply reaches the user: [AUTO] keeps the default (text, no reading), [TEXT] is
 * text only, [VOICE] posts a voice bubble without the text body, [CALL] opens the call screen and
 * reads the reply. Locked here, so the model is never asked to choose.
 */
enum class ReplyMode { AUTO, TEXT, VOICE, CALL }

/**
 * 她主动发图：开关、生成内容是否包含自拍。
 * 自拍用头像做参考图；没设头像时自动退回生活场景。
 *
 * 不限次数：一张图约 ¥0.12，费用由用户自己的方舟账号承担，所以这里不设每日上限。
 */
data class ImageSettings(
    val enabled: Boolean = true,
    val includeSelfie: Boolean = true,
    /** 图片模型，可在「发图」页改；留空时回退 [DEFAULT_MODEL]。 */
    val model: String = DEFAULT_MODEL,
    /** 生图用哪一家。只有支持 OpenAI 风格生图接口的厂商才行。 */
    val vendor: ModelVendor = ModelVendor.ARK,
    /** 单独填的生图地址；留空就跟着 [vendor] 走。 */
    val baseUrl: String = "",
    /** 这一家的 Key；留空就沿用聊天那家的。 */
    val apiKey: String = "",
) {
    /**
     * 实际发的生图模型。
     *
     * 留空时按**发图厂商**取默认——发图厂商是 OpenAI 却发方舟的模型名，接口会拒。
     */
    val effectiveModel: String
        get() = model.trim().ifBlank { vendor.imageModels.firstOrNull() ?: DEFAULT_MODEL }

    /** 生图用的地址：填了就按填的走，否则跟着厂商走（OpenAI 风格 `/images/generations`）。 */
    val effectiveBaseUrl: String get() = baseUrl.trim().ifBlank { vendor.baseUrl }

    companion object {
        /** 方舟当前在售的 Seedream 5.0 flash；旧 4.0 已下线。 */
        const val DEFAULT_MODEL = "doubao-seedream-5-0-flash-260915"

        /** 支持 OpenAI 兼容生图接口的厂商；别的家没有这个接口，选了会直接失败。 */
        val SUPPORTED_VENDORS: List<ModelVendor> = listOf(ModelVendor.ARK, ModelVendor.OPENAI)
    }
}

/**
 * 主动性设置。关系档案本身在 Markdown 记忆里，这里只放频率、免打扰与降级开关。
 * [neutralTone] 是降级档：关闭主动、去掉亲昵语气、把间隔拉长。
 */
@Serializable
data class RelationSettings(
    val proactive: Boolean = true,
    /** 每天最多主动开口几次。 */
    val maxPerDay: Int = 1,
    /** 两次主动之间的最小间隔。 */
    val minGapHours: Int = 8,
    /** 免打扰起止，本地 `HH:mm`；跨夜时 start > end。 */
    val quietStart: String = "22:30",
    val quietEnd: String = "08:00",
    /** 习惯连续多少天没完成才提醒。 */
    val habitMissDays: Int = 3,
    /** 距用户最后一次发言多少小时算「到点没联系」。 */
    val absenceHours: Int = 20,
    val neutralTone: Boolean = false,
) {
    companion object {
        val MAX_PER_DAY_RANGE = 1..3
        val MIN_GAP_RANGE = 1..48
        val HABIT_MISS_RANGE = 1..14
        val ABSENCE_RANGE = 4..72

        /** 一键降级：关主动、中性语气、24 小时间隔。 */
        fun degraded() = RelationSettings(proactive = false, neutralTone = true, minGapHours = 24)
    }
}

data class AppSettings(
    val chat: ModelSettings = ModelSettings(),
    val operator: ModelSettings = ModelSettings(),
    /**
     * 每个厂商各自的聊天配置。切换厂商只改 [chat]，这里的其他厂商（含 Key）原样保留，
     * 切回去不用重填。当前生效的配置始终以 [chat] 为准。
     */
    val chatVendors: Map<ModelVendor, ModelSettings> = emptyMap(),
    /** 操作模型同理，按厂商各存一份。 */
    val operatorVendors: Map<ModelVendor, ModelSettings> = emptyMap(),
    val asr: AsrSettings = AsrSettings(),
    /**
     * 模型怎么接：一体化（一个 Key 打通全部）还是自定义（各挑各的）。
     */
    val provisioning: ProvisioningMode = ProvisioningMode.CUSTOM,
    /**
     * 一体化时用的那一个服务方。填一个 Key，下面的模型都从这一家挑。
     */
    val unified: UnifiedProvider = UnifiedProvider(),
    /** 朗读引擎：硅基 / 豆包 两套配置都保留，切换立即生效。 */
    val tts: TtsSettings = TtsSettings(),
    /** Real-time full-duplex call channel; empty key means it is off and the hands-free fallback is used. */
    val realtime: VoiceSettings = VoiceSettings(
        baseUrl = VoiceSettings.DEFAULT_REALTIME_BASE_URL,
        model = VoiceSettings.DEFAULT_REALTIME_MODEL,
        voice = VoiceSettings.DEFAULT_REALTIME_VOICE,
    ),
    /** 默认关闭：通话走「录音 → 识别 → 对话 → 朗读」的轮次链路。开启后才尝试实时通道。 */
    val realtimeEnabled: Boolean = false,
    val replyMode: ReplyMode = ReplyMode.AUTO,
    /** 旧版本只有「文字/语音」两个强制档，那些值不算主动选择；迁移时按情况处理。 */
    val replyModeChosen: Boolean = false,
    /** 迁移过旧的两档选择时置 true，设置页提示一次。 */
    val replyModeNotice: Boolean = false,
    val relation: RelationSettings = RelationSettings(),
    /** Lily是谁：昵称、自称、性别、语气、说话长短、统一音色。 */
    val persona: dev.lily.app.persona.PersonaSettings = dev.lily.app.persona.PersonaSettings(),
    /** 表情尺度：克制 / 自然 / 丰富，只影响文字里的 emoji 与颜文字。 */
    val emojiStyle: dev.lily.app.chat.EmojiStyle = dev.lily.app.chat.EmojiStyle.NATURAL,
    /** 明暗模式与聊天背景。 */
    val appearance: dev.lily.app.appearance.AppearanceSettings = dev.lily.app.appearance.AppearanceSettings(),
    /** 她自己的生活设定：只用于她写的动态。 */
    val life: dev.lily.app.life.LifeSettings = dev.lily.app.life.LifeSettings(),
    /** 她主动发图：开关、每日生成上限、是否包含自拍。 */
    val image: ImageSettings = ImageSettings(),
    /** 旧的两处音色不一致时置 true，设置页提示用户确认统一后的音色。 */
    val personaVoiceNotice: Boolean = false,
    val maxSteps: Int = AgentConfig().maxSteps,
    val learnFromSuccess: Boolean = AgentConfig().learnFromSuccess,
    val memoryEmbedding: MemoryEmbeddingSettings = MemoryEmbeddingSettings(),
) {
    val configured: Boolean get() = chat.configured && operator.configured

    /** 实际用于朗读/语音消息的音色：人格设定里留空时按性别默认；豆包音色不送进硅基实时通道。 */
    val speechVoice: String
        get() = when {
            // 实时通道只认豆包；DeepSeek 包下别把 stella/tide 送进去。
            tts.vendor == VoiceVendor.DEEPSEEK -> dev.lily.app.persona.Voices.doubaoDefault(persona.gender)
            dev.lily.app.persona.Voices.isDoubao(persona.voice.trim()) ->
                dev.lily.app.persona.Voices.defaultVoice(persona.gender)
            else -> dev.lily.app.persona.Voices.effective(persona.voice, persona.gender)
        }

    /** 本次朗读要用的接口配置（含供应商、音色、Resource ID）。 */
    val ttsRequest: VoiceSettings get() = tts.request(persona.voice, persona.gender)

    /**
     * 朗读出错时的兜底。
     *
     * - 豆包出错：硅基还配着就用它；
     * - DeepSeek 出错或超时：先回豆包，豆包没配再退硅基，保证通话不会整段没声音。
     */
    val ttsFallback: VoiceSettings?
        get() = when (tts.vendor) {
            VoiceVendor.DEEPSEEK -> sequenceOf(VoiceVendor.DOUBAO, VoiceVendor.SILICONFLOW)
                .map { alt -> tts.copy(vendor = alt).request(persona.voice, persona.gender) }
                .firstOrNull { it.configured }
            VoiceVendor.DOUBAO -> tts.copy(vendor = VoiceVendor.SILICONFLOW)
                .request(persona.voice, persona.gender)
                .takeIf { it.configured }
            else -> null
        }

    /** 当前是否由一体化整包接管；自定义模式下各家仍可分开配。 */
    val usesVendorPack: Boolean
        get() = provisioning == ProvisioningMode.UNIFIED && unified.enabled

    /**
     * 当前生效的厂商整包：一体化时跟着一体化服务方，自定义时跟着聊天厂商。
     *
     * 联网搜索、读链接、看图这几项在设置里没有单独的入口，全靠这个包决定走谁。
     */
    val capabilityPack: VendorCapabilityPack
        get() = if (usesVendorPack) {
            VendorCapabilityPack.of(unified.vendor, chat.model)
        } else {
            VendorCapabilityPack.of(chat.vendor, chat.model)
        }

    /**
     * 看图那一路用的连接：聊天那套地址与密钥，模型换成整包里能看图的。
     *
     * DeepSeek 的 `deepseek-v4-pro` 不带图，这里会固定换回 `deepseek-flash`。
     */
    val vision: ModelSettings
        get() {
            val model = capabilityPack.of(VendorCapability.VISION).model
            return if (model.isBlank()) chat else chat.copy(model = model)
        }

    /** Values to mask in traces and logs. 所有厂商的 Key 都算，包括暂时没在用的那几套。 */
    val secrets: List<String>
        get() = buildList {
            add(chat.apiKey)
            add(operator.apiKey)
            chatVendors.values.forEach { add(it.apiKey) }
            operatorVendors.values.forEach { add(it.apiKey) }
            asr.byVendor.values.forEach { add(it.apiKey) }
            add(unified.apiKey)
            add(unified.secretAccessKey)
            tts.byVendor.values.forEach { add(it.apiKey) }
            add(realtime.apiKey)
            add(memoryEmbedding.apiKey)
        }.filter { it.isNotBlank() }.distinct()

    fun agentConfig() = AgentConfig(maxSteps = maxSteps, learnFromSuccess = learnFromSuccess)

    companion object {
        val MAX_STEPS_RANGE = 1..200
    }
}

/**
 * The editable text of the Settings screen. Parsing lives here, not in the Composable.
 */
data class SettingsForm(
    val chat: ModelForm = ModelForm(),
    val operator: ModelForm = ModelForm(),
    /** 其他厂商已经填好的聊天配置；切厂商时原样保留，切回即用。 */
    val chatVendors: Map<ModelVendor, ModelSettings> = emptyMap(),
    val operatorVendors: Map<ModelVendor, ModelSettings> = emptyMap(),
    val asr: AsrForm = AsrForm(),
    val tts: TtsForm = TtsForm(),
    /** 模型怎么接：一体化还是自定义。 */
    val provisioning: ProvisioningMode = ProvisioningMode.CUSTOM,
    /** 一体化时用的那一个服务方。 */
    val unified: UnifiedForm = UnifiedForm(),
    val realtime: VoiceForm = VoiceForm(
        baseUrl = VoiceSettings.DEFAULT_REALTIME_BASE_URL,
        model = VoiceSettings.DEFAULT_REALTIME_MODEL,
        voice = VoiceSettings.DEFAULT_REALTIME_VOICE,
    ),
    /** 实时通道开关；默认关闭。 */
    val realtimeEnabled: Boolean = false,
    val replyMode: ReplyMode = ReplyMode.AUTO,
    val replyModeChosen: Boolean = false,
    val replyModeNotice: Boolean = false,
    val relation: RelationSettings = RelationSettings(),
    val persona: dev.lily.app.persona.PersonaSettings = dev.lily.app.persona.PersonaSettings(),
    val emojiStyle: dev.lily.app.chat.EmojiStyle = dev.lily.app.chat.EmojiStyle.NATURAL,
    val appearance: dev.lily.app.appearance.AppearanceSettings = dev.lily.app.appearance.AppearanceSettings(),
    val life: dev.lily.app.life.LifeSettings = dev.lily.app.life.LifeSettings(),
    val image: ImageSettings = ImageSettings(),
    val personaVoiceNotice: Boolean = false,
    val maxSteps: String = AgentConfig().maxSteps.toString(),
    val learnFromSuccess: Boolean = true,
    val memoryEmbedding: MemoryEmbeddingSettings = MemoryEmbeddingSettings(),
) {
    /**
     * 一体化接法的表单：一个服务方、一个 Key、几个模型。
     * 单独放一个 form 是因为它管的是多个角色，不属于任何单一角色。
     */
    data class UnifiedForm(
        val vendor: ModelVendor = ModelVendor.ARK,
        val apiKey: String = "",
        /** 语音用的账号级 Key；留空则不接管朗读与通话。 */
        val voiceApiKey: String = "",
        val chatModel: String = ArkCatalog.DEFAULT_CHAT_MODEL,
        val operatorModel: String = ArkCatalog.DEFAULT_CHAT_MODEL,
        val imageModel: String = "",
        /** 朗读用哪一代豆包语音。 */
        val ttsVendor: VoiceVendor = VoiceVendor.DOUBAO,
        /** 朗读用哪个模型。 */
        val ttsModel: String = VoiceSettings.DOUBAO_RESOURCE_ID,
        /** 语音识别用哪个模型。 */
        val asrModel: String = VoiceSettings.DOUBAO_ASR_RESOURCE_ID,
        /** 火山引擎 Access Key ID：用来调管控面（查官方价格与官方用量）。 */
        val accessKeyId: String = "",
        /** 火山引擎 Secret Access Key。 */
        val secretAccessKey: String = "",
    ) {
        fun toSettings() = UnifiedProvider(
            vendor = vendor,
            apiKey = apiKey.trim(),
            voiceApiKey = voiceApiKey.trim(),
            ttsVendor = ttsVendor,
            chatModel = chatModel.trim(),
            operatorModel = operatorModel.trim(),
            imageModel = imageModel.trim(),
            ttsModel = ttsModel.trim(),
            asrModel = asrModel.trim(),
            accessKeyId = accessKeyId.trim(),
            secretAccessKey = secretAccessKey.trim(),
        )

        /**
         * 换服务方：旧厂商的模型名带不过去，按新家的默认值换掉。
         *
         * 用户自己敲的模型名（清单里没有、也不属于别家）保留；
         * 生图只在下一家能生图时才带模型，否则清空。
         */
        fun switchVendor(next: ModelVendor): UnifiedForm {
            if (next == vendor) return this
            return copy(
                vendor = next,
                chatModel = chatModel.takeIf { next.ownsModel(it) } ?: next.defaultModel,
                operatorModel = operatorModel.takeIf { next.ownsModel(it) } ?: next.defaultModel,
                imageModel = if (next.supportsImage) {
                    imageModel.takeIf { next.ownsImageModel(it) } ?: next.imageModels.firstOrNull().orEmpty()
                } else {
                    ""
                },
            )
        }

        override fun toString() =
            "UnifiedForm(vendor=$vendor, chatModel=$chatModel, operatorModel=$operatorModel, " +
                "imageModel=$imageModel, ttsModel=$ttsModel, asrModel=$asrModel, " +
                "apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"})"

        companion object {
            fun of(u: UnifiedProvider) = UnifiedForm(
                vendor = u.vendor,
                apiKey = u.apiKey,
                // 语音密钥与朗读代际必须一起搬过去：
                // 漏了 voiceApiKey，保存后重建表单就会把它清空（用户看着像"存不住"）；
                // 漏了 ttsVendor，选了豆包 3.0 也会在保存后显示回 2.0。
                voiceApiKey = u.voiceApiKey,
                ttsVendor = u.ttsVendor,
                // 旧配置里可能还留着别家的模型名；换成本家默认，界面与保存都以能发出去的为准。
                chatModel = u.chatModel.takeIf { u.vendor.ownsModel(it) } ?: u.vendor.defaultModel,
                operatorModel = u.operatorModel.takeIf { u.vendor.ownsModel(it) } ?: u.vendor.defaultModel,
                imageModel = if (u.vendor.supportsImage) {
                    u.imageModel.takeIf { u.vendor.ownsImageModel(it) }
                        ?: u.vendor.imageModels.firstOrNull().orEmpty()
                } else {
                    ""
                },
                ttsModel = u.ttsModel,
                asrModel = u.asrModel,
                accessKeyId = u.accessKeyId,
                secretAccessKey = u.secretAccessKey,
            )
        }
    }

    data class ModelForm(
        val baseUrl: String = ModelSettings.DEFAULT_BASE_URL,
        val model: String = "",
        val apiKey: String = "",
        val temperature: String = "",
        val vendor: ModelVendor = ModelVendor.ARK,
        val protocol: ApiProtocol = ApiProtocol.OPENAI,
    ) {
        val temperatureValid: Boolean
            get() = parseTemperature(temperature, protocol) != null || temperature.isBlank()

        fun toSettings(): ModelSettings? {
            val t = if (temperature.isBlank()) null else parseTemperature(temperature, protocol) ?: return null
            return ModelSettings(baseUrl.trim(), model.trim(), apiKey.trim(), t, vendor, protocol)
        }

        /** 切厂商时暂存当前输入；温度不合法也不阻挡切换，Key 与地址照留。 */
        fun draft(): ModelSettings = ModelSettings(
            baseUrl = baseUrl.trim(),
            model = model.trim(),
            apiKey = apiKey.trim(),
            temperature = parseTemperature(temperature, protocol),
            vendor = vendor,
            protocol = protocol,
        )

        override fun toString() =
            "ModelForm(vendor=$vendor, protocol=$protocol, baseUrl=$baseUrl, model=$model, " +
                "apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"}, temperature=$temperature)"

        companion object {
            fun of(s: ModelSettings) =
                ModelForm(s.baseUrl, s.model, s.apiKey, s.temperature?.toString().orEmpty(), s.vendor, s.protocol)
        }
    }

    data class VoiceForm(
        val baseUrl: String = VoiceSettings.DEFAULT_BASE_URL,
        val model: String = "",
        val apiKey: String = "",
        val voice: String = "",
        /** 朗读语速。 */
        val speed: Float = 1.1f,
        /** 豆包要：模型版本放在 `X-Api-Resource-Id` 头里。 */
        val resourceId: String = "",
        /** MiniMax 部分账号要按组授权，缺了会 401。 */
        val groupId: String = "",
    ) {
        fun toSettings() = VoiceSettings(
            baseUrl = baseUrl.trim(),
            model = model.trim(),
            apiKey = apiKey.trim(),
            voice = voice.trim(),
            speed = speed,
            resourceId = resourceId.trim(),
            groupId = groupId.trim(),
        )

        override fun toString() =
            "VoiceForm(baseUrl=$baseUrl, model=$model, apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"}, " +
                "voice=$voice, speed=$speed, resourceId=$resourceId, groupId=$groupId)"

        companion object {
            fun of(s: VoiceSettings) = VoiceForm(
                s.baseUrl, s.model, s.apiKey, s.voice, s.speed, s.resourceId, s.groupId,
            )
        }
    }

    /** 朗读的表单：挑一家，编辑这一家的配置；别家的原样留着。 */
    data class TtsForm(
        val vendor: VoiceVendor = VoiceVendor.SILICONFLOW,
        /** 每家一份表单；没存过的用厂商预设补。 */
        val byVendor: Map<VoiceVendor, VoiceForm> = emptyMap(),
    ) {
        /** 某家的表单。 */
        fun formOf(vendor: VoiceVendor): VoiceForm =
            byVendor[vendor] ?: VoiceForm.of(vendor.ttsPreset()).let { preset ->
                // 同一把密钥的服务方之间（豆包 2.0 与 3.0）切过去不用重填。
                val shared = VoiceVendor.sameScope(vendor)
                    .firstNotNullOfOrNull { byVendor[it]?.apiKey?.takeIf { k -> k.isNotBlank() } }
                if (shared == null) preset else preset.copy(apiKey = shared)
            }

        /** 当前这一家的表单。 */
        val active: VoiceForm get() = formOf(vendor)

        /** 改当前这一家的表单；别家原样留着。 */
        fun withVendor(vendor: VoiceVendor, form: VoiceForm): TtsForm =
            copy(byVendor = byVendor + (vendor to form))

        /** 当前语速。 */
        val speed: Float get() = active.speed

        /** 改语速：所有已存的配置一起改，当前这家即使没存过也要跟上。 */
        fun withSpeed(value: Float): TtsForm {
            val updated = byVendor.mapValues { (_, f) -> f.copy(speed = value) }.toMutableMap()
            updated[vendor] = formOf(vendor).copy(speed = value)
            return copy(byVendor = updated)
        }

        fun toSettings() = TtsSettings(
            vendor = vendor,
            // 只存用户真的配过的那些家：没配过的用厂商预设，不必写进设置。
            // 但**当前选中的那家一定要存**——否则切到豆包 3.0 后它的地址与密钥
            // 不会落盘，下次进来又变回没有配置的默认状态。
            byVendor = (byVendor + (vendor to active)).mapValues { (v, f) ->
                val settings = f.toSettings().copy(vendor = v)
                // 设置页不再保存全局音色；旧版本遗留的值在这里清掉，音色只看角色档案。
                if (v == VoiceVendor.SILICONFLOW) settings.copy(voice = "") else settings
            },
        )

        override fun toString() = "TtsForm(vendor=$vendor, byVendor=${byVendor.keys})"

        companion object {
            fun of(t: TtsSettings) = TtsForm(
                vendor = t.vendor,
                byVendor = t.byVendor.mapValues { (_, s) -> VoiceForm.of(s) },
            )
        }
    }

    /** 语音识别的表单：挑一家，编辑这一家的配置；别家的原样留着。 */
    data class AsrForm(
        val vendor: VoiceVendor = VoiceVendor.SILICONFLOW,
        val byVendor: Map<VoiceVendor, VoiceForm> = emptyMap(),
    ) {
        /** 某家的表单。 */
        fun formOf(vendor: VoiceVendor): VoiceForm =
            byVendor[vendor] ?: VoiceForm.of(vendor.asrPreset()).let { preset ->
                val shared = VoiceVendor.sameScope(vendor)
                    .firstNotNullOfOrNull { byVendor[it]?.apiKey?.takeIf { k -> k.isNotBlank() } }
                if (shared == null) preset else preset.copy(apiKey = shared)
            }

        /** 当前这一家的表单。 */
        val active: VoiceForm get() = formOf(vendor)

        /** 改当前这一家的表单；别家原样留着。 */
        fun withVendor(vendor: VoiceVendor, form: VoiceForm): AsrForm =
            copy(byVendor = byVendor + (vendor to form))

        fun toSettings() = AsrSettings(
            vendor = vendor,
            // 同 [TtsForm.toSettings]：当前选中的那家必须落盘。
            byVendor = (byVendor + (vendor to active)).mapValues { (v, f) ->
                f.toSettings().copy(vendor = v)
            },
        )

        override fun toString() = "AsrForm(vendor=$vendor, byVendor=${byVendor.keys})"

        companion object {
            fun of(a: AsrSettings) = AsrForm(
                vendor = a.vendor,
                byVendor = a.byVendor.mapValues { (_, s) -> VoiceForm.of(s) },
            )
        }
    }

    val maxStepsValid: Boolean get() = maxSteps.trim().toIntOrNull()?.let { it in AppSettings.MAX_STEPS_RANGE } == true

    /** 切聊天厂商：先把当前输入（含还没保存的 Key）存进档案，再换成目标厂商的配置。 */
    fun withChatVendor(vendor: ModelVendor): SettingsForm {
        if (vendor == chat.vendor) return this
        val profiles = chatVendors + (chat.vendor to chat.draft())
        return copy(chat = ModelForm.of(profiles[vendor] ?: ModelVendor.preset(vendor)), chatVendors = profiles)
    }

    /** 切操作模型厂商，规则同 [withChatVendor]。 */
    fun withOperatorVendor(vendor: ModelVendor): SettingsForm {
        if (vendor == operator.vendor) return this
        val profiles = operatorVendors + (operator.vendor to operator.draft())
        return copy(operator = ModelForm.of(profiles[vendor] ?: ModelVendor.preset(vendor)), operatorVendors = profiles)
    }

    /** 某厂商在表单里的可用模型：内置兜底 + 接口拉到的那份。 */
    fun modelChoices(vendor: ModelVendor, fetched: List<String> = emptyList()): List<String> =
        (vendor.models + fetched).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    /**
     * 把一体化接法写进它覆盖的能力。
     *
     * 选了「一体化」并且填了 Key 才会生效：对话、看图、联网、读链接都用那一个服务方。
     * 语音跟着整包走：火山包用豆包，DeepSeek 包用它自家的 TTS/ASR。
     * 幂等：可以反复调用。
     */
    fun applyUnified(): SettingsForm {
        if (provisioning != ProvisioningMode.UNIFIED) return this
        val u = unified.toSettings()
        if (!u.enabled) return this
        var chat = chat
        var operator = operator
        var image = image
        var tts = tts
        var asr = asr
        var realtime = realtime
        // 一体化表单没有温度字段：覆盖地址/模型/Key 时保留用户已在自定义里填过的温度，
        // 否则保存一次就被静默清成默认值；新协议不接受这个值时才留空。
        if (u.effectiveChatModel.isNotBlank()) {
            val next = ModelForm.of(u.chatSettings())
            chat = next.copy(temperature = chat.temperature.takeIf { parseTemperature(it, next.protocol) != null }.orEmpty())
        }
        if (u.effectiveOperatorModel.isNotBlank()) {
            val next = ModelForm.of(u.operatorSettings())
            operator = next.copy(temperature = operator.temperature.takeIf { parseTemperature(it, next.protocol) != null }.orEmpty())
        }
        // 发图只在服务方真能生图时才接管：别家没有这个接口，把模型名发过去
        // 只会失败；而用户自己在「发图」页配好的那套（有独立厂商与密钥）是能用的。
        if (u.supportsImage) {
            val imageModel = u.effectiveImageModel
            if (imageModel.isNotBlank()) {
                image = image.copy(
                    model = imageModel,
                    vendor = u.vendor,
                    apiKey = u.apiKey,
                    // 整包接管生图时用这家自己的地址，别把旧的自填地址带过来。
                    baseUrl = "",
                )
            }
        } else if (!image.vendor.supportsImage) {
            // DeepSeek 这类没有生图接口：不置灰，默认指向火山 Seedream，
            // 用户在六项归属里单独填的地址/模型/Key 原样保留。
            image = image.copy(vendor = ModelVendor.ARK)
        }
        // 语音跟着整包走：
        // - DeepSeek 包用 DeepSeek 自家的 TTS/ASR，同一把模型密钥就能用；
        // - 火山包继续用豆包，需要语音控制台的密钥（方舟的 ark- 密钥调不了）。
        if (u.usesDeepSeekVoice) {
            val voiceModel = VoiceVendor.DEEPSEEK.ttsModels.firstOrNull().orEmpty()
            val asrModel = VoiceVendor.DEEPSEEK.asrModels.firstOrNull().orEmpty()
            tts = tts.copy(
                vendor = VoiceVendor.DEEPSEEK,
                byVendor = tts.byVendor + (
                    VoiceVendor.DEEPSEEK to SettingsForm.VoiceForm(
                        baseUrl = VoiceVendor.DEEPSEEK.ttsBaseUrl,
                        model = voiceModel,
                        apiKey = u.apiKey,
                        speed = tts.active.speed,
                        // 音色只放在人设页；这里留空，由性别默认值兜底。
                        voice = tts.active.voice.takeIf {
                            dev.lily.app.persona.Voices.vendorOf(it) == VoiceVendor.DEEPSEEK
                        }.orEmpty(),
                    )
                    ),
            )
            asr = asr.copy(
                vendor = VoiceVendor.DEEPSEEK,
                byVendor = asr.byVendor + (
                    VoiceVendor.DEEPSEEK to SettingsForm.VoiceForm(
                        baseUrl = VoiceVendor.DEEPSEEK.asrBaseUrl,
                        model = asrModel,
                        apiKey = u.apiKey,
                    )
                    ),
            )
        }
        if (u.usesDoubaoVoice) {
            // 「用哪一代语音」是模型选择，与「有没有密钥」是两件事——
            // 之前把两者绑在一起，用户在统一面板里选了豆包 3.0，
            // 因为没填语音密钥就被整段跳过，保存后又变回 2.0。
            val ttsVendor = u.ttsVendor
            val ttsModel = u.ttsModelForVendor
            val asrModel = u.asrModel.ifBlank { VoiceSettings.DOUBAO_ASR_RESOURCE_ID }
            // 密钥怎么选：
            // - 单独填了语音密钥 → 用它；
            // - 统一服务方那把是 IAM API Key → 一把通吃方舟与豆包语音，直接用它；
            // - 统一服务方那把是 ark- 开头的方舟密钥 → 它调不了语音，
            //   这时沿用自定义区原来那把语音密钥（用户可能自己有语音控制台的 Key）。
            val arkKeyOnly = u.apiKey.trim().startsWith("ark-", ignoreCase = true)
            val ttsKey = when {
                u.voiceApiKey.isNotBlank() -> u.voiceApiKey
                arkKeyOnly -> tts.active.apiKey
                else -> u.apiKey
            }
            tts = tts.copy(
                vendor = ttsVendor,
                byVendor = tts.byVendor + (
                    ttsVendor to SettingsForm.VoiceForm(
                        baseUrl = ttsVendor.ttsBaseUrl,
                        model = ttsModel,
                        apiKey = ttsKey,
                        speed = tts.active.speed,
                        // 音色不能空：3.0 的地址里带着音色 ID，空了服务端就 404。
                        // 而且两代音色互不通用——从 2.0 切到 3.0 时若沿用旧音色，
                        // 服务端会回「resource ID is mismatched with speaker」。
                        // 所以只在音色属于这一代时才沿用，否则换成这一代的默认音色。
                        voice = tts.active.voice.takeIf { dev.lily.app.voice.VoiceRouting.doubaoTtsMatches(ttsVendor, it) }
                            ?: ttsVendor.fallbackVoice,
                        // 2.0 的模型版本放在 X-Api-Resource-Id 头里；3.0 不需要。
                        resourceId = if (ttsVendor == VoiceVendor.DOUBAO) ttsModel else "",
                    )
                    ),
            )
            // 识别同理。
            val asrKey = when {
                u.voiceApiKey.isNotBlank() -> u.voiceApiKey
                arkKeyOnly -> asr.active.apiKey
                else -> u.apiKey
            }
            asr = asr.copy(
                vendor = VoiceVendor.DOUBAO,
                byVendor = asr.byVendor + (
                    VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                        baseUrl = VoiceSettings.DOUBAO_ASR_BASE_URL,
                        model = asrModel,
                        apiKey = asrKey,
                        resourceId = asrModel,
                    )
                    ),
            )
            // 通话密钥同理：IAM API Key 一把通吃；ark- 密钥调不了语音就别动原来那把。
            if (u.voiceEnabled || !arkKeyOnly) {
                realtime = realtime.copy(apiKey = if (u.voiceEnabled) u.voiceApiKey else u.apiKey)
            }
        }
        return copy(chat = chat, operator = operator, image = image, tts = tts, asr = asr, realtime = realtime)
    }

    /** Null while a field is invalid. */
    fun toSettings(): AppSettings? {
        val steps = maxSteps.trim().toIntOrNull()?.takeIf { it in AppSettings.MAX_STEPS_RANGE } ?: return null
        val embedding = memoryEmbedding.normalized()
        if (embedding.enabled && !embedding.configured) return null
        // 一体化开着的话，它覆盖的能力以它为准。
        val effective = applyUnified()
        val chatSettings = effective.chat.toSettings() ?: return null
        val operatorSettings = effective.operator.toSettings() ?: return null
        return AppSettings(
            chat = chatSettings,
            operator = operatorSettings,
            // 当前生效的那套也进档案：下次从别的厂商切回来时，Key 和模型都还在。
            chatVendors = effective.chatVendors + (chatSettings.vendor to chatSettings),
            operatorVendors = effective.operatorVendors + (operatorSettings.vendor to operatorSettings),
            asr = effective.asr.toSettings(),
            tts = effective.tts.toSettings(),
            realtime = effective.realtime.toSettings(),
            realtimeEnabled = realtimeEnabled,
            replyMode = replyMode,
            replyModeChosen = replyModeChosen,
            replyModeNotice = replyModeNotice,
            relation = relation,
            persona = persona,
            emojiStyle = emojiStyle,
            appearance = appearance,
            life = life,
            image = effective.image,
            personaVoiceNotice = personaVoiceNotice,
            maxSteps = steps,
            learnFromSuccess = learnFromSuccess,
            memoryEmbedding = embedding,
            provisioning = provisioning,
            unified = unified.toSettings(),
        )
    }

    companion object {
        fun of(s: AppSettings) = SettingsForm(
            chat = ModelForm.of(s.chat),
            operator = ModelForm.of(s.operator),
            chatVendors = s.chatVendors,
            operatorVendors = s.operatorVendors,
            asr = AsrForm.of(s.asr),
            tts = TtsForm.of(s.tts),
            provisioning = s.provisioning,
            unified = UnifiedForm.of(s.unified),
            realtime = VoiceForm.of(s.realtime),
            realtimeEnabled = s.realtimeEnabled,
            replyMode = s.replyMode,
            replyModeChosen = s.replyModeChosen,
            replyModeNotice = s.replyModeNotice,
            relation = s.relation,
            persona = s.persona,
            emojiStyle = s.emojiStyle,
            appearance = s.appearance,
            life = s.life,
            image = s.image,
            personaVoiceNotice = s.personaVoiceNotice,
            maxSteps = s.maxSteps.toString(),
            learnFromSuccess = s.learnFromSuccess,
            memoryEmbedding = s.memoryEmbedding,
        )

        /** 温度上限随协议变：Anthropic 只收 0–1，OpenAI 兼容接口按 0–2 校验。 */
        fun parseTemperature(text: String, protocol: ApiProtocol = ApiProtocol.OPENAI): Double? =
            text.trim().toDoubleOrNull()?.takeIf { it in 0.0..protocol.maxTemperature }
    }
}

/**
 * 该协议接受的温度上限：Anthropic 是 0–1，其余 OpenAI 兼容接口按 0–2 处理。
 */
private val ApiProtocol.maxTemperature: Double
    get() = if (this == ApiProtocol.ANTHROPIC) 1.0 else 2.0

/**
 * 按用途写死的采样温度。
 *
 * 聊天与通话仍用设置里那个可调值；下列链路要的是稳定、少编、能复现，
 * 所以在这里定死，不额外给用户旋钮。
 */
object ModelTuning {
    /** 记忆抽取与做梦：事实要稳，同一段对话不该每晚抽出不同结论。 */
    const val MEMORY = 0.1

    /** 动态文案、配图规格、动态反应与评论回复：还要自然，但不能跑 JSON 格式。 */
    const val FEED = 0.5

    /** 看图描述：只说真的看见的，不补画面里没有的细节。 */
    const val VISION = 0.2

    /** UI 操作：点哪里必须可重复。 */
    const val OPERATOR = 0.1
}
