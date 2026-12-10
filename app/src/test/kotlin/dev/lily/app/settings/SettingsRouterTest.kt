package dev.lily.app.settings

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsRouterTest {

    @Test
    fun startsAtSettingsHome() {
        val router = SettingsRouter()

        assertNull(router.current.value)
        assertFalse(router.isSubpage)
    }

    @Test
    fun openingAndClosingUsesOneRoute() {
        val router = SettingsRouter()

        router.open(SettingsSubpage.Models)
        assertEquals(SettingsSubpage.Models, router.current.value)
        assertTrue(router.isSubpage)

        router.close()
        assertNull(router.current.value)
        assertFalse(router.isSubpage)

        router.close()
        assertNull(router.current.value)
    }

    @Test
    fun openingAnotherPageReplacesPreviousRoute() {
        val router = SettingsRouter()

        router.open(SettingsSubpage.Skills)
        router.open(SettingsSubpage.Privacy)

        assertEquals(SettingsSubpage.Privacy, router.current.value)
    }

    @Test
    fun moneyRouteKeepsItsStartPage() {
        val router = SettingsRouter(SettingsSubpage.Money(MoneyStart.WALLET))

        assertEquals(SettingsSubpage.Money(MoneyStart.WALLET), router.current.value)

        router.open(SettingsSubpage.Money(MoneyStart.MALL))
        assertEquals(SettingsSubpage.Money(MoneyStart.MALL), router.current.value)
        router.close()
        assertNull(router.current.value)
    }

    @Test
    fun stateFlowEmitsCurrentRoute() = runBlocking {
        val router = SettingsRouter(SettingsSubpage.Device)

        assertEquals(SettingsSubpage.Device, router.current.first())
    }

    @Test
    fun everySettingsDestinationIsRepresented() {
        val routes: List<SettingsSubpage> = listOf(
            SettingsSubpage.Models,
            SettingsSubpage.Skills,
            SettingsSubpage.Mcp,
            SettingsSubpage.Safety,
            SettingsSubpage.Health,
            SettingsSubpage.Device,
            SettingsSubpage.Appearance,
            SettingsSubpage.Image,
            SettingsSubpage.Dialogue,
            SettingsSubpage.Storage,
            SettingsSubpage.Profile,
            SettingsSubpage.Trash,
            SettingsSubpage.Wellbeing,
            SettingsSubpage.Privacy,
            SettingsSubpage.Update,
            SettingsSubpage.Money(MoneyStart.CHECKIN),
        )

        assertEquals(16, routes.size)
        assertEquals(3, MoneyStart.entries.size)
    }
}
