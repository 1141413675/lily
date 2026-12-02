package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 实时通道的配置迁移。
 *
 * 迁移前装的是阿里云 DashScope 的实时通道（`qwen-omni-turbo-realtime`），
 * 现在实时通道走豆包 3.0——地址、模型、握手头都不同，留着旧配置必然连不上。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class RealtimeMigrationTest {

    private val context: android.content.Context =
        org.robolectric.RuntimeEnvironment.getApplication()

    private fun store() = SettingsStore(
        context.getSharedPreferences("plain-rt", android.content.Context.MODE_PRIVATE),
        context.getSharedPreferences("secret-rt", android.content.Context.MODE_PRIVATE),
    )

    @Test
    fun `阿里云的老配置会被换成豆包新一代`() {
        val store = store()
        // 存一份阿里云的老配置
        store.save(
            store.current.copy(
                realtime = VoiceSettings(
                    baseUrl = "wss://dashscope.aliyuncs.com/api-ws/v1/realtime",
                    model = "qwen-omni-turbo-realtime",
                    apiKey = "dashscope-key",
                    voice = "zh_male_kailangdidi_uranus_bigtts",
                ),
            ),
        )

        val reloaded = store().current

        assertEquals(VoiceSettings.DEFAULT_REALTIME_BASE_URL, reloaded.realtime.baseUrl)
        assertEquals(VoiceSettings.DEFAULT_REALTIME_MODEL, reloaded.realtime.model)
        assertEquals(VoiceSettings.DEFAULT_REALTIME_VOICE, reloaded.realtime.voice)
        assertFalse("地址里不该再有阿里云", reloaded.realtime.baseUrl.contains("dashscope"))
    }

    @Test
    fun `已经是豆包的配置不会被改动`() {
        val store = store()
        store.save(
            store.current.copy(
                realtime = VoiceSettings(
                    baseUrl = VoiceSettings.DEFAULT_REALTIME_BASE_URL,
                    model = VoiceSettings.DEFAULT_REALTIME_MODEL,
                    apiKey = "volc-key",
                    voice = VoiceSettings.DEFAULT_REALTIME_VOICE,
                ),
            ),
        )

        val reloaded = store().current

        assertEquals(VoiceSettings.DEFAULT_REALTIME_BASE_URL, reloaded.realtime.baseUrl)
        assertEquals("volc-key", reloaded.realtime.apiKey)
    }

    @Test
    fun `选豆包新一代后朗读真的切过去`() {
        val settings = SettingsForm(
            provisioning = ProvisioningMode.UNIFIED,
            unified = SettingsForm.UnifiedForm(
                apiKey = "ark-key",
                ttsVendor = VoiceVendor.DOUBAO3,
            ),
            tts = SettingsForm.TtsForm(
                vendor = VoiceVendor.DOUBAO,
                byVendor = mapOf(
                    VoiceVendor.DOUBAO to SettingsForm.VoiceForm(
                        baseUrl = VoiceSettings.DOUBAO_BASE_URL,
                        model = VoiceSettings.DOUBAO_RESOURCE_ID,
                        apiKey = "volc-voice-key",
                    ),
                ),
            ),
        )
        val saved = settings.toSettings()!!
        val runtime = RuntimeCapabilities(saved)
        val tts = runtime.tts(dev.lily.app.persona.PersonaSettings().voice, dev.lily.app.persona.PersonaSettings().gender)
        assertEquals(VoiceVendor.DOUBAO3, tts.vendor)
        assertEquals("doubao-seed-tts-3.0", tts.model)
        // 旧密钥要带过去：豆包 2.0 与 3.0 共用同一把火山语音 Key
        assertEquals("volc-voice-key", tts.apiKey)
        assertTrue(tts.baseUrl.contains("voice.cn-beijing"))
    }
}
