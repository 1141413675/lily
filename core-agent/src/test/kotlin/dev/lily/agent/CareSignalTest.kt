package dev.lily.agent

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CareSignalTest {

    @Test
    fun catchesExplicitHopelessness() {
        assertTrue(CareSignal.detected("最近真的不想活了"))
        assertTrue(CareSignal.detected("撑不下去了，什么都不想做"))
        assertTrue(CareSignal.detected("感觉活着没什么意思"))
    }

    @Test
    fun leavesOrdinaryBadDaysAlone() {
        assertFalse(CareSignal.detected("今天加班好累"))
        assertFalse(CareSignal.detected("有点烦，陪我吐槽一下"))
        assertFalse(CareSignal.detected(""))
    }

    @Test
    fun resourceIsNotRepeated() {
        assertTrue(CareSignal.hasResource("可以打 12356 找人说说话"))
        assertTrue(CareSignal.hasResource("打心理援助热线试试"))
        assertFalse(CareSignal.hasResource("我在这儿"))
    }
}
