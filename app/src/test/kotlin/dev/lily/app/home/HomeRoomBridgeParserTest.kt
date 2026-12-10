package dev.lily.app.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRoomBridgeParserTest {
    @Test
    fun parsesReadySelectAndError() {
        assertEquals(HomeBridgeAction.Ready, HomeRoomBridgeParser.parse("""{"protocol":1,"action":"ready"}"""))
        assertEquals(
            HomeBridgeAction.Select("i1"),
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"select","instanceId":"i1"}"""),
        )
        assertTrue(HomeRoomBridgeParser.parse("""{"protocol":1,"action":"error","reason":"x"}""") is HomeBridgeAction.Error)
    }

    @Test
    fun validatesMoveCoordinatesAndId() {
        assertEquals(
            HomeBridgeAction.Move("i1", 2f, 3f),
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"move","instanceId":"i1","x":2,"y":3}"""),
        )
        assertTrue(
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"move","instanceId":"i1","x":99,"y":3}""")
                is HomeBridgeAction.Invalid,
        )
        assertTrue(
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"move","x":2,"y":3}""")
                is HomeBridgeAction.Invalid,
        )
    }

    @Test
    fun parsesCharacterSelectionReactionAndBoundedWalk() {
        assertEquals(
            HomeBridgeAction.ReactCharacter,
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"reactCharacter"}"""),
        )
        assertEquals(
            HomeBridgeAction.Walk(2f, 7f),
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"walk","x":2,"y":7}"""),
        )
        assertTrue(
            HomeRoomBridgeParser.parse("""{"protocol":1,"action":"walk","x":9,"y":2}""")
                is HomeBridgeAction.Invalid,
        )
    }

    @Test
    fun rejectsUnknownActionBadJsonWrongProtocolAndOversize() {
        assertTrue(HomeRoomBridgeParser.parse("""{"action":"readSecret"}""") is HomeBridgeAction.Invalid)
        assertTrue(HomeRoomBridgeParser.parse("{bad") is HomeBridgeAction.Invalid)
        assertTrue(HomeRoomBridgeParser.parse("""{"protocol":2,"action":"ready"}""") is HomeBridgeAction.Invalid)
        assertTrue(HomeRoomBridgeParser.parse("x".repeat(5_000)) is HomeBridgeAction.Invalid)
    }
}
