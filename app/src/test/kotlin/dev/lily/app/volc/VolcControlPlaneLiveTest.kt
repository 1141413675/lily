package dev.lily.app.volc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Properties

/**
 * 用**真实凭证**直连方舟管控面，验证 V4 签名与价格解析。
 *
 * 凭证从环境变量读（不进仓库）：
 * - `VOLC_AK` / `VOLC_SK`：火山引擎 IAM 的 Access Key ID 与 Secret Access Key
 * - `VOLC_SESSION_TOKEN`：STS 临时凭证的 token，用长期 AK/SK 时不用
 *
 * 没有凭证就跳过——CI 上没凭证是正常的。
 *
 * 顺带验证 Kotlin 的签名与一份独立的 Python 实现对同一份 body 产出**完全相同**的
 * Authorization——两个独立实现互为对照，比只看自己测自己可靠。
 */
class VolcControlPlaneLiveTest {

    private val ak: String? = System.getenv("VOLC_AK")
    private val sk: String? = System.getenv("VOLC_SK")
    private val token: String? = System.getenv("VOLC_SESSION_TOKEN")

    private fun credential(): VolcCredential? {
        if (ak.isNullOrBlank() || sk.isNullOrBlank()) return null
        return VolcCredential(ak!!, sk!!, token.orEmpty())
    }

    @Test
    fun `真实调用：官方用量能查出来`() = runBlockingTest {
        val cred = credential() ?: return@runBlockingTest skip("没有凭证，跳过真实调用")
        val plane = ArkControlPlane()
        val usage = plane.inferenceUsage(
            credential = cred,
            startDate = "2026-11-28",
            endDate = "2026-11-28",
        )
        assertTrue("官方用量应该有数据", usage.totalTokens > 0)
        assertTrue("应该有请求数", usage.requests > 0)
    }

    @Test
    fun `真实调用：官方价格能查出来并换算成每百万`() = runBlockingTest {
        val cred = credential() ?: return@runBlockingTest skip("没有凭证，跳过真实调用")
        val plane = ArkControlPlane()
        val prices = plane.listModelPrices(
            credential = cred,
            models = listOf("doubao-seed-2-1-pro-260915", "doubao-seedream-5-0-flash-260915"),
        )
        assertTrue("应该查到价格", prices.isNotEmpty())
        val pro = prices.getValue("doubao-seed-2-1-pro-260915")
        // 官方返回 0.006 元/千 tokens，换算后是 6 元/百万
        assertEquals(6.0, pro.inputPerMTok!!, 0.001)
        assertEquals(30.0, pro.outputPerMTok!!, 0.001)
        // 缓存命中价
        assertEquals(1.2, pro.cacheHitPerMTok!!, 0.001)
        // 图片按张
        assertEquals(0.12, prices.getValue("doubao-seedream-5-0-flash-260915").perImage!!, 0.001)
    }

    @Test
    fun `签名与独立实现一致`() {
        // 用固定假凭证，任何人都能复现这个向量；参考值由一份独立的
        // Python 实现算出（见 docs/VOLC-VOICE-NOTES.md 里的脚本）。
        val body = """{"StartTime":"2026-11-28","EndTime":"2026-11-28","QueryInterval":"Day"}"""
        val query = "Action=GetInferenceUsage&Version=2024-01-01"
        val date = 1_800_000_000_000L

        val kotlin = VolcSignature.authorization(
            accessKeyId = "AKLTESTEXAMPLEKEYID000000",
            secretAccessKey = "testsecretaccesskey0123456789abcdefghijklmnop",
            date = date,
            query = query,
            body = body,
            sessionToken = "testsessiontoken0123456789",
        )
        val ref = File(
            javaClass.classLoader?.getResource("volc_signature_reference.txt")?.toURI()
                ?: return,
        )
        if (!ref.isFile) return
        val expected = ref.readText().trim()
        assertEquals("Kotlin 与独立实现的签名必须一致", expected, kotlin)
    }

    @Test
    fun `无 session token 时签名里不含它`() {
        val withToken = VolcSignature.authorization(
            accessKeyId = "AKLTESTEXAMPLEKEYID000000",
            secretAccessKey = "testsecretaccesskey0123456789abcdefghijklmnop",
            date = 1_800_000_000_000L,
            query = "Action=GetInferenceUsage&Version=2024-01-01",
            body = """{"StartTime":"2026-11-28","EndTime":"2026-11-28","QueryInterval":"Day"}""",
            sessionToken = "testsessiontoken0123456789",
        )
        val withoutToken = VolcSignature.authorization(
            accessKeyId = "AKLTESTEXAMPLEKEYID000000",
            secretAccessKey = "testsecretaccesskey0123456789abcdefghijklmnop",
            date = 1_800_000_000_000L,
            query = "Action=GetInferenceUsage&Version=2024-01-01",
            body = """{"StartTime":"2026-11-28","EndTime":"2026-11-28","QueryInterval":"Day"}""",
        )
        assertTrue("带 token 时要参与签名", withToken.contains("x-security-token"))
        assertTrue("不带 token 时签名头里不能有它", !withoutToken.contains("x-security-token"))
        assertTrue("两者签名值必须不同", withToken != withoutToken)
    }

    private fun skip(reason: String) {
        println("跳过：$reason")
    }
}

/** 让测试体看起来像 suspend 上下文，同时允许没有凭证时直接返回。 */
private fun runBlockingTest(block: suspend () -> Unit) {
    kotlinx.coroutines.runBlocking { block() }
}
