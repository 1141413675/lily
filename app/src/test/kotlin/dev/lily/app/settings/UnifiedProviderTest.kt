package dev.lily.app.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 模型接法：一体化还是自定义。
 *
 * - 一体化：挑一个服务方，一个 Key 打通它的全部模型；
 * - 自定义：每一项各挑各的厂家。
 */
class UnifiedProviderTest {

    private fun form(
        mode: ProvisioningMode = ProvisioningMode.CUSTOM,
        vendor: ModelVendor = ModelVendor.ARK,
        apiKey: String = "ark-test",
        chatModel: String = "doubao-seed-2-1-pro-260915",
        operatorModel: String = "doubao-seed-2-1-lite-260915",
        imageModel: String = "doubao-seedream-5-0-flash-260915",
    ) = SettingsForm(
        chat = SettingsForm.ModelForm(
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4.1",
            apiKey = "sk-openai",
            vendor = ModelVendor.OPENAI,
        ),
        operator = SettingsForm.ModelForm(
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4.1-mini",
            apiKey = "sk-openai",
            vendor = ModelVendor.OPENAI,
        ),
        provisioning = mode,
        unified = SettingsForm.UnifiedForm(
            vendor = vendor,
            apiKey = apiKey,
            chatModel = chatModel,
            operatorModel = operatorModel,
            imageModel = imageModel,
        ),
    )

    @Test
    fun unifiedModeTakesOverEveryModel() {
        val settings = form(mode = ProvisioningMode.UNIFIED).toSettings()!!
        val runtime = RuntimeCapabilities(settings)
        val chat = runtime.chat()

        assertEquals("https://ark.cn-beijing.volces.com/api/v3", chat.baseUrl)
        assertEquals("ark-test", chat.apiKey)
        assertEquals("doubao-seed-2-1-pro-260915", chat.model)

        assertEquals("doubao-seed-2-1-lite-260915", runtime.operatorModel().model)
        assertEquals("ark-test", runtime.operatorModel().apiKey)

        assertEquals("doubao-seedream-5-0-flash-260915", runtime.image().model)
    }

    @Test
    fun unifiedModeDoesNotPutTheArkKeyIntoVoice() {
        // 方舟的 `ark-` 密钥调不了豆包语音：绝不把它写进语音配置。
        val settings = form(mode = ProvisioningMode.UNIFIED).toSettings()!!
        val tts = RuntimeCapabilities(settings).tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender)

        assertFalse(tts.apiKey.contains("ark-test"))
    }

    @Test
    fun unifiedModeCoversVoiceWhenAVoiceKeyIsGiven() {
        val withVoiceKey = form(mode = ProvisioningMode.UNIFIED).copy(
            unified = form(mode = ProvisioningMode.UNIFIED).unified.copy(voiceApiKey = "voice-test"),
        )
        val settings = withVoiceKey.toSettings()!!
        val runtime = RuntimeCapabilities(settings)
        val tts = runtime.tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender)
        val asr = runtime.asr()

        assertEquals(VoiceVendor.DOUBAO3, tts.vendor)
        assertEquals("voice-test", tts.apiKey)
        assertEquals(VoiceVendor.DOUBAO, asr.vendor)
        assertEquals("voice-test", asr.active.apiKey)
        assertEquals("voice-test", runtime.realtime().apiKey)
    }

    @Test
    fun theDefaultTtsRouteIsSeedTts3() {
        // 新装默认走 3.0：后付费更便宜、音质更好，失败会自动回落 2.0。
        assertEquals(VoiceVendor.DOUBAO3, UnifiedProvider().ttsVendor)
        assertEquals("doubao-seed-tts-3.0", UnifiedProvider().ttsModelForVendor)

        val settings = form(mode = ProvisioningMode.UNIFIED, apiKey = "ark-test").copy(
            unified = form(mode = ProvisioningMode.UNIFIED).unified.copy(voiceApiKey = "voice-test"),
        ).toSettings()!!
        val tts = RuntimeCapabilities(settings)
            .tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender)
        assertEquals(VoiceVendor.DOUBAO3, tts.vendor)
        assertEquals("https://voice.cn-beijing.volces.com", tts.baseUrl)
        assertEquals("doubao-seed-tts-3.0", tts.model)
        assertEquals("", tts.resourceId)
    }

    @Test
    fun doubao3FallsBackToSeedTts2First() {
        // 3.0 失败时先回 2.0（同一套火山语音 Key），2.0 没配才退硅基。
        val settings = form(mode = ProvisioningMode.UNIFIED, apiKey = "ark-test").copy(
            unified = form(mode = ProvisioningMode.UNIFIED).unified.copy(voiceApiKey = "voice-test"),
        ).toSettings()!!
        val runtime = RuntimeCapabilities(settings)
        val persona = dev.lily.app.persona.PersonaSettings()
        val fallback = runtime.ttsFallback(persona.voice, persona.gender)
        assertEquals(VoiceVendor.DOUBAO, fallback?.vendor)
        assertEquals("voice-test", fallback?.apiKey)
        assertEquals(VoiceSettings.DOUBAO_BASE_URL, fallback?.baseUrl)
        assertEquals(VoiceSettings.DOUBAO_RESOURCE_ID, fallback?.resourceId)
        // 2.0 的音色不能是 3.0 的 id。
        assertTrue(
            fallback?.voice?.endsWith("_uranus_bigtts") == true &&
                fallback.voice?.contains("_v3_") == false,
            "回落音色要映射回 2.0，实际是 ${fallback?.voice}",
        )
    }

    @Test
    fun deepSeekUnifiedTakesOverVoiceWithItsOwnKey() {
        // DeepSeek 包连语音一起换：合成与识别都用它自家的接口，同一把模型密钥。
        val settings = form(mode = ProvisioningMode.UNIFIED, vendor = ModelVendor.DEEPSEEK).toSettings()!!
        val runtime = RuntimeCapabilities(settings)
        val tts = runtime.tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender)
        val asr = runtime.asr()

        assertEquals(ModelVendor.DEEPSEEK.baseUrl, runtime.chat().baseUrl)
        assertEquals("ark-test", runtime.chat().apiKey)
        assertEquals(VoiceVendor.DEEPSEEK, tts.vendor)
        assertEquals("ark-test", tts.apiKey)
        assertEquals(VoiceVendor.DEEPSEEK, asr.vendor)
        assertEquals("ark-test", asr.active.apiKey)
    }

    @Test
    fun customModeLeavesEverythingAlone() {
        val settings = form(mode = ProvisioningMode.CUSTOM).toSettings()!!
        val runtime = RuntimeCapabilities(settings)

        assertEquals(ModelVendor.OPENAI.baseUrl, runtime.chat().baseUrl)
        assertEquals("sk-openai", runtime.chat().apiKey)
        assertEquals("gpt-4.1-mini", runtime.operatorModel().model)
        assertEquals(VoiceVendor.SILICONFLOW, runtime.tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender).vendor)
    }

    @Test
    fun anEmptyKeyTakesOverNothing() {
        val settings = form(mode = ProvisioningMode.UNIFIED, apiKey = "").toSettings()!!
        val runtime = RuntimeCapabilities(settings)

        assertEquals(ModelVendor.OPENAI.baseUrl, runtime.chat().baseUrl)
        assertEquals("sk-openai", runtime.chat().apiKey)
    }

    @Test
    fun runtimeResolutionIsReadOnly() {
        // 一体化不再反向写回 chat/tts/asr：解析只是读，设置里仍是自定义那份。
        val settings = form(mode = ProvisioningMode.UNIFIED).toSettings()!!
        val first = RuntimeCapabilities(settings)
        val second = RuntimeCapabilities(settings)

        assertEquals(first.chat(), second.chat())
        assertEquals(ModelVendor.OPENAI, settings.chat.vendor)
        assertEquals(VoiceVendor.SILICONFLOW, settings.tts.vendor)
    }

    @Test
    fun arkOnlyKeyIsRecognisedByItsPrefix() {
        assertTrue(UnifiedProvider(apiKey = "ark-abc").looksLikeArkOnlyKey)
        assertFalse(UnifiedProvider(apiKey = "iam-abc").looksLikeArkOnlyKey)
        assertFalse(UnifiedProvider(apiKey = "").looksLikeArkOnlyKey)
    }

    @Test
    fun onlyVolcanoIsFlaggedAsSuch() {
        assertTrue(UnifiedProvider(vendor = ModelVendor.ARK).isVolcano)
        assertFalse(UnifiedProvider(vendor = ModelVendor.DEEPSEEK).isVolcano)
    }

    @Test
    fun theKeyIsMaskedInSecrets() {
        val settings = form(mode = ProvisioningMode.UNIFIED).toSettings()!!
        assertTrue("ark-test" in settings.secrets)
    }

    @Test
    fun thePreviousVendorProfileIsKeptForSwitchingBack() {
        val openAiProfile = ModelSettings(
            baseUrl = "https://api.openai.com/v1",
            model = "gpt-4.1",
            apiKey = "sk-openai",
            vendor = ModelVendor.OPENAI,
        )
        val settings = form(mode = ProvisioningMode.UNIFIED)
            .copy(chatVendors = mapOf(ModelVendor.OPENAI to openAiProfile))
            .toSettings()!!

        val kept = settings.chatVendors[ModelVendor.OPENAI]
        assertEquals("sk-openai", kept?.apiKey)
        assertEquals("gpt-4.1", kept?.model)
        // 当前生效的是方舟——由运行时解析，不再写回 chat。
        assertEquals(ModelVendor.ARK.baseUrl, RuntimeCapabilities(settings).chat().baseUrl)
    }
}
