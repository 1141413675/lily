package dev.lily.agent

import dev.lily.agent.StyleSamplePicker.isUsable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 少样本的挑选规则。
 *
 * 挑得不好会适得其反——模型会照着示例学，包括它的缺点。
 */
class StyleSamplePickerTest {

    private fun sample(user: String, reply: String) = StyleSample(user, reply)

    @Test
    fun `太短太长的不当范例`() {
        val samples = listOf(
            sample("早", "嗯，在。"),
            sample("在吗", "在的，你说。"),
            sample("讲个长故事", "从前".repeat(80)),
        )
        val picked = StyleSamplePicker.pick(samples, limit = 3)
        assertTrue("不该收太短的", picked.none { it.reply.length < 4 })
        assertTrue("不该收太长的", picked.none { it.reply.length > 120 })
    }

    @Test
    fun `带失败痕迹的不当范例`() {
        val samples = listOf(
            sample("查一下", "工具执行失败：连不上"),
            sample("你好", "我在的，你说。"),
        )
        val picked = StyleSamplePicker.pick(samples, limit = 5)
        assertEquals(1, picked.size)
        assertEquals("我在的，你说。", picked.first().reply)
    }

    @Test
    fun `开头一样的一堆只留一条`() {
        // 前 6 个字完全一样——这是同一个模板换了个说法。
        val samples = (1..5).map { sample("问题$it", "我知道了这件事${it}号") }
        val picked = StyleSamplePicker.pick(samples, limit = 5)
        assertEquals("开头相同的应去重", 1, picked.size)
    }

    @Test
    fun `空的库返回空`() {
        assertTrue(StyleSamplePicker.pick(emptyList(), 4).isEmpty())
        assertTrue(StyleSamplePicker.pick(listOf(sample("早", "嗯")), 0).isEmpty())
    }

    @Test
    fun `不会超过上限`() {
        val samples = (1..20).map { sample("问题$it", "这是第${it}个不同的回答，长度也不一样") }
        val picked = StyleSamplePicker.pick(samples, limit = 4)
        assertTrue("不该超过上限，实际 ${picked.size}", picked.size <= 4)
    }

    @Test
    fun `挑出来的都是能用的`() {
        val samples = (1..10).map { sample("问题$it", "回答$it") }
        StyleSamplePicker.pick(samples, limit = 6).forEach {
            assertTrue("挑出来的必须可用：${it.reply}", it.isUsable())
        }
    }
}
