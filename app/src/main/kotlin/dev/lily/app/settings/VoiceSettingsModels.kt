package dev.lily.app.settings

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

        /** 豆包语音合成 3.0：HTTP 单向流式，音色 id 在 URL 路径里，不要资源头。 */
        const val DOUBAO3_BASE_URL = "https://voice.cn-beijing.volces.com"
        const val DOUBAO3_MODEL_ID = "doubao-seed-tts-3.0"

        /** 豆包流式语音识别 2.0（大模型双向流式），地址固定，不用旧 v2 的 AppID/Cluster。 */
        const val DOUBAO_ASR_BASE_URL = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async"
        // 豆包流式语音识别模型 2.0 · 小时版。1.0（volc.bigasr.sauc.duration）是分开授权的一代，
        // 默认走 2.0；只开通了 1.0 的账号会拿到 403，识别链路会按候选资源再试一次。
        const val DOUBAO_ASR_RESOURCE_ID = "volc.seedasr.sauc.duration"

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

        /** 实时通道的默认音色：官方 S2S 音色列表里的 Vivi 2.0。 */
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
                // 人设里选的是 2.0 音色时按同名款映射到 3.0（映射不到会通过 voiceNotice 提示），
                // 其它引擎的音色才回落到 3.0 默认。
                val voice = dev.lily.app.persona.DoubaoVoiceMap.resolve3(picked, gender).voice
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
 * 角色主动发图：开关、生成内容是否包含自拍。
 * 自拍用头像做参考图；没设头像时自动退回生活场景。
 *
 * 不限次数：一张图约 ¥0.12，费用由用户自己的方舟账号承担，所以这里不设每日上限。
 */
