package dev.lily.app.volc

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 用**真实响应**验证用量解析。
 *
 * 样本是 2026-11-29 从方舟管控面 `GetInferenceUsage` 拿到的原始返回
 * （账号级，已去掉 RequestId）。解析必须认得真实结构：
 * 外层包着 `Result`，`Data` 是二维数组，列的含义由 `Fields` 定义。
 */
class OfficialUsageParseTest {

    private fun sample(): String =
        checkNotNull(javaClass.classLoader?.getResourceAsStream("ark_inference_usage_sample.json")) {
            "缺少真实响应样本"
        }.bufferedReader().readText()

    @Test
    fun `真实响应能解析出输入输出与请求数`() {
        val usage = parseUsage(sample())
        // 样本合计：输入 745597、输出 3800、请求 205
        assertEquals(745597L, usage.inputTokens)
        assertEquals(3800L, usage.outputTokens)
        assertEquals(205L, usage.requests)
        assertEquals(749397L, usage.totalTokens)
    }

    @Test
    fun `列顺序变了也能对上`() {
        // 真实字段顺序：AccountID, Day, InputTokens, CacheTokensHit, OutputTokens, ...
        // OutputTokens 在第 5 列而不是第 4 列——按名字取，不能按下标取。
        val text = """
            {"Result":{
              "Fields":[{"Name":"AccountID","Type":"BIGINT"},{"Name":"Day","Type":"DATE"},
                        {"Name":"InputTokens","Type":"BIGINT"},{"Name":"CacheTokensHit","Type":"BIGINT"},
                        {"Name":"OutputTokens","Type":"BIGINT"},{"Name":"ReqCnt","Type":"BIGINT"}],
              "Data":[["1","2026-11-28",100,60,20,3]]
            }}
        """.trimIndent()
        val usage = parseUsage(text)
        assertEquals(100L, usage.inputTokens)
        assertEquals(20L, usage.outputTokens)
        assertEquals(3L, usage.requests)
    }

    @Test
    fun `认不出的结构就返回空而不是崩`() {
        assertEquals(0L, parseUsage("not json").inputTokens)
        assertEquals(0L, parseUsage("{}").inputTokens)
        assertEquals(0L, parseUsage("""{"Result":{}}""").inputTokens)
    }
}
