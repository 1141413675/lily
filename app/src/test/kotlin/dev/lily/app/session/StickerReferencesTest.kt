package dev.lily.app.session

import dev.lily.app.media.StickerStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 表情删除与聊天记录引用的联动。
 *
 * 真实要守住的是：删除被历史消息用过的表情后，那些消息仍然在、重启后仍然在；
 * 引用计数覆盖私聊、群聊和其他角色的记录，且不把上下文快照算进来。
 */
class StickerReferencesTest {

    private fun tempDir(): File = kotlin.io.path.createTempDirectory("sticker-refs").toFile()

    private fun history(file: File, vararg rows: Pair<String, String>) {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        rows.forEachIndexed { i, (kind, path) ->
            array.put(JSONObject().put("id", i + 1).put("kind", kind).put("file", path))
        }
        file.writeText(array.toString())
    }

    @Test
    fun `counts sticker rows in private group and role histories`() {
        val filesDir = tempDir()
        val stickerDir = File(filesDir, "stickers").apply { mkdirs() }
        val path = File(stickerDir, "st.png").apply { writeBytes(byteArrayOf(1)) }.absolutePath
        val other = File(stickerDir, "other.png").absolutePath

        history(File(filesDir, "chat/primary.json"), "assistant-sticker" to path, "sticker" to path)
        history(File(filesDir, "chat/group-g1.json"), "assistant-sticker" to path)
        history(
            File(filesDir, "agents/momo/chat/history.json"),
            "sticker" to path,
            "assistant-sticker" to other,
        )
        // 上下文快照和其他非历史文件不算引用。
        history(File(filesDir, "chat/primary.memory.json"), "assistant-sticker" to path)
        history(File(filesDir, "agents/momo/chat/other.json"), "assistant-sticker" to path)

        assertEquals(4, StickerReferences.count(filesDir, path))
    }

    @Test
    fun `deleting referenced sticker keeps file and history rows across restart`() {
        val filesDir = tempDir()
        val stickerDir = File(filesDir, "stickers")
        val store = StickerStore(stickerDir) { path -> StickerReferences.count(filesDir, path) }
        val source = File(filesDir, "cat.png").apply { writeBytes(byteArrayOf(1, 2)) }
        val sticker = assertNotNull(store.add(source, "猫猫", false))
        val chat = File(filesDir, "chat/primary.json")
        assertTrue(
            ChatHistoryStore(chat).save(
                listOf(
                    ChatItem.User(1, "在吗"),
                    ChatItem.AssistantSticker(2, sticker.file, from = "momo", reaction = "🥺"),
                ),
            ),
        )

        assertEquals(1, store.referenceCount(sticker.id))
        assertEquals(1, store.remove(sticker.id))

        // 文件留着；重启后索引里没有它，但聊天记录一行不少，表情路径也没变。
        assertTrue(File(sticker.file).isFile)
        assertTrue(StickerStore(stickerDir).stickers.value.none { it.id == sticker.id })
        val restored = ChatHistoryStore(chat).load()
        assertEquals(2, restored.size)
        assertEquals(sticker.file, (restored[1] as ChatItem.AssistantSticker).file)
    }
}
