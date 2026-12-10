package dev.lily.app.storage

import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * 统一落盘出口：写成功要真能读回来，写失败要明确返回 false，并把失败报到界面。
 */
class PersistenceTest {

    @org.junit.After
    fun clearIssues() = Persistence.clearForTest()

    private fun tempDir(): File = createTempDirectory("persistence").toFile()

    @Test
    fun `atomic write round trips and leaves no temp file`() {
        val dir = tempDir()
        val file = File(dir, "note.json")
        assertTrue(AtomicFile.write(file, """{"a":1}"""))
        assertEquals("""{"a":1}""", file.readText())
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun `atomic write returns false when the target is a directory`() {
        val dir = tempDir()
        val file = File(dir, "note.json").apply { mkdirs() }
        assertFalse(AtomicFile.write(file, "写不进去"))
        assertFalse(dir.listFiles().orEmpty().any { it.name.endsWith(".tmp") })
    }

    @Test
    fun `same key keeps only the latest issue and retries it once`() {
        Persistence.clearForTest()
        var retried = 0
        Persistence.failed("a", "角色档案保存", retry = { retried++ })
        val first = Persistence.issues.value.single()
        Persistence.failed("a", "角色档案保存", retry = { retried++ })
        assertEquals(1, Persistence.issues.value.size, "同一个文件只留一条")
        assertSame(first, Persistence.issues.value.single(), "持续失败不能替换条目或触发列表重排")

        Persistence.retryAll()
        assertEquals(1, retried, "重试只跑最新那份快照")

        Persistence.resolved("a")
        assertNull(Persistence.current)
        Persistence.clearForTest()
    }

    @Test
    fun dismissingMutesSameIssueForCooldownButRecoveryResetsIt() {
        Persistence.failed("trace", "运行记录保存", now = 1_000)
        Persistence.dismiss("trace", now = 2_000)
        assertNull(Persistence.current)

        Persistence.failed("trace", "运行记录保存", now = 2_000 + Persistence.DISMISS_COOLDOWN_MS - 1)
        assertNull(Persistence.current, "冷却期内每次心跳失败不应重新弹提示")

        Persistence.failed("trace", "运行记录保存", now = 2_000 + Persistence.DISMISS_COOLDOWN_MS)
        assertEquals("trace", Persistence.current?.key, "冷却结束后仍应提醒")

        Persistence.dismiss("trace", now = 3_000 + Persistence.DISMISS_COOLDOWN_MS)
        Persistence.resolved("trace")
        Persistence.failed("trace", "运行记录保存", now = 3_001 + Persistence.DISMISS_COOLDOWN_MS)
        assertEquals("trace", Persistence.current?.key, "真正恢复后的新故障不受上轮冷却影响")
    }

    @Test
    fun `different keys are reported together`() {
        Persistence.clearForTest()
        Persistence.failed("a", "聊天记录保存")
        Persistence.failed("b", "动态保存")
        assertEquals(setOf("a", "b"), Persistence.issues.value.map { it.key }.toSet())
        Persistence.clearForTest()
    }
}
