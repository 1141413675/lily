package dev.lily.app.persona

import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.ImageSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 发图是**每个角色自己的**开关。
 *
 * 三态：开 / 关 / 跟随全局默认。
 * 「跟随」这一档很重要——全局改了默认值，不该把每个角色单独定过的都抹掉。
 */
class AgentProfileImageTest {

    private val shared = AppSettings(
        image = ImageSettings(enabled = true),
    )

    @Test
    fun `没单独定过时跟随全局`() {
        val profile = AgentProfile(id = "a", persona = PersonaSettings())
        assertTrue(profile.effectiveSettings(shared).image.enabled)
    }

    @Test
    fun `全局关掉时没定的角色也跟着关`() {
        val sharedOff = shared.copy(image = ImageSettings(enabled = false))
        val profile = AgentProfile(id = "a", persona = PersonaSettings())
        assertFalse(profile.effectiveSettings(sharedOff).image.enabled)
    }

    @Test
    fun `单独关了就是关`() {
        val profile = AgentProfile(id = "a", persona = PersonaSettings(), imagesEnabled = false)
        assertFalse(profile.effectiveSettings(shared).image.enabled)
    }

    @Test
    fun `全局关掉但这个角色单独开着就是开`() {
        val sharedOff = shared.copy(image = ImageSettings(enabled = false))
        val profile = AgentProfile(id = "a", persona = PersonaSettings(), imagesEnabled = true)
        assertTrue(profile.effectiveSettings(sharedOff).image.enabled)
    }

    @Test
    fun `只影响自己不影响别人`() {
        val off = AgentProfile(id = "a", persona = PersonaSettings(), imagesEnabled = false)
        val on = AgentProfile(id = "b", persona = PersonaSettings(), imagesEnabled = true)
        assertFalse(off.effectiveSettings(shared).image.enabled)
        assertTrue(on.effectiveSettings(shared).image.enabled)
    }

    @Test
    fun `发图之外的设置不受影响`() {
        val profile = AgentProfile(id = "a", persona = PersonaSettings(), imagesEnabled = false)
        val effective = profile.effectiveSettings(shared)
        assertEquals(shared.chat.model, effective.chat.model)
        assertEquals(shared.tts.vendor, effective.tts.vendor)
    }
}
