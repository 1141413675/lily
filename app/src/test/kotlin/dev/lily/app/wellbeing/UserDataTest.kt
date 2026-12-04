package dev.lily.app.wellbeing

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 一份清单驱动三件事：彻底删除、导出、清孤儿。这里守住清单本身的口径。
 */
class UserDataTest {

    private val all = UserData.ALL

    @Test
    fun `explicit keeps are never exported and never wiped`() {
        listOf("skills", "mcp.json", "bundled-skills").forEach { path ->
            val entry = all.first { it.path == path && (path != "skills" || it.area == DataArea.EXTERNAL) }
            assertTrue(entry.keepOnWipe, "$path 必须保留")
            assertFalse(entry.export, "$path 不属于交互数据，不该导出")
        }
        assertTrue(UserData.keepNames(DataArea.INTERNAL).containsAll(setOf("bundled-skills", "skills")))
        assertEquals(setOf("skills", "mcp.json"), UserData.keepNames(DataArea.EXTERNAL))
    }

    @Test
    fun `secret entries are excluded from export even if marked`() {
        assertTrue(all.first { it.path == "mcp.json" }.secrets)
        val exported = UserData.exportNames(DataArea.INTERNAL) + UserData.exportNames(DataArea.EXTERNAL)
        assertFalse(exported.contains("mcp.json"))
        // 清单里任何带密钥的条目都不得进入白名单。
        all.filter { it.secrets }.forEach { entry ->
            assertFalse(
                UserData.exportNames(entry.area).contains(entry.path),
                "${entry.path} 带密钥，不能导出",
            )
        }
    }

    @Test
    fun `every exported path exists in the manifest with a category`() {
        (UserData.exportNames(DataArea.INTERNAL) + UserData.exportNames(DataArea.EXTERNAL)).forEach { path ->
            val matches = all.filter { it.path == path && it.export }
            assertTrue(matches.isNotEmpty(), "$path 必须能在清单里查到")
        }
        assertEquals(DataExporter.EXPORT_INTERNAL, UserData.exportNames(DataArea.INTERNAL))
        assertEquals(DataExporter.EXPORT_EXTERNAL, UserData.exportNames(DataArea.EXTERNAL))
    }

    @Test
    fun `wipe deletes user data but keeps skills and config`() {
        val root = createTempDirectory("manifest-internal").toFile()
        val external = createTempDirectory("manifest-external").toFile()
        try {
            all.filter { it.area == DataArea.INTERNAL }.forEach { entry ->
                File(root, entry.path).apply { if (entry.path.endsWith(".json")) writeText("{}") else mkdirs() }
            }
            File(root, "chat/a.json").writeText("{}")
            external.let { base ->
                all.filter { it.area == DataArea.EXTERNAL }.forEach { entry ->
                    File(base, entry.path).apply { if (entry.path.endsWith(".json")) writeText("{}") else mkdirs() }
                }
            }
            File(external, "memory/note.md").writeText("记忆")
            File(external, "mcp.json").writeText("""{"headers":{"Authorization":"Bearer x"}}""")

            val result = DataWiper.wipe(root, external, null)

            assertTrue(result.ok, "自检不该剩下：${result.remaining}")
            // 清单里 22 个内部条目去掉 2 个保留项，10 个外部条目去掉 2 个保留项。
            assertEquals(28, result.removed, "界面显示的删除数就是实际删掉的条目数")
            assertTrue(File(external, "skills").exists())
            assertTrue(File(external, "mcp.json").isFile)
            assertTrue(File(root, "bundled-skills").exists())
            assertFalse(File(root, "chat").exists())
            assertFalse(File(external, "memory").exists())
            assertFalse(File(external, "traces").exists())
        } finally {
            root.deleteRecursively()
            external.deleteRecursively()
        }
    }

    @Test
    fun `role paths follow the manifest and never include keeps`() {
        val root = createTempDirectory("role-internal").toFile()
        val external = createTempDirectory("role-external").toFile()
        try {
            val primary = UserData.rolePaths(UserData.PRIMARY_ID, root, external).map { it.absolutePath }
            val other = UserData.rolePaths("ling", root, external).map { it.absolutePath }

            val keeps = listOf(File(root, "skills"), File(root, "bundled-skills"), File(external, "skills"), File(external, "mcp.json"))
            keeps.forEach { keep -> assertFalse(keep.absolutePath in primary || keep.absolutePath in other) }

            assertTrue(primary.contains(File(root, "photos").absolutePath))
            assertTrue(primary.contains(File(external, "memory").absolutePath))
            assertTrue(other.contains(File(root, "agents/ling").absolutePath))
            assertTrue(other.contains(File(external, "agents/ling").absolutePath))
        } finally {
            root.deleteRecursively()
            external.deleteRecursively()
        }
    }

    @Test
    fun `orphan sweep only removes dirs without a live role`() {
        val root = createTempDirectory("orphan-internal").toFile()
        val external = createTempDirectory("orphan-external").toFile()
        try {
            File(root, "chat").mkdirs()
            File(root, "chat/primary.json").writeText("{}")
            File(root, "chat/ling.json").writeText("{}")
            File(root, "chat/group-g1.json").writeText("{}")
            File(root, "chat/gone.json").writeText("{}")
            File(root, "agents/ling").mkdirs()
            File(root, "agents/gone").mkdirs()
            File(external, "agents/ling").mkdirs()
            File(external, "agents/gone").mkdirs()
            File(external, "skills").mkdirs()

            val removed = OrphanData.sweepRoleDirs(root, external, setOf("ling"))

            assertTrue(File(root, "chat/gone.json").missing(), "没有角色引用的历史该删")
            assertTrue(File(root, "chat/group-g1.json").isFile, "群聊记录不属于角色，不能误删")
            assertTrue(File(root, "chat/ling.json").isFile)
            assertTrue(File(root, "agents/gone").missing())
            assertTrue(File(external, "agents/gone").missing())
            assertTrue(File(root, "agents/ling").exists())
            assertTrue(File(external, "skills").exists())
            assertEquals(3, removed, "chat/gone.json 与两个 agents/gone")
        } finally {
            root.deleteRecursively()
            external.deleteRecursively()
        }
    }

    @Test
    fun `orphan sweep refuses to run when the role list is unreadable`() {
        val root = createTempDirectory("orphan-guard").toFile()
        try {
            File(root, "agents/lily").mkdirs()
            File(root, "chat").mkdirs()
            File(root, "chat/lily.json").writeText("{}")
            assertEquals(0, OrphanData.sweepRoleDirs(root, null, emptySet()), "档案读不出来时宁可留着")
            assertTrue(File(root, "agents/lily").exists())
        } finally {
            root.deleteRecursively()
        }
    }
}

private fun File.missing(): Boolean = !exists()
