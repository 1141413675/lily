package dev.lily.app.chat

import dev.lily.app.storage.Persistence
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 群列表写失败不能悄悄当成功：旧列表保留，界面收到提示，重试后新值才生效。 */
class GroupChatStorePersistenceTest {

    @Test
    fun `failed write keeps the old group list and can retry`() {
        Persistence.clearForTest()
        val dir = createTempDirectory("groups").toFile()
        val file = File(dir, "group-chats.json")
        val store = GroupChatStore(file)
        val group = assertNotNull(store.create(listOf("a", "b"), "旧名字"))

        // 把目标路径换成目录，下一次保存必然失败。
        assertTrue(file.delete())
        assertTrue(file.mkdirs())
        assertFalse(store.rename(group.id, "新名字"))
        assertEquals("旧名字", store.find(group.id)?.name, "内存保持旧列表")
        assertEquals("群聊列表保存", Persistence.current?.label)

        assertTrue(file.delete())
        Persistence.retryAll()
        assertEquals("新名字", store.find(group.id)?.name, "重试把同一份快照写进去")
        assertNull(Persistence.current)
        Persistence.clearForTest()
    }
}
