package dev.lily.app.settings

import dev.lily.api.ModelInfo
import dev.lily.api.ModelLifecycle
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ArkModelDirectoryTest {

    private val builtin = listOf(
        ModelInfo(id = "doubao-seed-2-1-pro-260915", displayName = "内置 Pro", lifecycle = ModelLifecycle.PUBLISHED),
        ModelInfo(id = "doubao-seed-2-0-pro-260215", displayName = "内置旧 Pro", lifecycle = ModelLifecycle.PUBLISHED),
    )

    private var now = 1_000L
    private var calls = 0
    private val temp: File = File.createTempFile("ark-models", ".json").also { it.delete(); it.parentFile?.mkdirs() }

    private fun directory(response: () -> String?) = ArkModelDirectory(
        cacheFile = temp,
        builtin = builtin,
        clock = { now },
        successIntervalMs = 6 * 60 * 60 * 1000L,
        failureIntervalMs = 30 * 60 * 1000L,
        fetchRaw = { _, _ ->
            calls++
            response() ?: error("offline")
        },
    )

    @AfterTest
    fun cleanUp() {
        temp.delete()
    }

    @Test
    fun `no key or offline keeps the builtin table`() = runTest {
        val dir = directory { null }
        assertFalse(dir.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", ""))
        assertEquals(builtin.size, dir.models().size)
        assertEquals("内置 Pro", dir.find("doubao-seed-2-1-pro-260915")?.displayName)
        assertEquals(0, calls)
    }

    @Test
    fun `remote capabilities override guesses and unknown models are added`() = runTest {
        val dir = directory {
            """
            {"data":[
              {"id":"doubao-seed-2-1-pro-260915","context_window":1048576,"features":["thinking","prefix_cache"]},
              {"id":"doubao-seed-2-0-pro-260215","status":"Retiring"},
              {"id":"brand-new-model","context_window":262144}
            ]}
            """.trimIndent()
        }
        assertTrue(dir.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key"))
        assertEquals(1_048_576, dir.find("doubao-seed-2-1-pro-260915")?.capabilities?.contextWindow)
        assertEquals(ModelLifecycle.RETIRING, dir.find("doubao-seed-2-0-pro-260215")?.lifecycle)
        assertNotNull(dir.find("brand-new-model"))
        assertTrue(dir.retiringNotice("doubao-seed-2-0-pro-260215")!!.contains("即将下线"))
        assertEquals(null, dir.retiringNotice("doubao-seed-2-1-pro-260915"))
        assertEquals(3, dir.models().size)
    }

    @Test
    fun `refresh is throttled and failures retry later`() = runTest {
        val dir = directory { """{"data":[{"id":"x"}]}""" }
        assertTrue(dir.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key"))
        now += 60_000
        assertFalse(dir.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key"))
        assertEquals(1, calls)
        now += 6 * 60 * 60 * 1000L
        assertTrue(dir.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key"))
        assertEquals(2, calls)
    }

    @Test
    fun `cache survives restart and is used before the next refresh`() = runTest {
        val first = directory { """{"data":[{"id":"cached","context_window":131072}]}""" }
        first.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key")
        val callsAfterFirst = calls

        val restarted = directory { null }
        assertEquals(131_072, restarted.find("cached")?.capabilities?.contextWindow)
        // 缓存时间在 6 小时内：重启不请求。
        assertFalse(restarted.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key"))
        assertEquals(callsAfterFirst, calls)
    }

    @Test
    fun `failure does not break the directory`() = runTest {
        val dir = directory { throw IllegalStateException("boom") }
        assertFalse(dir.refreshIfDue("https://ark.cn-beijing.volces.com/api/v3", "key"))
        assertEquals(builtin.size, dir.models().size)
    }
}
