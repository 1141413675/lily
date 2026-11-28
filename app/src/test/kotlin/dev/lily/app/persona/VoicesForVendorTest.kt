package dev.lily.app.persona

import dev.lily.app.settings.VoiceVendor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 按厂商取音色清单。
 *
 * 豆包 2.0 与 3.0 的音色 id 完全不同，混用会直接报错——
 * 所以「选了哪家就给哪家的清单」这条必须钉住。
 */
class VoicesForVendorTest {

    @Test fun `doubao2 gives its own voices`() {
        val (female, male) = Voices.forVendor(VoiceVendor.DOUBAO)
        assertTrue(female.all { it.id.endsWith("_uranus_bigtts") })
        assertTrue(male.all { it.id.endsWith("_uranus_bigtts") })
        assertTrue(female.isNotEmpty() && male.isNotEmpty())
    }

    @Test fun `doubao3 gives the v3 voices`() {
        val (female, male) = Voices.forVendor(VoiceVendor.DOUBAO3)
        assertTrue(female.all { it.id.endsWith("_v3_uranus_bigtts") })
        assertTrue(male.all { it.id.endsWith("_v3_uranus_bigtts") })
        assertEquals(40, female.size)
        assertEquals(27, male.size)
    }

    @Test fun `the two doubao versions never share ids`() {
        val doubao2 = Voices.forVendor(VoiceVendor.DOUBAO)
        val doubao3 = Voices.forVendor(VoiceVendor.DOUBAO3)
        val ids2 = doubao2.first.map { it.id } + doubao2.second.map { it.id }
        val ids3 = doubao3.first.map { it.id } + doubao3.second.map { it.id }
        assertTrue(ids2.none { it in ids3 }, "2.0 与 3.0 的音色 id 不能重叠")
    }

    @Test fun `a doubao3 voice can be found by id`() {
        // 人设页的「当前音色」靠这个显示名字和性别；漏查 3.0 就会显示成一串原始 id。
        val v = Voices.of(Doubao3Voices.FEMALE.first().id)
        assertEquals(Doubao3Voices.FEMALE.first().id, v?.id)
        assertEquals(Doubao3Voices.FEMALE.first().label, v?.label)
    }

    @Test fun `siliconflow gives the cosyvoice voices`() {
        val (female, male) = Voices.forVendor(VoiceVendor.SILICONFLOW)
        assertTrue(female.all { it.id.startsWith("FunAudioLLM/") })
        assertTrue(male.all { it.id.startsWith("FunAudioLLM/") })
    }
}
