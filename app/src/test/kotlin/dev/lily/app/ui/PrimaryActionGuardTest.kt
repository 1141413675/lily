package dev.lily.app.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 主行动分层守卫（界面收敛 S3）。
 *
 * 钉三件事：`ui/` 不再直接使用 material3 的 `Button`、主色只从 token 取、
 * 主按钮热区不小于 48dp。和 [StateComponentContractTest] 一样扫源码——
 * Compose 组件没法在纯 JVM 单测里量尺寸，只能守住「写法」。
 */
class PrimaryActionGuardTest {

    private val uiDir = File("src/main/kotlin/dev/lily/app/ui")

    private fun source(name: String): String {
        val file = File(uiDir, name)
        assertTrue("找不到 UI 源码：${file.absolutePath}", file.isFile)
        return file.readText()
    }

    private fun uiSources(): List<File> =
        uiDir.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.toList()

    /** 取从 [open] 处括号开始的配平片段。 */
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

    /** 取函数声明（名字 + 参数表）。 */
    private fun declaration(text: String, name: String): String {
        val start = text.indexOf("fun $name(")
        assertTrue("找不到函数声明 $name", start >= 0)
        val params = balanced(text, start + "fun $name".length)
        // 偏移要带上 `fun $name` 本身，否则会把结尾截掉一段。
        return text.substring(start, start + "fun $name".length + params.length)
    }

    /** 取函数声明 + 实现体：颜色、高度这些 token 都写在体里，只看签名取不到。 */
    private fun implementation(text: String, name: String): String {
        val head = declaration(text, name)
        val start = text.indexOf(head)
        val bodyOpen = text.indexOf('{', start + head.length)
        if (bodyOpen < 0) return head
        return head + balancedBraces(text, bodyOpen)
    }

    /** 取从 [open] 处花括号开始的配平片段。 */
    private fun balancedBraces(text: String, open: Int): String {
        var depth = 0
        var index = open
        while (index < text.length) {
            when (text[index]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return text.substring(open, index + 1)
                }
            }
            index++
        }
        return text.substring(open)
    }

    @Test
    fun `ui 里不再直接 import material3 的 Button`() {
        uiSources().forEach { file ->
            file.readLines().forEach { line ->
                assertFalse(
                    "${file.name} 仍在直接 import material3.Button：$line",
                    line.trim() == "import androidx.compose.material3.Button",
                )
            }
        }
    }

    @Test
    fun `ui 里不再直接调用 material3 的 Button`() {
        // 只匹配裸 `Button(`：LilyButton / TextButton / OutlinedButton / IconButton 前面都是标识符字符，不会命中。
        val rawButton = Regex("(?<![\\w.])Button\\(")
        uiSources().forEach { file ->
            val text = file.readText()
            assertFalse("${file.name} 仍在直接调用 material3.Button", rawButton.containsMatchIn(text))
        }
    }

    @Test
    fun `主按钮走 accent 与 accentInk 且不写字面色值`() {
        val text = source("LilyControls.kt")
        val button = implementation(text, "LilyButton")
        assertTrue("LilyButton 的容器色应是 palette.accent", button.contains("palette.accent"))
        assertTrue("LilyButton 的字色应是 palette.accentInk", button.contains("palette.accentInk"))
        assertFalse("LilyButton 里不应出现字面色值", button.contains("Color(0x"))
    }

    @Test
    fun `次按钮降为 surface2 与发丝线`() {
        val secondary = implementation(source("LilyControls.kt"), "LilySecondaryButton")
        assertTrue("LilySecondaryButton 的容器色应是 palette.surface2", secondary.contains("palette.surface2"))
        assertTrue("LilySecondaryButton 应带发丝线", secondary.contains("border = palette.line"))
    }

    @Test
    fun `选中胶囊降为 accentSoft 而不是实心主色`() {
        val chip = implementation(source("LilyControls.kt"), "LilyChip")
        assertTrue("LilyChip 选中底应是 palette.accentSoft", chip.contains("selectedContainerColor = palette.accentSoft"))
        assertTrue("LilyChip 选中字应是 palette.accentOnSoft", chip.contains("selectedLabelColor = palette.accentOnSoft"))
        assertFalse("LilyChip 选中不应再用实心 accent", chip.contains("selectedContainerColor = palette.accent,"))
    }

    @Test
    fun `主按钮视觉高度 52dp 且热区不小于 48dp`() {
        val text = source("LilyControls.kt")
        val pill = implementation(text, "LilyPillButton")
        assertTrue("药丸骨架应按 minHeight 设最小高度", pill.contains("heightIn(min = minHeight)"))
        assertTrue("主按钮的高度默认值应是 52dp", pill.contains("minHeight: Dp = 52.dp"))

        // 主按钮不显式传 minHeight，因此落在 52dp；同时确认 48dp 热区 token 没被改小。
        val tokens = source("DesignTokens.kt")
        assertTrue("触控热区 token 应保持 48dp", tokens.contains("val touchTarget = 48.dp"))
    }

    @Test
    fun `四个药丸按钮都给到 48dp 以上的热区`() {
        val text = source("LilyControls.kt")
        listOf("LilyGhostButton", "LilyDangerButton").forEach { name ->
            assertTrue(
                "$name 应显式用 SizeTokens.touchTarget 兜住 48dp 热区",
                implementation(text, name).contains("minHeight = SizeTokens.touchTarget"),
            )
        }
        listOf("LilyButton", "LilySecondaryButton").forEach { name ->
            assertFalse(
                "$name 不应把高度压到 52dp 以下",
                implementation(text, name).contains("minHeight = "),
            )
        }
    }
}
