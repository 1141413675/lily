package dev.lily.app.home

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

@OptIn(ExperimentalCoroutinesApi::class)
class HomeRoomViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val store = HomeRoomStore(createTempDirectory("home-vm").toFile())

    private fun vm() = HomeRoomViewModel(
        roleId = "primary",
        store = store,
        ioDispatcher = dispatcher,
        scope = kotlinx.coroutines.CoroutineScope(dispatcher),
    )

    @Test
    fun loadsInitialRoomAndPerformsActions() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        assertEquals(8, vm.state.value.room?.items?.size)

        // 清空家具后再放，确保旋转有足够空间（初始布局比较满）。
        vm.reset()
        assertEquals(0, vm.state.value.room?.items?.size)

        vm.addItem("armchair")
        assertEquals(1, vm.state.value.room?.items?.size)
        assertNotNull(vm.state.value.selectedInstanceId)

        vm.rotateSelected()
        val selected = vm.state.value.selectedInstanceId!!
        assertEquals(15f, vm.state.value.room?.items?.first { it.instanceId == selected }?.rotation ?: 0f, 0.001f)

        vm.removeSelected()
        assertEquals(0, vm.state.value.room?.items?.size)
    }

    @Test
    fun bridgeEventsDriveSelectionMoveAndRemoval() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val before = vm.state.value.room!!
        val target = before.items.first { it.instanceId == "sample-cabinet" }

        dispatchHomeBridgeEvent("""{"protocol":1,"action":"move","instanceId":"sample-cabinet","x":7,"y":4.5}""", vm)
        assertEquals("sample-cabinet", vm.state.value.selectedInstanceId)
        assertEquals(7f, vm.state.value.room!!.items.first { it.instanceId == target.instanceId }.x, 0.001f)
        assertEquals(4.5f, vm.state.value.room!!.items.first { it.instanceId == target.instanceId }.y, 0.001f)

        dispatchHomeBridgeEvent("""{"protocol":1,"action":"remove","instanceId":"sample-lamp"}""", vm)
        assertEquals(null, vm.state.value.selectedInstanceId)
        assertEquals(7, vm.state.value.room!!.items.size)
        assertTrue(vm.state.value.room!!.items.none { it.instanceId == "sample-lamp" })

        dispatchHomeBridgeEvent("""{"protocol":1,"action":"readSecret"}""", vm)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun savePersistsAndReloadsLayout() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.select("sample-couch")
        vm.removeSelected()
        vm.select("sample-bed")
        vm.removeSelected()
        assertFalse(vm.state.value.saved)

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)

        val reloaded = store.load("primary") as HomeRoomLoadResult.Loaded
        assertEquals(6, reloaded.room.items.size)
    }

    @Test
    fun characterWalkAndSitCompleteBeforeSave() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val initial = vm.state.value.room!!.character!!
        assertEquals(4f, initial.x, 0.001f)
        assertEquals(5f, initial.y, 0.001f)

        vm.walkCharacterTo(2f, 7f)
        assertTrue(vm.state.value.walking)
        assertFalse(vm.state.value.canSave)
        advanceUntilIdle()
        assertFalse(vm.state.value.walking)
        assertEquals(7f, vm.state.value.room!!.character!!.y, 0.001f)

        // 沙发在 (4.5, 6) 朝 180°，坐下锚点在它身后 1.5m，路径可达。
        val couchRoom = vm.state.value.room!!
        assertNotNull(HomeRoomRules.seatTarget(couchRoom, "sample-couch"))
        vm.select("sample-couch")
        vm.sitOnSelectedFurniture()
        advanceUntilIdle()
        val seated = vm.state.value.room!!.character!!
        assertEquals(CharacterPose.SIT, seated.pose)
        assertEquals("sample-couch", seated.seatInstanceId)
        assertTrue(vm.state.value.canSave)

        vm.save()
        advanceUntilIdle()
        val saved = store.load("primary") as HomeRoomLoadResult.Loaded
        assertEquals(CharacterPose.SIT, saved.room.character?.pose)
        assertEquals("sample-couch", saved.room.character?.seatInstanceId)

        vm.standUp()
        assertEquals(CharacterPose.STAND, vm.state.value.room!!.character!!.pose)
    }

    @Test
    fun oldRoomCanMoveInCharacterWithoutRewritingAutomatically() = runTest(dispatcher) {
        val legacy = HomeCatalog.initialRoom("primary").copy(
            character = null,
            items = listOf(PlacedFurniture("lamp", "lamp_standing", 0f, 0f)),
        )
        assertTrue(store.save("primary", 0, legacy))
        val vm = vm()
        advanceUntilIdle()
        assertEquals(null, vm.state.value.room?.character)

        vm.selectCharacter()
        assertNotNull(vm.state.value.room?.character)
        assertTrue(vm.state.value.characterSelected)
        assertFalse(vm.state.value.saved)
    }

    @Test
    fun walkingAndSavingLockFurnitureEdits() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val beforeWalk = vm.state.value.room!!
        vm.walkCharacterTo(2f, 7f)
        assertTrue(vm.state.value.walking)
        vm.select("sample-lamp")
        vm.removeSelected()
        vm.moveSelectedTo(0f, 0f)
        assertEquals(beforeWalk.items.size, vm.state.value.room!!.items.size)
        advanceUntilIdle()

        vm.select("sample-lamp")
        vm.save()
        vm.removeSelected()
        vm.moveSelectedTo(0f, 0f)
        assertEquals(8, vm.state.value.room!!.items.size)
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
    }

    @Test
    fun outOfBoundsMoveIsRejectedWithoutCrashOrRevisionChange() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.select("sample-cabinet")
        val before = vm.state.value.room
        vm.moveSelectedTo(-1f, 0f)

        assertEquals(before, vm.state.value.room)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun editingDuringSaveIsRejectedAndSavedRevisionStaysConsistent() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        vm.select("sample-bed")
        vm.removeSelected()
        vm.save()
        // Save coroutine is queued; edits are locked until it completes.
        vm.addItem("cactus")
        advanceUntilIdle()

        assertTrue(vm.state.value.saved)
        assertFalse(vm.state.value.canSave)
        assertEquals(7, vm.state.value.room?.items?.size)

        vm.addItem("cactus")
        assertFalse(vm.state.value.saved)
        assertTrue(vm.state.value.canSave)
        assertEquals(8, vm.state.value.room?.items?.size)

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
        assertEquals(8, (store.load("primary") as HomeRoomLoadResult.Loaded).room.items.size)
    }
}
