package dev.lily.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ImageClaimGuardTest {

    @Test
    fun detectsCompletedImageClaims() {
        listOf(
            "拍好啦，你看看。",
            "已经发给你了。",
            "图片在下面。",
            "我刚发了一张腹肌照。",
            "图如下。",
            "照片已经生成并发出去了。",
        ).forEach { assertTrue(ImageClaimGuard.claimsSent(it), it) }
    }

    @Test
    fun allowsRefusalDelayAndFuturePromise() {
        listOf(
            "等我下班练完再拍给你呀。",
            "现在不想发，你猜猜。",
            "我这边发不了图。",
            "还没拍呢，等一下。",
            "你先把上一张看完再说。",
            "等我拍好发给你。",
        ).forEach { assertFalse(ImageClaimGuard.claimsSent(it), it) }
    }

    @Test
    fun rewritesOnlyTheFalseFactAndKeepsASeparateExcuse() {
        val text = "拍好啦。现在不想给你看。"
        val rewritten = ImageClaimGuard.rewriteUnsentClaim(text, "生图失败：HTTP 500")
        assertTrue(rewritten.startsWith("生图失败：HTTP 500"))
        assertTrue(rewritten.contains("现在不想给你看"))
        assertFalse(ImageClaimGuard.claimsSent(rewritten))
    }

    @Test
    fun emptyFailureHasHonestFallback() {
        assertEquals("这张图这次没发出去。", ImageClaimGuard.rewriteUnsentClaim("已经发了", null))
    }
}
