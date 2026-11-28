package dev.lily.app.settings

import android.content.Context
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/**
 * 存盘往返：当前选的是哪家语音服务方，必须留下来。
 *
 * 实际踩过的坑：朗读选了豆包 3.0，重启后又变回硅基——
 * 存的时候只写了各家的配置，没写「当前是哪家」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SettingsVoiceVendorRoundTripTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    private fun store(name: String) = SettingsStore(
        context.getSharedPreferences("plain-$name", Context.MODE_PRIVATE),
        context.getSharedPreferences("secret-$name", Context.MODE_PRIVATE),
    )

    @Test fun `the chosen tts vendor survives a restart`() {
        val s = store("tts-vendor")
        val current = s.current
        s.save(
            current.copy(
                tts = current.tts.copy(vendor = VoiceVendor.DOUBAO3),
                asr = current.asr.copy(vendor = VoiceVendor.DOUBAO),
            ),
        )
        val reloaded = store("tts-vendor").current
        assertEquals(VoiceVendor.DOUBAO3, reloaded.tts.vendor)
        assertEquals(VoiceVendor.DOUBAO, reloaded.asr.vendor)
    }

    @Test fun `each vendor round trips`() {
        val s = store("tts-each")
        for (vendor in VoiceVendor.entries) {
            val current = s.current
            s.save(current.copy(tts = current.tts.copy(vendor = vendor)))
            assertEquals(vendor, store("tts-each").current.tts.vendor, "$vendor 没能存回来")
        }
    }
}
