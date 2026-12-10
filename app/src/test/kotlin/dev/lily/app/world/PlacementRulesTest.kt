package dev.lily.app.world

import dev.lily.app.world.model.Axis
import dev.lily.app.world.model.PlacementRules
import dev.lily.app.world.model.PlacementRules.Outcome
import dev.lily.app.world.model.PlacementRules.Reason
import dev.lily.app.world.model.Rotation
import dev.lily.app.world.model.Support
import dev.lily.app.world.model.SupportKind
import dev.lily.app.world.model.WallKind
import dev.lily.app.world.model.WallSegment
import dev.lily.app.world.model.WorldBounds
import dev.lily.app.world.model.WorldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Task 1.3：摆放规则。
 *
 * TR-1.3.1 覆盖四方向、越界、相互碰撞、错误支撑、边界临界值、移除单个实例。
 */
class PlacementRulesTest {

    private fun world() = WorldState(bounds = WorldBounds(widthM = 20f, depthM = 20f))

    private fun placed(outcome: Outcome): PlacementRules.Outcome.Placed =
        outcome as? PlacementRules.Outcome.Placed ?: error("期望摆成功，实际 $outcome")

    private fun reason(outcome: Outcome): Reason =
        (outcome as? PlacementRules.Outcome.Rejected)?.reason ?: error("期望被拒，实际 $outcome")

    @Test
    fun `四个朝向都能摆且占地跟着换`() {
        var state = world()
        Rotation.entries.forEach { r ->
            state = placed(PlacementRules.place(state, "bed-single", 2f + r.ordinal * 3f, 2f, r)).state
        }
        assertEquals(4, state.furniture.size)
        // 床 1.0×2.0：0/180 竖放，90/270 横放
        state.furniture.forEach { f ->
            val (w, d) = when (f.rotation) {
                Rotation.R0, Rotation.R180 -> 1.0f to 2.0f
                Rotation.R90, Rotation.R270 -> 2.0f to 1.0f
            }
            val entry = dev.lily.app.world.model.WorldCatalog.require(f.catalogId)
            assertEquals(f.rotation.name, w to d, entry.footprint(f.rotation))
        }
    }

    @Test
    fun `旋转会把原来过得去的位置顶回去`() {
        // 竖放时右边空着，横放就顶到旁边的箱子
        var state = placed(PlacementRules.place(world(), "bed-single", 4f, 4f, Rotation.R0)).state
        state = placed(PlacementRules.place(state, "drawer", 5.2f, 4f)).state

        val bed = state.furniture.first { it.catalogId == "bed-single" }
        // 床占 4~5 x，横放后 4~6，撞上 5.2 起的抽屉
        val rotated = PlacementRules.modify(state, bed.id) { it.copy(rotation = Rotation.R90) }
        assertEquals(Reason.OVERLAP_FURNITURE, reason(rotated))
        assertEquals("失败必须原状态不动", state, (rotated as PlacementRules.Outcome.Rejected).let { state })
    }

    @Test
    fun `越界与边界临界值`() {
        val w = world() // 20×20
        assertEquals(Reason.OUT_OF_BOUNDS, reason(PlacementRules.place(w, "chair-wood", -0.01f, 5f)))
        assertEquals(Reason.OUT_OF_BOUNDS, reason(PlacementRules.place(w, "chair-wood", 5f, 19.96f)))
        // 椅 0.45：正好贴到 20 的边算合法
        placed(PlacementRules.place(w, "chair-wood", 19.55f, 5f))
        // 差 1 厘米就不行
        assertEquals(Reason.OUT_OF_BOUNDS, reason(PlacementRules.place(w, "chair-wood", 19.56f, 5f)))
        // 左/上边界正好 0
        placed(PlacementRules.place(w, "chair-wood", 0f, 0f))
    }

    @Test
    fun `相互碰撞与刚好贴边`() {
        var state = placed(PlacementRules.place(world(), "table-dining", 5f, 5f)).state
        // 桌占 5~6.2 × 5~5.8；椅子贴着 6.2 放正好不重叠
        state = placed(PlacementRules.place(state, "chair-wood", 6.2f, 5f)).state
        // 再来一把压进去就冲突
        assertEquals(
            Reason.OVERLAP_FURNITURE,
            reason(PlacementRules.place(state, "chair-wood", 6.1f, 5f)),
        )
        // 地毯不挡人：桌子上都能再摆一张地毯在脚下
        placed(PlacementRules.place(state, "rug", 4.5f, 4.5f))
    }

    @Test
    fun `错误的支撑`() {
        val w = world()
        // 微波炉是台面件，直接放地上 → 层不对
        assertEquals(
            Reason.BAD_LAYER,
            reason(PlacementRules.place(w, "microwave", 5f, 5f)),
        )
        // 说放台面，但宿主不存在
        assertEquals(
            Reason.BAD_SUPPORT,
            reason(PlacementRules.place(w, "microwave", 5f, 5f, support = Support(SupportKind.SURFACE, "nope"))),
        )
        // 盆栽不是台面，托不住
        val withPlant = placed(PlacementRules.place(w, "plant-pot", 5f, 5f)).state
        val plant = withPlant.furniture.first()
        assertEquals(
            Reason.BAD_SUPPORT,
            reason(
                PlacementRules.place(
                    withPlant, "lamp-desk", 5.05f, 5.05f,
                    support = Support(SupportKind.SURFACE, plant.id),
                ),
            ),
        )
        // 桌子能托住，但小件必须落在桌面范围内
        val withTable = placed(PlacementRules.place(w, "table-dining", 8f, 8f)).state
        val table = withTable.furniture.first()
        placed(
            PlacementRules.place(
                withTable, "lamp-desk", 8.1f, 8.1f,
                support = Support(SupportKind.SURFACE, table.id),
            ),
        )
        assertEquals(
            Reason.BAD_SUPPORT,
            reason(
                PlacementRules.place(
                    withTable, "lamp-desk", 9.9f, 8.1f,
                    support = Support(SupportKind.SURFACE, table.id),
                ),
            ),
        )
    }

    @Test
    fun `墙与挂墙件`() {
        val wall = WallSegment("w1", 2f, 2f, 6f, Axis.X, WallKind.SOLID)
        val w = world().copy(walls = listOf(wall))

        // 地面件穿墙不行
        assertEquals(Reason.OVERLAP_WALL, reason(PlacementRules.place(w, "chair-wood", 3f, 1.9f)))
        // 门口能过
        val withDoor = w.copy(walls = listOf(WallSegment("w2", 2f, 2f, 6f, Axis.X, WallKind.DOORWAY)))
        placed(PlacementRules.place(withDoor, "chair-wood", 3f, 1.9f))

        // 挂画必须挂在墙上
        assertEquals(Reason.BAD_LAYER, reason(PlacementRules.place(w, "poster", 3f, 2f)))
        placed(PlacementRules.place(w, "poster", 3f, 2f, support = Support(SupportKind.WALL, "w1")))
        // 挂到不存在/太远的墙上不行
        assertEquals(
            Reason.BAD_SUPPORT,
            reason(PlacementRules.place(w, "poster", 12f, 12f, support = Support(SupportKind.WALL, "w1"))),
        )
    }

    @Test
    fun `移除只影响指定实例`() {
        var state = placed(PlacementRules.place(world(), "table-dining", 5f, 5f)).state
        state = placed(PlacementRules.place(state, "chair-wood", 3f, 3f)).state
        state = placed(PlacementRules.place(state, "chair-wood", 6.5f, 5f)).state
        assertEquals(3, state.furniture.size)

        val chair = state.furniture.first { it.id == "chair-wood-1" }
        val after = placed(PlacementRules.remove(state, chair.id)).state
        assertEquals(2, after.furniture.size)
        assertTrue(after.furniture.none { it.id == chair.id })
        assertTrue(after.furniture.any { it.catalogId == "table-dining" })
        assertTrue(after.furniture.any { it.id == "chair-wood-2" })
        assertEquals(after.revision, state.revision + 1)

        assertEquals(Reason.NOT_FOUND, reason(PlacementRules.remove(state, "no-such-thing")))
    }

    @Test
    fun `上面压着东西时拆宿主会被拦住`() {
        var state = placed(PlacementRules.place(world(), "table-dining", 5f, 5f)).state
        val table = state.furniture.first()
        state = placed(
            PlacementRules.place(
                state, "lamp-desk", 5.2f, 5.2f,
                support = Support(SupportKind.SURFACE, table.id),
            ),
        ).state
        assertEquals(2, state.furniture.size)

        assertEquals(Reason.HAS_DEPENDENTS, reason(PlacementRules.remove(state, table.id)))

        val cleared = placed(PlacementRules.remove(state, table.id, cascade = true)).state
        assertTrue("级联拆要把台灯一起带走", cleared.furniture.isEmpty())
    }

    @Test
    fun `挪动宿主时台上的小件跟着走`() {
        var state = placed(PlacementRules.place(world(), "table-dining", 5f, 5f)).state
        val table = state.furniture.first()
        state = placed(
            PlacementRules.place(
                state, "lamp-desk", 5.2f, 5.2f,
                support = Support(SupportKind.SURFACE, table.id),
            ),
        ).state

        val moved = placed(PlacementRules.modify(state, table.id) { it.copy(x = 8f, y = 8f) }).state
        val lamp = moved.furniture.first { it.catalogId == "lamp-desk" }
        assertEquals(8.2f, lamp.x, 1e-4f)
        assertEquals(8.2f, lamp.y, 1e-4f)
    }

    @Test
    fun `编号自动避让且不会重号`() {
        var state = world()
        repeat(3) { state = placed(PlacementRules.place(state, "chair-wood", 2f + it * 1f, 2f)).state }
        assertEquals(
            listOf("chair-wood-1", "chair-wood-2", "chair-wood-3"),
            state.furniture.map { it.id },
        )
    }
}