package dev.lily.app.heart

import org.junit.Test
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HeartShapeTest {
    @Test
    fun contractionAndRelaxationAreAsymmetric() {
        // 收缩从 1 开始，到 0.35 处最小；舒张慢慢回来。
        assertEquals(1f, HeartShape.scale(0f), 0.001f)
        assertEquals(1f - 0.13f, HeartShape.scale(0.35f), 0.001f)
        assertEquals(1f, HeartShape.scale(1f), 0.001f)

        // 同样是半程，收缩那半明显比舒张那半更贴近最小尺寸。
        val midContraction = HeartShape.scale(0.175f)
        val midRelaxation = HeartShape.scale(0.675f)
        assertTrue(midContraction < midRelaxation)
    }

    @Test
    fun periodFollowsCurrentRate() {
        assertEquals(1f, HeartShape.periodSeconds(60f), 0.001f)
        assertEquals(0.5f, HeartShape.periodSeconds(120f), 0.001f)
        assertEquals(0.5f, HeartShape.phase(1_500L, 60f), 0.001f)
    }

    @Test
    fun hrvWidensTheEdgeButNeverMovesTheCenter() {
        val theta = 0.8f
        val calm = HeartShape.radius(100f, 1f, theta, 5f, 0f)
        val tense = HeartShape.radius(100f, 1f, theta, 5f, 1f)
        assertTrue(abs(calm - tense) > 0.5f)
        // 幅度有界，不会把形状抖散。
        assertTrue(abs(tense - 100f) < 7f)
    }

    @Test
    fun edgePatternIsDeterministicForTheSameTick() {
        assertEquals(
            HeartShape.edgeFactor(1.2f, 30f, 0.6f),
            HeartShape.edgeFactor(1.2f, 30f, 0.6f),
        )
        assertTrue(
            HeartShape.edgeFactor(1.2f, 30f, 0.6f) != HeartShape.edgeFactor(2.1f, 30f, 0.6f),
        )
    }
}
