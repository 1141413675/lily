package dev.lily.app.persona

import dev.lily.app.settings.VoiceVendor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 音色归属：换引擎后，人设里残留的旧音色不能被喂给新引擎。
 *
 * 这是实际踩过的坑——从硅基切到豆包 3.0，人设里还留着硅基复刻的
 * `speech:...`，合成直接失败。
 */
class VoiceVendorOfTest {

    @Test fun `siliconflow clone belongs to siliconflow`() {
        assertEquals(VoiceVendor.SILICONFLOW, Voices.vendorOf("speech:liyiv1AbCdEf"))
    }

    @Test fun `doubao3 clone belongs to doubao3`() {
        assertEquals(VoiceVendor.DOUBAO3, Voices.vendorOf("LilyVoice1a2b3c4d"))
    }

    @Test fun `official voices belong to their own vendor`() {
        assertEquals(VoiceVendor.DOUBAO, Voices.vendorOf("zh_female_gaolengyujie_uranus_bigtts"))
        assertEquals(VoiceVendor.DOUBAO3, Voices.vendorOf("multi_female_tuanzi_v3_uranus_bigtts"))
        assertEquals(VoiceVendor.SILICONFLOW, Voices.vendorOf("FunAudioLLM/CosyVoice2-0.5B:claire"))
    }

    @Test fun `the two doubao versions never get mixed up`() {
        assertNull(Voices.vendorOf("zh_female_gaolengyujie_uranus_bigtts").takeIf { it == VoiceVendor.DOUBAO3 })
        assertEquals(VoiceVendor.DOUBAO, Voices.vendorOf("zh_female_gaolengyujie_uranus_bigtts"))
        assertEquals(VoiceVendor.DOUBAO3, Voices.vendorOf("multi_female_tuanzi_v3_uranus_bigtts"))
    }

    @Test fun `unknown ids belong to nobody`() {
        assertNull(Voices.vendorOf(""))
        assertNull(Voices.vendorOf("   "))
        assertNull(Voices.vendorOf("alloy"))
    }
}
