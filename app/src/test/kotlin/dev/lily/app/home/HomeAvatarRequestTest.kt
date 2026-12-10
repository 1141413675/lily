package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeAvatarRequestTest {
    private val hash = "a".repeat(64)
    private val other = "b".repeat(64)
    private val allowed = setOf(hash)

    @Test
    fun allowsOnlyCurrentExactVrmHash() {
        assertEquals(hash, HomeAvatarRequest.authorizedHash("avatar/$hash.vrm", allowed))
        assertNull(HomeAvatarRequest.authorizedHash("avatar/$other.vrm", allowed))
        assertNull(HomeAvatarRequest.authorizedHash("models/characters/$hash.vrm", allowed))
    }

    @Test
    fun blocksTraversalEncodingAndWrongExtension() {
        val paths = listOf(
            "avatar/../$hash.vrm",
            "avatar/%2e%2e/$hash.vrm",
            "avatar/agents/primary/$hash.vrm",
            "avatar/$hash.vrm/",
            "avatar/$hash.glb",
            "avatar/$hash.VRM",
            "avatar/$hash.vrm?x=1",
            "avatar/" + "a".repeat(63) + ".vrm",
            "avatar/" + "g".repeat(64) + ".vrm",
            null,
        )
        for (path in paths) assertNull(path, HomeAvatarRequest.authorizedHash(path, allowed))
    }
}
