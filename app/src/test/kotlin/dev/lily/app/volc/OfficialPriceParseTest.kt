package dev.lily.app.volc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用**真实响应**验证价格解析与单位换算。
 *
 * 样本是 2026-11-29 从方舟管控面 `ListModelPrices` 拿到的原始返回。
 * 关键点：官方返回的单位码是**中文**「千tokens」「张」，
 * 不是英文的 `CNY_PER_THOUSAND_TOKEN`——按英文码判断会把在线价全部丢掉。
 */
class OfficialPriceParseTest {

    private fun sample(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("ark_model_prices_sample.json")) {
            "缺少真实响应样本"
        }.bufferedReader().readText()

    @Test
    fun `文本模型换算成每百万 tokens`() {
        val prices = parseOfficialPrices(sample())
        val pro = prices.getValue("doubao-seed-2-1-pro")
        // 0.006 元/千 tokens = 6 元/百万
        assertEquals(6.0, pro.inputPerMTok!!, 0.0001)
        assertEquals(30.0, pro.outputPerMTok!!, 0.0001)
        // 0.0012 元/千 tokens = 1.2 元/百万
        assertEquals(1.2, pro.cacheHitPerMTok!!, 0.0001)
    }

    @Test
    fun `图片模型换算成每张`() {
        val prices = parseOfficialPrices(sample())
        val image = prices.getValue("doubao-seedream-5-0-flash")
        assertEquals(0.12, image.perImage!!, 0.0001)
        assertNull(image.inputPerMTok)
    }

    @Test
    fun `缓存命中价确实比普通输入便宜`() {
        val pro = parseOfficialPrices(sample()).getValue("doubao-seed-2-1-pro")
        val input = pro.inputPerMTok!!
        val cache = pro.cacheHitPerMTok!!
        assertTrue("缓存命中应该更便宜", cache < input)
        // 方舟的缓存命中价是普通输入的 1/5
        assertEquals(input / 5.0, cache, 0.01)
    }

    @Test
    fun `认得千tokens而不是只认英文码`() {
        // 「千tokens」→ ×1000；「百万tokens」→ ×1；「token」→ ×1000000
        assertEquals(6.0, perMillion("千tokens", 0.006)!!, 0.0001)
        assertEquals(6.0, perMillion("百万tokens", 6.0)!!, 0.0001)
        assertEquals(6.0, perMillion("token", 0.000006)!!, 0.0001)
        assertEquals(6.0, perMillion("CNY_PER_THOUSAND_TOKEN", 0.006)!!, 0.0001)
    }

    @Test
    fun `不认识单位就放弃而不是给个错数`() {
        assertNull(perMillion("光年", 1.0))
        assertNull(perImageUnit("斤", 1.0))
    }

    @Test
    fun `模型 id 要去掉日期后缀才是基础名`() {
        assertEquals("doubao-seed-2-1-pro", baseModelName("doubao-seed-2-1-pro-260915"))
        assertEquals("doubao-seed-2-0-mini", baseModelName("doubao-seed-2-0-mini-260428"))
        assertEquals("doubao-seedream-5-0-flash", baseModelName("doubao-seedream-5-0-flash-260915"))
        assertEquals("doubao-seed-character", baseModelName("doubao-seed-character-260628"))
        // 本来就没有日期后缀的保持原样
        assertEquals("doubao-seed-2-1-pro", baseModelName("doubao-seed-2-1-pro"))
    }

    @Test
    fun `官方价与内置快照一致`() {
        // 抽查两个：接口价与文档快照对得上，说明快照本身没写错
        val pro = parseOfficialPrices(sample()).getValue("doubao-seed-2-1-pro")
        assertEquals(
            dev.lily.app.settings.ArkCatalog.byId("doubao-seed-2-1-pro-260915")!!.inputPerMTok!!,
            pro.inputPerMTok!!,
            0.001,
        )
    }

    @Test
    fun `认不出的结构返回空表而不是崩`() {
        assertTrue(parseOfficialPrices("not json").isEmpty())
        assertTrue(parseOfficialPrices("{}").isEmpty())
        assertTrue(parseOfficialPrices("""{"Result":{}}""").isEmpty())
    }

    private fun perMillion(unit: String, raw: Double) = perMillionTokens(unit, raw)
    private fun perImageUnit(unit: String, raw: Double) = perImage(unit, raw)
}
