package dev.lily.app.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 切换语音服务方时的两条规矩：
 *
 * 1. 豆包 2.0 与豆包 3.0 共用一把火山引擎语音账号级密钥（都走 `X-Api-Key`），
 *    切过去不该让人重新填。
 * 2. 当前选中的那家必须真的落盘，否则下次进来它的地址与密钥会消失。
 */
class VoiceKeyHandoffTest {

    private val arkKey = "volc-voice-key-should-not-leak"

    private fun form(tts: SettingsForm.TtsForm) = tts

    @Test
    fun `切到豆包新版会带上旧版已填的密钥`() {
        val two = SettingsForm.VoiceForm(
            baseUrl = "wss://openspeech.bytedance.com/api/v3/tts/bidirection",
            model = "seed-tts-2.0",
            apiKey = arkKey,
        )
        val tts = SettingsForm.TtsForm(
            vendor = VoiceVendor.DOUBAO,
            byVendor = mapOf(VoiceVendor.DOUBAO to two),
        )

        val three = tts.formOf(VoiceVendor.DOUBAO3)

        assertEquals(arkKey, three.apiKey)
        // 地址与模型仍取 3.0 自己的预设，不能被 2.0 的带偏
        assertEquals("https://voice.cn-beijing.volces.com", three.baseUrl)
        assertEquals("doubao-seed-tts-3.0", three.model)
    }

    @Test
    fun `没有密钥时不硬塞空串`() {
        val tts = SettingsForm.TtsForm(vendor = VoiceVendor.DOUBAO3)
        assertEquals("", tts.formOf(VoiceVendor.DOUBAO3).apiKey)
    }

    @Test
    fun `不同作用域的厂商不共用密钥`() {
        val silicon = SettingsForm.VoiceForm(
            baseUrl = "https://api.siliconflow.cn/v1",
            model = "FunAudioLLM/CosyVoice2-0.5B",
            apiKey = "sk-silicon-only",
        )
        val tts = SettingsForm.TtsForm(
            vendor = VoiceVendor.SILICONFLOW,
            byVendor = mapOf(VoiceVendor.SILICONFLOW to silicon),
        )
        assertEquals("", tts.formOf(VoiceVendor.DOUBAO3).apiKey)
        assertEquals("", tts.formOf(VoiceVendor.OPENAI).apiKey)
    }

    @Test
    fun `当前选中的厂商会落盘`() {
        val tts = SettingsForm.TtsForm(vendor = VoiceVendor.DOUBAO3)
        val saved = tts.toSettings()
        assertTrue("当前厂商必须在 byVendor 里", saved.byVendor.containsKey(VoiceVendor.DOUBAO3))
        assertEquals(VoiceVendor.DOUBAO3, saved.vendor)
    }

    @Test
    fun `当前厂商落盘时带上借来的密钥`() {
        val two = SettingsForm.VoiceForm(
            baseUrl = "wss://openspeech.bytedance.com/api/v3/tts/bidirection",
            model = "seed-tts-2.0",
            apiKey = arkKey,
        )
        val tts = SettingsForm.TtsForm(
            vendor = VoiceVendor.DOUBAO3,
            byVendor = mapOf(VoiceVendor.DOUBAO to two),
        )
        val saved = tts.toSettings()
        assertEquals(arkKey, saved.byVendor.getValue(VoiceVendor.DOUBAO3).apiKey)
        // 2.0 自己的配置也还在，切回去不用重填
        assertEquals(arkKey, saved.byVendor.getValue(VoiceVendor.DOUBAO).apiKey)
    }

    @Test
    fun `识别也走同一套规矩`() {
        val doubao = SettingsForm.VoiceForm(
            baseUrl = "wss://openspeech.bytedance.com/api/v3/sauc/bigmodel_async",
            model = "volc.seedasr.sauc.duration",
            apiKey = arkKey,
        )
        val asr = SettingsForm.AsrForm(
            vendor = VoiceVendor.DOUBAO,
            byVendor = mapOf(VoiceVendor.DOUBAO to doubao),
        )
        assertEquals(arkKey, asr.formOf(VoiceVendor.DOUBAO).apiKey)
        assertTrue(asr.toSettings().byVendor.containsKey(VoiceVendor.DOUBAO))
    }

    @Test
    fun `作用域划分正确`() {
        assertEquals(
            listOf(VoiceVendor.DOUBAO),
            VoiceVendor.sameScope(VoiceVendor.DOUBAO3),
        )
        assertTrue(VoiceVendor.sameScope(VoiceVendor.SILICONFLOW).isEmpty())
    }
}
