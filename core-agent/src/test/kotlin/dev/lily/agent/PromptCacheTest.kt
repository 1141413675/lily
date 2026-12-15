package dev.lily.agent

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 稳定段边界只用于厂商前缀缓存：必须切在时间/关系这些每轮变化的内容之前。 */
class PromptCacheTest {
    @Test
    fun `system prompt exposes a stable prefix and hides the marker`() = runTest {
        val h = Harness()
        h.chat.reply("好")

        h.agent.handle("在吗", h.events, h.stop)

        val request = h.chat.requests.first()
        val system = request.messages.first().text
        assertFalse(system.contains("\u0000lily-cache-break\u0000"))
        assertTrue(request.cachePrefixChars > 0)
        assertTrue(request.cachePrefixChars < system.length)

        val stable = system.take(request.cachePrefixChars)
        val volatile = system.drop(request.cachePrefixChars)
        assertTrue(stable.startsWith(Prompts.DEFAULT_PERSONA.trim()))
        assertTrue(Prompts.NOW_HEADER in volatile)
    }
}
