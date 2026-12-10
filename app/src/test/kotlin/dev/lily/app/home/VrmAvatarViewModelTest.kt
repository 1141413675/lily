package dev.lily.app.home

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import kotlin.io.path.createTempDirectory

@OptIn(ExperimentalCoroutinesApi::class)
class VrmAvatarViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val root = createTempDirectory("vrm-vm").toFile()
    private val avatarStore = VrmAvatarStore(root)
    private val store = HomeRoomStore(root, avatarStore)

    private fun vm(roleId: String = "primary") = HomeRoomViewModel(
        roleId = roleId,
        store = store,
        ioDispatcher = dispatcher,
        scope = CoroutineScope(dispatcher),
        avatarStore = avatarStore,
    )

    private fun validBytes(variant: Int = 0): ByteArray {
        // 复用存储测试的最小 VRM 结构，避免 ViewModel 测试依赖真实大文件。
        // name 只用于让不同测试引用具有不同 SHA-256，不参与渲染。
        val required = VrmAvatarValidator.requiredBones.sorted()
        val humanoid = required.joinToString(",", "\"humanoid\":{\"humanBones\":{", "}}") { bone ->
            """"$bone":{"node":${required.indexOf(bone)}}"""
        }
        val extension = """"VRMC_vrm":{"specVersion":"1.0",$humanoid}"""
        val nodes = required.joinToString(",") { "{}" }
        val json = """{"asset":{"version":"2.0"},"name":"variant-$variant","extensionsUsed":["VRMC_vrm"],"extensions":{$extension},"nodes":[$nodes]}"""
        val bytes = json.toByteArray()
        val padded = bytes + ByteArray((4 - bytes.size % 4) % 4) { 32 }
        val out = ByteArrayOutputStream()
        fun int(value: Int) = out.write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(value).array())
        int(0x46546C67); int(2); int(12 + 8 + padded.size); int(padded.size); int(0x4E4F534A); out.write(padded)
        return out.toByteArray()
    }

    private fun TestScope.importAndStage(vm: HomeRoomViewModel, variant: Int = 0): VrmAvatarReference {
        val before = vm.state.value.room?.character
        vm.importAvatar(validBytes(variant).inputStream())
        advanceUntilIdle()
        val pending = vm.state.value.pendingAvatar
        assertNull("导入失败：${vm.state.value.error}", vm.state.value.error)
        assertNotNull(pending)
        assertTrue(vm.state.value.waitingForAvatarScene)
        assertEquals("Web 首帧确认前不得改变当前角色", before, vm.state.value.room?.character)
        return pending!!
    }

    @Test
    fun successfulSceneLoadCommitsOnlyAfterConfirmationAndSavePersists() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val before = vm.state.value.room!!.character!!
        val revision = vm.state.value.room!!.revision
        val pending = importAndStage(vm)

        assertEquals(revision, vm.state.value.room!!.revision)
        assertEquals(before, vm.state.value.room!!.character)
        assertFalse(vm.state.value.canSave)

        vm.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        val committed = vm.state.value.room!!.character!!
        assertEquals(pending, committed.avatar)
        assertEquals(revision + 1, vm.state.value.room!!.revision)
        assertTrue("形象确认后是未保存编辑，应允许保存", vm.state.value.canSave)
        assertFalse(vm.state.value.avatarBusy)

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
        val reloaded = store.load("primary") as HomeRoomLoadResult.Loaded
        assertEquals(pending, reloaded.room.character?.avatar)
    }

    @Test
    fun validationAndSceneFailureRestorePreviousCharacter() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val before = vm.state.value.room!!.character!!
        val revision = vm.state.value.room!!.revision

        vm.importAvatar("broken".toByteArray().inputStream())
        advanceUntilIdle()
        assertEquals(before, vm.state.value.room!!.character)
        assertEquals(revision, vm.state.value.room!!.revision)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.avatarBusy)

        val pending = importAndStage(vm)
        vm.failAvatarScene(pending.sha256, "parse_error")
        assertEquals(before, vm.state.value.room!!.character)
        assertEquals(revision, vm.state.value.room!!.revision)
        assertNull(vm.state.value.previewAvatar)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.avatarBusy)
        assertTrue("暂存模型保留到后续保存清理，不立即破坏重试/恢复证据", avatarStore.fileFor("primary", pending.sha256).isFile)
    }

    @Test
    fun removeRequiresExplicitViewModelCallAndExportUsesCurrentReference() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val pending = importAndStage(vm)
        vm.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        val custom = vm.state.value.room!!.character!!
        val exportOutput = ByteArrayOutputStream()
        vm.exportAvatar(exportOutput)
        advanceUntilIdle()
        assertEquals(avatarStore.fileFor("primary", pending.sha256).length().toInt(), exportOutput.size())

        // UI 的确认对话框决定是否调用；未调用前引用保持不变。
        assertEquals(pending, vm.state.value.room!!.character?.avatar)
        vm.removeCustomAvatar()
        assertNull(vm.state.value.room!!.character?.avatar)
        assertEquals(custom.x, vm.state.value.room!!.character?.x)

        vm.save()
        advanceUntilIdle()
        assertFalse(avatarStore.fileFor("primary", pending.sha256).exists())

        val output = ByteArrayOutputStream()
        vm.exportAvatar(output)
        advanceUntilIdle()
        assertEquals(0, output.size())
        assertNull("内置预设没有可导出的 VRM，不应误报导出失败", vm.state.value.error)
    }

    @Test
    fun savedSceneFailureFallsBackWithoutCreatingRevisionOrOverwritingFile() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val pending = importAndStage(vm)
        vm.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        vm.save()
        advanceUntilIdle()
        val saved = store.load("primary") as HomeRoomLoadResult.Loaded
        val revision = saved.room.revision

        vm.failAvatarScene(pending.sha256, "parse_error")

        assertNull(vm.state.value.room?.character?.avatar)
        assertEquals(revision, vm.state.value.room?.revision)
        assertFalse(vm.state.value.saved)
        val disk = store.load("primary") as HomeRoomLoadResult.Loaded
        assertEquals(pending, disk.room.character?.avatar)
        assertNotNull("原房间文件不能被自动覆盖", disk.room.character?.avatar)
    }

    @Test
    fun staleFailureForOtherHashDoesNotCancelPendingImport() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val pending = importAndStage(vm)
        val stale = "f".repeat(64)
        vm.failAvatarScene(stale, "late_old_failure")
        assertEquals(pending, vm.state.value.pendingAvatar)
        assertTrue(vm.state.value.waitingForAvatarScene)
        assertNull(vm.state.value.error)

        vm.failAvatarScene(pending.sha256, "current_failure")
        assertNull(vm.state.value.pendingAvatar)
        assertFalse(vm.state.value.waitingForAvatarScene)
        assertNotNull(vm.state.value.error)
    }

    @Test
    fun twoViewModelsProtectEachOthersUnsavedAvatar() = runTest(dispatcher) {
        val first = vm()
        val second = vm()
        advanceUntilIdle()
        val a = importAndStage(first)
        first.confirmAvatarLoaded(a.sha256, AvatarCapabilities(naturalStand = true))
        advanceUntilIdle()
        val b = importAndStage(second, variant = 2)
        second.confirmAvatarLoaded(b.sha256, AvatarCapabilities(naturalStand = true))
        advanceUntilIdle()

        // first 保存 A 后，second 的未保存 B 与 first 可能仍持有的 A 都不能被清理。
        first.save()
        advanceUntilIdle()
        assertTrue(avatarStore.fileFor("primary", a.sha256).exists())
        assertTrue(avatarStore.fileFor("primary", b.sha256).exists())

        second.onClearedRoom()
        avatarStore.cleanup("primary", setOf(a.sha256))
        assertTrue("first 仍在使用 A", avatarStore.fileFor("primary", a.sha256).exists())
        assertTrue("未保存 B 不得被另一会话的 cleanup 误删；允许保守保留为孤儿文件", avatarStore.fileFor("primary", b.sha256).exists())
        first.onClearedRoom()
        avatarStore.cleanup("primary", setOf(a.sha256))
        assertTrue("已保存房间引用仍需保护 A", avatarStore.fileFor("primary", a.sha256).exists())

        // 同一会话从已保存 A 换成未保存 B 时，A 也必须持续受到保护。
        val third = vm()
        val observer = vm()
        advanceUntilIdle()
        val a2 = importAndStage(third)
        third.confirmAvatarLoaded(a2.sha256, AvatarCapabilities(naturalStand = true))
        third.save()
        advanceUntilIdle()
        val b2 = importAndStage(third, variant = 3)
        third.confirmAvatarLoaded(b2.sha256, AvatarCapabilities(naturalStand = true))
        avatarStore.markDisposable("primary", a2.sha256)
        avatarStore.cleanup("primary")
        assertTrue("A→B 未保存期间不能回收旧 A", avatarStore.fileFor("primary", a2.sha256).exists())
        assertTrue("当前 B 必须保留", avatarStore.fileFor("primary", b2.sha256).exists())
        assertTrue(a2.sha256 != b2.sha256)
        third.onClearedRoom()
        observer.onClearedRoom()
    }

    @Test
    fun saveCompletionCannotMarkAvatarFallbackAsSaved() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val pending = importAndStage(vm)
        vm.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)

        // 模拟保存 IO 尚未完成时的场景失败：直接在保存开始后注入。
        vm.save()
        vm.failAvatarScene(pending.sha256, "late_parse_failure")
        advanceUntilIdle()

        assertFalse(vm.state.value.saved)
        assertTrue(vm.state.value.error?.contains("再次保存") == true)
        assertNull(vm.state.value.room?.character?.avatar)
        val disk = store.load("primary") as HomeRoomLoadResult.Loaded
        assertEquals(pending, disk.room.character?.avatar)
    }

    @Test
    fun avatarFailureWhileSaveIoIsSuspendedCannotMarkFallbackSaved() = runTest(dispatcher) {
        val seed = vm()
        advanceUntilIdle()
        val pending = importAndStage(seed)
        seed.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        seed.save()
        advanceUntilIdle()
        val saveGate = CompletableDeferred<Boolean>()
        val persistStarted = CompletableDeferred<Unit>()
        val vm = HomeRoomViewModel(
            roleId = "primary",
            store = store,
            ioDispatcher = dispatcher,
            scope = CoroutineScope(dispatcher),
            avatarStore = avatarStore,
            persistRoom = { _, _, _ -> persistStarted.complete(Unit); saveGate.await() },
        )
        advanceUntilIdle()
        assertEquals(pending, vm.state.value.room?.character?.avatar)

        vm.save()
        runCurrent()
        assertTrue("持久化应已进入挂起调用", persistStarted.isCompleted)
        assertTrue(vm.state.value.saving)
        vm.failAvatarScene(pending.sha256, "late_parse_failure")
        assertNull(vm.state.value.room?.character?.avatar)

        saveGate.complete(true)
        advanceUntilIdle()
        assertFalse(vm.state.value.saving)
        assertFalse(vm.state.value.saved)
        assertTrue(vm.state.value.error?.contains("再次保存") == true)
        val disk = store.load("primary") as HomeRoomLoadResult.Loaded
        assertEquals(pending, disk.room.character?.avatar)
    }

    @Test
    fun presetSwitchRetainsOldAvatarUntilSaveAndCleansAfterward() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val pending = importAndStage(vm)
        vm.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        vm.save()
        advanceUntilIdle()
        val oldFile = avatarStore.fileFor("primary", pending.sha256)
        assertTrue(oldFile.exists())

        vm.setCharacterAppearance("rogue")
        assertNull(vm.state.value.room?.character?.avatar)
        val other = vm()
        advanceUntilIdle()
        avatarStore.markDisposable("primary", pending.sha256)
        avatarStore.cleanup("primary", setOfNotNull(vm.state.value.room?.character?.avatar?.sha256))
        assertTrue("未保存的预设切换仍保护磁盘旧引用", oldFile.exists())
        other.onClearedRoom()

        vm.save()
        advanceUntilIdle()
        assertTrue(vm.state.value.saved)
        assertFalse("保存成功且无其他会话 pin 后才回收", oldFile.exists())
    }

    @Test
    fun unsavedAvatarRemovalIsProtectedFromAnotherSessionsCleanup() = runTest(dispatcher) {
        val first = vm()
        val second = vm()
        advanceUntilIdle()
        val pending = importAndStage(first)
        first.confirmAvatarLoaded(pending.sha256, AvatarCapabilities(naturalStand = true))
        first.save()
        advanceUntilIdle()
        val oldFile = avatarStore.fileFor("primary", pending.sha256)

        first.removeCustomAvatar()
        avatarStore.markDisposable("primary", pending.sha256)
        avatarStore.cleanup("primary")
        assertTrue(oldFile.exists())

        first.save()
        advanceUntilIdle()
        assertFalse(oldFile.exists())
        second.onClearedRoom()
    }

    @Test
    fun unsupportedSitAndCheerDoNotAdvanceReactionOrSit() = runTest(dispatcher) {
        val vm = vm()
        advanceUntilIdle()
        val pending = importAndStage(vm)
        vm.confirmAvatarLoaded(
            pending.sha256,
            AvatarCapabilities(idle = true, walk = false, sit = false, cheer = false, naturalStand = true),
        )
        val reaction = vm.state.value.reactionToken
        dispatchHomeBridgeEvent("""{"protocol":1,"action":"reactCharacter"}""", vm)
        assertEquals(reaction, vm.state.value.reactionToken)
        assertTrue(vm.state.value.characterSelected)

        vm.select("sample-couch")
        vm.sitOnSelectedFurniture()
        assertEquals(CharacterPose.STAND, vm.state.value.room!!.character!!.pose)
        assertTrue(vm.state.value.error?.contains("坐姿") == true)
    }
}
