package dev.lily.app.ui

import dev.lily.app.settings.VoiceVendor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * 语音服务方的分组。
 *
 * 分组标题必须跟组里的内容对得上——把「只能朗读」混进「都行」那组，
 * 用户会以为豆包 3.0、MiniMax 这些也能做识别。
 */
class VoiceVendorGroupingTest {

    @Test
    fun vendorsAreSplitByCapability() {
        val (both, ttsOnly, asrOnly) = groupVoiceVendors(VoiceVendor.entries.toList())

        // 能朗读又能识别的
        assertTrue(both.contains(VoiceVendor.SILICONFLOW))
        assertTrue(both.contains(VoiceVendor.OPENAI))
        assertTrue(both.contains(VoiceVendor.GROQ))

        // 只能朗读的：豆包 3.0 没有流式识别接口
        assertTrue(ttsOnly.contains(VoiceVendor.DOUBAO3))
        assertTrue(ttsOnly.contains(VoiceVendor.MINIMAX))
        assertTrue(ttsOnly.contains(VoiceVendor.ELEVENLABS))

        // 没有哪一家是"只能识别"的
        assertTrue(asrOnly.isEmpty())
    }

    @Test
    fun everyVendorLandsInExactlyOneGroup() {
        val (both, ttsOnly, asrOnly) = groupVoiceVendors(VoiceVendor.entries.toList())
        val all = both + ttsOnly + asrOnly
        assertEquals(VoiceVendor.entries.size, all.size)
        assertEquals(VoiceVendor.entries.size, all.map { it.name }.distinct().size)
    }

    @Test
    fun noVendorIsInTheBothGroupWithoutBothCapabilities() {
        val (both, _, _) = groupVoiceVendors(VoiceVendor.entries.toList())
        both.forEach {
            assertTrue(it.supportsTts && it.supportsAsr, "${it.displayName} 不该在「都行」那组")
        }
    }
}
