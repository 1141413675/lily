package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRoomSerializationTest {
    private val room = HomeRoom(
        roleId = "role-a",
        revision = 7,
        items = listOf(PlacedFurniture("i1", "chair", 2f, 3f)),
    )

    @Test
    fun roundTripPreservesLayout() {
        val text = HomeRoomCodec.encode(room)
        val decoded = HomeRoomCodec.decode(text, "role-a")

        assertTrue(decoded is HomeRoomDecodeResult.Ok)
        assertEquals(room, (decoded as HomeRoomDecodeResult.Ok).room)
    }

    @Test
    fun unknownFieldsAreIgnoredForForwardCompatiblePatch() {
        val text = """
            {"schemaVersion":1,"roleId":"role-a","roomId":"studio","revision":1,
             "futureFlag":true,"items":[
               {"instanceId":"i1","itemId":"chair","x":0,"y":0,"rotation":0,"future":1}
             ]}
        """.trimIndent()

        val result = HomeRoomCodec.decode(text, "role-a")
        assertTrue(result is HomeRoomDecodeResult.Ok)
        assertEquals("i1", (result as HomeRoomDecodeResult.Ok).room.items.single().instanceId)
    }

    @Test
    fun invalidJsonDoesNotBecomeEmptyRoom() {
        val result = HomeRoomCodec.decode("{not-json", "role-a")
        assertTrue(result is HomeRoomDecodeResult.Invalid)
    }

    @Test
    fun wrongRoleIsRejected() {
        val result = HomeRoomCodec.decode(HomeRoomCodec.encode(room), "role-b")
        assertTrue(result is HomeRoomDecodeResult.RoleMismatch)
    }

    @Test
    fun futureSchemaIsNotSilentlyDowngraded() {
        val future = room.copy(schemaVersion = 99)
        val result = HomeRoomCodec.decode(HomeRoomCodec.encode(future), "role-a")
        assertEquals(99, (result as HomeRoomDecodeResult.UnsupportedVersion).version)
    }

    @Test
    fun missingRequiredFieldsDoNotBecomeEmptyRoom() {
        val missingItems = """{"schemaVersion":1,"roleId":"role-a","roomId":"studio","revision":0}"""
        assertTrue(HomeRoomCodec.decode(missingItems, "role-a") is HomeRoomDecodeResult.Invalid)

        val missingRevision = """{"schemaVersion":1,"roleId":"role-a","roomId":"studio","items":[]}"""
        assertTrue(HomeRoomCodec.decode(missingRevision, "role-a") is HomeRoomDecodeResult.Invalid)

        val missingItemX = HomeRoomCodec.encode(room)
            .replace("\"x\":2.0,", "")
            .replace("\"x\":2,", "")
        assertTrue(HomeRoomCodec.decode(missingItemX, "role-a") is HomeRoomDecodeResult.Invalid)
    }

    @Test
    fun malformedCustomSitWithMissingSeatStandsUpWithoutInvalidatingRoom() {
        val reference = VrmAvatarReference("a".repeat(64), 1, 1)
        val custom = HomeRoom(
            roleId = "role-a",
            items = listOf(PlacedFurniture("couch", "couch", 2f, 3f)),
            character = HomeCharacter(x = 2f, y = 4f, avatar = reference),
        )
        val base = HomeRoomCodec.encode(custom)
            .replace("\"pose\":\"STAND\"", "\"pose\":\"SIT\"")
        val missingSeat = base.replace("\"seatInstanceId\":null,", "")
        val blankSeat = base.replace("\"seatInstanceId\":null", "\"seatInstanceId\":\"  \"")
        for (text in listOf(missingSeat, blankSeat)) {
            val result = HomeRoomCodec.decode(text, "role-a")
            assertTrue(text, result is HomeRoomDecodeResult.Ok)
            val room = (result as HomeRoomDecodeResult.Ok).room
            assertEquals(CharacterPose.STAND, room.character?.pose)
            assertEquals(reference, room.character?.avatar)
            assertEquals(1, room.items.size)
        }

        val preset = base.replace(Regex(",\"avatar\":\\{[^}]*\\}"), "")
        assertTrue(HomeRoomCodec.decode(preset, "role-a") is HomeRoomDecodeResult.Invalid)
    }

    @Test
    fun duplicateInstanceIdsAreInvalid() {
        val duplicate = room.copy(
            items = listOf(
                PlacedFurniture("same", "chair", 0f, 0f),
                PlacedFurniture("same", "chair", 2f, 2f),
            ),
        )
        val result = HomeRoomCodec.decode(HomeRoomCodec.encode(duplicate), "role-a")
        assertTrue(result is HomeRoomDecodeResult.Invalid)
    }
}
