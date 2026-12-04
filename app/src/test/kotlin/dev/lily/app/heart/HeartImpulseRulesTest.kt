package dev.lily.app.heart

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class HeartImpulseRulesTest {
    @Test
    fun ordinaryTalkGivesASmallShortImpulse() {
        val impulse = HeartImpulseRules.classify("今天地铁有点挤")
        assertNotNull(impulse)
        assertEquals(HeartImpulseKind.ORDINARY, impulse.kind)
        assertTrue(impulse.amplitude in 3.0..6.0)
        assertEquals(25.0, impulse.halfLifeSeconds)
    }

    @Test
    fun beingAddressedRaisesTheAmplitudeAndHalfLife() {
        val impulse = HeartImpulseRules.classify("你怎么啦")
        assertNotNull(impulse)
        assertEquals(HeartImpulseKind.SELF_REFERENCE, impulse.kind)
        assertTrue(impulse.amplitude in 8.0..14.0)
        assertTrue(impulse.halfLifeSeconds in 50.0..70.0)
    }

    @Test
    fun apologyGetsTheLongTail() {
        val impulse = HeartImpulseRules.classify("对不起，昨天是我不好")
        assertNotNull(impulse)
        assertEquals(HeartImpulseKind.APOLOGY, impulse.kind)
        assertTrue(impulse.halfLifeSeconds in 50.0..70.0)
    }

    @Test
    fun strongWordsLandHarder() {
        val impulse = HeartImpulseRules.classify("你走开，我不想理你")
        assertNotNull(impulse)
        assertEquals(HeartImpulseKind.STRONG, impulse.kind)
        assertTrue(impulse.amplitude >= 10.0)
    }

    @Test
    fun sameTextAlwaysGivesTheSameImpulse() {
        val first = HeartImpulseRules.classify("今天有点累")
        val second = HeartImpulseRules.classify("今天有点累")
        assertEquals(first, second)
    }

    @Test
    fun blankTextDoesNothing() {
        assertEquals(null, HeartImpulseRules.classify("   "))
    }
}
