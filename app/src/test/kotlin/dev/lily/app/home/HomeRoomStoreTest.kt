package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

class HomeRoomStoreTest {
    private val root = createTempDirectory("home-room-store").toFile()
    private val store = HomeRoomStore(root)

    private fun room(roleId: String, revision: Long, vararg items: PlacedFurniture) =
        HomeRoom(roleId = roleId, revision = revision, items = items.toList())

    @Test
    fun missingFileUsesStarterLayout() {
        val result = store.load("primary") as HomeRoomLoadResult.Loaded
        assertFalse(result.fromDisk)
        assertEquals(8, result.room.items.size)
        assertEquals(File(root, "home/room.json"), store.fileFor("primary"))
    }

    @Test
    fun primaryAndOtherRolesUseDifferentFilesAndLayouts() {
        val primary = store.load("primary") as HomeRoomLoadResult.Loaded
        val other = store.load("role-a") as HomeRoomLoadResult.Loaded
        val savedPrimary = HomeRoomRules.remove(primary.room, "sample-bed").let {
            if (it == primary.room) primary.room.copy(revision = 1) else it
        }

        assertTrue(store.save("primary", 0, savedPrimary))
        assertTrue(store.save("role-a", 0, other.room.copy(revision = 1)))

        assertEquals(File(root, "agents/role-a/home/room.json"), store.fileFor("role-a"))
        val reloadedPrimary = store.load("primary") as HomeRoomLoadResult.Loaded
        val reloadedOther = store.load("role-a") as HomeRoomLoadResult.Loaded
        assertEquals(7, reloadedPrimary.room.items.size)
        assertEquals(8, reloadedOther.room.items.size)
    }

    @Test
    fun repeatedLoadsAreIdempotentAndDoNotCreateFiles() {
        val missingFile = store.fileFor("role-idempotent")
        val first = store.load("role-idempotent") as HomeRoomLoadResult.Loaded
        val second = store.load("role-idempotent") as HomeRoomLoadResult.Loaded

        assertFalse(first.fromDisk)
        assertFalse(second.fromDisk)
        assertEquals(first.room, second.room)
        assertFalse("读取不得隐式创建 room.json", missingFile.exists())

        val saved = store.save("role-idempotent", 0, first.room.copy(revision = 1))
        assertTrue(saved)
        val savedFileText = missingFile.readText()
        val third = store.load("role-idempotent") as HomeRoomLoadResult.Loaded
        val fourth = store.load("role-idempotent") as HomeRoomLoadResult.Loaded
        assertTrue(third.fromDisk)
        assertEquals(third.room, fourth.room)
        assertEquals(1, fourth.room.revision)
        assertEquals(savedFileText, missingFile.readText())
    }

    @Test
    fun revisionConflictIsRejected() {
        val initial = store.load("primary").let { it as HomeRoomLoadResult.Loaded }.room
        val changed = HomeRoomRules.remove(initial, "sample-bed")

        assertTrue(store.save("primary", 0, changed))
        assertFalse(store.save("primary", 0, changed.copy(revision = 1)))
    }

    @Test
    fun invalidFileIsPreservedAndNeverSilentlyOverwritten() {
        val file = store.fileFor("role-b")
        file.parentFile!!.mkdirs()
        file.writeText("{broken")
        val before = file.readText()

        val result = store.load("role-b")
        assertTrue(result is HomeRoomLoadResult.Invalid)
        assertEquals(before, file.readText())

        val replacement = HomeCatalog.initialRoom("role-b").copy(revision = 1)
        assertFalse(store.save("role-b", 0, replacement))
        assertEquals(before, file.readText())

        assertTrue(store.replaceUnsafeForReset("role-b", replacement))
        assertTrue(store.load("role-b") is HomeRoomLoadResult.Loaded)
    }

    @Test
    fun wrongRoleAndFutureSchemaAreInvalid() {
        val file = store.fileFor("role-c")
        file.parentFile!!.mkdirs()
        file.writeText(HomeRoomCodec.encode(HomeRoom(roleId = "someone-else")))
        assertTrue(store.load("role-c") is HomeRoomLoadResult.Invalid)

        file.writeText(HomeRoomCodec.encode(HomeRoom(roleId = "role-c", schemaVersion = 99)))
        assertTrue(store.load("role-c") is HomeRoomLoadResult.Invalid)
    }
}
