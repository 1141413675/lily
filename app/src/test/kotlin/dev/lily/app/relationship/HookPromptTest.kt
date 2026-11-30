package dev.lily.app.relationship

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 兑现钩子时的话术。
 *
 * 覆盖三件事：
 * 1. 提示里只有真出现过的内容——原话和当时的对话；
 * 2. 提示里**没有**关系档案的共同经历（那是另一回事，混进来只会让她编）；
 * 3. 兜底的话也要过守卫：用户自己说过的「我昨天去」不能让她照抄。
 */
class HookPromptTest {
    private fun hook(
        topic: String = "搬家的事",
        quote: String = "下周搬家",
        anchorLineId: String = "2026-11-30#abc",
    ) = HookDue(
        id = "h1",
        topic = topic,
        quote = quote,
        dueAt = 0,
        createdAt = 1_700_000_000_000L,
        fromAgentId = "primary",
        anchorLineId = anchorLineId,
    )

    @Test
    fun `the opening shows the words and the conversation they came from`() {
        val text = HookPrompt.opening(
            hook = hook(),
            context = "用户：下周搬家\n她：好呀，搬完拍张照",
            address = "阿满",
            name = "小安",
            neutral = false,
            now = 1_700_000_000_000L,
        )

        assertTrue("下周搬家" in text)
        assertTrue("搬完拍张照" in text)
        assertTrue("阿满" in text)
        assertTrue("小安" in text)
        assertTrue("硬规矩" in text)
    }

    @Test
    fun `the opening never offers shared memories the hook has nothing to do with`() {
        val text = HookPrompt.opening(
            hook = hook(),
            context = "用户：下周搬家",
            address = "",
            name = "小安",
            neutral = false,
            now = 1_700_000_000_000L,
        )

        // 共同经历是关系档案里的东西，钩子只管用户说过的话。
        assertFalse("一起挑耳机" in text)
        assertFalse("共同经历" in text)
    }

    @Test
    fun `without a conversation she only quotes what she wrote down`() {
        val text = HookPrompt.opening(
            hook = hook(),
            context = "",
            address = "",
            name = "小安",
            neutral = false,
            now = 1_700_000_000_000L,
        )

        assertTrue("下周搬家" in text)
        assertFalse("当时你们聊到的是" in text)
    }

    @Test
    fun `the fallback asks back about the words the user said`() {
        val text = HookPrompt.fallback(hook())

        assertTrue("下周搬家" in text)
        assertTrue("后来怎么样了" in text)
        assertEquals(null, ProactiveGuard.checkHookText(text, listOf("下周搬家")))
    }

    @Test
    fun `the fallback may quote words the user really said`() {
        // 用户自己说过「我昨天去」；她标着「你提的」问回来，不算她自己编。
        val text = HookPrompt.fallback(hook(quote = "我昨天去买了菜"))

        assertEquals(null, ProactiveGuard.checkHookText(text, listOf("我昨天去买了菜")))
        assertTrue("我昨天去买了菜" in text)
    }

    @Test
    fun `the fallback survives a topic the guard would refuse`() {
        val text = HookPrompt.fallback(hook(topic = "我昨天去买了菜", quote = ""))

        assertEquals(null, ProactiveGuard.checkHookText(text, listOf("我昨天去买了菜")))
    }
}
