package dev.lily.app.usage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 花费换算要按缓存命中算，否则会高估一大截。
 *
 * 依据是真实账号的官方用量（2026-11-29 查得）：
 * 近 7 天输入 745597 token，其中 **565016 是缓存命中（75%）**。
 * 方舟的缓存命中价是普通输入的 1/5——不区分的话花费会虚高数倍。
 */
class CacheAwareCostTest {

    private val model = "doubao-seed-2-1-pro-260915"

    @Test
    fun `缓存命中按缓存价算`() {
        val store = UsageStore(Files.createTempDirectory("usage").resolve("usage.json").toFile())
        // 1000 个输入里 750 个是缓存命中
        store.record(model, inputTokens = 1000, outputTokens = 100, cachedInputTokens = 750)

        val entry = store.today().byModel.getValue(model)
        assertEquals(1000L, entry.inputTokens)
        assertEquals(750L, entry.cachedInputTokens)
        assertEquals(250L, entry.freshInputTokens)

        // 2-1-pro：输入 ¥6/百万、缓存 ¥1.2/百万、输出 ¥30/百万
        val cost = estimateCost(model, entry)!!
        val expected = 6.0 * 250 / 1_000_000 + 1.2 * 750 / 1_000_000 + 30.0 * 100 / 1_000_000
        assertEquals(expected, cost, 1e-9)
    }

    @Test
    fun `不区分缓存会明显高估`() {
        val store = UsageStore(Files.createTempDirectory("usage").resolve("usage.json").toFile())
        store.record(model, inputTokens = 1000, outputTokens = 100, cachedInputTokens = 750)
        val entry = store.today().byModel.getValue(model)

        val withCache = estimateCost(model, entry)!!
        val withoutCache = 6.0 * 1000 / 1_000_000 + 30.0 * 100 / 1_000_000

        assertTrue("区分缓存必须更便宜", withCache < withoutCache)
        // 75% 缓存命中时，不区分会高估约 67%
        // （输入部分省下 60%，但输出单价高、占了大头，所以整体倍数没到 4 倍）
        assertEquals(1.667, withoutCache / withCache, 0.01)
    }

    @Test
    fun `没有缓存信息时按普通输入算`() {
        val store = UsageStore(Files.createTempDirectory("usage").resolve("usage.json").toFile())
        store.record(model, inputTokens = 1000, outputTokens = 100)
        val entry = store.today().byModel.getValue(model)
        assertEquals(0L, entry.cachedInputTokens)
        assertEquals(1000L, entry.freshInputTokens)
        assertEquals(6.0 * 1000 / 1_000_000 + 30.0 * 100 / 1_000_000, estimateCost(model, entry)!!, 1e-9)
    }

    @Test
    fun `缓存命中不会超过输入总量`() {
        val store = UsageStore(Files.createTempDirectory("usage").resolve("usage.json").toFile())
        store.record(model, inputTokens = 100, outputTokens = 10, cachedInputTokens = 500)
        val entry = store.today().byModel.getValue(model)
        assertEquals(100L, entry.cachedInputTokens)
        assertEquals(0L, entry.freshInputTokens)
    }
}
