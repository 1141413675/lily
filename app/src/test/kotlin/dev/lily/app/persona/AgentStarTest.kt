package dev.lily.app.persona

import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 会话收藏：单角色下只收藏主角色，但要能存住、能取回来。 */
class AgentStarTest {

    @get:Rule
    val temporary = TemporaryFolder()

    private fun directory() = AgentDirectory(java.io.File(temporary.root, "agents.json"))

    @Test fun `the primary agent can be starred and the mark survives a reload`() {
        val dir = directory()
        assertFalse(dir.starred(AgentDirectory.PRIMARY_ID))

        assertTrue(dir.setStarred(AgentDirectory.PRIMARY_ID, true))
        assertTrue(dir.starred(AgentDirectory.PRIMARY_ID))

        val reloaded = AgentDirectory(java.io.File(temporary.root, "agents.json"))
        assertTrue(reloaded.starred(AgentDirectory.PRIMARY_ID))
    }

    @Test fun `unstarring works too`() {
        val dir = directory()
        dir.setStarred(AgentDirectory.PRIMARY_ID, true)
        assertTrue(dir.setStarred(AgentDirectory.PRIMARY_ID, false))
        assertFalse(dir.starred(AgentDirectory.PRIMARY_ID))
    }

    @Test fun `starring an unknown agent fails without touching anything`() {
        val dir = directory()
        assertFalse(dir.setStarred("not-a-real-id", true))
    }
}
