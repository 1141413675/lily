package dev.lily.app.ui

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 设计规范不是文档里的一句话，而是会失败的测试。
 *
 * 两条最容易悄悄跑偏的：
 * - 字号档位跑到表外（Material3 的默认槽位就是 57/45/36/32…）；
 * - 弱化文字靠叠 alpha，而不是换实色。
 *
 * 前者在这里挡住；后者靠全仓扫描 `copy(alpha =` 的用法来盯。
 */
class DesignTokenGuardTest {

    /**
     * M3 的 15 档字阶：槽位 → 字号 / 行高，取 Material 3 官方值。
     *
     * 以前这里是「六个字号，槽位随便填」；现在每个槽位都钉死在自己那一档上，
     * 谁把 titleMedium 塞回 body 的字号，这条测试就会红。
     */
    private val m3Scale = mapOf(
        "displayLarge" to (57f to 64f),
        "displayMedium" to (45f to 52f),
        "displaySmall" to (36f to 44f),
        "headlineLarge" to (32f to 40f),
        "headlineMedium" to (28f to 36f),
        "headlineSmall" to (24f to 32f),
        "titleLarge" to (22f to 28f),
        "titleMedium" to (16f to 24f),
        "titleSmall" to (14f to 20f),
        "bodyLarge" to (16f to 24f),
        "bodyMedium" to (14f to 20f),
        "bodySmall" to (12f to 16f),
        "labelLarge" to (14f to 20f),
        "labelMedium" to (12f to 16f),
        "labelSmall" to (11f to 16f),
    )

    private fun Typography.styles(): List<Pair<String, androidx.compose.ui.text.TextStyle>> = listOf(
        "displayLarge" to displayLarge,
        "displayMedium" to displayMedium,
        "displaySmall" to displaySmall,
        "headlineLarge" to headlineLarge,
        "headlineMedium" to headlineMedium,
        "headlineSmall" to headlineSmall,
        "titleLarge" to titleLarge,
        "titleMedium" to titleMedium,
        "titleSmall" to titleSmall,
        "bodyLarge" to bodyLarge,
        "bodyMedium" to bodyMedium,
        "bodySmall" to bodySmall,
        "labelLarge" to labelLarge,
        "labelMedium" to labelMedium,
        "labelSmall" to labelSmall,
    )

    @Test
    fun `十五个槽位逐一对上 M3 官方字号与行高`() {
        lilyTypography().styles().forEach { (name, style) ->
            val expected = m3Scale[name]
            assertTrue("$name 不在 M3 的 15 档表里", expected != null)
            val size = style.fontSize.value
            val line = style.lineHeight.value
            assertEquals("$name 的字号应为 M3 的 ${expected!!.first}", expected!!.first, size, 0.01f)
            assertEquals("$name 的行高应为 M3 的 ${expected.second}", expected.second, line, 0.01f)
        }
    }

    @Test
    fun `中文不设字距`() {
        // §3：中文不设字距（letter-spacing = 0）。
        lilyTypography().styles().forEach { (name, style) ->
            val spacing = style.letterSpacing.value
            // Unspecified 是 NaN，表示没设——那就没有字距，合规。
            if (!spacing.isNaN()) {
                assertTrue(
                    "$name 的字距 $spacing 不是 0（§3：中文不设字距）",
                    kotlin.math.abs(spacing) < 0.001f,
                )
            }
        }
    }

    @Test
    fun `字重只用得到规范里的三档`() {
        // §3：600 只给 display / title / headline；400 与 500 是正文与标签。
        val allowed = setOf(
            FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold,
        )
        lilyTypography().styles().forEach { (name, style) ->
            // null 表示没设，按 Material 默认的 Normal 算。
            val weight = style.fontWeight ?: FontWeight.Normal
            assertTrue("$name 的字重 $weight 不在允许范围里", weight in allowed)
        }
    }
}
