package dev.lily.agent

import dev.lily.api.AgentEvent
import dev.lily.api.ToolCall
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 健康数据接入 agent 的两条路：
 * - 有数据时给工具（她能主动查）与上下文（她能主动关心）；
 * - 没数据时两样都没有——她不该假装读得到。
 */
class HealthToolTest {

    @Test
    fun `没接健康数据时既没有工具也没有上下文`() = runTest {
        val h = Harness()
        h.chat.reply("早")

        h.agent.handle("你好", h.events, h.stop)

        val request = h.chat.requests[0]
        assertFalse(AgentTools.HEALTH_QUERY in request.tools.map { it.name })
        assertFalse("用户今天的健康" in request.messages[0].text)
    }

    @Test
    fun `接上后工具出现在清单里`() = runTest {
        val h = Harness(healthQuery = { _, _ -> "8000 步" })
        h.chat.reply("早")

        h.agent.handle("你好", h.events, h.stop)

        assertTrue(AgentTools.HEALTH_QUERY in h.chat.requests[0].tools.map { it.name })
    }

    @Test
    fun `健康小节会注入对话上下文`() = runTest {
        val h = Harness(
            healthQuery = { _, _ -> "8000 步" },
            healthContext = { "## 用户今天的健康\n- 8000 步" },
        )
        h.chat.reply("早")

        h.agent.handle("你好", h.events, h.stop)

        val system = h.chat.requests[0].messages[0].text
        assertTrue("8000 步" in system)
        // 规矩也要给：她只观察，不下结论。
        assertTrue("不是诊断" in system)
    }

    @Test
    fun `工具能查出健康数据`() = runTest {
        val h = Harness(healthQuery = { metric, _ -> "查 $metric 的结果" })
        h.chat.tools(ToolCall("c1", AgentTools.HEALTH_QUERY, """{"metric":"steps"}"""))
            .reply("你今天走了 8000 步。")

        h.agent.handle("我今天走了多少步", h.events, h.stop)

        val result = h.chat.requests[1].messages.last().text
        assertTrue("查 steps 的结果" in result)
        assertEquals(listOf("你今天走了 8000 步。"), h.events.of<AgentEvent.Reply>().map { it.text })
    }

    @Test
    fun `缺少参数时给出可读的错误`() = runTest {
        val h = Harness(healthQuery = { _, _ -> "" })
        h.chat.tools(ToolCall("c1", AgentTools.HEALTH_QUERY, "{}"))
            .reply("没查成。")

        h.agent.handle("查一下", h.events, h.stop)

        val result = h.chat.requests[1].messages.last().text
        assertTrue("参数错误" in result)
    }
}
