package dev.lily.app.settings

import dev.lily.app.persona.Gender
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 换引擎后人设里残留的旧音色，必须被换回新引擎的默认音色。
 *
 * 实际踩过的坑：从硅基切到豆包 3.0，人设里还留着硅基复刻的 `speech:...`，
 * 合成直接失败。
 */
class TtsVendorSwitchTest {

    private fun tts(vendor: VoiceVendor) = TtsSettings(vendor = vendor)

    @Test fun `switching to doubao3 drops the leftover siliconflow clone`() {
        val s = tts(VoiceVendor.DOUBAO3)
        val req = s.request("speech:liyiv1AbCdEf", Gender.FEMALE)
        assertEquals(VoiceVendor.DOUBAO3, req.vendor)
        assertTrue(
            req.voice.endsWith("_v3_uranus_bigtts"),
            "应回落到豆包 3.0 的默认音色，实际是 ${req.voice}",
        )
    }

    @Test fun `switching to doubao3 keeps a doubao3 clone`() {
        val s = tts(VoiceVendor.DOUBAO3)
        val req = s.request("LilyVoice1a2b3c4d", Gender.FEMALE)
        assertEquals("LilyVoice1a2b3c4d", req.voice)
    }

    @Test fun `switching to doubao3 drops the leftover doubao2 voice`() {
        val s = tts(VoiceVendor.DOUBAO3)
        val req = s.request("zh_female_gaolengyujie_uranus_bigtts", Gender.FEMALE)
        assertTrue(
            req.voice.endsWith("_v3_uranus_bigtts"),
            "2.0 的音色不能喂给 3.0，实际是 ${req.voice}",
        )
    }

    @Test fun `doubao2 voice with a same-name doubao3 voice is mapped`() {
        // 同名音色直接沿用，不要把用户的音色换成默认。
        val req = tts(VoiceVendor.DOUBAO3).request("zh_female_tvbnv_uranus_bigtts", Gender.FEMALE)
        assertEquals("multi_female_tvbnv_v3_uranus_bigtts", req.voice)
    }

    @Test fun `switching to siliconflow drops the leftover doubao3 clone`() {
        val s = tts(VoiceVendor.SILICONFLOW)
        val req = s.request("LilyVoice1a2b3c4d", Gender.MALE)
        assertTrue(
            req.voice.startsWith("FunAudioLLM/"),
            "应回落到硅基的默认音色，实际是 ${req.voice}",
        )
    }

    @Test fun `switching to doubao2 drops the leftover siliconflow clone`() {
        val s = tts(VoiceVendor.DOUBAO)
        val req = s.request("speech:liyiv1AbCdEf", Gender.FEMALE)
        assertTrue(
            req.voice.endsWith("_uranus_bigtts"),
            "应回落到豆包 2.0 的默认音色，实际是 ${req.voice}",
        )
    }

    @Test fun `a matching voice is kept as is`() {
        val s = tts(VoiceVendor.DOUBAO3)
        val req = s.request("multi_female_tuanzi_v3_uranus_bigtts", Gender.FEMALE)
        assertEquals("multi_female_tuanzi_v3_uranus_bigtts", req.voice)
    }
}
