package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRoomRulesTest {
    private val rug = FurnitureDefinition("rug", "地毯", "models/rug.glb", 3, 2)
    private val chair = FurnitureDefinition("chair", "椅子", "models/chair.glb", 1, 1)
    private val catalog = listOf(rug, chair).associateBy { it.itemId }

    private fun room(vararg items: PlacedFurniture, roleId: String = "role") =
        HomeRoom(roleId = roleId, items = items.toList())

    private fun placement(id: String, item: String, x: Float, y: Float, rotation: Float = 0f) =
        PlacedFurniture(id, item, x, y, rotation)

    @Test
    fun aabbSwapsExtentsAtQuarterTurns() {
        val flat = rug.aabb(4f, 4f, 0f)
        assertEquals(3f, flat.maxX - flat.minX, 0.001f)
        assertEquals(2f, flat.maxY - flat.minY, 0.001f)

        val turned = rug.aabb(4f, 4f, 90f)
        assertEquals(2f, turned.maxX - turned.minX, 0.001f)
        assertEquals(3f, turned.maxY - turned.minY, 0.001f)
    }

    @Test
    fun rejectsOutOfBoundsCenters() {
        assertFalse(HomeRoomRules.canPlace(room(), catalog, placement("r1", "rug", -0.2f, 4f)))
        assertFalse(HomeRoomRules.canPlace(room(), catalog, placement("r1", "rug", 4f, 8.2f)))
        assertTrue(HomeRoomRules.canPlace(room(), catalog, placement("r1", "rug", 4f, 4f)))
    }

    @Test
    fun rejectsOverlapButAllowsDisjointAndMultipleInstances() {
        val first = placement("c1", "chair", 1f, 1f)
        val second = placement("c2", "chair", 1.6f, 1f)
        val third = placement("c3", "chair", 6f, 6f)

        val one = HomeRoomRules.add(room(), catalog, first)!!
        assertNull(HomeRoomRules.add(one, catalog, second))
        val two = HomeRoomRules.add(one, catalog, third)!!

        assertEquals(2, two.items.size)
        assertEquals(2, two.revision)
    }

    @Test
    fun updateIgnoresOwnOldBoxAndRejectsCollision() {
        val c1 = placement("c1", "chair", 1f, 1f)
        val c2 = placement("c2", "chair", 3f, 3f)
        val initial = room(c1, c2)

        val moved = HomeRoomRules.update(initial, catalog, c1.copy(y = 2f))!!
        assertEquals(placement("c1", "chair", 1f, 2f), moved.items.first())

        assertNull(HomeRoomRules.update(initial, catalog, c1.copy(x = 3f, y = 3f)))
    }

    @Test
    fun removeOnlyTargetAndUnknownRemoveIsNoOp() {
        val initial = room(
            placement("c1", "chair", 1f, 1f),
            placement("c2", "chair", 2f, 1f),
        )

        val removed = HomeRoomRules.remove(initial, "c1")
        assertEquals(listOf("c2"), removed.items.map { it.instanceId })
        assertEquals(initial.revision + 1, removed.revision)

        // remove 对不存在的 id 也会 +1 revision——调用方一律走同一条保存路径。
        assertEquals(initial.items, HomeRoomRules.remove(initial, "missing").items)
    }

    @Test
    fun resetKeepsIdentityAndClearsItems() {
        val initial = room(placement("c1", "chair", 1f, 1f)).copy(revision = 4)
        val reset = HomeRoomRules.reset(initial)

        assertTrue(reset.items.isEmpty())
        assertEquals(initial.roleId, reset.roleId)
        assertEquals(initial.roomId, reset.roomId)
        assertEquals(5, reset.revision)
    }

    @Test
    fun rejectsUnknownItemAndDuplicateSpot() {
        val unknown = placement("x", "missing", 0f, 0f)
        assertFalse(HomeRoomRules.canPlace(room(), catalog, unknown))

        val existing = placement("c1", "chair", 0f, 0f)
        assertFalse(HomeRoomRules.canPlace(room(existing), catalog, existing.copy(x = 0.5f, y = 0.5f)))
    }
}
