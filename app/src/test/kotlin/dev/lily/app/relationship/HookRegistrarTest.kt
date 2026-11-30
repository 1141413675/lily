package dev.lily.app.relationship

import dev.lily.agent.FollowUpNote
import dev.lily.app.dream.DreamStore
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 登记员：把「她记下一件事」变成登记簿里的一条钩子。
 *
 * 覆盖三件事：
 * 1. 原话要核对得上——她不能把没说过的话记成用户说的；
 * 2. 交给别的角色时只带原话，不带锚点（别人的对话记录她翻不着）；
 * 3. 名字对不上就记在自己名下，不假装交给了谁。
 */
class HookRegistrarTest {
    @get:Rule
    val files = TemporaryFolder()

    private var now = 1_700_000_000_000L

    private fun dream() = DreamStore(files.root, clock = { now })

    private fun registrar(
        dream: DreamStore,
        agentId: String = "primary",
        others: Map<String, HookStore> = emptyMap(),
        known: Set<String> = emptySet(),
    ) = HookRegistrar(
        agentId = agentId,
        store = HookStore(HookStore.fileFor(files.root, agentId)),
        dream = dream,
        storeOf = { id -> others[id] },
        resolveRole = { name -> if (name in known) name else null },
        clock = { now },
    )

    @Test
    fun `a quote the user actually said is kept`() {
        val dream = dream()
        val id = dream.record("user", "下周搬家，记得问我进度")
        val registrar = registrar(dream)

        registrar.note(FollowUpNote("搬家的事", "下周搬家", "下周搬家，记得问我进度", null, null))

        val hook = HookStore(HookStore.fileFor(files.root, "primary")).list().single()
        assertEquals("下周搬家", hook.quote)
        assertEquals(id, hook.anchorLineId)
    }

    @Test
    fun `a quote the user never said is dropped`() {
        val dream = dream()
        dream.record("user", "下周搬家，记得问我进度")
        val registrar = registrar(dream)

        registrar.note(FollowUpNote("体检的事", "我明天要去体检", "下周搬家，记得问我进度", null, null))

        val hook = HookStore(HookStore.fileFor(files.root, "primary")).list().single()
        assertEquals("", hook.quote)
    }

    @Test
    fun `a quote from this turn counts even when it is not in the log`() {
        val dream = dream()
        val registrar = registrar(dream)

        registrar.note(FollowUpNote("搬家的事", "下周搬家", "你记着下周搬家，回头问我", null, null))

        val hook = HookStore(HookStore.fileFor(files.root, "primary")).list().single()
        assertEquals("下周搬家", hook.quote)
    }

    @Test
    fun `handing a hook to another role carries the words but not the anchor`() {
        val dream = dream()
        dream.record("user", "下周搬家，记得问我进度")
        val otherStore = HookStore(HookStore.fileFor(files.root, "other"))
        val registrar = registrar(dream, others = mapOf("other" to otherStore), known = setOf("other"))

        registrar.note(FollowUpNote("搬家的事", "下周搬家", "下周搬家，记得问我进度", null, "other"))

        val hook = otherStore.list().single()
        assertEquals("下周搬家", hook.quote)
        // 锚点指着本角色的日志，别的角色翻不着，所以不给。
        assertEquals("", hook.anchorLineId)
        // 但记下这件事的是谁，得留着。
        assertEquals("primary", hook.fromAgentId)
    }

    @Test
    fun `an unknown name keeps the hook in her own registry`() {
        val dream = dream()
        val registrar = registrar(dream, known = emptySet())

        val answer = registrar.note(FollowUpNote("搬家的事", "", "你记着回头问我搬家", null, "不存在的人"))

        assertTrue("记在我自己名下" in answer)
        val mine = HookStore(HookStore.fileFor(files.root, "primary")).list()
        assertEquals(1, mine.size)
        assertEquals("搬家的事", mine.single().topic)
    }

    @Test
    fun `an empty topic is refused`() {
        val dream = dream()
        val registrar = registrar(dream)

        val answer = registrar.note(FollowUpNote("   ", "", "随便", null, null))

        assertTrue("没记下" in answer)
        assertTrue(HookStore(HookStore.fileFor(files.root, "primary")).list().isEmpty())
    }

    @Test
    fun `the hook remembers when it may be asked`() {
        val dream = dream()
        val registrar = registrar(dream)

        registrar.note(FollowUpNote("搬家的事", "", "你记着回头问我搬家", 1_700_000_600_000L, null))

        val hook = HookStore(HookStore.fileFor(files.root, "primary")).list().single()
        assertEquals(1_700_000_600_000L, hook.dueAt)
    }

    @Test
    fun `each role keeps her own hooks`() {
        val dream = dream()
        val otherStore = HookStore(HookStore.fileFor(files.root, "other"))
        val registrar = registrar(dream, others = mapOf("other" to otherStore), known = setOf("other"))

        registrar.note(FollowUpNote("搬家的事", "", "你记着回头问我搬家", null, null))
        registrar.note(FollowUpNote("体检的事", "", "你记着回头问我体检", null, "other"))

        assertEquals(1, HookStore(HookStore.fileFor(files.root, "primary")).list().size)
        assertEquals(1, otherStore.list().size)
        assertFalse(HookStore(HookStore.fileFor(files.root, "primary")).list().any { it.topic == "体检的事" })
    }
}
