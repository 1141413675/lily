package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 统一面板的字段要能存住。
 *
 * 保存后界面会用 `SettingsForm.of(已保存的设置)` 重建整个表单。
 * 如果重建时漏搬字段，用户就会看到「输入了，点记住，又自己没了」——
 * 语音密钥和朗读代际都踩过这个坑。
 */
class UnifiedFormRoundTripTest {

    @Test
    fun `语音密钥存住`() {
        val provider = UnifiedProvider(
            vendor = ModelVendor.ARK,
            apiKey = "ark-example",
            voiceApiKey = "speech-example",
        )
        val form = SettingsForm.UnifiedForm.of(provider)
        assertEquals("speech-example", form.voiceApiKey)
        // 再来回一轮也不能丢
        assertEquals("speech-example", form.toSettings().voiceApiKey)
    }

    @Test
    fun `朗读代际存住`() {
        val provider = UnifiedProvider(
            vendor = ModelVendor.ARK,
            apiKey = "ark-example",
            ttsVendor = VoiceVendor.DOUBAO3,
            ttsModel = "doubao-seed-tts-3.0",
        )
        val form = SettingsForm.UnifiedForm.of(provider)
        assertEquals(VoiceVendor.DOUBAO3, form.ttsVendor)
        assertEquals("doubao-seed-tts-3.0", form.ttsModel)
    }

    @Test
    fun `管控面凭证存住`() {
        val provider = UnifiedProvider(
            accessKeyId = "AKLTxxx",
            secretAccessKey = "secretxxx",
            asrModel = "asr-id",
        )
        val form = SettingsForm.UnifiedForm.of(provider)
        assertEquals("AKLTxxx", form.accessKeyId)
        assertEquals("secretxxx", form.secretAccessKey)
        assertEquals("asr-id", form.asrModel)
    }

    @Test
    fun `保存再打开：语音密钥既在表单也在生效的朗读配置里`() {
        // 用户在统一面板填了语音密钥，点「记住」。
        val edited = SettingsForm.UnifiedForm(
            vendor = ModelVendor.ARK,
            apiKey = "ark-example",
            voiceApiKey = "speech-example",
            ttsVendor = VoiceVendor.DOUBAO,
        )
        // 保存：转成设置 → 存 → 再读回来重建表单（界面就是这样刷新自己的）。
        val stored = edited.toSettings()
        val reloaded = SettingsForm.UnifiedForm.of(stored)
        assertEquals("speech-example", reloaded.voiceApiKey)

        // 重建后的表单再算一次生效配置，语音密钥要用上。
        val saved = SettingsForm(
            provisioning = ProvisioningMode.UNIFIED,
            unified = reloaded,
            tts = SettingsForm.TtsForm(
                vendor = VoiceVendor.DOUBAO,
                byVendor = mapOf(
                    VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                        baseUrl = VoiceSettings.DOUBAO_BASE_URL,
                        model = VoiceSettings.DOUBAO_RESOURCE_ID,
                        apiKey = "old-speech-key",
                    ),
                ),
            ),
        ).toSettings()!!
        val runtime = RuntimeCapabilities(saved)
        assertEquals("speech-example", runtime.tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender).apiKey)
    }
}
