package dev.lily.app.persona

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 豆包 2.0 / 3.0 音色映射：同名款能对上就沿用，对不上要给可读提示。
 */
class DoubaoVoiceMapTest {

    @Test
    fun `同名音色映射到 3_0`() {
        assertEquals(
            "multi_female_tvbnv_v3_uranus_bigtts",
            DoubaoVoiceMap.to3("zh_female_tvbnv_uranus_bigtts"),
        )
        assertEquals(
            "multi_male_m191_v3_uranus_bigtts",
            DoubaoVoiceMap.to3("zh_male_m191_uranus_bigtts"),
        )
        assertEquals(
            "multi_female_wenrouxiaoya_v3_uranus_bigtts",
            DoubaoVoiceMap.to3("zh_female_wenrouxiaoya_uranus_bigtts"),
        )
    }

    @Test
    fun `没有同名款就不硬凑`() {
        assertNull(DoubaoVoiceMap.to3("zh_female_vv_uranus_bigtts"))
        assertNull(DoubaoVoiceMap.to3("zh_female_gaolengyujie_uranus_bigtts"))
        assertNull(DoubaoVoiceMap.to3("speech:clone-abc"))
        assertNull(DoubaoVoiceMap.to3(""))
    }

    @Test
    fun `映射不到时给出可读提示而不是静默换音色`() {
        val resolved = DoubaoVoiceMap.resolve3("zh_female_vv_uranus_bigtts", Gender.FEMALE)
        assertEquals(Voices.doubao3Default(Gender.FEMALE), resolved.voice)
        val notice = resolved.notice
        assertNotNull("映射不到必须有提示", notice)
        assertTrue("提示里要能认出原音色：$notice", notice!!.contains("Vivi"))
        assertTrue("提示里要给替代音色：$notice", notice.contains("3.0"))
    }

    @Test
    fun `映射得到时不留提示`() {
        val resolved = DoubaoVoiceMap.resolve3("zh_female_tvbnv_uranus_bigtts", Gender.FEMALE)
        assertEquals("multi_female_tvbnv_v3_uranus_bigtts", resolved.voice)
        assertNull(resolved.notice)
    }

    @Test
    fun `已经是 3_0 音色或复刻音色就原样保留`() {
        val official = DoubaoVoiceMap.resolve3("multi_male_m191_v3_uranus_bigtts", Gender.MALE)
        assertEquals("multi_male_m191_v3_uranus_bigtts", official.voice)
        assertNull(official.notice)

        val clone = DoubaoVoiceMap.resolve3("LilyVoice1a2b3c4d", Gender.FEMALE)
        assertEquals("LilyVoice1a2b3c4d", clone.voice)
        assertNull(clone.notice)
    }

    @Test
    fun `回落 2_0 时尽量保住同一个声音`() {
        assertEquals(
            "zh_female_tvbnv_uranus_bigtts",
            DoubaoVoiceMap.to2("multi_female_tvbnv_v3_uranus_bigtts"),
        )
        assertNull(DoubaoVoiceMap.to2("multi_male_m208_v3_uranus_bigtts"))
        assertEquals(
            Voices.doubaoDefault(Gender.MALE),
            DoubaoVoiceMap.resolve2("multi_male_m208_v3_uranus_bigtts", Gender.MALE).voice,
        )
        // 2.0 的音色本来就是 2.0，直接原样用。
        assertEquals(
            "zh_male_m191_uranus_bigtts",
            DoubaoVoiceMap.resolve2("zh_male_m191_uranus_bigtts", Gender.MALE).voice,
        )
    }
}
