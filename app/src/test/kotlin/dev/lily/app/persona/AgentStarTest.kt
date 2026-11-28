package dev.lily.app.persona

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 会话收藏。
 *
 * 收藏是"把这段对话留在眼前"，所以要能存住、能取回来；
 * 默认角色和别的角色一样能收藏——她不该在收藏这件事上低一等。
 */
class AgentStarTest {

    @get:Rule
    val temporary = TemporaryFolder()

    // 跟现有测试一样：给一个还不存在的文件路径（读档失败会锁住写入）。
    private fun directory() = AgentDirectory(java.io.File(temporary.root, "agents.json"))

    @Test fun `a starred agent keeps the mark across a reload`() {
        val dir = directory()
        val created = dir.create(PersonaSettings(nickname = "甲"))
        assertFalse(dir.starred(created!!.id))

        assertTrue(dir.setStarred(created.id, true))
        assertTrue(dir.starred(created.id))

        // 重新读一遍，标记还在。
        val reloaded = AgentDirectory(java.io.File(temporary.root, "agents.json"))
        assertTrue(reloaded.starred(created.id))
    }

    @Test fun `unstarring works too`() {
        val dir = directory()
        val created = dir.create(PersonaSettings(nickname = "甲"))!!
        dir.setStarred(created.id, true)
        assertTrue(dir.setStarred(created.id, false))
        assertFalse(dir.starred(created.id))
    }

    @Test fun `starring an unknown agent fails without touching anything`() {
        val dir = directory()
        assertFalse(dir.setStarred("not-a-real-id", true))
    }

    @Test fun `the primary agent can be starred too`() {
        val dir = directory()
        assertFalse(dir.starred(AgentDirectory.PRIMARY_ID))
        assertTrue(dir.setStarred(AgentDirectory.PRIMARY_ID, true))
        assertTrue(dir.starred(AgentDirectory.PRIMARY_ID))
    }
}
