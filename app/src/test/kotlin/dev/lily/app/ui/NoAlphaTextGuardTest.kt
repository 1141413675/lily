package dev.lily.app.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 第二道守卫：弱化文字不许靠叠 alpha。
 *
 * DESIGN.md §3 写了「弱化靠换实色，不靠叠 alpha 副本」，
 * 但文档管不住后来人写下的 `color.copy(alpha = 0.78f)`——
 * 叠 alpha 会把对比度一起削掉，13px 小字直接跌破 WCAG AA。
 *
 * 这里扫一遍 UI 目录里所有「文字色叠 alpha」的写法并挡住。
 * 阴影、遮罩、渐变等非文字用途不算。
 */
class NoAlphaTextGuardTest {

    /** 叠 alpha 又同时带文字语义的典型写法。 */
    private val forbidden = listOf(
        Regex("""(color|tint|contentColor|containerColor)\s*=\s*[^,\n]*copy\(alpha"""),
    )

    /** 明确不是文字的用途，白名单。 */
    private val allowedContexts = listOf(
        "shadow", "spotColor", "ambientColor", "Color.Black", "Color.White",
        "Brush.", "background(", "Scrim", "divider", "line",
    )

    @Test
    fun `文字色不靠叠 alpha 弱化`() {
        val dir = File("src/main/kotlin/dev/lily/app/ui")
        assertTrue("找不到 UI 源码目录：${dir.absolutePath}", dir.isDirectory)
        val offenders = mutableListOf<String>()
        dir.walkTopDown().filter { it.name.endsWith(".kt") }.forEach { file ->
            file.readLines().forEachIndexed { index, line ->
                val trimmed = line.trim()
                if (forbidden.any { it.containsMatchIn(trimmed) }) {
                    val isTextUsage = listOf("Text(", "TextStyle", "contentColor", "labelColor")
                        .any { trimmed.contains(it) }
                    val isExempt = allowedContexts.any { trimmed.contains(it) }
                    if (isTextUsage && !isExempt) {
                        offenders += "${file.name}:${index + 1}  $trimmed"
                    }
                }
            }
        }
        assertTrue(
            "这些地方用叠 alpha 弱化文字（DESIGN.md §3：弱化靠换实色）：\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }
}
