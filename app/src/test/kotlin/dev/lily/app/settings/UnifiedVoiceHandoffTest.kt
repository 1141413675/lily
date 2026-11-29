package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 一体化接法下的语音接管规则。
 *
 * 方舟的 `ark-` 密钥只对方舟模型有效，调不了豆包语音——所以语音必须用
 * 火山引擎 IAM 的账号级密钥，而且没填语音密钥时**不能**动用户自己配好的朗读。
 */
class UnifiedVoiceHandoffTest {

    private val arkKey = "ark-0123456789"
    private val voiceKey = "volc-voice-account-key"

    private fun form(unified: SettingsForm.UnifiedForm) = SettingsForm(
        provisioning = ProvisioningMode.UNIFIED,
        unified = unified,
        tts = SettingsForm.TtsForm(
            vendor = VoiceVendor.DOUBAO,
            byVendor = mapOf(
                VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                    baseUrl = VoiceSettings.DOUBAO_BASE_URL,
                    model = VoiceSettings.DOUBAO_RESOURCE_ID,
                    apiKey = voiceKey,
                    resourceId = VoiceSettings.DOUBAO_RESOURCE_ID,
                ),
            ),
        ),
    )

    @Test
    fun `没填语音密钥时也不覆盖用户自己的密钥`() {
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey))
        val effective = f.applyUnified()
        assertEquals("用户自己的语音密钥要留着", voiceKey, effective.tts.active.apiKey)
        // 方舟的 ark- 密钥绝不能混进语音配置
        assertFalse(effective.tts.active.apiKey.contains(arkKey))
    }

    @Test
    fun `选了豆包新版时朗读就切过去，哪怕没填语音密钥`() {
        // 选哪一代语音是模型选择，与有没有密钥无关——
        // 之前两者被绑在一起，用户选了 3.0 却又变回 2.0。
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey, ttsVendor = VoiceVendor.DOUBAO3))
        val effective = f.applyUnified()
        assertEquals(VoiceVendor.DOUBAO3, effective.tts.vendor)
        assertEquals("https://voice.cn-beijing.volces.com", effective.tts.active.baseUrl)
        assertEquals("doubao-seed-tts-3.0", effective.tts.active.model)
        // 密钥沿用用户已有的那把（2.0 与 3.0 共用同一把火山语音 Key）
        assertEquals(voiceKey, effective.tts.active.apiKey)
    }

    @Test
    fun `从豆包旧版切到新版时旧密钥会带过去`() {
        val f = SettingsForm(
            provisioning = ProvisioningMode.UNIFIED,
            unified = SettingsForm.UnifiedForm(apiKey = arkKey, ttsVendor = VoiceVendor.DOUBAO3),
            tts = SettingsForm.TtsForm(
                vendor = VoiceVendor.DOUBAO,
                byVendor = mapOf(
                    VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                        baseUrl = VoiceSettings.DOUBAO_BASE_URL,
                        model = VoiceSettings.DOUBAO_RESOURCE_ID,
                        apiKey = voiceKey,
                    ),
                ),
            ),
        )
        val effective = f.applyUnified()
        assertEquals(VoiceVendor.DOUBAO3, effective.tts.vendor)
        assertEquals(voiceKey, effective.tts.active.apiKey)
    }

    @Test
    fun `填了语音密钥才接管朗读`() {
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey, voiceApiKey = voiceKey))
        val effective = f.applyUnified()
        assertEquals(VoiceVendor.DOUBAO, effective.tts.vendor)
        assertEquals(voiceKey, effective.tts.active.apiKey)
    }

    @Test
    fun `方舟密钥不会被写进朗读`() {
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey, voiceApiKey = voiceKey))
        val effective = f.applyUnified()
        assertFalse("方舟密钥不能混进语音配置", effective.tts.active.apiKey.contains(arkKey))
    }

    @Test
    fun `选豆包新版时朗读地址与模型都换过去`() {
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey, voiceApiKey = voiceKey, ttsVendor = VoiceVendor.DOUBAO3))
        val effective = f.applyUnified()
        assertEquals(VoiceVendor.DOUBAO3, effective.tts.vendor)
        assertEquals("https://voice.cn-beijing.volces.com", effective.tts.active.baseUrl)
        assertEquals("doubao-seed-tts-3.0", effective.tts.active.model)
        // 3.0 不需要模型版本头
        assertEquals("", effective.tts.active.resourceId)
    }

    @Test
    fun `选豆包旧版时保留模型版本头`() {
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey, voiceApiKey = voiceKey, ttsVendor = VoiceVendor.DOUBAO))
        val effective = f.applyUnified()
        assertEquals(VoiceSettings.DOUBAO_BASE_URL, effective.tts.active.baseUrl)
        assertEquals(VoiceSettings.DOUBAO_RESOURCE_ID, effective.tts.active.resourceId)
    }

    @Test
    fun `语音密钥存在与否互不影响模型密钥`() {
        val f = form(SettingsForm.UnifiedForm(apiKey = arkKey, voiceApiKey = voiceKey))
        val effective = f.applyUnified()
        assertEquals(arkKey, effective.chat.apiKey)
    }

    @Test
    fun `一键判别是否配好`() {
        assertTrue(UnifiedProvider(apiKey = arkKey).enabled)
        assertFalse(UnifiedProvider(apiKey = arkKey).voiceEnabled)
        assertTrue(UnifiedProvider(apiKey = arkKey, voiceApiKey = voiceKey).voiceEnabled)
    }
}
