package dev.lily.app.settings

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.core.content.edit
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dev.lily.api.ApiProtocol
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.AgentProfile
import dev.lily.app.storage.Persistence
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Persists [AppSettings] in [plain] and API keys in [secret] (EncryptedSharedPreferences in the app).
 * The embedding provider and its key are saved together in the encrypted preferences.
 *
 * 角色自己的设定不在这里：升级前主角色住在这些键里，[legacyProfile] 只把角色读出来一次，
 * 之后由 [AgentDirectory] 保存。这里只留整台设备的基础设施。
 */
class SettingsStore(private val plain: SharedPreferences, internal val secret: SharedPreferences) {

    private val loaded = load()
    private val _settings = MutableStateFlow(loaded.settings)
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val current: AppSettings get() = _settings.value

    /**
     * 导入 / 恢复后重新读盘。
     *
     * 偏好文件是通过 SharedPreferences API 写回去的，但内存里的 [AppSettings]
     * 还是旧值；不重读的话，聊天会继续用旧的模型配置。
     */
    @Synchronized
    fun reload() {
        _settings.value = load().settings
    }

    /** 升级前主角色的设定；第一次建角色的档案时用，之后不再读。 */
    val legacyProfile: AgentProfile get() = loaded.profile

    @Synchronized
    fun save(settings: AppSettings): Boolean {
        val previous = current
        // 音色归每个 Agent 的人设，不在设置页统一；这里原样保存，不再改写 persona.voice，
        // 也不会因为改 Key / 切引擎覆盖任何角色已经选过的音色。
        val stored = settings.copy(
            memoryEmbedding = settings.memoryEmbedding.normalized(),
            // 当前生效的那套始终进档案，其他厂商的配置一条都不删。
            chatVendors = settings.chatVendors + (settings.chat.vendor to settings.chat),
            operatorVendors = settings.operatorVendors + (settings.operator.vendor to settings.operator),
        )
        val plainSaved = runCatching {
            plain.edit().apply {
            putModel(CHAT, stored.chat)
            putModel(OPERATOR, stored.operator)
            putVendors("chat", stored.chatVendors)
            putVendors("operator", stored.operatorVendors)
            putVoiceConfigs("asr", stored.asr.byVendor)
            putVoiceConfigs("tts", stored.tts.byVendor)
            // 当前选的是哪家——少了这两个，重启后语音服务方会退回默认那家。
            putString(ASR_PROVIDER, stored.asr.vendor.name)
            putString(TTS_PROVIDER, stored.tts.vendor.name)
            putString(REALTIME + BASE_URL, stored.realtime.baseUrl)
            putVoice(REALTIME, stored.realtime)
            putBoolean(REALTIME_ENABLED, stored.realtimeEnabled)
            putString(REPLY_MODE, stored.replyMode.name)
            putBoolean(REPLY_MODE_CHOSEN, stored.replyModeChosen)
            putBoolean(REPLY_MODE_NOTICE, stored.replyModeNotice)
            putBoolean(IMAGE_ENABLED, stored.image.enabled)
            putBoolean(IMAGE_SELFIE, stored.image.includeSelfie)
            putString(IMAGE_MODEL, stored.image.effectiveModel)
            putString(IMAGE_VENDOR, stored.image.vendor.name)
            putString(IMAGE_BASE_URL, stored.image.baseUrl)
            putString(APPEARANCE_MODE, stored.appearance.mode.name)
            putString(APPEARANCE_IMAGE, stored.appearance.imagePath)
            putInt(APPEARANCE_DIM, stored.appearance.dim)
            putInt(APPEARANCE_BLUR, stored.appearance.blur)
            putString(APPEARANCE_BACKDROP, stored.appearance.backdrop.name)
            putBoolean(PERSONA_VOICE_NOTICE, stored.personaVoiceNotice)
            putInt(MAX_STEPS, stored.maxSteps)
            putBoolean(LEARN, stored.learnFromSuccess)
            putString(THINKING_CHAT, stored.modelRequest.chatThinking.name)
            putString(THINKING_OPERATOR, stored.modelRequest.operatorThinking.name)
            putString(IMAGE_DETAIL_CHAT, stored.modelRequest.chatImageDetail.name)
            putString(IMAGE_DETAIL_OPERATOR, stored.modelRequest.operatorImageDetail.name)
            putModel(BACKGROUND, stored.background)
            putString(UNIFIED_CHAT_MODEL, stored.unified.chatModel)
            putString(UNIFIED_OPERATOR_MODEL, stored.unified.operatorModel)
            putString(UNIFIED_BACKGROUND_MODEL, stored.unified.backgroundModel)
            putString(UNIFIED_IMAGE_MODEL, stored.unified.imageModel)
            putString(UNIFIED_VENDOR, stored.unified.vendor.name)
            putString(UNIFIED_TTS_VENDOR, stored.unified.ttsVendor.name)
            putString(UNIFIED_ACCESS_KEY_ID, stored.unified.accessKeyId)
            putString(PROVISIONING, stored.provisioning.name)
            }.commit()
        }.getOrDefault(false)
        val secretSaved = runCatching {
            secret.edit().apply {
            putString(BACKGROUND + API_KEY, stored.background.apiKey)
            putString(CHAT + API_KEY, stored.chat.apiKey)
            putString(OPERATOR + API_KEY, stored.operator.apiKey)
            putVendorKeys("chat", stored.chatVendors)
            putVendorKeys("operator", stored.operatorVendors)
            putVoiceKeys("asr", stored.asr.byVendor)
            putVoiceKeys("tts", stored.tts.byVendor)
            putString(REALTIME + API_KEY, stored.realtime.apiKey)
            putBoolean(MEMORY_EMBEDDING_ENABLED, stored.memoryEmbedding.enabled)
            putString(MEMORY_EMBEDDING + BASE_URL, stored.memoryEmbedding.baseUrl)
            putString(MEMORY_EMBEDDING + MODEL, stored.memoryEmbedding.model)
            putString(MEMORY_EMBEDDING + VENDOR, stored.memoryEmbedding.vendor.name)
            putString(MEMORY_EMBEDDING + API_KEY, stored.memoryEmbedding.apiKey)
            putString(IMAGE + API_KEY, stored.image.apiKey)
            putString(ARK + API_KEY, stored.unified.apiKey)
            putString(ARK + VOICE_API_KEY, stored.unified.voiceApiKey)
            putString(ARK + ARK_SECRET_ACCESS_KEY, stored.unified.secretAccessKey)
            }.commit()
        }.getOrDefault(false)
        val saved = plainSaved && secretSaved
        // A failed opt-in must never activate network requests in the running process.
        _settings.value = if (!saved && previous.memoryEmbedding != stored.memoryEmbedding) {
            stored.copy(memoryEmbedding = previous.memoryEmbedding.copy(enabled = false))
        } else {
            stored
        }
        if (saved) {
            Persistence.resolved(ISSUE_KEY)
        } else {
            // 内存已经按新设置走了，磁盘却没写进去；不提示的话重启后会退回旧值。
            Persistence.failed(ISSUE_KEY, "设置保存", retry = { save(settings) })
        }
        return saved
    }

    private fun load(): Loaded {
        val defaults = AppSettings()
        val persona = persona()
        // 音色统一：朗读与实时共用 persona.voice。首次升级时取朗读那处，若两处不同则提示。
        val storedTts = plain.getString(TTS + VOICE, null)
        val storedRealtime = plain.getString(REALTIME + VOICE, null)
        val voiceChosenStored = plain.getBoolean(PERSONA_VOICE_CHOSEN, false)
        val hasChosenFlag = plain.contains(PERSONA_VOICE_CHOSEN)
        // 旧版本把 tts 的默认值 alex 写进 persona.voice，女角色因此用了男声。
        // 这种「默认值被当成选择」的旧数据统一清回未选择；主动选过（voiceChosen）就保留。
        val legacySeeded = !voiceChosenStored &&
            persona.voice.ifBlank { storedTts.orEmpty() } == dev.lily.app.persona.Voices.LEGACY_DEFAULT
        val unified = if (legacySeeded) "" else persona.voice.ifBlank {
            // 新版本写入了「未选择」标记后，不再把 tts 里的旧值当成用户选择。
            if (hasChosenFlag) "" else storedTts.orEmpty()
        }
        val voiceChosen = !legacySeeded && (voiceChosenStored || (persona.voice.isBlank() && unified.isNotBlank()))
        val notice = persona.voice.isBlank() && storedTts != null && storedTts != storedRealtime.orEmpty()
        // 老版本只有「文字 / 语音」两个强制档；这些值不算主动选择，统一改回「看情况」并提示一次。
        val storedReply = plain.getString(REPLY_MODE, null)
            ?.let { name -> ReplyMode.entries.firstOrNull { it.name == name } }
        val replyChosenStored = plain.getBoolean(REPLY_MODE_CHOSEN, false)
        val replyLegacy = !replyChosenStored &&
            (storedReply == ReplyMode.TEXT || storedReply == ReplyMode.VOICE || storedReply == ReplyMode.CALL)
        val replyMode = if (replyLegacy) ReplyMode.AUTO else storedReply ?: defaults.replyMode
        val rawRealtime = voice(REALTIME, defaults.realtime)
        val realtimeVoice = when {
            unified.isBlank() -> rawRealtime.voice
            dev.lily.app.voice.VoiceRouting.realtimeSupports(rawRealtime.baseUrl, unified) -> unified
            else -> rawRealtime.voice
        }
        // 旧版本曾把供应商音色写进 DashScope 实时通道；读到时退回该通道的默认音色。
        val safeRealtime = realtimeVoice.takeIf {
            dev.lily.app.voice.VoiceRouting.realtimeSupports(rawRealtime.baseUrl, it)
        } ?: defaults.realtime.voice
        val chat = model(CHAT)
        val operator = model(OPERATOR)
        val background = model(BACKGROUND)
        val settings = AppSettings(
            chat = chat,
            operator = operator,
            background = background,
            // 档案里已有的其他厂商配置原样读回；当前这套以 chat / operator 为准。
            chatVendors = vendorProfiles("chat") + (chat.vendor to chat),
            operatorVendors = vendorProfiles("operator") + (operator.vendor to operator),
            asr = AsrSettings(
                vendor = VoiceVendor.from(plain.getString(ASR_PROVIDER, null)),
                // 旧安装的 asr.* 就是硅基配置、asr.doubao.* 是豆包，升级后原样读回。
                byVendor = VoiceVendor.entries.mapNotNull { v ->
                    val config = when (v) {
                        // 旧安装的 asr.* 就是硅基配置，升级后原样读回。
                        VoiceVendor.SILICONFLOW -> voiceConfig("asr", v, ASR)
                        VoiceVendor.DOUBAO -> voiceConfig("asr", v, ASR_DOUBAO)?.copy(
                            // 地址固定，不接受旧值或手填地址。
                            baseUrl = VoiceSettings.DOUBAO_ASR_BASE_URL,
                            resourceId = plain.getString(ASR_DOUBAO_RESOURCE_ID, null)
                                ?: VoiceSettings.DOUBAO_ASR_RESOURCE_ID,
                        )
                        else -> voiceConfig("asr", v, null)
                    }
                    config?.let { v to it }
                }.toMap(),
            ),
            tts = TtsSettings(
                vendor = VoiceVendor.from(plain.getString(TTS_PROVIDER, null)),
                byVendor = VoiceVendor.entries.mapNotNull { v ->
                    val config = when (v) {
                        VoiceVendor.SILICONFLOW -> voiceConfig("tts", v, TTS)
                        VoiceVendor.DOUBAO -> voiceConfig("tts", v, TTS_DOUBAO)?.copy(
                            resourceId = plain.getString(TTS_DOUBAO_RESOURCE_ID, null)
                                ?: VoiceSettings.DOUBAO_RESOURCE_ID,
                        )
                        else -> voiceConfig("tts", v, null)
                    }
                    config?.let { v to it }
                }.toMap(),
            ),
            // 迁移前装的是阿里云 DashScope 的实时通道（qwen-omni-turbo-realtime），
            // 现在实时通道走豆包 3.0——地址、模型与握手头都不一样，
            // 留着旧配置必然连不上，直接换成豆包 3.0 的默认值。
            realtime = rawRealtime.copy(voice = safeRealtime).let { rt ->
                if (!rt.baseUrl.contains("dashscope.aliyuncs.com")) {
                    rt
                } else {
                    // 换成豆包 3.0 的默认值，并落盘——只改内存的话下次启动还是旧值。
                    val migrated = defaults.realtime.copy(
                        baseUrl = VoiceSettings.DEFAULT_REALTIME_BASE_URL,
                        model = VoiceSettings.DEFAULT_REALTIME_MODEL,
                        voice = VoiceSettings.DEFAULT_REALTIME_VOICE,
                        // 密钥按家分开存的，旧的阿里云密钥留给阿里云通道用。
                        apiKey = rt.apiKey,
                        speed = rt.speed,
                    )
                    plain.edit(commit = true) { putVoice(REALTIME, migrated) }
                    migrated
                }
            },
            realtimeEnabled = plain.getBoolean(REALTIME_ENABLED, defaults.realtimeEnabled),
            memoryEmbedding = MemoryEmbeddingSettings(
                enabled = secret.getBoolean(MEMORY_EMBEDDING_ENABLED, false),
                baseUrl = secret.getString(MEMORY_EMBEDDING + BASE_URL, null).orEmpty(),
                model = secret.getString(MEMORY_EMBEDDING + MODEL, null).orEmpty(),
                vendor = secret.getString(MEMORY_EMBEDDING + VENDOR, null)
                    ?.let { name -> ModelVendor.entries.firstOrNull { it.name == name } }
                    ?: defaults.memoryEmbedding.vendor,
                apiKey = secret.getString(MEMORY_EMBEDDING + API_KEY, null).orEmpty(),
            ),
            provisioning = plain.getString(PROVISIONING, null)
                ?.let { name -> ProvisioningMode.entries.firstOrNull { it.name == name } }
                // 旧版本是「火山方舟一体」，等价于一体化接法。
                ?: if (plain.getBoolean(ARK_USE_ALL, false) ||
                    plain.getBoolean(ARK_USE_CHAT, false) ||
                    plain.getBoolean(ARK_USE_OPERATOR, false) ||
                    plain.getBoolean(ARK_USE_IMAGE, false) ||
                    plain.getBoolean(ARK_USE_VOICE, false)
                ) {
                    ProvisioningMode.UNIFIED
                } else {
                    defaults.provisioning
                },
            unified = UnifiedProvider(
                vendor = plain.getString(UNIFIED_VENDOR, null)
                    ?.let { name -> ModelVendor.entries.firstOrNull { it.name == name } }
                    ?: ModelVendor.ARK,
                apiKey = secret.getString(ARK + API_KEY, null).orEmpty(),
                voiceApiKey = secret.getString(ARK + VOICE_API_KEY, null).orEmpty(),
                ttsVendor = plain.getString(UNIFIED_TTS_VENDOR, null)
                    ?.let { name -> VoiceVendor.entries.firstOrNull { it.name == name } }
                    // 新装与老装都默认走 3.0：更便宜、音质更好；失败不自动换回 2.0。
                    ?: VoiceVendor.DOUBAO3,
                chatModel = plain.getString(UNIFIED_CHAT_MODEL, null)?.trim()?.takeIf { it.isNotBlank() }
                    ?: plain.getString(ARK_CHAT_MODEL, null)?.trim().orEmpty(),
                operatorModel = plain.getString(UNIFIED_OPERATOR_MODEL, null)?.trim()?.takeIf { it.isNotBlank() }
                    ?: plain.getString(ARK_OPERATOR_MODEL, null)?.trim().orEmpty(),
                backgroundModel = plain.getString(UNIFIED_BACKGROUND_MODEL, null)?.trim().orEmpty(),
                imageModel = plain.getString(UNIFIED_IMAGE_MODEL, null)?.trim()?.takeIf { it.isNotBlank() }
                    ?: plain.getString(ARK_IMAGE_MODEL, null)?.trim().orEmpty(),
                accessKeyId = plain.getString(UNIFIED_ACCESS_KEY_ID, null)?.trim()?.takeIf { it.isNotBlank() }
                    ?: plain.getString(ARK_ACCESS_KEY_ID, null)?.trim().orEmpty(),
                secretAccessKey = secret.getString(ARK + ARK_SECRET_ACCESS_KEY, null).orEmpty(),
            ),
            replyMode = replyMode,
            replyModeChosen = replyChosenStored,
            replyModeNotice = plain.getBoolean(REPLY_MODE_NOTICE, false) || replyLegacy,
            image = ImageSettings(
                enabled = plain.getBoolean(IMAGE_ENABLED, defaults.image.enabled),
                includeSelfie = plain.getBoolean(IMAGE_SELFIE, defaults.image.includeSelfie),
                vendor = plain.getString(IMAGE_VENDOR, null)
                    ?.let { name -> ModelVendor.entries.firstOrNull { it.name == name } }
                    ?: defaults.image.vendor,
                apiKey = secret.getString(IMAGE + API_KEY, null).orEmpty(),
                model = plain.getString(IMAGE_MODEL, null)?.trim()?.takeIf { it.isNotBlank() }
                    ?: defaults.image.model,
                baseUrl = plain.getString(IMAGE_BASE_URL, null)?.trim().orEmpty(),
            ),
            appearance = dev.lily.app.appearance.AppearanceSettings(
                mode = plain.getString(APPEARANCE_MODE, null)
                    ?.let { name -> dev.lily.app.appearance.ThemeMode.entries.firstOrNull { it.name == name } }
                    ?: defaults.appearance.mode,
                background = dev.lily.app.appearance.ChatBackground(
                    imagePath = plain.getString(APPEARANCE_IMAGE, null).orEmpty(),
                    dim = plain.getInt(APPEARANCE_DIM, defaults.appearance.dim),
                    blur = plain.getInt(APPEARANCE_BLUR, defaults.appearance.blur),
                    backdrop = plain.getString(APPEARANCE_BACKDROP, null)
                        ?.let { name -> dev.lily.app.appearance.ChatBackdrop.entries.firstOrNull { it.name == name } }
                        ?: defaults.appearance.backdrop,
                ),
            ),
            personaVoiceNotice = plain.getBoolean(PERSONA_VOICE_NOTICE, false) || notice,
            maxSteps = plain.getInt(MAX_STEPS, defaults.maxSteps),
            learnFromSuccess = plain.getBoolean(LEARN, defaults.learnFromSuccess),
            modelRequest = ModelRequestSettings(
                chatThinking = enumOf(plain.getString(THINKING_CHAT, null), defaults.modelRequest.chatThinking),
                operatorThinking = enumOf(plain.getString(THINKING_OPERATOR, null), defaults.modelRequest.operatorThinking),
                chatImageDetail = enumOf(plain.getString(IMAGE_DETAIL_CHAT, null), defaults.modelRequest.chatImageDetail),
                operatorImageDetail = enumOf(plain.getString(IMAGE_DETAIL_OPERATOR, null), defaults.modelRequest.operatorImageDetail),
            ),
        )
        // 升级前主角色住在全局设置里：把角色读成一条和别人一样的档案，只读这一次。
        val profile = AgentProfile(
            id = AgentDirectory.PRIMARY_ID,
            persona = persona.copy(voice = unified, voiceChosen = voiceChosen),
            life = life(),
            emojiStyle = plain.getString(EMOJI_STYLE, null)
                ?.let { name -> dev.lily.app.chat.EmojiStyle.entries.firstOrNull { it.name == name } }
                ?: dev.lily.app.chat.EmojiStyle.NATURAL,
            speechSpeed = settings.tts.speed,
            relation = relation(RelationSettings()),
        )
        return Loaded(settings, profile)
    }

    private data class Loaded(val settings: AppSettings, val profile: AgentProfile)

    private fun persona(): dev.lily.app.persona.PersonaSettings {
        val base = dev.lily.app.persona.PersonaSettings(
            // 空昵称保留为空，展示与提示词统一回退到当前应用名，不再写死「Lily」。
            nickname = plain.getString(PERSONA_NICKNAME, null)?.trim().orEmpty(),
            selfRef = plain.getString(PERSONA_SELF_REF, null)
                ?.let { name -> dev.lily.app.persona.SelfRef.entries.firstOrNull { it.name == name } }
                ?: dev.lily.app.persona.SelfRef.ME,
            customSelf = plain.getString(PERSONA_SELF_CUSTOM, null).orEmpty(),
            gender = plain.getString(PERSONA_GENDER, null)
                ?.let { name -> dev.lily.app.persona.Gender.entries.firstOrNull { it.name == name } }
                ?: dev.lily.app.persona.Gender.UNSPECIFIED,
            tone = plain.getString(PERSONA_TONE, null)
                ?.let { name -> dev.lily.app.persona.Tone.entries.firstOrNull { it.name == name } }
                ?: dev.lily.app.persona.Tone.GENTLE,
            length = plain.getString(PERSONA_LENGTH, null)
                ?.let { name -> dev.lily.app.persona.Length.entries.firstOrNull { it.name == name } }
                ?: dev.lily.app.persona.Length.SHORT,
            expression = plain.getString(PERSONA_EXPRESSION, null)
                ?.let { name -> dev.lily.app.persona.Expression.entries.firstOrNull { it.name == name } }
                ?: dev.lily.app.persona.Expression.CLOSE,
            voice = plain.getString(PERSONA_VOICE, null).orEmpty(),
            voiceChosen = plain.getBoolean(PERSONA_VOICE_CHOSEN, false),
            birthdayYear = plain.getInt(PERSONA_BIRTH_YEAR, 0).takeIf { it > 0 },
            birthdayMonth = plain.getInt(PERSONA_BIRTH_MONTH, 0).takeIf { it in 1..12 },
            fixedAge = plain.getInt(PERSONA_AGE, 0).takeIf { it > 0 },
            birthdayDay = plain.getInt(PERSONA_BIRTH_DAY, 0).takeIf { it in 1..31 },
            hometown = plain.getString(PERSONA_HOMETOWN, null).orEmpty(),
            education = plain.getString(PERSONA_EDUCATION, null).orEmpty(),
            relationshipStatus = plain.getString(PERSONA_RELATIONSHIP, null).orEmpty(),
            appearance = plain.getString(PERSONA_APPEARANCE, null).orEmpty(),
            personality = plain.getString(PERSONA_PERSONALITY, null).orEmpty(),
            speechStyle = plain.getString(PERSONA_SPEECH_STYLE, null).orEmpty(),
            lifestyle = plain.getString(PERSONA_LIFESTYLE, null).orEmpty(),
            background = plain.getString(PERSONA_BACKGROUND, null).orEmpty(),
        )
        // 简介只是额外补充：自称/语气/长度/距离感由结构化字段单独读回并始终注入，
        // 不再把四个控件拼成一段默认人设，否则会和它们重复。旧版自动拼出的那段读档时清掉。
        val bio = plain.getString(PERSONA_BIO, null).orEmpty()
        return base.copy(bio = bio).withoutGeneratedLegacyBio()
    }

    private fun life() = dev.lily.app.life.LifeSettings(
        city = plain.getString(LIFE_CITY, null).orEmpty(),
        doing = plain.getString(LIFE_DOING, null).orEmpty(),
        routine = plain.getString(LIFE_ROUTINE, null).orEmpty(),
        pet = plain.getString(LIFE_PET, null).orEmpty(),
        media = plain.getString(LIFE_MEDIA, null).orEmpty(),
        bio = plain.getString(LIFE_BIO, null).orEmpty(),
        wakeAt = plain.getString(LIFE_WAKE_AT, null).orEmpty(),
        sleepAt = plain.getString(LIFE_SLEEP_AT, null).orEmpty(),
        workHours = plain.getString(LIFE_WORK_HOURS, null).orEmpty(),
        currentCity = plain.getString(LIFE_CURRENT_CITY, null).orEmpty(),
    )

    /** 用户看过并确认了音色迁移提示。 */
    @Synchronized
    fun clearVoiceNotice() {
        plain.edit(commit = true) { putBoolean(PERSONA_VOICE_NOTICE, false) }
        _settings.value = _settings.value.copy(personaVoiceNotice = false)
    }

    private fun relation(defaults: RelationSettings) = RelationSettings(
        proactive = plain.getBoolean(PROACTIVE, defaults.proactive),
        maxPerDay = plain.getInt(PROACTIVE_MAX, defaults.maxPerDay),
        minGapHours = plain.getInt(PROACTIVE_GAP, defaults.minGapHours),
        quietStart = plain.getString(PROACTIVE_QUIET_START, null) ?: defaults.quietStart,
        quietEnd = plain.getString(PROACTIVE_QUIET_END, null) ?: defaults.quietEnd,
        habitMissDays = plain.getInt(PROACTIVE_HABIT_DAYS, defaults.habitMissDays),
        absenceHours = plain.getInt(PROACTIVE_ABSENCE, defaults.absenceHours),
        neutralTone = plain.getBoolean(PROACTIVE_NEUTRAL, defaults.neutralTone),
    )

    private fun voice(prefix: String, defaults: VoiceSettings) = VoiceSettings(
        baseUrl = plain.getString(prefix + BASE_URL, null) ?: defaults.baseUrl,
        model = plain.getString(prefix + MODEL, null) ?: defaults.model,
        apiKey = secret.getString(prefix + API_KEY, null).orEmpty(),
        voice = plain.getString(prefix + VOICE, null) ?: defaults.voice,
        speed = plain.getFloat(prefix + SPEED, defaults.speed),
    )

    private fun SharedPreferences.Editor.putVoice(prefix: String, v: VoiceSettings) {
        putString(prefix + BASE_URL, v.baseUrl)
        putString(prefix + MODEL, v.model)
        putString(prefix + VOICE, v.voice)
        putFloat(prefix + SPEED, v.speed)
    }

    /**
     * 每家一份语音配置：`voice.<能力>.<厂商>.`。
     *
     * 旧的 `tts.silicon.*` / `tts.doubao.*` 键在读取时迁移过来，老安装不丢配置。
     */
    private fun SharedPreferences.Editor.putVoiceConfigs(
        capability: String,
        configs: Map<VoiceVendor, VoiceSettings>,
    ) {
        configs.forEach { (vendor, v) ->
            val prefix = voicePrefix(capability, vendor)
            putString(prefix + BASE_URL, v.baseUrl)
            putString(prefix + MODEL, v.model)
            putString(prefix + VOICE, v.voice)
            putString(prefix + RESOURCE_ID, v.resourceId)
            putString(prefix + GROUP_ID, v.groupId)
            putFloat(prefix + SPEED, v.speed)
        }
    }

    /** 各家的 Key 走加密区。 */
    private fun SharedPreferences.Editor.putVoiceKeys(
        capability: String,
        configs: Map<VoiceVendor, VoiceSettings>,
    ) {
        configs.forEach { (vendor, v) ->
            putString(voicePrefix(capability, vendor) + API_KEY, v.apiKey)
        }
    }

    private fun voicePrefix(capability: String, vendor: VoiceVendor) =
        "voice.$capability.${vendor.name}."

    /**
     * 读某家的语音配置。
     *
     * 没存过就返回 null——设置里只留用户真的配过的那些家，其余用厂商预设即可，
     * 这样存盘往返才不会多出一堆没配过的空配置。
     */
    private fun voiceConfig(capability: String, vendor: VoiceVendor, legacy: String?): VoiceSettings? {
        val prefix = voicePrefix(capability, vendor)
        val stored = plain.getString(prefix + BASE_URL, null) != null ||
            plain.getString(prefix + MODEL, null) != null ||
            secret.getString(prefix + API_KEY, null) != null ||
            (legacy != null && plain.getString(legacy + BASE_URL, null) != null) ||
            (legacy != null && secret.getString(legacy + API_KEY, null) != null)
        if (!stored) return null
        val baseUrl = plain.getString(prefix + BASE_URL, null)
            ?: legacy?.let { plain.getString(it + BASE_URL, null) }
            ?: vendor.ttsBaseUrl
        return VoiceSettings(
            baseUrl = baseUrl,
            model = plain.getString(prefix + MODEL, null)
                ?: legacy?.let { plain.getString(it + MODEL, null) }
                ?: "",
            // 旧安装的密钥只存在 legacy 前缀下（换新键时只搬了地址和模型），
            // 回落一次，否则升级后这一家的密钥凭空消失、识别必然鉴权失败。
            // 旧安装的密钥只存在于 legacy 前缀下（换新键时只搬了地址和模型），
            // 回落一次，否则升级后这一家的密钥凭空消失、识别必然鉴权失败。
            apiKey = (secret.getString(prefix + API_KEY, null)
                ?: legacy?.let { secret.getString(it + API_KEY, null) }).orEmpty(),
            voice = plain.getString(prefix + VOICE, null).orEmpty(),
            speed = plain.getFloat(prefix + SPEED, 1.1f),
            vendor = vendor,
            resourceId = plain.getString(prefix + RESOURCE_ID, null).orEmpty(),
            groupId = plain.getString(prefix + GROUP_ID, null).orEmpty(),
        )
    }

    private fun model(prefix: String): ModelSettings {
        val baseUrl = plain.getString(prefix + BASE_URL, null) ?: ModelSettings.DEFAULT_BASE_URL
        // 旧版本没存厂商：按地址认回预设；认不出就当自定义，别把用户的地址塞进方舟预设。
        val vendor = plain.getString(prefix + VENDOR, null)
            ?.let { name -> ModelVendor.entries.firstOrNull { it.name == name } }
            ?: inferVendor(baseUrl)
        val protocol = plain.getString(prefix + PROTOCOL, null)
            ?.let { name -> ApiProtocol.entries.firstOrNull { it.name == name } }
            ?: vendor.protocol
        return ModelSettings(
            baseUrl = baseUrl,
            model = plain.getString(prefix + MODEL, null).orEmpty(),
            apiKey = secret.getString(prefix + API_KEY, null).orEmpty(),
            temperature = plain.getString(prefix + TEMPERATURE, null)?.toDoubleOrNull(),
            vendor = vendor,
            protocol = protocol,
        )
    }

    private fun inferVendor(baseUrl: String): ModelVendor {
        val url = baseUrl.trimEnd('/')
        return ModelVendor.entries.firstOrNull {
            it != ModelVendor.CUSTOM && it.baseUrl.trimEnd('/').equals(url, ignoreCase = true)
        } ?: ModelVendor.CUSTOM
    }

    private fun SharedPreferences.Editor.putModel(prefix: String, m: ModelSettings) {
        putString(prefix + BASE_URL, m.baseUrl)
        putString(prefix + MODEL, m.model)
        putString(prefix + TEMPERATURE, m.temperature?.toString())
        putString(prefix + VENDOR, m.vendor.name)
        putString(prefix + PROTOCOL, m.protocol.name)
    }

    /** 每个厂商一份聊天/操作配置；只写不删，切厂商不会抹掉其他厂商。 */
    private fun SharedPreferences.Editor.putVendors(role: String, profiles: Map<ModelVendor, ModelSettings>) {
        profiles.forEach { (vendor, m) ->
            val prefix = vendorPrefix(role, vendor)
            putString(prefix + BASE_URL, m.baseUrl)
            putString(prefix + MODEL, m.model)
            putString(prefix + TEMPERATURE, m.temperature?.toString())
            putString(prefix + PROTOCOL, m.protocol.name)
        }
    }

    private fun SharedPreferences.Editor.putVendorKeys(role: String, profiles: Map<ModelVendor, ModelSettings>) {
        profiles.forEach { (vendor, m) -> putString(vendorPrefix(role, vendor) + API_KEY, m.apiKey) }
    }

    /** 枚举落盘用 name，读回失败就用默认值，不让坏数据拖垮启动。 */
    private inline fun <reified T : Enum<T>> enumOf(name: String?, fallback: T): T =
        name?.let { stored -> enumValues<T>().firstOrNull { it.name == stored } } ?: fallback

    private fun vendorProfiles(role: String): Map<ModelVendor, ModelSettings> {        val result = LinkedHashMap<ModelVendor, ModelSettings>()
        for (vendor in ModelVendor.entries) {
            val prefix = vendorPrefix(role, vendor)
            val present = plain.contains(prefix + BASE_URL) || plain.contains(prefix + MODEL) ||
                plain.contains(prefix + TEMPERATURE) || secret.contains(prefix + API_KEY)
            if (!present) continue
            val protocol = plain.getString(prefix + PROTOCOL, null)
                ?.let { name -> ApiProtocol.entries.firstOrNull { it.name == name } }
                ?: vendor.protocol
            result[vendor] = ModelSettings(
                baseUrl = plain.getString(prefix + BASE_URL, null) ?: vendor.baseUrl,
                model = plain.getString(prefix + MODEL, null).orEmpty(),
                // 旧安装的密钥只存在 legacy 前缀下（换新键时只搬了地址和模型），
            // 回落一次，否则升级后这一家的密钥凭空消失、识别必然鉴权失败。
            apiKey = secret.getString(prefix + API_KEY, null).orEmpty(),
                temperature = plain.getString(prefix + TEMPERATURE, null)?.toDoubleOrNull(),
                vendor = vendor,
                protocol = protocol,
            )
        }
        return result
    }

    private fun vendorPrefix(role: String, vendor: ModelVendor) = "vendor.$role.${vendor.name}."

    companion object {
        private const val ISSUE_KEY = "settings"
        private const val TAG = "Lily"
        private const val PLAIN_FILE = "settings"
        private const val SECRET_FILE = "settings-secrets"
        private const val BACKGROUND = "background."
        private const val CHAT = "chat."
        private const val OPERATOR = "operator."
        private const val ASR = "asr."
        private const val ASR_PROVIDER = "asr.provider"
        private const val ASR_DOUBAO = "asr.doubao."
        private const val ASR_DOUBAO_RESOURCE_ID = "asr.doubao.resourceId"
        private const val TTS = "tts."
        private const val TTS_DOUBAO = "tts.doubao."
        private const val TTS_PROVIDER = "tts.provider"
        private const val TTS_DOUBAO_RESOURCE_ID = "tts.doubao.resourceId"
        private const val REALTIME = "realtime."
        private const val REALTIME_ENABLED = "realtime.enabled"
        private const val MEMORY_EMBEDDING = "memoryEmbedding."
        private const val MEMORY_EMBEDDING_ENABLED = "memoryEmbedding.enabled"
        private const val MEMORY_EMBEDDING_VENDOR = "memoryEmbedding.vendor"
        private const val ARK = "ark."
        private const val VOICE_API_KEY = "voiceApiKey"
        private const val UNIFIED_TTS_VENDOR = "unified.ttsVendor"
        private const val ARK_CHAT_MODEL = "ark.chatModel"
        private const val ARK_OPERATOR_MODEL = "ark.operatorModel"
        private const val ARK_IMAGE_MODEL = "ark.imageModel"
        private const val ARK_USE_ALL = "ark.useAll"
        private const val ARK_USE_CHAT = "ark.useChat"
        private const val ARK_USE_OPERATOR = "ark.useOperator"
        private const val ARK_USE_IMAGE = "ark.useImage"
        private const val ARK_USE_VOICE = "ark.useVoice"
        private const val ARK_ACCESS_KEY_ID = "ark.accessKeyId"
        private const val PROVISIONING = "provisioning"
        private const val UNIFIED_VENDOR = "unified.vendor"
        private const val UNIFIED_CHAT_MODEL = "unified.chatModel"
        private const val UNIFIED_OPERATOR_MODEL = "unified.operatorModel"
        private const val UNIFIED_BACKGROUND_MODEL = "unified.backgroundModel"
        private const val UNIFIED_IMAGE_MODEL = "unified.imageModel"
        private const val UNIFIED_ACCESS_KEY_ID = "unified.accessKeyId"
        private const val ARK_SECRET_ACCESS_KEY = "secretAccessKey"
        private const val BASE_URL = "baseUrl"
        private const val MODEL = "model"
        private const val API_KEY = "apiKey"
        private const val TEMPERATURE = "temperature"
        private const val VENDOR = "vendor"
        private const val PROTOCOL = "protocol"
        private const val VOICE = "voice"
        private const val RESOURCE_ID = "resourceId"
        private const val GROUP_ID = "groupId"
        private const val SPEED = "speed"
        private const val IMAGE = "image."
        private const val IMAGE_MODEL = "image.model"
        private const val IMAGE_VENDOR = "image.vendor"
        private const val IMAGE_BASE_URL = "image.baseUrl"
        private const val REPLY_MODE = "reply.mode"
        private const val REPLY_MODE_CHOSEN = "reply.modeChosen"
        private const val REPLY_MODE_NOTICE = "reply.modeNotice"
        private const val EMOJI_STYLE = "reply.emoji"
        private const val APPEARANCE_MODE = "appearance.mode"
        private const val APPEARANCE_IMAGE = "appearance.image"
        private const val APPEARANCE_DIM = "appearance.dim"
        private const val APPEARANCE_BLUR = "appearance.blur"
        private const val APPEARANCE_BACKDROP = "appearance.backdrop"
        private const val PERSONA_NICKNAME = "persona.nickname"
        private const val PERSONA_SELF_REF = "persona.selfRef"
        private const val PERSONA_SELF_CUSTOM = "persona.selfCustom"
        private const val PERSONA_GENDER = "persona.gender"
        private const val PERSONA_TONE = "persona.tone"
        private const val PERSONA_LENGTH = "persona.length"
        private const val PERSONA_EXPRESSION = "persona.expression"
        private const val PERSONA_VOICE = "persona.voice"
        private const val PERSONA_VOICE_CHOSEN = "persona.voiceChosen"
        private const val PERSONA_BIO = "persona.bio"
        private const val PERSONA_BIRTH_YEAR = "persona.birthdayYear"
        private const val PERSONA_BIRTH_MONTH = "persona.birthdayMonth"
        private const val PERSONA_AGE = "persona.age"
        private const val PERSONA_BIRTH_DAY = "persona.birthdayDay"
        private const val PERSONA_HOMETOWN = "persona.hometown"
        private const val PERSONA_EDUCATION = "persona.education"
        private const val PERSONA_RELATIONSHIP = "persona.relationshipStatus"
        private const val PERSONA_APPEARANCE = "persona.appearance"
        private const val PERSONA_PERSONALITY = "persona.personality"
        private const val PERSONA_SPEECH_STYLE = "persona.speechStyle"
        private const val PERSONA_LIFESTYLE = "persona.lifestyle"
        private const val PERSONA_BACKGROUND = "persona.background"
        private const val PERSONA_VOICE_NOTICE = "persona.voiceNotice"
        private const val LIFE_CITY = "life.city"
        private const val LIFE_DOING = "life.doing"
        private const val LIFE_ROUTINE = "life.routine"
        private const val LIFE_PET = "life.pet"
        private const val LIFE_MEDIA = "life.media"
        private const val LIFE_BIO = "life.bio"
        private const val LIFE_WAKE_AT = "life.wakeAt"
        private const val LIFE_SLEEP_AT = "life.sleepAt"
        private const val LIFE_WORK_HOURS = "life.workHours"
        private const val LIFE_CURRENT_CITY = "life.currentCity"
        private const val IMAGE_ENABLED = "image.enabled"
        private const val IMAGE_SELFIE = "image.includeSelfie"
        private const val PROACTIVE = "relation.proactive"
        private const val PROACTIVE_MAX = "relation.maxPerDay"
        private const val PROACTIVE_GAP = "relation.minGapHours"
        private const val PROACTIVE_QUIET_START = "relation.quietStart"
        private const val PROACTIVE_QUIET_END = "relation.quietEnd"
        private const val PROACTIVE_HABIT_DAYS = "relation.habitMissDays"
        private const val PROACTIVE_ABSENCE = "relation.absenceHours"
        private const val PROACTIVE_NEUTRAL = "relation.neutralTone"
        private const val MAX_STEPS = "agent.maxSteps"
        private const val LEARN = "agent.learnFromSuccess"
        private const val THINKING_CHAT = "modelRequest.chatThinking"
        private const val THINKING_OPERATOR = "modelRequest.operatorThinking"
        private const val IMAGE_DETAIL_CHAT = "modelRequest.chatImageDetail"
        private const val IMAGE_DETAIL_OPERATOR = "modelRequest.operatorImageDetail"

        fun create(context: Context): SettingsStore =
            SettingsStore(context.getSharedPreferences(PLAIN_FILE, Context.MODE_PRIVATE), encrypted(context))

        private fun encrypted(context: Context): SharedPreferences = try {
            openEncrypted(context)
        } catch (e: Exception) {
            // A keystore entry lost after a restore or OS update makes the file undecryptable.
            // The keys cannot be recovered; start over so the user can type them again.
            Log.w(TAG, "settings: encrypted preferences unreadable (${e.javaClass.simpleName}); resetting API keys")
            context.deleteSharedPreferences(SECRET_FILE)
            openEncrypted(context)
        }

        private fun openEncrypted(context: Context): SharedPreferences {
            val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            return EncryptedSharedPreferences.create(
                context,
                SECRET_FILE,
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        }
    }
}
