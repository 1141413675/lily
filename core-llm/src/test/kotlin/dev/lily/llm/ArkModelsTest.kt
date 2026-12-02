package dev.lily.llm

import dev.lily.api.ModelLifecycle
import dev.lily.api.ModelModality
import dev.lily.api.ModelSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ArkModelsTest {

    @Test
    fun `parses real capability fields and lifecycle`() {
        val models = ArkModels.parse(
            """
            {
              "object": "list",
              "data": [
                {
                  "id": "doubao-seed-2-1-pro-260915",
                  "display_name": "Doubao Seed 2.1 Pro",
                  "context_window": 1048576,
                  "max_output_tokens": 262144,
                  "input_modalities": ["text", "image"],
                  "output_modalities": ["text"],
                  "features": ["thinking", "function_calling", "json_schema", "prefix_cache"],
                  "reasoning_efforts": ["minimal", "low", "high"],
                  "default_reasoning_effort": "medium",
                  "status": "Published"
                },
                {
                  "id": "doubao-seed-2-0-pro-260215",
                  "status": "Retiring",
                  "retiring_at": "2027-01-01T00:00:00Z"
                }
              ]
            }
            """.trimIndent(),
        )

        assertEquals(2, models.size)
        val pro = models.first()
        assertEquals(1_048_576, pro.capabilities.contextWindow)
        assertEquals(262_144, pro.capabilities.maxOutputTokens)
        assertTrue(ModelModality.IMAGE in pro.capabilities.inputModalities)
        assertTrue(pro.capabilities.thinking)
        assertTrue(pro.capabilities.functionCalling)
        assertTrue(pro.capabilities.jsonSchema)
        assertTrue(pro.capabilities.prefixCache)
        assertEquals("medium", pro.capabilities.defaultReasoningEffort)
        assertEquals(ModelLifecycle.PUBLISHED, pro.lifecycle)
        assertEquals(ModelSource.REMOTE, pro.source)

        assertEquals(ModelLifecycle.RETIRING, models[1].lifecycle)
        assertTrue(models[1].retiring)
    }

    @Test
    fun `tolerates the minimal openai style list and alternate wrappers`() {
        val minimal = ArkModels.parse("""{"object":"list","data":[{"id":"m1","object":"model"}]}""")
        assertEquals(1, minimal.size)
        assertEquals("m1", minimal[0].id)
        assertEquals(ModelLifecycle.UNKNOWN, minimal[0].lifecycle)
        assertTrue(ModelModality.TEXT in minimal[0].capabilities.inputModalities)

        val capital = ArkModels.parse("""{"Items":[{"Name":"m2"}]}""")
        assertEquals("m2", capital.single().id)
    }

    @Test
    fun `unknown or broken payload returns empty instead of throwing`() {
        assertTrue(ArkModels.parse("not json").isEmpty())
        assertTrue(ArkModels.parse("""{"data":"nope"}""").isEmpty())
    }

    @Test
    fun `lifecycle accepts retired and chinese wording`() {
        val retired = ArkModels.parse("""{"data":[{"id":"a","status":"RETIRED"}]}""").single()
        assertEquals(ModelLifecycle.RETIRED, retired.lifecycle)
        val chinese = ArkModels.parse("""{"data":[{"id":"b","status":"即将下线"}]}""").single()
        assertEquals(ModelLifecycle.RETIRING, chinese.lifecycle)
    }
}
