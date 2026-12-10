package dev.lily.app.world

import dev.lily.app.world.model.Building
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.Support
import dev.lily.app.world.model.SupportKind
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.TerrainCell
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WorldJson
import dev.lily.app.world.model.WorldState
import dev.lily.app.world.store.WorldStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Task 1.4：世界存储。
 *
 * TR-1.4.1 临时目录里测保存加载等价、重复保存幂等、旧 revision 被拒、坏文件留在隔离目录。
 */
class WorldStoreTest {

    private val root: File = Files.createTempDir()

    @After
    fun cleanup() {
        root.deleteRecursively()
    }

    private fun sample(revision: Long = 1) = WorldState(
        revision = revision,
        terrain = listOf(TerrainCell(1, 1, TerrainKind.ROAD), TerrainCell(2, 1, TerrainKind.PAVING)),
        buildings = listOf(Building("b1", 3f, 3f, 4f, 3f)),
        furniture = listOf(
            FurnitureInstance("i1", "table-dining", 4f, 4f),
            FurnitureInstance("i2", "lamp-desk", 4.2f, 4.2f, Rotation.R90, support = Support(SupportKind.SURFACE, "i1")),
        ),
    )

    @Test
    fun `没存过就是 Absent 而不是空世界`() {
        val store = WorldStore(root)
        assertEquals(WorldStore.LoadResult.Absent, store.load())
        assertFalse(store.worldFile.exists())
    }

    @Test
    fun `保存后加载与原文等价`() {
        val store = WorldStore(root)
        val state = sample()
        assertEquals(WorldStore.SaveResult.Saved, store.save(state))
        assertTrue(store.worldFile.isFile)

        val back = store.load()
        assertTrue("实际 $back", back is WorldStore.LoadResult.Ok)
        assertEquals(state, (back as WorldStore.LoadResult.Ok).state)
        // 落盘的就是标准 JSON，能直接给别的工具看
        assertEquals(state, WorldJson.decode(store.worldFile.readText()))
    }

    @Test
    fun `重复保存同样的内容是幂等的`() {
        val store = WorldStore(root)
        val state = sample(revision = 3)
        assertEquals(WorldStore.SaveResult.Saved, store.save(state))
        val bytes = store.worldFile.readBytes()
        val mtime = store.worldFile.lastModified()

        assertEquals(WorldStore.SaveResult.Unchanged, store.save(state))
        assertEquals(WorldStore.SaveResult.Unchanged, store.save(state))
        assertEquals("文件不该被重写", bytes.size, store.worldFile.readBytes().size)
        assertTrue(bytes.contentEquals(store.worldFile.readBytes()))
        assertEquals(mtime, store.worldFile.lastModified())

        // 没有留下半截临时文件
        assertFalse(File(store.worldDir, "world.json.tmp").exists())
    }

    @Test
    fun `旧 revision 不能覆盖新快照`() {
        val store = WorldStore(root)
        store.save(sample(revision = 10))
        val newer = store.worldFile.readText()

        assertEquals(WorldStore.SaveResult.Stale(10), store.save(sample(revision = 9)))
        assertEquals("盘上必须还是新快照", newer, store.worldFile.readText())

        // 同 revision 但内容不同也算冲突，不许悄悄改历史
        val tampered = sample(revision = 10).copy(terrain = listOf(TerrainCell(9, 9, TerrainKind.WATER)))
        assertEquals(WorldStore.SaveResult.Stale(10), store.save(tampered))
        assertEquals(newer, store.worldFile.readText())

        // revision 更高才让写
        assertEquals(WorldStore.SaveResult.Saved, store.save(sample(revision = 11)))
    }

    @Test
    fun `坏文件进隔离目录且不生成空世界`() {
        val store = WorldStore(root)
        store.worldDir.mkdirs()
        val garbage = "{ 这不是 JSON ]"
        store.worldFile.writeText(garbage)

        val result = store.load()
        assertTrue("实际 $result", result is WorldStore.LoadResult.Corrupt)
        result as WorldStore.LoadResult.Corrupt
        assertFalse("坏文件不能原地留着", store.worldFile.exists())
        val quarantined = result.quarantined
        assertTrue("必须留一份原文", quarantined != null && quarantined.isFile)
        assertEquals(garbage, quarantined!!.readText())
        assertTrue(quarantined.parentFile!!.name == "corrupt")

        // 再读一次：文件已经挪走，等于从没存过，仍然不是空世界
        assertEquals(WorldStore.LoadResult.Absent, store.load())
    }

    @Test
    fun `空文件也当坏文件处理`() {
        val store = WorldStore(root)
        store.worldDir.mkdirs()
        store.worldFile.writeText("")
        val r = store.load()
        assertTrue("实际 $r", r is WorldStore.LoadResult.Corrupt)
        assertEquals(WorldStore.LoadResult.Absent, store.load())
    }

    @Test
    fun `未来版本报明确错误且不动文件`() {
        val store = WorldStore(root)
        store.worldDir.mkdirs()
        val future = WorldJson.encode(sample()).replace("\"schemaVersion\":1", "\"schemaVersion\":99")
        store.worldFile.writeText(future)

        val r = store.load()
        assertTrue("实际 $r", r is WorldStore.LoadResult.NewerSchema)
        r as WorldStore.LoadResult.NewerSchema
        assertEquals(99, r.found)
        assertEquals(1, r.supported)
        assertTrue("升级提示要有版本号", r.message.contains("99"))

        // 文件必须原样留着，不能进隔离区，也不能被覆盖
        assertTrue(store.worldFile.isFile)
        assertEquals(future, store.worldFile.readText())
        assertNull(store.corruptDir.listFiles()?.firstOrNull())
    }
}

/** 测试用：临时目录 */
private object Files {
    fun createTempDir(): File {
        val f = File.createTempFile("world-store-", "")
        f.delete()
        f.mkdirs()
        return f
    }
}