package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 一把密钥能不能通用。
 *
 * 火山引擎有两类「一把 Key」：
 * - **IAM API Key**（IAM 控制台创建、归属 IAM 用户）：官方明确说可以跨产品复用，
 *   包括火山方舟和豆包语音——所以它一把就能管聊天、发图、朗读、识别、通话。
 * - **方舟 API Key**（ark- 开头）：只对方舟内有效，**调不了豆包语音**。
 *
 * 所以语音的密钥要按上面那把的种类来定。
 */
class OneKeyForAllTest {

    private val iamKey = "iam-api-key-should-work-everywhere"
    private val arkKey = "ark-0123456789abcdef"
    private val voiceKey = "speech-console-key"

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
                ),
            ),
        ),
        asr = SettingsForm.AsrForm(
            vendor = VoiceVendor.DOUBAO,
            byVendor = mapOf(
                VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                    baseUrl = VoiceSettings.DOUBAO_ASR_BASE_URL,
                    model = VoiceSettings.DOUBAO_ASR_RESOURCE_ID,
                    apiKey = voiceKey,
                ),
            ),
        ),
    )

    private fun runtime(unified: SettingsForm.UnifiedForm): Pair<RoleSettings, RuntimeCapabilities> {
        val settings = form(unified).toSettings()!!
        val role = roleSettings(base = settings)
        return role to role.runtime
    }

    private fun RuntimeCapabilities.ttsOf(settings: RoleSettings) =
        tts(settings.persona.voice, settings.persona.gender)

    @Test
    fun `IAM 的 API Key 一把通吃方舟与语音`() {
        val (settings, runtime) = runtime(SettingsForm.UnifiedForm(apiKey = iamKey))
        val tts = runtime.ttsOf(settings)
        assertEquals("朗读用同一把", iamKey, tts.apiKey)
        assertEquals("识别也用同一把", iamKey, runtime.asr().active.apiKey)
        assertEquals("模型调用用同一把", iamKey, runtime.chat().apiKey)
    }

    @Test
    fun `方舟密钥不会拿去调语音`() {
        val (settings, runtime) = runtime(SettingsForm.UnifiedForm(apiKey = arkKey))
        val tts = runtime.ttsOf(settings)
        assertEquals("语音沿用自定义区那把", voiceKey, tts.apiKey)
        assertEquals(voiceKey, runtime.asr().active.apiKey)
        // 模型调用当然用方舟那把
        assertEquals(arkKey, runtime.chat().apiKey)
    }

    @Test
    fun `单独填了语音密钥就以它为准`() {
        val (settings, runtime) = runtime(
            SettingsForm.UnifiedForm(apiKey = iamKey, voiceApiKey = voiceKey),
        )
        assertEquals(voiceKey, runtime.ttsOf(settings).apiKey)
        assertEquals(voiceKey, runtime.asr().active.apiKey)
    }

    @Test
    fun `切到三代会换用三代的音色`() {
        // 之前停在 2.0，音色是 2.0 体系的；切到 3.0 后不能沿用它，
        // 否则服务端回「resource ID is mismatched with speaker」。
        val saved = SettingsForm(
            provisioning = ProvisioningMode.UNIFIED,
            unified = SettingsForm.UnifiedForm(
                apiKey = iamKey,
                ttsVendor = VoiceVendor.DOUBAO3,
                ttsModel = "doubao-seed-tts-3.0",
            ),
            tts = SettingsForm.TtsForm(
                vendor = VoiceVendor.DOUBAO,
                byVendor = mapOf(
                    VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                        baseUrl = VoiceSettings.DOUBAO_BASE_URL,
                        model = VoiceSettings.DOUBAO_RESOURCE_ID,
                        apiKey = voiceKey,
                        voice = "zh_female_vv_uranus_bigtts",
                    ),
                ),
            ),
        ).toSettings()!!
        val tts = roleSettings(base = saved).runtime.ttsOf(roleSettings(base = saved))
        assertEquals(VoiceVendor.DOUBAO3, tts.vendor)
        assertEquals(
            "三代的音色不能是二代的",
            VoiceVendor.DOUBAO3.fallbackVoice,
            tts.voice,
        )
        assertEquals("multi_female_tuanzi_v3_uranus_bigtts", VoiceVendor.DOUBAO3.fallbackVoice)
    }

    @Test
    fun `停在二代就用二代音色`() {
        val saved = SettingsForm(
            provisioning = ProvisioningMode.UNIFIED,
            unified = SettingsForm.UnifiedForm(
                apiKey = iamKey,
                ttsVendor = VoiceVendor.DOUBAO,
                ttsModel = "seed-tts-2.0",
            ),
            tts = SettingsForm.TtsForm(
                vendor = VoiceVendor.DOUBAO3,
                byVendor = mapOf(
                    VoiceVendor.DOUBAO3 to SettingsForm.VoiceForm(
                        baseUrl = VoiceVendor.DOUBAO3.ttsBaseUrl,
                        model = "doubao-seed-tts-3.0",
                        apiKey = voiceKey,
                        voice = "multi_female_tuanzi_v3_uranus_bigtts",
                    ),
                ),
            ),
        ).toSettings()!!
        val tts = roleSettings(base = saved).runtime.ttsOf(roleSettings(base = saved))
        assertEquals(VoiceVendor.DOUBAO, tts.vendor)
        assertEquals(VoiceVendor.DOUBAO.fallbackVoice, tts.voice)
    }

    @Test
    fun `选哪一代语音与密钥无关`() {
        val (settings, runtime) = runtime(
            SettingsForm.UnifiedForm(apiKey = iamKey, ttsVendor = VoiceVendor.DOUBAO3),
        )
        val tts = runtime.ttsOf(settings)
        assertEquals(VoiceVendor.DOUBAO3, tts.vendor)
        assertEquals(iamKey, tts.apiKey)
        assertEquals("doubao-seed-tts-3.0", tts.model)
    }
}
