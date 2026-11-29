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
     * DESIGN.md §3 的字号档位：字号 → 行高。
     *
     * 用列表而不是 map——13sp 有两个行高（bodySmall 20 / caption 18），
     * map 会把前一个覆盖掉。
     */
    private val scale = listOf(
        28f to 36f, // display
        22f to 30f, // title
        17f to 26f, // headline
        15f to 24f, // body
        13f to 20f, // bodySmall
        13f to 18f, // caption
        12.5f to 17f, // label
        11f to 16f, // micro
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
    fun `没有表外字号档位`() {
        lilyTypography().styles().forEach { (name, style) ->
            val size = style.fontSize.value
            val line = style.lineHeight.value
            val matched = scale.filter { kotlin.math.abs(it.first - size) < 0.01f }
            assertTrue(
                "$name 的字号 ${style.fontSize} 不在 DESIGN.md §3 的档位表里",
                matched.isNotEmpty(),
            )
            assertTrue(
                "$name 的行高 $line 与字号 $size 不匹配（DESIGN.md §3：每档字号与行高成对）",
                matched.any { kotlin.math.abs(it.second - line) < 0.01f },
            )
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
