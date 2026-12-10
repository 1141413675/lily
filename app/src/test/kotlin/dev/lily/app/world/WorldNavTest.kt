package dev.lily.app.world

import dev.lily.app.world.model.Axis
import dev.lily.app.world.model.Building
import dev.lily.app.world.model.FurnitureInstance
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.Support
import dev.lily.app.world.model.SupportKind
import dev.lily.app.world.model.TerrainCell
import dev.lily.app.world.model.TerrainKind
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WallSegment
import dev.lily.app.world.model.WorldBounds
import dev.lily.app.world.model.WorldCatalog
import dev.lily.app.world.model.WorldState
import dev.lily.app.world.sim.Occupancy
import dev.lily.app.world.sim.WorldNav
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

/**
 * Task 1.5：导航与可达性。
 *
 * TR-1.5.1 覆盖绕墙、目标被挡、完全不可达、编辑后可走图更新、交互点占用冲突。
 */
class WorldNavTest {

    private fun world(w: Float = 20f, d: Float = 20f) =
        WorldState(bounds = WorldBounds(widthM = w, depthM = d))

    private fun pathLength(route: List<Pair<Float, Float>>, from: Pair<Float, Float>): Float {
        var total = 0f
        var cur = from
        route.forEach { p ->
            total += hypot(p.first - cur.first, p.second - cur.second)
            cur = p
        }
        return total
    }

    @Test
    fun `空地两点直线走得通且路不长`() {
        val nav = WorldNav(world())
        val route = nav.path(1.5f, 1.5f, 18.5f, 18.5f)
        assertTrue(route.isNotEmpty())
        val len = pathLength(route, 1.5f to 1.5f)
        // 直线 17 * 1.414 ≈ 24.04，格子八向走出来的路不该超过 10% 冗余
        assertTrue("绕了远路：$len", len < 24.04f * 1.10f)
        assertEquals(18.5f, route.last().first, 0.8f)
        assertEquals(18.5f, route.last().second, 0.8f)
    }

    @Test
    fun `绕墙走而不是穿过去`() {
        // 一堵横墙把地图切成上下两半，中间留门洞
        val walls = listOf(
            WallSegment("w1", 0f, 8f, 8f, Axis.X, WallKind.SOLID),
            WallSegment("w2", 9f, 8f, 11f, Axis.X, WallKind.SOLID),
        )
        val nav = WorldNav(world().copy(walls = walls))
        assertFalse("墙格必须挡人", nav.walkableAt(4f, 8.2f))
        assertTrue("门洞要能过", nav.walkableAt(8.5f, 8.5f))

        val route = nav.path(4.5f, 3.5f, 4.5f, 16.5f)
        assertTrue(route.isNotEmpty())
        // 直线 13 米，绕 4 米宽的门洞必然更长
        val len = pathLength(route, 4.5f to 3.5f)
        assertTrue("没绕门洞？$len", len > 13f)
        // 路线必须经过门洞附近
        assertTrue(
            "路线没走 x≈8.5 的门洞：$route",
            route.any { it.first in 7.5f..9.5f && it.second in 7.5f..9.5f },
        )
    }

    @Test
    fun `目标落在水里就近找可站格`() {
        val terrain = (0 until 6).flatMap { y -> (0 until 6).map { x -> TerrainCell(x, y, TerrainKind.WATER) } }
        val nav = WorldNav(world().copy(terrain = terrain))
        assertFalse(nav.walkableAt(3.5f, 3.5f))
        val near = nav.nearestFree(3.5f, 3.5f)
        assertTrue("没挪到岸边：$near", nav.walkableAt(near.first, near.second))
        assertTrue("应该就在池塘边上", hypot(near.first - 3.5f, near.second - 3.5f) < 3.5f)
    }

    @Test
    fun `完全围死的地方不可达`() {
        // 用四面墙围出一个 3×3 的小屋，不留门
        val walls = listOf(
            WallSegment("n", 5f, 5f, 6f, Axis.X, WallKind.SOLID),
            WallSegment("s", 5f, 11f, 6f, Axis.X, WallKind.SOLID),
            WallSegment("w", 5f, 5f, 6f, Axis.Y, WallKind.SOLID),
            WallSegment("e", 11f, 5f, 6f, Axis.Y, WallKind.SOLID),
        )
        val nav = WorldNav(world().copy(walls = walls))
        assertFalse("里面该走不进", nav.canReach(1f, 1f, 8f, 8f))
        assertTrue(nav.path(1f, 1f, 8f, 8f).isEmpty())
        // 外面照样能走
        assertTrue(nav.canReach(1f, 1f, 18f, 18f))
    }

    @Test
    fun `编辑之后可走图跟着变`() {
        val nav = WorldNav(world())
        assertTrue(nav.canReach(2f, 10f, 18f, 10f))
        val before = nav.path(2f, 10f, 18f, 10f)
        assertTrue(before.isNotEmpty())

        // 正中间横一道整墙，把这条路截断
        val blockedState = nav.state.copy(
            walls = listOf(
                WallSegment("w1", 0f, 9.9f, 9f, Axis.X, WallKind.SOLID),
                WallSegment("w2", 10f, 9.9f, 10f, Axis.X, WallKind.SOLID),
            ),
        )
        nav.apply(blockedState)
        assertFalse("墙砌上后这条直线不该还通", nav.canReach(2f, 10f, 18f, 10f, tolerance = 0.4f))

        // 拆墙后恢复
        nav.apply(blockedState.copy(walls = emptyList()))
        assertTrue(nav.canReach(2f, 10f, 18f, 10f))
    }

    @Test
    fun `家具挡路而地毯不挡`() {
        val rug = FurnitureInstance("rug-1", "rug", 5f, 5f)
        val table = FurnitureInstance("table-dining-1", "table-dining", 10f, 5f)
        val nav = WorldNav(world().copy(furniture = listOf(rug, table)))
        assertTrue("地毯能踩", nav.walkableAt(6f, 5.7f))
        assertFalse("桌子挡人", nav.walkableAt(10.6f, 5.4f))
    }

    @Test
    fun `建筑只当外壳不挡人`() {
        val nav = WorldNav(world().copy(buildings = listOf(Building("b1", 5f, 5f, 4f, 4f))))
        assertTrue("屋里还得能走，真正挡人的是墙", nav.walkableAt(7f, 7f))
    }

    @Test
    fun `走到椅子跟前坐下要能到交互点`() {
        val chair = FurnitureInstance("chair-wood-1", "chair-wood", 10f, 10f)
        val nav = WorldNav(world().copy(furniture = listOf(chair)))
        val points = nav.interactPointsOf(chair)
        assertEquals(1, points.size)
        // 交互点在椅子南侧 0.35 米
        assertEquals(10.225f, points[0].first, 0.01f)
        assertEquals(10.8f, points[0].second, 0.01f)

        assertTrue(nav.canInteract(3f, 3f, chair))
        val route = nav.routeToInteract(3f, 3f, chair)
        assertTrue(route.isNotEmpty())
        assertTrue(hypot(route.last().first - 10.225f, route.last().second - 10.8f) < 0.9f)
    }

    @Test
    fun `交互点被占时换人或放弃`() {
        val chair = FurnitureInstance("chair-wood-1", "chair-wood", 10f, 10f)
        val nav = WorldNav(world().copy(furniture = listOf(chair)))

        val occ = Occupancy()
        assertTrue(occ.claim("chair-wood-1", 0, "player"))
        assertFalse("别人不能抢同一把椅子", occ.claim("chair-wood-1", 0, "lily"))
        assertEquals("player", occ.occupantOf("chair-wood-1", 0))
        assertFalse(nav.canInteract(3f, 3f, chair, occ.occupiedKeys()))

        // 本人重复占是幂等的
        assertTrue(occ.claim("chair-wood-1", 0, "player"))
        assertEquals(1, occ.size())

        occ.release("chair-wood-1", 0)
        assertTrue(nav.canInteract(3f, 3f, chair, occ.occupiedKeys()))
        assertTrue(occ.claim("chair-wood-1", 0, "lily"))

        // 一个人只占一个位置：换椅子会自动放开旧的
        val chair2 = FurnitureInstance("chair-wood-2", "chair-wood", 12f, 10f)
        assertTrue(occ.claim(chair2.id, 0, "lily"))
        assertNull("旧椅子应当自动放开", occ.occupantOf("chair-wood-1", 0))
        assertNotNull(occ.occupantOf(chair2.id, 0))
    }

    @Test
    fun `范围附近找空位`() {
        val nav = WorldNav(world())
        val spots = nav.freeSpots(10f, 10f, 3f, count = 3)
        assertEquals(3, spots.size)
        spots.forEach { (x, y) ->
            assertTrue(nav.walkableAt(x, y))
            assertTrue(hypot(x - 10f, y - 10f) <= 3f + 0.01f)
        }
        // 由近到远
        val d0 = hypot(spots[0].first - 10f, spots[0].second - 10f)
        val d1 = hypot(spots[1].first - 10f, spots[1].second - 10f)
        assertTrue(d0 <= d1)
    }

    @Test
    fun `床有两个方向都能睡`() {
        val bed = FurnitureInstance("bed-single-1", "bed-single", 6f, 6f, Rotation.R90, support = Support(SupportKind.GROUND))
        val nav = WorldNav(world().copy(furniture = listOf(bed)))
        val points = nav.interactPointsOf(bed)
        assertEquals("床给了床头床侧两个点", 2, points.size)
        assertTrue(nav.canInteract(1f, 1f, bed))
        // 目录里的交互点旋转后依然落在床外
        WorldCatalog.require("bed-single").pointsFor(Rotation.R90).forEach { p ->
            val inside = p.dx >= 0f && p.dx <= 2f && p.dy >= 0f && p.dy <= 1f
            assertFalse("交互点转进了床里", inside)
        }
    }
}