package dev.lily.app.world

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Task 1.6：世界内核的分层守卫。
 *
 * `world/model|store|sim|agent` 是纯 Kotlin 层：真机上跑、桌面上也能跑单测，
 * 所以不许摸 Android、AndroidX 或 AWT。一旦有人在这里 `import android.graphics.Color`，
 * 这套内核就再也不能脱离设备验证，也会把渲染细节漏进规则层。
 *
 * 写法照抄 `RegexIcuCompatGuardTest`：去掉行尾注释再匹配，避免注释里提到类型名就误报。
 */
class WorldLayerGuardTest {

    private val layers = listOf("model", "store", "sim", "agent")
    private val forbidden = listOf("import android.", "import androidx.", "import java.awt.")

    @Test
    fun `世界内核不许依赖 Android 与 AWT`() {
        val root = File("src/main/kotlin/dev/lily/app/world")
        assertTrue("找不到 world 目录 ${root.absolutePath}", root.isDirectory)

        val offenders = scan(root)
        assertTrue(
            "world 内核出现了平台依赖：\n${offenders.joinToString("\n")}",
            offenders.isEmpty(),
        )

        // 守卫本身要真的扫到了文件，否则「全绿」可能只是没扫
        val scanned = layers.sumOf { layer ->
            File(root, layer).walkTopDown().count { it.isFile && it.name.endsWith(".kt") }
        }
        assertTrue("一个 .kt 都没扫到，守卫形同虚设", scanned >= 6)
    }

    @Test
    fun `守卫能抓出违规 import`() {
        val tmp = File.createTempFile("world-guard-", "")
        tmp.delete()
        File(tmp, "sim").mkdirs()
        val bad = File(tmp, "sim/Fake.kt")
        bad.writeText(
            """
            package dev.lily.app.world.sim

            import android.graphics.Color
            import java.awt.Point
            import java.io.File

            class Fake
            """.trimIndent(),
        )
        // 注释里的类型名不算违规
        File(tmp, "model").mkdirs()
        File(tmp, "model/Ok.kt").writeText(
            """
            package dev.lily.app.world.model

            // 这里提到 android.graphics.Color 只是注释
            class Ok
            """.trimIndent(),
        )

        val offenders = scan(tmp)
        assertTrue("应该抓到 2 条，实际 $offenders", offenders.size == 2)
        assertTrue(offenders.any { it.contains("android.graphics.Color") })
        assertTrue(offenders.any { it.contains("java.awt.Point") })
        tmp.deleteRecursively()
    }

    private fun scan(root: File): List<String> {
        val offenders = mutableListOf<String>()
        layers.map { File(root, it) }.filter { it.isDirectory }.forEach { dir ->
            dir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.forEach { file ->
                file.readLines().forEachIndexed { index, raw ->
                    val line = raw.substringBefore("//").trim()
                    forbidden.firstOrNull { line.startsWith(it) }?.let {
                        offenders.add("${file.path}:${index + 1} $line")
                    }
                }
            }
        }
        return offenders
    }
}