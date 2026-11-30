package dev.lily.app.relationship

import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 钩子登记簿：每个角色一份，谁记的只有谁能兑现。
 *
 * 覆盖三件事：
 * 1. 到期才问得到（`at` 之前不兑现）；
 * 2. 兑现过的不再问，问不出来的记一次，超过次数就作废；
 * 3. 登记簿是按角色分开的。
 */
class HookStoreTest {
    @get:Rule
    val files = TemporaryFolder()

    private fun store(agentId: String = "primary") =
        HookStore(HookStore.fileFor(files.root, agentId))

    private fun hook(
        id: String,
        topic: String = "搬家的事",
        dueAt: Long = 0,
        createdAt: Long = 1_000,
        state: String = Hook.PENDING,
        attempts: Int = 0,
    ) = Hook(
        id = id,
        topic = topic,
        quote = "下周搬家",
        anchorLineId = "2026-11-30#abc",
        fromAgentId = "primary",
        createdAt = createdAt,
        dueAt = dueAt,
        state = state,
        attempts = attempts,
    )

    @Test
    fun `a hook is due only after its time`() {
        val store = store()
        store.add(hook("later", dueAt = 5_000))
        store.add(hook("just", dueAt = 1_000))

        val due = store.due(2_000).map { it.id }

        assertEquals(listOf("just"), due)
    }

    @Test
    fun `a hook without a time is not asked right away`() {
        val store = store()
        store.add(hook("anytime", dueAt = 0, createdAt = 1_000))

        // 刚记下就问，用户会觉得她在盯着自己。
        assertTrue(store.due(2_000).isEmpty())
        val after = store.due(1_000 + Hook.MIN_DELAY_MS)
        assertEquals(listOf("anytime"), after.map { it.id })
    }

    @Test
    fun `a redeemed hook is never asked again`() {
        val store = store()
        store.add(hook("h1"))
        assertTrue(store.markDone("h1"))
        assertTrue(store.due(9_000).isEmpty())
        assertEquals(1, store.list().size)
        assertEquals(Hook.DONE, store.list().single().state)
    }

    @Test
    fun `a hook that could not be asked is dropped after three tries`() {
        val store = store()
        store.add(hook("h1"))

        store.markAttempted("h1", 1_000)
        store.markAttempted("h1", 1_000)
        assertEquals(1, store.pending().size)

        store.markAttempted("h1", 1_000)
        assertTrue(store.pending().isEmpty())
        assertEquals(Hook.DROPPED, store.list().single().state)
    }

    @Test
    fun `a failed try waits before the next one`() {
        val store = store()
        store.add(hook("h1", dueAt = 1_000))

        // 问不出来不是「立刻再问一次」：那样闹钟会一直响。
        store.markAttempted("h1", 1_000)

        assertTrue(store.due(1_000).isEmpty())
        assertEquals(listOf("h1"), store.due(1_000 + HookStore.RETRY_DELAY_MS).map { it.id })
    }

    @Test
    fun `deferring a hook pushes its next try further out`() {
        val store = store()
        store.add(hook("h1", dueAt = 1_000))

        store.defer("h1", 50_000)

        assertTrue(store.due(1_000).isEmpty())
        assertEquals(listOf("h1"), store.due(50_000).map { it.id })
    }

    @Test
    fun `deferring never moves a hook earlier`() {
        val store = store()
        store.add(hook("h1", dueAt = 90_000))

        // 往回挪是不行的：那样又变成「马上」。
        store.defer("h1", 1_000)

        assertEquals(listOf("h1"), store.due(90_000).map { it.id })
    }

    @Test
    fun `dropping a hook removes it from the pending list`() {
        val store = store()
        store.add(hook("h1"))
        assertTrue(store.drop("h1"))
        assertTrue(store.pending().isEmpty())
    }

    @Test
    fun `old settled hooks are expired but pending ones stay`() {
        val store = store()
        store.add(hook("old-done", createdAt = 100, state = Hook.DONE))
        store.add(hook("old-pending", createdAt = 100))
        store.add(hook("new", createdAt = 9_000))

        store.expire(5_000)

        val ids = store.list().map { it.id }
        assertTrue("old-done" !in ids)
        assertTrue("old-pending" in ids)
        assertTrue("new" in ids)
    }

    @Test
    fun `each agent has its own registry`() {
        val primary = store("primary")
        val other = store("other")

        primary.add(hook("mine"))
        other.add(hook("theirs"))

        assertEquals(listOf("mine"), primary.list().map { it.id })
        assertEquals(listOf("theirs"), other.list().map { it.id })
    }

    @Test
    fun `the registry survives a restart`() {
        val file = File(files.root, "agents/primary/hooks.json")
        val store = HookStore(file)
        store.add(hook("h1", topic = "体检的事"))

        val reopened = HookStore(file)
        assertEquals("体检的事", reopened.list().single().topic)
    }

    @Test
    fun `the registry never grows past its cap`() {
        val store = store()
        repeat(HookStore.MAX_HOOKS + 10) { index ->
            store.add(hook("h$index", topic = "第${index}件事", createdAt = 1_000L + index))
        }

        assertEquals(HookStore.MAX_HOOKS, store.list().size)
        // 最老的被挤掉了，最新的还在。
        assertEquals("第" + (HookStore.MAX_HOOKS + 9) + "件事", store.list().first().topic)
    }

    @Test
    fun `a broken registry file is treated as empty rather than crashing`() {
        val file = File(files.root, "agents/primary/hooks.json")
        file.parentFile?.mkdirs()
        file.writeText("{ 这不是 json")

        val store = HookStore(file)
        assertTrue(store.list().isEmpty())
        assertNotNull(store.add(hook("h1")))
    }

    @Test
    fun `a hook id does not collide with another role's`() {
        assertFalse(
            Hook.newId("搬家的事", "下周搬家", 1_000, "primary") ==
                Hook.newId("搬家的事", "下周搬家", 1_000, "other"),
        )
    }
}
