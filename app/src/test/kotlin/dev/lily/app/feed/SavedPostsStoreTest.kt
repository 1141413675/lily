package dev.lily.app.feed

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 收藏文件的读写。
 *
 * 要守住的是：写到一半坏掉的文件不能被下一次收藏无痕覆盖；
 * 正常写入要能原样读回来。
 */
class SavedPostsStoreTest {

    private fun tempDir(): File = kotlin.io.path.createTempDirectory("saved-posts").toFile()

    private fun post(id: String, text: String = "她说的话") =
        FeedStore.Post(id = id, text = text, at = 100L, images = listOf("/tmp/p.png"))

    @Test
    fun `saved posts survive a reload`() {
        val dir = tempDir()
        val file = File(dir, "saved.json")
        SavedPostsStore(file).toggle(post("p1"), "小鱼")

        val reloaded = SavedPostsStore(file)
        assertTrue(reloaded.isSaved("p1"))
        assertEquals("她说的话", reloaded.items.value.single().text)
        assertEquals(listOf("/tmp/p.png"), reloaded.items.value.single().images)
    }

    @Test
    fun `toggling twice removes the save`() {
        val file = File(tempDir(), "saved.json")
        val store = SavedPostsStore(file)
        store.toggle(post("p1"), "小鱼")
        store.toggle(post("p1"), "小鱼")
        assertFalse(store.isSaved("p1"))
        assertTrue(SavedPostsStore(file).items.value.isEmpty())
    }

    @Test
    fun `a corrupt file is set aside instead of being overwritten`() {
        val dir = tempDir()
        val file = File(dir, "saved.json").apply { writeText("[{ 半截 JSON") }
        val store = SavedPostsStore(file)
        assertTrue(store.items.value.isEmpty())

        // 第一件新收藏不能把坏文件直接盖掉——先挪到 .corrupt-* 留证。
        store.toggle(post("p2"), "小鱼")
        assertTrue(dir.listFiles()!!.any { it.name.startsWith("saved.json.corrupt-") })
        assertTrue(SavedPostsStore(file).isSaved("p2"))
    }

    @Test
    fun `writing leaves no temp file behind`() {
        val dir = tempDir()
        val file = File(dir, "saved.json")
        SavedPostsStore(file).toggle(post("p1"), "小鱼")
        assertTrue(file.isFile)
        assertFalse(dir.listFiles()!!.any { it.name.endsWith(".tmp") })
    }
}
