package dev.lily.app.settings

import dev.lily.api.ModelConfig
import dev.lily.api.ModelDirectory
import dev.lily.api.ModelInfo
import dev.lily.api.ModelRole
import dev.lily.app.persona.DoubaoVoiceMap
import dev.lily.app.persona.Gender
import dev.lily.app.persona.Voices

/**
 * 进程内安装的模型目录。
 *
 * 设置页在任意位置都通过 `settings.runtime` 拿模型配置；把目录放在这里，
 * 不用把目录参数穿过所有界面文件。AppGraph 启动时安装，失败/离线时装的仍是内置表。
 */
object ModelDirectoryRegistry {
    @Volatile
    var current: ModelDirectory? = null
}

/**
 * 一项能力在运行时真实使用的连接与模型。
 *
 * 调用点从这里拿「发给谁、发到哪、用哪个模型、带哪把 Key」，
 * 不再自己去翻 chat / tts / asr / image。
 */
data class ResolvedCapability(
    val capability: VendorCapability,
    val transport: CapabilityTransport,
    val baseUrl: String,
    val model: String,
    val apiKey: String,
    val available: Boolean,
) {
    override fun toString() =
        "ResolvedCapability(${capability.name}, $transport, baseUrl=$baseUrl, model=$model, " +
            "apiKey=${if (apiKey.isEmpty()) "<unset>" else "***"}, available=$available)"
}

/** 聚合根上的运行时入口：`settings.runtime.chatModel()`。 */
val AppSettings.runtime: RuntimeCapabilities
    get() = RuntimeCapabilities(this, modelDirectory = ModelDirectoryRegistry.current)

/**
 * 六项能力的唯一运行时来源。
 *
 * 设置里只存「选了哪一家」和每家的配置；切换厂商只改 [AppSettings.unified] 或
 * [AppSettings.chat] 一处，这里统一解析对话、看图、联网、读链接、语音、生图的
 * 传输方式、地址、模型与密钥。
 */
class RuntimeCapabilities(
    val settings: AppSettings,
    /** 这个角色的音色与性别；只影响语音这一项。 */
    private val persona: dev.lily.app.persona.PersonaSettings = dev.lily.app.persona.PersonaSettings(),
    /** 模型目录：用真实能力覆盖猜测；为空时按厂商规则兜底。 */
    private val modelDirectory: ModelDirectory? = null,
) {

    private val unified: UnifiedProvider get() = settings.unified
    private val packed: Boolean get() = settings.usesVendorPack
    private val pack: VendorCapabilityPack get() = settings.capabilityPack

    /** 模型调用用的那把 Key：整包时用一体化那把，自定义时用聊天那把。 */
    private val modelKey: String
        get() = if (packed) unified.apiKey.trim() else settings.chat.apiKey.trim()

    // ------------------------------------------------------------------ 公开能力

    fun chat(): ResolvedCapability = of(VendorCapability.CHAT)

    fun vision(): ResolvedCapability = of(VendorCapability.VISION)

    fun search(): ResolvedCapability = of(VendorCapability.WEB_SEARCH)

    fun readUrl(): ResolvedCapability = of(VendorCapability.READ_URL)

    fun image(): ResolvedCapability = of(VendorCapability.IMAGE)

    fun voice(): ResolvedCapability = of(VendorCapability.VOICE)

    fun of(capability: VendorCapability): ResolvedCapability {
        val binding = pack.of(capability)
        return when (capability) {
            VendorCapability.CHAT -> {
                val source = chatSource()
                ResolvedCapability(
                    capability = capability,
                    transport = binding.transport,
                    baseUrl = source.baseUrl,
                    model = source.model,
                    apiKey = source.apiKey,
                    available = if (packed) {
                        unified.enabled && source.baseUrl.isNotBlank() && source.model.isNotBlank()
                    } else {
                        settings.chat.configured
                    },
                )
            }

            VendorCapability.VISION -> {
                val source = visionSource()
                ResolvedCapability(
                    capability = capability,
                    transport = binding.transport,
                    baseUrl = source.baseUrl,
                    model = source.model,
                    apiKey = source.apiKey,
                    available = if (packed) {
                        unified.enabled && source.baseUrl.isNotBlank() && source.model.isNotBlank()
                    } else {
                        settings.vision.configured
                    },
                )
            }

            VendorCapability.WEB_SEARCH, VendorCapability.READ_URL -> ResolvedCapability(
                capability = capability,
                transport = binding.transport,
                baseUrl = binding.baseUrl,
                model = binding.model,
                apiKey = modelKey,
                // 通用抓取不需要密钥；其余实现没有 Key 就发不出去。
                available = binding.available &&
                    (binding.transport == CapabilityTransport.HTTP_FETCH || modelKey.isNotBlank()),
            )

            VendorCapability.VOICE -> {
                val config = tts(persona.voice, persona.gender)
                ResolvedCapability(
                    capability = capability,
                    transport = binding.transport,
                    baseUrl = config.baseUrl,
                    model = config.model,
                    apiKey = config.apiKey,
                    available = config.configured,
                )
            }

            VendorCapability.IMAGE -> imageCapability()
        }
    }

    fun chatModel(role: ModelRole = ModelRole.CHAT): ModelConfig = enrich(chatSource().toModelConfig(role))

    fun operatorModel(): ModelConfig = enrich(operatorSource().toModelConfig(ModelRole.OPERATOR))

    /** 把目录里的真实能力（上下文窗口、思考、缓存）挂到模型配置上。 */
    private fun enrich(config: ModelConfig): ModelConfig {
        val info: ModelInfo = modelDirectory?.find(config.model) ?: return config
        return config.copy(capabilities = info.capabilities)
    }

    /** 看图用的连接；模型为空时退回聊天模型。 */
    fun visionModel(): ModelSettings = visionSource()

    /**
     * 朗读配置：整包时跟着包走（DeepSeek 包用它自家的语音，火山包用豆包），
     * 自定义时仍按「朗读」页选的那家。
     */
    fun tts(personaVoice: String, gender: Gender): VoiceSettings {
        if (!packed) return settings.tts.request(personaVoice, gender)
        val vendor = voiceVendor
        if (vendor == VoiceVendor.DEEPSEEK) {
            val base = settings.tts.configOf(VoiceVendor.DEEPSEEK)
            val voice = personaVoice.trim().takeIf { Voices.vendorOf(it) == VoiceVendor.DEEPSEEK }
                ?: Voices.deepseekDefault(gender)
            return base.copy(
                baseUrl = VoiceVendor.DEEPSEEK.ttsBaseUrl,
                model = base.model.ifBlank { VoiceVendor.DEEPSEEK.ttsModels.firstOrNull().orEmpty() },
                apiKey = unified.apiKey.trim(),
                vendor = VoiceVendor.DEEPSEEK,
                voice = voice,
                resourceId = "",
            )
        }
        // 火山包：豆包 2.0 / 3.0，音色只看人设里选的那一代。
        val base = voiceBase(vendor, tts = true)
        val voice = when {
            Voices.vendorOf(personaVoice.trim()) == vendor -> personaVoice.trim()
            vendor == VoiceVendor.DOUBAO -> Voices.doubaoDefault(gender)
            // 2.0 的音色按同名款映射到 3.0；映射不到才用 3.0 默认，并会通过 voiceNotice 提示。
            vendor == VoiceVendor.DOUBAO3 -> DoubaoVoiceMap.resolve3(personaVoice, gender).voice
            else -> base.voice
        }
        val model = if (vendor == VoiceVendor.DOUBAO) {
            unified.ttsModelForVendor
        } else {
            vendor.ttsModels.firstOrNull().orEmpty()
        }
        return base.copy(
            baseUrl = vendor.ttsBaseUrl.ifBlank { base.baseUrl },
            model = model,
            apiKey = voiceKey(base.apiKey),
            vendor = vendor,
            voice = voice,
            // 2.0 的模型版本放在 X-Api-Resource-Id 头里；3.0 不需要。
            resourceId = if (vendor == VoiceVendor.DOUBAO) model else "",
        )
    }

    /**
     * 朗读失败的兜底：
     * - 豆包 3.0 先回落 2.0（同一套音色体系能保住原来的声音），2.0 也不行再退硅基；
     * - DeepSeek 包先回豆包，豆包没配再退硅基；
     * - 豆包 2.0 失败退回硅基；
     * - 其余不变。
     */
    fun ttsFallback(personaVoice: String, gender: Gender): VoiceSettings? {
        if (!packed) {
            // 自定义模式：豆包 3.0 先回 2.0 再退硅基；豆包 2.0 出错回硅基；
            // DeepSeek 先回豆包，再退硅基。
            return when (settings.tts.vendor) {
                VoiceVendor.DOUBAO3 -> sequenceOf(
                    settings.tts.doubao2Fallback(personaVoice, gender),
                    siliconTtsFallback(),
                ).firstOrNull { it != null }
                VoiceVendor.DEEPSEEK -> sequenceOf(VoiceVendor.DOUBAO, VoiceVendor.SILICONFLOW)
                    .map { alt -> settings.tts.copy(vendor = alt).request(personaVoice, gender) }
                    .firstOrNull { it.configured }
                VoiceVendor.DOUBAO -> settings.tts.copy(vendor = VoiceVendor.SILICONFLOW)
                    .request(personaVoice, gender)
                    .takeIf { it.configured }
                else -> null
            }
        }
        return when (voiceVendor) {
            VoiceVendor.DEEPSEEK -> sequenceOf(
                doubaoTtsFallback(personaVoice, gender),
                siliconTtsFallback(),
            ).firstOrNull { it != null }
            VoiceVendor.DOUBAO3 -> sequenceOf(
                doubaoTts2Fallback(personaVoice, gender),
                siliconTtsFallback(),
            ).firstOrNull { it != null }
            VoiceVendor.DOUBAO -> siliconTtsFallback()
            else -> null
        }
    }

    /**
     * 人设里的音色在当前这一代上没有对应款时的可读提示；空表示无需提示。
     *
     * 只有豆包 3.0 会命中：2.0 的音色按同名款映射，映射不到需要用户去人设页重选。
     */
    fun voiceNotice(personaVoice: String): String? {
        if (voiceVendor != VoiceVendor.DOUBAO3) return null
        return DoubaoVoiceMap.resolve3(personaVoice, persona.gender).notice
    }

    /** 语音识别配置：整包时与朗读同属一家（DeepSeek 包用 DeepSeek，火山包用豆包）。 */
    fun asr(): AsrSettings {
        if (!packed) return settings.asr
        val vendor = when (unified.vendor) {
            ModelVendor.DEEPSEEK -> VoiceVendor.DEEPSEEK
            ModelVendor.ARK -> VoiceVendor.DOUBAO
            else -> settings.asr.vendor
        }
        val base = voiceBase(vendor, tts = false)
        val model = when (vendor) {
            VoiceVendor.DEEPSEEK -> VoiceVendor.DEEPSEEK.asrModels.firstOrNull().orEmpty()
            VoiceVendor.DOUBAO -> unified.asrModel.trim().ifBlank { VoiceSettings.DOUBAO_ASR_RESOURCE_ID }
            else -> base.model
        }
        val config = base.copy(
            baseUrl = vendor.asrBaseUrl.ifBlank { base.baseUrl },
            model = model,
            apiKey = voiceKey(base.apiKey),
            vendor = vendor,
            resourceId = if (vendor == VoiceVendor.DOUBAO) model else "",
        )
        val byVendor = buildMap {
            put(vendor, config)
            if (vendor == VoiceVendor.DEEPSEEK) {
                doubaoAsrFallback()?.let { put(VoiceVendor.DOUBAO, it) }
            }
            // 硅基识别始终作为最后一道兜底；没配也不影响当前这一家。
            put(VoiceVendor.SILICONFLOW, settings.asr.configOf(VoiceVendor.SILICONFLOW))
        }
        return AsrSettings(vendor = vendor, byVendor = byVendor)
    }

    /** 实时通道（只认豆包）的配置与密钥。 */
    fun realtime(): VoiceSettings {
        if (!packed) return settings.realtime
        val key = when {
            // 实时通道是豆包，DeepSeek 的模型 Key 调不了它，沿用已存的那把。
            unified.vendor == ModelVendor.DEEPSEEK -> settings.realtime.apiKey.trim()
            unified.voiceApiKey.isNotBlank() -> unified.voiceApiKey.trim()
            unified.looksLikeArkOnlyKey -> settings.realtime.apiKey.trim()
            else -> unified.apiKey.trim()
        }
        return settings.realtime.copy(apiKey = key)
    }

    /**
     * 人设当前实际会用于朗读的音色（已经过当前语音引擎的解析与同名映射）。
     * 实时通道只能原样使用它；不兼容时由通话判定回落轮次，不能在这里换成另一个默认音色。
     */
    fun speechVoice(): String = tts(persona.voice, persona.gender).voice

    // ------------------------------------------------------------------ 内部解析

    private fun chatSource(): ModelSettings {
        if (!packed) return settings.chat
        return settings.chat.copy(
            // 自定义厂商的地址和协议在聊天表单里填写，不能被空预设覆盖。
            baseUrl = unifiedBaseUrl(),
            model = unified.effectiveChatModel,
            apiKey = unified.apiKey,
            vendor = unified.vendor,
            protocol = unifiedProtocol(),
        )
    }

    private fun operatorSource(): ModelSettings {
        if (!packed) return settings.operator
        return settings.operator.copy(
            baseUrl = unifiedBaseUrl(),
            model = unified.effectiveOperatorModel,
            apiKey = unified.apiKey,
            vendor = unified.vendor,
            protocol = unifiedProtocol(),
        )
    }

    private fun visionSource(): ModelSettings {
        val model = pack.of(VendorCapability.VISION).model
        if (!packed) return if (model.isBlank()) settings.chat else settings.chat.copy(model = model)
        return settings.chat.copy(
            baseUrl = unifiedBaseUrl(),
            model = model.ifBlank { unified.effectiveChatModel },
            apiKey = unified.apiKey,
            vendor = unified.vendor,
            protocol = unifiedProtocol(),
        )
    }

    /** 自定义厂商没有内置地址与协议，沿用用户在连接卡里填写的值。 */
    private fun unifiedBaseUrl(): String =
        if (unified.vendor == ModelVendor.CUSTOM) settings.chat.baseUrl else unified.vendor.baseUrl

    private fun unifiedProtocol(): dev.lily.api.ApiProtocol =
        if (unified.vendor == ModelVendor.CUSTOM) settings.chat.protocol else unified.vendor.protocol

    /**
     * 生图：单独填过地址 / 模型 / Key，或换了厂商，就按「发图」页那套走；
     * 否则整包时用包里指向的那家（DeepSeek 包默认火山 Seedream）。
     */
    private fun imageCapability(): ResolvedCapability {
        val binding = pack.of(VendorCapability.IMAGE)
        val img = settings.image
        val override = img.vendor != ModelVendor.ARK ||
            img.baseUrl.isNotBlank() ||
            img.apiKey.isNotBlank() ||
            img.model != ImageSettings.DEFAULT_MODEL
        if (packed && !override) {
            val key = if (unified.vendor.supportsImage) unified.apiKey.trim() else ""
            // 统一面板里选了哪个生图模型就发哪个，不做任何自动替换：
            // 模型名不对、没有权限或调用失败，都由这次请求如实报出来。
            // 留空表示用户还没选，按「未配置」处理，不能悄悄补成包里的默认。
            val model = unified.imageModel.trim()
            return ResolvedCapability(
                capability = VendorCapability.IMAGE,
                transport = binding.transport,
                baseUrl = binding.baseUrl,
                model = model,
                apiKey = key,
                available = binding.available && key.isNotBlank() && model.isNotBlank(),
            )
        }
        val key = imageKey()
        return ResolvedCapability(
            capability = VendorCapability.IMAGE,
            transport = CapabilityTransport.IMAGE_GENERATION,
            baseUrl = img.effectiveBaseUrl,
            model = img.effectiveModel,
            apiKey = key,
            available = key.isNotBlank(),
        )
    }

    private fun imageKey(): String {
        val own = settings.image.apiKey.trim()
        if (own.isNotBlank()) return own
        // 整包时只要发图这一家就是包里的那家，就直接用包里的 Key
        // （用户只改了 Seedream 的模型、没重填 Key 也能继续用）。
        if (packed && settings.image.vendor == unified.vendor) return unified.apiKey.trim()
        if (settings.image.vendor == settings.chat.vendor) return settings.chat.apiKey.trim()
        return settings.chatVendors[settings.image.vendor]?.apiKey?.trim().orEmpty()
    }

    /** 当前实际使用的语音这一家（人设页据此列音色）。 */
    val voiceVendor: VoiceVendor
        get() = when {
            !packed -> settings.tts.vendor
            unified.vendor == ModelVendor.DEEPSEEK -> VoiceVendor.DEEPSEEK
            unified.vendor == ModelVendor.ARK -> unified.ttsVendor
            else -> settings.tts.vendor
        }

    /**
     * 取某一代语音的配置。同一把火山语音 Key 在 2.0 / 3.0 之间共用：
     * 用户只存过 2.0 的密钥时，切到 3.0 也要能直接出声，不用重填。
     */
    private fun voiceBase(vendor: VoiceVendor, tts: Boolean): VoiceSettings {
        val direct = if (tts) settings.tts.configOf(vendor) else settings.asr.configOf(vendor)
        if (direct.apiKey.isNotBlank()) return direct
        val shared = VoiceVendor.sameScope(vendor).firstNotNullOfOrNull { other ->
            val config = if (tts) settings.tts.configOf(other) else settings.asr.configOf(other)
            config.apiKey.takeIf { it.isNotBlank() }
        } ?: return direct
        return direct.copy(apiKey = shared)
    }

    /**
     * 语音用的 Key：AI 模型 Key 与豆包语音 Key 是两套凭证。
     * 单独填了语音 Key 就用它；方舟的 `ark-` Key 调不了语音，退回已存的那把。
     */
    private fun voiceKey(stored: String): String {
        if (!packed) return stored.trim()
        return when {
            unified.voiceApiKey.isNotBlank() -> unified.voiceApiKey.trim()
            unified.vendor == ModelVendor.DEEPSEEK -> unified.apiKey.trim()
            unified.looksLikeArkOnlyKey -> stored.trim()
            else -> unified.apiKey.trim()
        }
    }

    private fun doubaoTtsFallback(personaVoice: String, gender: Gender): VoiceSettings? {
        val base = settings.tts.configOf(VoiceVendor.DOUBAO)
        val key = when {
            unified.voiceApiKey.isNotBlank() -> unified.voiceApiKey.trim()
            else -> base.apiKey.trim()
        }
        val voice = personaVoice.trim().takeIf { Voices.vendorOf(it) == VoiceVendor.DOUBAO }
            ?: Voices.doubaoDefault(gender)
        return base.copy(
            baseUrl = VoiceSettings.DOUBAO_BASE_URL,
            model = base.model.ifBlank { VoiceSettings.DOUBAO_RESOURCE_ID },
            apiKey = key,
            vendor = VoiceVendor.DOUBAO,
            voice = voice,
            resourceId = base.resourceId.ifBlank { VoiceSettings.DOUBAO_RESOURCE_ID },
        ).takeIf { it.apiKey.isNotBlank() }
    }

    /**
     * 豆包 3.0 失败时的 2.0 兜底：同一把火山语音 Key，音色按同名款映射回 2.0，
     * 保住同一个声音；2.0 没有同名款才用 2.0 默认。
     */
    private fun doubaoTts2Fallback(personaVoice: String, gender: Gender): VoiceSettings? {
        val base = voiceBase(VoiceVendor.DOUBAO, tts = true)
        val key = when {
            unified.voiceApiKey.isNotBlank() -> unified.voiceApiKey.trim()
            else -> base.apiKey.trim()
        }
        return base.copy(
            baseUrl = VoiceSettings.DOUBAO_BASE_URL,
            model = base.model.ifBlank { VoiceSettings.DOUBAO_RESOURCE_ID },
            apiKey = key,
            vendor = VoiceVendor.DOUBAO,
            voice = DoubaoVoiceMap.resolve2(personaVoice, gender).voice,
            resourceId = base.resourceId.ifBlank { VoiceSettings.DOUBAO_RESOURCE_ID },
        ).takeIf { it.apiKey.isNotBlank() }
    }

    private fun siliconTtsFallback(): VoiceSettings? =
        settings.tts.configOf(VoiceVendor.SILICONFLOW).takeIf { it.configured }

    private fun doubaoAsrFallback(): VoiceSettings? {
        val base = settings.asr.configOf(VoiceVendor.DOUBAO)
        val key = when {
            unified.voiceApiKey.isNotBlank() -> unified.voiceApiKey.trim()
            else -> base.apiKey.trim()
        }
        return base.copy(
            baseUrl = VoiceSettings.DOUBAO_ASR_BASE_URL,
            model = base.model.ifBlank { VoiceSettings.DOUBAO_ASR_RESOURCE_ID },
            apiKey = key,
            vendor = VoiceVendor.DOUBAO,
            resourceId = base.resourceId.ifBlank { VoiceSettings.DOUBAO_ASR_RESOURCE_ID },
        ).takeIf { it.apiKey.isNotBlank() }
    }
}
