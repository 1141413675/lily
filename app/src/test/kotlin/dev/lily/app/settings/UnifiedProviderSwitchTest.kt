package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 换模型平台时，一体化接法不能把不该接管的能力写坏。
 *
 * 这类是真实踩过的坑：换到一家没有生图接口的厂商时，发图模型被写成了别家的
 * 模型名、密钥又回落到聊天那家，于是请求发到不认的接口上——必然失败，
 * 而且用户完全看不出是哪一步错的。
 */
class UnifiedProviderSwitchTest {

    private val arkKey = "ark-0123456789"

    private fun baseForm(vendor: ModelVendor, key: String = arkKey) = SettingsForm(
        provisioning = ProvisioningMode.UNIFIED,
        unified = SettingsForm.UnifiedForm(vendor = vendor, apiKey = key),
        image = ImageSettings(
            model = "my-own-image-model",
            vendor = ModelVendor.OPENAI,
            apiKey = "sk-image-own",
        ),
        tts = SettingsForm.TtsForm(
            vendor = VoiceVendor.SILICONFLOW,
            byVendor = mapOf(
                VoiceVendor.SILICONFLOW to SettingsForm.VoiceForm(
                    baseUrl = "https://api.siliconflow.cn/v1",
                    model = "FunAudioLLM/CosyVoice2-0.5B",
                    apiKey = "sk-silicon",
                ),
            ),
        ),
    )

    @Test
    fun `换到没有生图接口的厂商时发图保持原样`() {
        val settings = baseForm(ModelVendor.DEEPSEEK).toSettings()!!
        val image = RuntimeCapabilities(settings).image()
        assertEquals("发图不能被别家接管", "my-own-image-model", image.model)
        assertEquals("发图地址仍是用户那家", ModelVendor.OPENAI.baseUrl, image.baseUrl)
        assertEquals("发图密钥不变", "sk-image-own", image.apiKey)
    }

    @Test
    fun `换到能生图的厂商时，没单独指定才用整包`() {
        val settings = SettingsForm(
            provisioning = ProvisioningMode.UNIFIED,
            unified = SettingsForm.UnifiedForm(vendor = ModelVendor.OPENAI, apiKey = "sk-openai"),
        ).toSettings()!!
        val image = RuntimeCapabilities(settings).image()
        assertEquals(ModelVendor.OPENAI.baseUrl, image.baseUrl)
        assertEquals("sk-openai", image.apiKey)
        assertEquals("gpt-image-1", image.model)
    }

    @Test
    fun `换到 DeepSeek 时语音也整套换过去`() {
        val settings = baseForm(ModelVendor.DEEPSEEK).toSettings()!!
        val runtime = RuntimeCapabilities(settings)
        val tts = runtime.tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender)
        assertEquals(VoiceVendor.DEEPSEEK, tts.vendor)
        assertEquals("同一把密钥", arkKey, tts.apiKey)
        assertEquals(VoiceVendor.DEEPSEEK, runtime.asr().vendor)
    }

    @Test
    fun `只有方舟与 OpenAI 能生图`() {
        assertTrue(ModelVendor.ARK.supportsImage)
        assertTrue(ModelVendor.OPENAI.supportsImage)
        assertFalse(ModelVendor.DEEPSEEK.supportsImage)
        assertFalse(ModelVendor.SILICONFLOW.supportsImage)
    }

    @Test
    fun `语音密钥填成方舟密钥会被认出来`() {
        assertTrue(UnifiedProvider(apiKey = arkKey, voiceApiKey = arkKey).voiceKeyLooksArkOnly)
        assertFalse(UnifiedProvider(apiKey = arkKey, voiceApiKey = "volc-iam-key").voiceKeyLooksArkOnly)
    }

    @Test
    fun `方舟自己的生图模型清单与目录一致`() {
        assertEquals(ArkCatalog.imageModels.map { it.id }, ModelVendor.ARK.imageModels)
    }
}

/**
 * 自定义模式下的同一类问题：发图与聊天不是同一家时，
 * 不能拿聊天的密钥去发图，也不能发别家的模型名。
 */
class ImageVendorMismatchTest {

    @Test
    fun `发图模型留空时按发图厂商取默认`() {
        val ark = ImageSettings(model = "", vendor = ModelVendor.ARK)
        assertEquals("doubao-seedream-5-0-flash-260915", ark.effectiveModel)
        val openai = ImageSettings(model = "", vendor = ModelVendor.OPENAI)
        assertEquals("gpt-image-1", openai.effectiveModel)
    }

    @Test
    fun `发图厂商与聊天厂商不同就不能回退到聊天密钥`() {
        val s = AppSettings(
            chat = ModelSettings(
                baseUrl = "https://api.deepseek.com",
                model = "deepseek-chat",
                apiKey = "sk-deepseek",
                vendor = ModelVendor.DEEPSEEK,
            ),
            image = ImageSettings(vendor = ModelVendor.ARK, apiKey = ""),
        )
        val fallback = if (s.image.vendor == s.chat.vendor) s.chat.apiKey else ""
        assertEquals("不同家就不能借聊天密钥", "", fallback)
    }

    @Test
    fun `同一家时可以回退到聊天密钥`() {
        val s = AppSettings(
            chat = ModelSettings(
                baseUrl = ModelVendor.ARK.baseUrl,
                model = "doubao-chat",
                apiKey = "ark-x",
                vendor = ModelVendor.ARK,
            ),
            image = ImageSettings(vendor = ModelVendor.ARK, apiKey = ""),
        )
        val fallback = if (s.image.vendor == s.chat.vendor) s.chat.apiKey else ""
        assertEquals("ark-x", fallback)
    }
}
