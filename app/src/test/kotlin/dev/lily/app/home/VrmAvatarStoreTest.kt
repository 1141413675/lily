package dev.lily.app.home

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.io.path.createTempDirectory

class VrmAvatarStoreTest {
    private val root = createTempDirectory("vrm-avatar-store").toFile()
    private val store = VrmAvatarStore(root)

    private fun minimalVrm(version: Int): ByteArray {
        val required = VrmAvatarValidator.requiredBones.sorted()
        val humanoid = if (version == 0) {
            required.joinToString(",", "\"humanoid\":{\"humanBones\":[", "]}") { bone ->
                val node = required.indexOf(bone)
                """{"bone":"$bone","node":$node}"""
            }
        } else {
            required.joinToString(",", "\"humanoid\":{\"humanBones\":{", "}}") { bone ->
                val node = required.indexOf(bone)
                """"$bone":{"node":$node}"""
            }
        }
        val extension = if (version == 0) {
            """"VRM":{"specVersion":"0.0",$humanoid}"""
        } else {
            """"VRMC_vrm":{"specVersion":"1.0",$humanoid}"""
        }
        val used = if (version == 0) "VRM" else "VRMC_vrm"
        val nodes = required.joinToString(",") { "{}" }
        val json = """{"asset":{"version":"2.0"},"extensionsUsed":["$used"],"extensions":{$extension},"nodes":[$nodes]}"""
        val padded = json.toByteArray() + ByteArray((4 - json.toByteArray().size % 4) % 4) { 32 }
        val out = ByteArrayOutputStream()
        fun int(value: Int) = out.write(
            java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(value).array(),
        )
        int(0x46546C67); int(2); int(12 + 8 + padded.size)
        int(padded.size); int(0x4E4F534A); out.write(padded)
        return out.toByteArray()
    }

    private fun import(roleId: String = "primary", version: Int = 1): VrmAvatarReference {
        val bytes = minimalVrm(version)
        val result = store.import(roleId, bytes.inputStream())
        assertTrue(result is VrmAvatarStore.ImportResult.Success)
        val reference = (result as VrmAvatarStore.ImportResult.Success).reference
        assertEquals(bytes.size.toLong(), reference.bytes)
        assertEquals(version, reference.specVersion)
        assertTrue(store.fileFor(roleId, reference.sha256).isFile)
        assertFalse(File(store.directoryFor(roleId), ".import-test.tmp").exists())
        return reference
    }

    @Test
    fun importsByContentHashAndIsolatesRoles() {
        val first = import("primary", 0)
        val second = import("role-a", 1)
        assertEquals(0, first.specVersion)
        assertEquals(1, second.specVersion)
        assertEquals(File(root, "home/avatar/${first.sha256}.vrm"), store.fileFor("primary", first.sha256))
        assertEquals(File(root, "agents/role-a/home/avatar/${second.sha256}.vrm"), store.fileFor("role-a", second.sha256))
        assertFalse(store.fileFor("role-a", first.sha256).exists())
        assertTrue(store.verify("primary", first))
        assertTrue(store.verify("role-a", second))
    }

    @Test
    fun rejectsInvalidInputWithoutCreatingHashFile() {
        val result = store.import("primary", "not vrm".toByteArray().inputStream())
        assertTrue(result is VrmAvatarStore.ImportResult.Rejected)
        assertEquals(0, store.directoryFor("primary").listFiles()?.count { it.name.endsWith(".vrm") } ?: 0)
        assertTrue(store.directoryFor("primary").listFiles()?.all { it.name.startsWith(".import-") && !it.exists() } ?: true)
    }

    @Test
    fun verifyDetectsTamperingAndMissingFileWithoutDeletingIt() {
        val reference = import()
        val file = store.fileFor("primary", reference.sha256)
        file.appendText("tampered")
        assertFalse(store.verify("primary", reference.copy(bytes = file.length())))
        assertFalse(store.verify("primary", reference))
        assertTrue("坏文件必须保留供排查", file.exists())

        file.delete()
        assertFalse(store.verify("primary", reference))
    }

    @Test
    fun exportWritesExactCurrentBytes() {
        val reference = import()
        val output = ByteArrayOutputStream()
        assertTrue(store.export("primary", reference, output))
        assertArrayEquals(store.fileFor("primary", reference.sha256).readBytes(), output.toByteArray())
    }

    @Test
    fun cleanupKeepsPinnedAndProtectedHashesAndNeverFollowsOtherNames() {
        val kept = import("primary", 0)
        val removed = import("primary", 1)
        store.pin("primary", kept.sha256, "legacy-test")
        store.pin("primary", removed.sha256, "legacy-test")
        store.unpin("primary", removed.sha256, "legacy-test")
        store.markDisposable("primary", removed.sha256)
        store.cleanup("primary", setOf(kept.sha256))
        assertTrue(store.fileFor("primary", kept.sha256).exists())
        assertFalse(store.fileFor("primary", removed.sha256).exists())

        val otherRole = import("role-a")
        assertTrue(store.fileFor("role-a", otherRole.sha256).exists())
        store.cleanup("primary")
        assertTrue(store.fileFor("role-a", otherRole.sha256).exists())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTraversalRoleAndHash() {
        store.fileFor("../escape", "a".repeat(64))
        store.fileFor("primary", "../" + "a".repeat(61))
    }

    @Test
    fun pinSessionsAreIndependentAndReferenceCounted() {
        val reference = import()
        store.pin("primary", reference.sha256, "vm-a")
        store.pin("primary", reference.sha256, "vm-a")
        store.pin("primary", reference.sha256, "vm-b")
        store.unpin("primary", reference.sha256, "vm-a")
        store.cleanup("primary")
        assertTrue("VM-B 仍活跃，不能被 VM-A 的释放误删", store.fileFor("primary", reference.sha256).exists())

        store.unpin("primary", reference.sha256, "vm-a")
        store.markDisposable("primary", reference.sha256)
        store.cleanup("primary")
        assertTrue(store.fileFor("primary", reference.sha256).exists())
        store.unpin("primary", reference.sha256, "vm-b")
        store.cleanup("primary")
        assertFalse(store.fileFor("primary", reference.sha256).exists())
    }

    @Test
    fun malformedAvatarMetadataFallsBackWithoutInvalidatingFurniture() {
        val roomStore = HomeRoomStore(root, store)
        val initial = roomStore.load("bad-avatar") as HomeRoomLoadResult.Loaded
        val valid = initial.room.copy(revision = 1)
        assertTrue(roomStore.save("bad-avatar", 0, valid))
        val file = roomStore.fileFor("bad-avatar")
        val original = file.readText()
        val mutations = listOf(
            """"avatar":{"sha256":"../x","bytes":1,"specVersion":1}""",
            """"avatar":{"sha256":"${"a".repeat(64)}","specVersion":1}""",
            """"avatar":{"sha256":"${"a".repeat(64)}","bytes":"bad","specVersion":1}""",
            """"avatar":{"sha256":"${"a".repeat(64)}","bytes":1,"specVersion":9}""",
            """"avatar":"not-an-object"""",
        )
        for (avatar in mutations) {
            val characterStart = original.indexOf("\"character\":{")
            assertTrue(characterStart >= 0)
            val characterEnd = original.indexOf('}', characterStart)
            assertTrue(characterEnd > characterStart)
            val text = original.substring(0, characterEnd) + "," + avatar + original.substring(characterEnd)
            file.writeText(text)
            val result = roomStore.load("bad-avatar")
            assertTrue("${avatar.take(60)} -> $result", result is HomeRoomLoadResult.Loaded)
            val loaded = result as HomeRoomLoadResult.Loaded
            assertNull(loaded.room.character?.avatar)
            assertNotNull("缺少 warning：${avatar.take(100)}", loaded.avatarWarning)
            assertEquals(valid.items.size, loaded.room.items.size)
            assertEquals(text, file.readText())
        }
    }

    @Test
    fun savedCustomReferenceRoundTripsAndMissingAvatarFallsBackSafely() {
        val roomStore = HomeRoomStore(root, store)
        val reference = import("role-save")
        val initial = roomStore.load("role-save") as HomeRoomLoadResult.Loaded
        val character = initial.room.character!!.copy(avatar = reference)
        val custom = initial.room.copy(revision = 1, character = character)
        assertTrue(roomStore.save("role-save", 0, custom))

        val text = roomStore.fileFor("role-save").readText()
        assertTrue(text.contains(reference.sha256))
        assertFalse(text.contains("content://"))
        assertFalse(text.contains("Alicia"))
        val loaded = roomStore.load("role-save") as HomeRoomLoadResult.Loaded
        assertEquals(reference, loaded.room.character?.avatar)

        store.fileFor("role-save", reference.sha256).delete()
        val fallback = roomStore.load("role-save") as HomeRoomLoadResult.Loaded
        assertNull(fallback.room.character?.avatar)
        assertNotNull(fallback.avatarWarning)
        assertEquals("lily", fallback.room.character?.appearance)
        assertTrue("坏引用不得静默覆盖原房间文件", roomStore.fileFor("role-save").readText().contains(reference.sha256))
    }
}
