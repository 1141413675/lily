package dev.lily.app.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 第二道守卫：LazyList 不要放进竖向可滚动的容器里。
 *
 * `Column(Modifier.verticalScroll(...))` 里的 LazyColumn / LazyVerticalGrid
 * 会拿到「无限高度」的测量约束，Compose 直接抛
 * `IllegalStateException: Vertically scrollable component was measured with an
 * infinity maximum height constraints` —— 而且只在**列表真有内容**时才崩，
 * 空列表走的是另一条分支，所以本地和 CI 常常看不出来。
 *
 * 角色主页就踩过这个坑：动态页（LazyColumn）和照片页（LazyVerticalGrid）
 * 都塞在 `SettingsSubpage` 的竖向滚动区里，一进主页就崩。
 * 现在 `SettingsSubpage` 有 `scroll = false` 这一档，内容自己滚。
 *
 * 这里扫源码，把「可滚动容器里放 LazyList」这种写法挡住。
 */
class LazyListInScrollGuardTest {

    /** 竖向可滚动的容器。 */
    private val scrollContainers = listOf(
        "verticalScroll(",
    )

    /** 会拿到无限高度约束的懒加载列表。 */
    private val lazyLists = listOf(
        "LazyColumn(",
        "LazyVerticalGrid(",
        "LazyRow(",
        "LazyHorizontalGrid(",
    )

    /** 这些是本守卫不管的：横向的 LazyRow 不吃高度约束。 */
    private val exemptLists = listOf(
        "LazyRow(",
        "LazyHorizontalGrid(",
    )

    @Test
    fun `LazyList 不要放进竖向滚动容器`() {
        val dir = File("src/main/kotlin/dev/lily/app/ui")
        assertTrue("找不到 UI 源码目录：${dir.absolutePath}", dir.isDirectory)
        val offenders = mutableListOf<String>()
        dir.walkTopDown().filter { it.name.endsWith(".kt") }.forEach { file ->
            val lines = file.readLines()
            lines.forEachIndexed { index, rawLine ->
                val line = rawLine.substringBefore("//")
                if (!scrollContainers.any { line.contains(it) }) return@forEachIndexed
                if (!lazyLists.any { line.contains(it) }) return@forEachIndexed
                if (exemptLists.any { line.contains(it) }) return@forEachIndexed
                offenders += "${file.name}:${index + 1}  $line"
            }
        }
        assertTrue(
            "LazyList 不能放进竖向滚动容器（会拿到无限高度约束，直接崩）：\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    /**
     * `SettingsSubpage` 的内容区默认自带竖向滚动，
     * 里面要放懒加载列表就得显式关掉它（`scroll = false`），
     * 由内容自己滚、并给列表明确的高度。
     *
     * 做法：找出每个 `SettingsSubpage(` 调用，看它这一行的参数里有没有
     * `scroll = false`；再看**这个调用的内容 lambda** 里调用了哪些 composable，
     * 那些 composable 内部有没有懒加载列表。两个条件同时成立才算违规。
     */
    @Test
    fun `SettingsSubpage 里放懒加载列表时要关掉自带滚动`() {
        val dir = File("src/main/kotlin/dev/lily/app/ui")
        val sources = dir.walkTopDown().filter { it.name.endsWith(".kt") }.map { it to it.readText() }.toList()
        // 哪些 composable 内部含懒加载列表。
        val lazyComposables = mutableSetOf<String>()
        sources.forEach { (file, text) ->
            functionBodies(text).forEach { (name, body) ->
                if (lazyLists.any { body.contains(it) }) lazyComposables += name
            }
        }

        val offenders = mutableListOf<String>()
        sources.forEach { (file, text) ->
            var at = 0
            while (true) {
                val call = text.indexOf("SettingsSubpage(", at)
                if (call < 0) break
                val open = text.indexOf('(', call)
                val close = matchParen(text, open)
                if (close < 0) break
                val head = text.substring(call, close + 1)
                // 内容是尾随 lambda：SettingsSubpage(...) { ... }
                val lambdaStart = text.indexOf('{', close)
                val lambdaEnd = if (lambdaStart < 0) -1 else matchBrace(text, lambdaStart)
                val body = if (lambdaEnd < 0) "" else text.substring(lambdaStart, lambdaEnd)
                val usesLazy = composableCallsIn(body).any { it in lazyComposables }
                if (usesLazy && !head.contains("scroll = false")) {
                    val lineNo = text.substring(0, call).count { it == '\n' } + 1
                    offenders += "${file.name}:$lineNo  ${head.replace(Regex("\\s+"), " ")}"
                }
                at = close + 1
            }
        }
        assertTrue(
            "SettingsSubpage 内容区自带竖向滚动，放 LazyList 要写 scroll = false：\n" + offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    /** 函数名 → 函数体。取 `fun 名(` 后面配平的括号。 */
    private fun functionBodies(text: String): Map<String, String> {
        val result = mutableMapOf<String, String>()
        val pattern = Regex("""fun\s+([A-Za-z_][A-Za-z0-9_]*)\s*\(""")
        pattern.findAll(text).forEach { m ->
            val name = m.groupValues[1]
            val open = text.indexOf('(', m.range.first)
            val close = matchParen(text, open)
            if (close > open) result[name] = text.substring(close + 1, minOf(close + 4000, text.length))
        }
        return result
    }

    /** lambda 里调用到的 composable（大写开头的标识符 + 左括号）。 */
    private fun composableCallsIn(body: String): Set<String> =
        Regex("""\b([A-Z][A-Za-z0-9_]*)\s*\(""").findAll(body).map { it.groupValues[1] }.toSet()

    /** 从 open（一个左括号）开始，找到配平的右括号。 */
    private fun matchParen(text: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
                '"' -> {
                    // 跳过字符串字面量里的括号
                    i++
                    while (i < text.length && text[i] != '"') {
                        if (text[i] == '\\') i++
                        i++
                    }
                }
            }
            i++
        }
        return -1
    }

    /** 从 open（一个左花括号）开始，找到配平的右花括号。 */
    private fun matchBrace(text: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
                '"' -> {
                    i++
                    while (i < text.length && text[i] != '"') {
                        if (text[i] == '\\') i++
                        i++
                    }
                }
            }
            i++
        }
        return -1
    }
}
