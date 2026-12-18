package dev.lily.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 状态组件契约守卫（state-contract.md §2）。
 *
 * Compose 组件无法在纯 JVM 单测里挂载，所以这里像 [NoAlphaTextGuardTest] 一样扫源码：
 * 钉住「description 必填」「空标题不渲染」「七个组件都还在」这类不能靠肉眼记住的约定。
 */
class StateComponentContractTest {

    private val uiDir = File("src/main/kotlin/dev/lily/app/ui")

    private fun source(name: String): String {
        val file = File(uiDir, name)
        assertTrue("找不到 UI 源码：${file.absolutePath}", file.isFile)
        return file.readText()
    }

    /** 取一段从 [open] 开始、括号配平的完整文本。 */
    private fun balanced(text: String, open: Int): String {
        var depth = 0
        var index = open
        while (index < text.length) {
            when (text[index]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return text.substring(open, index + 1)
                }
            }
            index++
        }
        return text.substring(open)
    }

    /** 取一次函数声明的参数列表，包括 `fun` 关键字本身。 */
    private fun declaration(text: String, name: String): String {
        val start = text.indexOf("fun $name(")
        assertTrue("找不到函数声明 $name", start >= 0)
        val params = balanced(text, start + "fun $name".length)
        // 偏移要带上 `fun $name` 本身，否则会把结尾截掉一段。
        return text.substring(start, start + "fun $name".length + params.length)
    }

    /** 取所有调用点（跳过 `fun` 声明），用于检查实参。 */
    private fun callSites(name: String): List<Pair<String, String>> {
        val hits = mutableListOf<Pair<String, String>>()
        uiDir.walkTopDown().filter { it.name.endsWith(".kt") }.forEach { file ->
            val text = file.readText()
            Regex("(?<!fun )" + Regex.escape(name) + "\\(").findAll(text).forEach { match ->
                val open = match.range.last
                hits += file.name to balanced(text, open)
            }
        }
        return hits
    }

    @Test
    fun `七个组件都有实现骨架`() {
        val expected = listOf(
            "LilyLoadHost.kt" to "fun <T> LilyLoadHost(",
            "LilyLoadHost.kt" to "fun LilySkeletonRows(",
            "LilyStateRows.kt" to "fun LilyInlineRetry(",
            "LilyStateRows.kt" to "fun LilyPermissionRow(",
            "LilyStateRows.kt" to "fun LilyToggleRow(",
            "LilyStateRows.kt" to "fun LilyUnknown(",
            "Theme.kt" to "fun ConfirmDangerDialog(",
        )
        expected.forEach { (file, declaration) ->
            assertTrue("$file 里找不到 $declaration", source(file).contains(declaration))
        }
    }

    @Test
    fun `动效组件的 description 必填`() {
        val text = source("MotionStates.kt")
        listOf("PulsingDots", "SpinningArc").forEach { name ->
            val params = declaration(text, name)
            assertTrue("$name 的 description 应为非空 String", params.contains("description: String,"))
            assertFalse("$name 的 description 不能再可空", params.contains("description: String?"))
        }
    }

    @Test
    fun `转圈与三点的调用点都带了 description`() {
        listOf("SpinningArc", "PulsingDots").forEach { name ->
            val sites = callSites(name)
            assertTrue("$name 没有任何调用点？", sites.isNotEmpty())
            sites.forEach { (file, call) ->
                assertTrue("$file 里的 $name 调用缺少 description：$call", call.contains("description"))
                assertFalse("$file 里的 $name 传了空 description：$call", call.contains("description = null"))
            }
        }
    }

    @Test
    fun `顶栏空标题不渲染节点`() {
        val text = source("LilyShell.kt")
        assertTrue("LilyTopBar 缺少空标题判断", text.contains("title.isNotBlank()"))
    }

    @Test
    fun `破坏性确认支持运行中与错误留在弹窗`() {
        val text = source("Theme.kt")
        val dialog = text.substringAfter("fun ConfirmDangerDialog(").substringBefore("\n}\n")
        assertTrue("ConfirmDangerDialog 缺少 running 参数", dialog.contains("running: Boolean = false"))
        assertTrue("ConfirmDangerDialog 缺少 error 参数", dialog.contains("error: String?"))
        assertTrue("运行中要把确认按钮置灰", dialog.contains("confirmEnabled && !running"))
    }
}
