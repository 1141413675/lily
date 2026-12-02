package dev.lily.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ApiErrorsTest {

    @Test
    fun `invalid key explains re-copying the key instead of generic failure`() {
        val failure = ApiErrors.explain(401, """{"error":{"message":"Invalid API key"}}""", "火山方舟")
        assertEquals(ApiErrorKind.AUTH, failure.kind)
        assertTrue(failure.advice.contains("Key 无效或已失效"))
    }

    @Test
    fun `403 ip whitelist and model permission are told apart`() {
        val ip = ApiErrors.explain(403, """{"error":{"code":"AccessDenied","message":"ip 1.2.3.4 not in whitelist"}}""", "火山方舟")
        assertTrue(ip.advice.contains("IP 白名单"))
        val noModel = ApiErrors.explain(403, """{"error":{"message":"no permission to access model doubao"}}""", "火山方舟")
        assertTrue(noModel.advice.contains("没有该模型的权限"))
    }

    @Test
    fun `404 points at model id or a key from another project`() {
        val failure = ApiErrors.explain(404, """{"error":{"message":"model not found"}}""", "火山方舟")
        assertEquals(ApiErrorKind.MODEL, failure.kind)
        assertTrue(failure.advice.contains("别的项目"))
    }

    @Test
    fun `not activated model gets an activation hint`() {
        val failure = ApiErrors.explain(403, """{"error":{"code":"ModelNotOpen","message":"model not activated"}}""", "火山方舟")
        assertEquals(ApiErrorKind.MODEL, failure.kind)
        assertTrue(failure.advice.contains("尚未开通"))
    }

    @Test
    fun `arrears is billing not rate limit`() {
        val failure = ApiErrors.explain(403, """{"error":{"code":"AccountOverdueError","message":"账号欠费"}}""", "火山方舟")
        assertEquals(ApiErrorKind.QUOTA, failure.kind)
        assertTrue(failure.advice.contains("欠费"))
    }

    @Test
    fun `429 distinguishes concurrency from plain rate limit`() {
        val concurrency = ApiErrors.explain(429, """{"error":{"message":"concurrency limit exceeded"}}""", "火山方舟")
        assertTrue(concurrency.advice.contains("并发数超限"))
        val rate = ApiErrors.explain(429, """{"error":{"message":"rate limit"}}""", "火山方舟")
        assertTrue(rate.advice.contains("限流"))
    }

    @Test
    fun `voice style plain text errors still map to a readable kind`() {
        val failure = ApiErrors.explain(null, "Token is invalid.", "豆包语音识别")
        assertEquals(ApiErrorKind.AUTH, failure.kind)
    }
}
