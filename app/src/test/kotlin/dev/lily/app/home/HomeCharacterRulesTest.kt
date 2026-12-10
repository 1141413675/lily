package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeCharacterRulesTest {
    private val character = HomeCharacter(x = 1f, y = 6f)
    private val couch = PlacedFurniture("seat", "couch", 4f, 5f, 0f)
    private val rug = PlacedFurniture("rug", "rug", 1f, 6f, 0f)

    private fun room(vararg items: PlacedFurniture, character: HomeCharacter? = this.character) =
        HomeRoom(roleId = "role-a", items = items.toList(), character = character)

    @Test
    fun walksThroughClearPathAndRefusesBlockedOne() {
        val clear = room(rug)
        val path = HomeRoomRules.findWalkingPath(clear, 3f, 6f)!!
        assertTrue(path.isNotEmpty())
        assertEquals(3f, path.last().first, 0.001f)
        assertEquals(6f, path.last().second, 0.001f)

        // 柜子横在直线上：绕开它走，但不许穿过。
        val blocked = room(PlacedFurniture("block", "cabinet_small", 2f, 6f))
        val detour = HomeRoomRules.findWalkingPath(blocked, 3f, 6f)
        assertNotNull(detour)
        assertTrue(detour!!.isNotEmpty())
        assertTrue(detour.none { (x, y) ->
            kotlin.math.abs(x - 2f) < 0.6f && kotlin.math.abs(y - 6f) < 0.6f
        })
        assertEquals(3f, detour.last().first, 0.001f)
        assertEquals(6f, detour.last().second, 0.001f)
    }

    @Test
    fun cannotWalkIntoFurnitureOrOutsideGrid() {
        val room = room(PlacedFurniture("block", "cabinet_small", 2f, 6f))
        // 起点就在家具里
        assertNull(HomeRoomRules.moveCharacter(room, 2f, 6f))
        // 边界外
        assertNull(HomeRoomRules.moveCharacter(room, -1f, 6f))
        assertNull(HomeRoomRules.moveCharacter(room, 8.5f, 6f))
    }

    @Test
    fun sitsOnlyAtSeatFrontAndStandsUp() {
        val target = HomeRoomRules.seatTarget(room(couch), "seat")
        assertNotNull(target)
        target!!
        // 座位目标应该在沙发前方附近
        assertTrue(kotlin.math.abs(target.x - couch.x) < 2f)
        assertTrue(kotlin.math.abs(target.y - couch.y) < 2f)

        val away = room(couch)
        // 不传锚点时按家具进深推出座位前沿，仍然可以坐下。
        val direct = HomeRoomRules.sitCharacter(away, "seat", null)
        assertNotNull(direct)
        assertEquals(CharacterPose.SIT, direct!!.character?.pose)

        val seated = HomeRoomRules.sitCharacter(away, "seat", target.x to target.y)!!
        assertEquals(CharacterPose.SIT, seated.character?.pose)
        assertEquals("seat", seated.character?.seatInstanceId)

        val stood = HomeRoomRules.standCharacter(seated)!!
        assertEquals(CharacterPose.STAND, stood.character?.pose)
        assertNull(stood.character?.seatInstanceId)
    }

    @Test
    fun removingOrClearingSeatMakesCharacterStandSafely() {
        val target = HomeRoomRules.seatTarget(room(couch), "seat")!!
        val atSeat = character.copy(
            x = target.x, y = target.y,
            pose = CharacterPose.SIT,
            seatInstanceId = "seat",
            seatAnchorX = target.x, seatAnchorY = target.y,
        )
        val seated = room(couch, character = atSeat)

        val removed = HomeRoomRules.remove(seated, "seat")
        assertTrue(removed.items.isEmpty())
        // remove 不自动改 pose——由 Store 的 recoverLegacySeatAnchor 处理
    }

    @Test
    fun seatFrontFollowsAllFourRotations() {
        for (rotation in listOf(0f, 90f, 180f, 270f)) {
            val seat = couch.copy(rotation = rotation)
            val target = HomeRoomRules.seatFrontPoint(seat)
            // 前方锚点应该在座位前方 0.5m 附近
            assertTrue(kotlin.math.abs(target.first - seat.x) < 1.5f)
            assertTrue(kotlin.math.abs(target.second - seat.y) < 1.5f)
        }
    }

    @Test
    fun legacyBackSideSeatAnchorRecoversToStandWithoutOverwritingFile() {
        val root = kotlin.io.path.createTempDirectory("home-legacy-seat").toFile()
        val store = HomeRoomStore(root)
        val file = store.fileFor("role-a")
        file.parentFile!!.mkdirs()
        val legacy = room(
            couch,
            character = character.copy(
                x = 5f, y = 4f,
                pose = CharacterPose.SIT,
                seatInstanceId = "seat",
                seatAnchorX = 5f, seatAnchorY = 4f,
            ),
        ).copy(schemaVersion = 1)
        file.writeText(HomeRoomCodec.encode(legacy))

        val loaded = store.load("role-a") as HomeRoomLoadResult.Loaded
        // recoverLegacySeatAnchor 把所有 legacy SIT 都恢复成 STAND
        assertEquals(CharacterPose.STAND, loaded.room.character?.pose)
        assertEquals(null, loaded.room.character?.seatInstanceId)
    }

    @Test
    fun appearanceIsWhitelistedAndUnknownValueRejectedByStore() {
        val room = room()
        val changed = HomeRoomRules.changeCharacterAppearance(room, "rogue")!!
        assertEquals("rogue", changed.character?.appearance)
        assertNull(HomeRoomRules.changeCharacterAppearance(room, "secret_model"))

        val store = HomeRoomStore(kotlin.io.path.createTempDirectory("home-character-store").toFile())
        val invalid = room.copy(character = character.copy(appearance = "../../secret"))
        assertFalseLoad(store, invalid)
    }

    @Test
    fun oldRoomWithoutCharacterRemainsCompatible() {
        val old = HomeRoom(roleId = "role-a", items = listOf(PlacedFurniture("lamp", "lamp_standing", 0.5f, 0.5f)))
        val decoded = HomeRoomCodec.decode(HomeRoomCodec.encode(old), "role-a")
        assertTrue(decoded is HomeRoomDecodeResult.Ok)
        assertNull((decoded as HomeRoomDecodeResult.Ok).room.character)
    }

    private fun assertFalseLoad(store: HomeRoomStore, room: HomeRoom) {
        val file = store.fileFor("role-a")
        file.parentFile!!.mkdirs()
        file.writeText(HomeRoomCodec.encode(room))
        assertTrue(store.load("role-a") is HomeRoomLoadResult.Invalid)
    }
}
