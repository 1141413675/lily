package dev.lily.app.heart

import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HeartVerdictParserTest {
    @Test
    fun readsAPlainJsonVerdict() {
        val verdict = HeartVerdictParser.parse("""{"counts":true,"shift":2,"axis":"信任"}""")
        assertNotNull(verdict)
        assertTrue(verdict.counts)
        assertEquals(2, verdict.shift)
        assertEquals("信任", verdict.axis)
    }

    @Test
    fun readsJsonInsideACodeFence() {
        val verdict = HeartVerdictParser.parse(
            """
            判定如下：
            ```json
            {"counts": true, "shift": -3, "axis": "wound"}
            ```
            """.trimIndent(),
        )
        assertNotNull(verdict)
        assertEquals(-3, verdict.shift)
        assertEquals("wound", verdict.axis)
    }

    @Test
    fun refusalWritesNothing() {
        val verdict = HeartVerdictParser.parse("""{"counts":false,"shift":2,"axis":"trust"}""")
        assertNotNull(verdict)
        assertEquals(false, verdict.counts)
        assertEquals(0, verdict.shift)
    }

    @Test
    fun shiftIsClampedToThree() {
        val verdict = HeartVerdictParser.parse("""{"counts":true,"shift":99,"axis":"trust"}""")
        assertNotNull(verdict)
        assertEquals(3, verdict.shift)
    }

    @Test
    fun zeroShiftCountsAsNothing() {
        val verdict = HeartVerdictParser.parse("""{"counts":true,"shift":0,"axis":"trust"}""")
        assertNotNull(verdict)
        assertEquals(false, verdict.counts)
    }

    @Test
    fun missingAxisGetsAStablePlaceholder() {
        val verdict = HeartVerdictParser.parse("""{"counts":true,"shift":1}""")
        assertNotNull(verdict)
        assertEquals("unspecified", verdict.axis)
    }

    @Test
    fun garbageIsNotGuessed() {
        assertNull(HeartVerdictParser.parse("模型今天不想输出 JSON"))
        assertNull(HeartVerdictParser.parse(""))
    }

    @Test
    fun hueOnlyMovesTwelveDegrees() {
        assertEquals(0f, HeartShape.hue(0.0), 0.01f)
        assertTrue(abs(HeartShape.hue(15.0) - 12f) < 0.01f)
        assertTrue(abs(HeartShape.hue(-12.0) - 348f) < 0.01f)
    }
}
