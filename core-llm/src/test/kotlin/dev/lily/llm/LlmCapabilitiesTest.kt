package dev.lily.llm

import dev.lily.api.ImageDetail
import dev.lily.api.LlmVendorFamily
import dev.lily.api.ModelCapabilities
import dev.lily.api.ModelConfig
import dev.lily.api.ModelRole
import dev.lily.api.ThinkingEffort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LlmCapabilitiesTest {

    private fun ark(model: String = "doubao-seed-2-1-pro-260628") = ModelConfig(
        role = ModelRole.CHAT,
        baseUrl = "https://ark.cn-beijing.volces.com/api/v3/",
        model = model,
        apiKey = "k",
        family = LlmVendorFamily.ARK,
    )

    private fun openai(model: String = "gpt-5.1") = ModelConfig(
        role = ModelRole.CHAT,
        baseUrl = "https://api.openai.com/v1/",
        model = model,
        apiKey = "k",
        family = LlmVendorFamily.OPENAI,
    )

    private fun deepseek(model: String = "deepseek-reasoner") = ModelConfig(
        role = ModelRole.CHAT,
        baseUrl = "https://api.deepseek.com/v1/",
        model = model,
        apiKey = "k",
        family = LlmVendorFamily.DEEPSEEK,
    )

    @Test
    fun `ark declares its own field names`() {
        val config = ark()
        assertEquals("thinking.type", LlmCapabilities.fieldName(config, LlmFeature.THINKING))
        assertEquals("prompt_cache_key", LlmCapabilities.fieldName(config, LlmFeature.PROMPT_CACHE_KEY))
        assertTrue(LlmCapabilities.fieldName(config, LlmFeature.IMAGE_DETAIL).contains("image_pixel_limit"))
        assertEquals("max_completion_tokens", LlmCapabilities.fieldName(config, LlmFeature.MAX_COMPLETION_TOKENS))
    }

    @Test
    fun `deepseek uses automatic prefix cache and has no cache key`() {
        val config = deepseek()
        assertFalse(LlmCapabilities.supports(config, LlmFeature.PROMPT_CACHE_KEY))
        assertFalse(LlmCapabilities.supports(config, LlmFeature.THINKING))
        val note = LlmCapabilities.report(config).first { it.feature == LlmFeature.PROMPT_CACHE_KEY }.note
        assertTrue(note.contains("自动前缀缓存"))
    }

    @Test
    fun `openai reasoning models fix temperature at one`() {
        val rule = LlmCapabilities.temperatureRule(openai("gpt-5.1"))
        assertTrue(rule is TemperatureRule.Fixed)
        assertEquals(1.0, (rule as TemperatureRule.Fixed).value)
        assertTrue(rule.note.contains("1.0"))
        // 普通模型仍可调。
        assertTrue(LlmCapabilities.temperatureRule(openai("gpt-4o")) is TemperatureRule.Clamped)
    }

    @Test
    fun `deepseek reasoner ignores temperature and ark clamps to zero one`() {
        assertTrue(LlmCapabilities.temperatureRule(deepseek()) is TemperatureRule.Unsupported)
        val clamped = LlmCapabilities.temperatureRule(ark()) as TemperatureRule.Clamped
        assertEquals(0.0, clamped.range.start)
        assertEquals(1.0, clamped.range.endInclusive)
    }

    @Test
    fun `image detail is not supported where the vendor cannot express it`() {
        val anthropic = ModelConfig(
            role = ModelRole.CHAT,
            baseUrl = "https://api.anthropic.com/v1",
            model = "claude-sonnet-4-5",
            apiKey = "k",
            family = LlmVendorFamily.ANTHROPIC,
        )
        assertFalse(LlmCapabilities.supports(anthropic, LlmFeature.IMAGE_DETAIL))
        assertTrue(LlmCapabilities.supports(ark(), LlmFeature.IMAGE_DETAIL))
        assertTrue(LlmCapabilities.supports(openai("gpt-4o"), LlmFeature.IMAGE_DETAIL))
    }

    @Test
    fun `thinking is only claimed for models that really have it`() {
        assertFalse(LlmCapabilities.supports(ark("doubao-embedding-large"), LlmFeature.THINKING))
        assertTrue(LlmCapabilities.supports(ark(), LlmFeature.THINKING))
        assertFalse(LlmCapabilities.supports(openai("gpt-4o"), LlmFeature.THINKING))
        assertTrue(LlmCapabilities.supports(openai("o3-mini"), LlmFeature.THINKING))
    }

    @Test
    fun `report explains unsupported capabilities instead of guessing`() {
        val states = LlmCapabilities.report(deepseek())
        val thinking = states.first { it.feature == LlmFeature.THINKING }
        assertFalse(thinking.supported)
        assertTrue(thinking.note.isNotBlank())
        assertEquals(LlmFeature.entries.size, states.size)
    }

    @Test
    fun `family is inferred from base url when not declared`() {
        val inferred = ModelConfig(
            role = ModelRole.CHAT,
            baseUrl = "https://ark.cn-beijing.volces.com/api/v3/",
            model = "doubao-seed-2-1-pro-260628",
            apiKey = "k",
        )
        assertEquals(LlmVendorFamily.ARK, LlmCapabilities.familyOf(inferred))
        val unknown = ModelConfig(ModelRole.CHAT, "https://example.com/v1", "m", "k")
        assertEquals(LlmVendorFamily.COMPATIBLE, LlmCapabilities.familyOf(unknown))
    }

    @Test
    fun `ark image pixel limit encodes detail levels`() {
        assertEquals(3_136 to 1_048_576, LlmCapabilities.arkImagePixelLimit(ImageDetail.LOW))
        assertEquals(3_136 to 4_014_080, LlmCapabilities.arkImagePixelLimit(ImageDetail.HIGH))
        assertEquals(null, LlmCapabilities.arkImagePixelLimit(ImageDetail.AUTO))
    }

    @Test
    fun `directory capabilities win over static guesses`() {
        val config = ark().copy(
            capabilities = ModelCapabilities(
                contextWindow = 131_072,
                thinking = false,
                prefixCache = false,
            ),
        )
        assertEquals(131_072, LlmCapabilities.contextWindow(config))
        assertFalse(LlmCapabilities.supports(config, LlmFeature.THINKING))
        assertFalse(LlmCapabilities.supports(config, LlmFeature.PROMPT_CACHE_KEY))
    }

    @Test
    fun `max completion tokens is used only for thinking models`() {
        assertTrue(LlmCapabilities.useMaxCompletionTokens(ark(), ThinkingEffort.HIGH))
        assertFalse(LlmCapabilities.useMaxCompletionTokens(ark(), ThinkingEffort.OFF))
        assertTrue(LlmCapabilities.useMaxCompletionTokens(openai("gpt-5.1"), null))
        assertFalse(LlmCapabilities.useMaxCompletionTokens(deepseek(), ThinkingEffort.HIGH))
    }
}
