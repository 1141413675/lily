package dev.lily.app

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 正则的 Android 兼容性守卫。
 *
 * 手机上 `java.util.regex` 底下是 **ICU**，比 JVM 的实现严：
 * - 未转义的 `}`（悬空的元字符）——JVM 当普通字符放过去，ICU 直接报语法错；
 * - 未转义、后面又没跟数字的 `{`——同样是 ICU 报错。
 *
 * JVM 单测永远抓不到这类差异，只会在真机上炸：
 * 曾经 `McpConfig` 的 `${VAR}` 占位符正则就因为收尾的 `}` 没转义，
 * 在真机上一开口说话就崩（通话免提链路里构建 Agent 时触发）。
 *
 * 这里扫一遍各模块的正则字面量，把 ICU 不接受的写法挡住。
 */
class RegexIcuCompatGuardTest {

    /** 源码里要扫的正则字面量目录。 */
    private val scannedDirs = listOf(
        File("src/main/kotlin"),
        File("../core-agent/src/main/kotlin"),
        File("../core-api/src/main/kotlin"),
        File("../core-mcp/src/main/kotlin"),
        File("../core-health/src/main/kotlin"),
        File("../core-device/src/main/kotlin"),
        File("../hands/src/main/kotlin"),
    )

    @Test
    fun `正则不能有 ICU 不接受的裸花括号`() {
        val dirs = scannedDirs.filter { it.isDirectory }
        assertTrue("找不到源码目录：${scannedDirs.joinToString { it.absolutePath }}", dirs.isNotEmpty())

        val offenders = mutableListOf<String>()
        dirs.forEach { dir ->
            dir.walkTopDown().filter { it.name.endsWith(".kt") }.forEach { file ->
                file.readLines().forEachIndexed { index, rawLine ->
                    val line = rawLine.substringBefore("//")
                    patternsIn(line).forEach { literal ->
                        val problem = icuProblem(literal)
                        if (problem != null) {
                            offenders += "${file.name}:${index + 1}  $problem  ← $literal"
                        }
                    }
                }
            }
        }
        assertTrue(
            "这些正则只有真机会崩（ICU 比 JVM 严）：\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    /** 这一行里的正则字面量：内联的 `Regex(...)`，以及命名成 pattern/regex 的常量。 */
    private fun patternsIn(line: String): List<String> {
        val result = mutableListOf<String>()
        result += literalsIn(line)
        namedConstantIn(line)?.let { result += it }
        return result
    }

    /**
     * 命名成「像正则」的常量：`const val XXX_PATTERN = "..."`。
     *
     * 正则抽成常量是好事（能单测、能复用），但常量里的写法照样会被 ICU 拒，
     * 所以这里一并扫。
     */
    private fun namedConstantIn(line: String): String? {
        val assignment = Regex("""(?:const\s+)?val\s+([A-Za-z_][A-Za-z0-9_]*)\s*=\s*""").find(line) ?: return null
        val name = assignment.groupValues[1]
        if (!name.contains("PATTERN", ignoreCase = true) && !name.contains("REGEX", ignoreCase = true)) return null
        val start = assignment.range.last + 1
        if (start >= line.length || line[start] != '"') return null
        return readLiteral(line, start)
    }

    /** 找出这一行里所有 `Regex(...)` 的字符串字面量。 */
    private fun literalsIn(line: String): List<String> {
        val result = mutableListOf<String>()
        var index = 0
        while (true) {
            val at = line.indexOf("Regex(", index)
            if (at < 0) break
            var cursor = at + "Regex(".length
            while (cursor < line.length && line[cursor].isWhitespace()) cursor++
            if (cursor >= line.length) break
            val literal = readLiteral(line, cursor) ?: break
            result += literal
            index = cursor
        }
        return result
    }

    /**
     * 读出一个字符串字面量，返回**正则层面**的内容
     * （Kotlin 普通字符串里的 `\\` 还原成一个反斜杠）。
     *
     * Kotlin 的字符串模板 `${...}` 不是正则的一部分，跳过去。
     */
    private fun readLiteral(line: String, start: Int): String? {
        if (start + 2 < line.length && line.startsWith("\"\"\"", start)) {
            val end = findRawEnd(line, start + 3)
            if (end < 0) return null
            // 原始字符串里没有反斜杠转义，内容即正则本身。
            return skipTemplates(line.substring(start + 3, end))
        }
        if (line[start] != '"') return null
        val out = StringBuilder()
        var cursor = start + 1
        while (cursor < line.length) {
            val ch = line[cursor]
            if (ch == '\\' && cursor + 1 < line.length) {
                val next = line[cursor + 1]
                // Kotlin 层面：`\\` 变成一个反斜杠，其余转义原样保留（正则自己认得）。
                out.append(if (next == '\\') "\\" else "\\$next")
                cursor += 2
                continue
            }
            if (ch == '"') return out.toString()
            if (ch == '$' && cursor + 1 < line.length && line[cursor + 1] == '{') {
                val close = line.indexOf('}', cursor + 2)
                if (close < 0) return null
                cursor = close + 1
                continue
            }
            out.append(ch)
            cursor++
        }
        return null
    }

    /** 原始字符串的结束位置；内部也要跳过模板表达式里的引号。 */
    private fun findRawEnd(line: String, start: Int): Int {
        var cursor = start
        while (cursor < line.length) {
            if (line[cursor] == '$' && cursor + 1 < line.length && line[cursor + 1] == '{') {
                val close = line.indexOf('}', cursor + 2)
                if (close < 0) return -1
                cursor = close + 1
                continue
            }
            if (line.startsWith("\"\"\"", cursor)) return cursor
            cursor++
        }
        return -1
    }

    /** 去掉字符串模板表达式，只留字面量本身。 */
    private fun skipTemplates(literal: String): String {
        val out = StringBuilder()
        var cursor = 0
        while (cursor < literal.length) {
            if (literal[cursor] == '$' && cursor + 1 < literal.length && literal[cursor + 1] == '{') {
                val close = literal.indexOf('}', cursor + 2)
                if (close < 0) break
                cursor = close + 1
                continue
            }
            out.append(literal[cursor])
            cursor++
        }
        return out.toString()
    }

    /** ICU 的两条硬规矩；返回违规说明，正常返回 null。 */
    private fun icuProblem(pattern: String): String? {
        var index = 0
        var inCharClass = false
        while (index < pattern.length) {
            val ch = pattern[index]
            if (ch == '\\') {
                index += 2
                continue
            }
            if (ch == '[') {
                inCharClass = true
                index++
                continue
            }
            if (ch == ']' && inCharClass) {
                inCharClass = false
                index++
                continue
            }
            if (inCharClass) {
                index++
                continue
            }
            if (ch == '{') {
                // 合法量词：{n}、{n,}、{n,m}。后头必须是数字。
                val digits = pattern.substring(index + 1).takeWhile { it.isDigit() }
                if (digits.isEmpty()) return "未转义的 { （ICU 要求后跟数字，否则报错）"
                index += 1 + digits.length
                if (index < pattern.length && pattern[index] == ',') {
                    index++
                    val more = pattern.substring(index).takeWhile { it.isDigit() }
                    index += more.length
                }
                if (index >= pattern.length || pattern[index] != '}') return "未转义的 { （量词没闭合）"
                index++
                continue
            }
            if (ch == '}') return "未转义的 } （ICU 报 dangling metaparameter，JVM 却放行）"
            index++
        }
        return null
    }
}
