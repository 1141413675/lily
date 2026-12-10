package dev.lily.app.experience

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 角色级近期经历：只留要点、带来源、有上限、能重启恢复。 */
class RecentExperienceStoreTest {

    private fun store(dir: File = createTempDirectory("recent").toFile()): RecentExperienceStore =
        RecentExperienceStore(File(dir, "recent-experiences.json"))

    @Test
    fun `entries are capped and injection stays within the budget`() {
        val store = store()
        repeat(30) { index ->
            store.record("私聊", "第 $index 件事：" + "细节".repeat(80))
        }

        assertEquals(RecentExperienceStore.MAX_ENTRIES, store.entries().size)
        val section = store.section()
        assertTrue(section.length <= RecentExperienceStore.MAX_SECTION_CHARS, "注入小节超长：${section.length}")
        assertTrue("最近的经历" in section)
        // 保留的是最近的，不是最早的。
        assertTrue("第 29 件事" in section)
        assertFalse("第 0 件事" in section)
    }

    @Test
    fun `section keeps the source label and does not replay full raw text`() {
        val store = store()
        val long = "关键词-" + "很长的原文".repeat(50)
        store.recordExchange("群聊「甲乙」", long, "好的")

        val section = store.section()
        assertTrue("群聊「甲乙」" in section)
        assertTrue("关键词-" in section)
        assertFalse(long in section, "近期经历不应该搬进逐字原文")
        assertTrue("知道不等于复述" in section)
    }

    @Test
    fun `entries survive a new instance`() {
        val dir = createTempDirectory("recent").toFile()
        val first = store(dir)
        first.recordExchange("私聊", "我说了苹果", "她记住了")

        val second = store(dir)
        assertEquals(first.entries(), second.entries())
        assertTrue("私聊" in second.section())
    }

    @Test
    fun `retrying the same exchange does not duplicate it`() {
        val store = store()
        store.recordExchange("私聊", "同一句", "同一句回复")
        store.recordExchange("私聊", "同一句", "同一句回复")
        assertEquals(1, store.entries().size)
    }
}
