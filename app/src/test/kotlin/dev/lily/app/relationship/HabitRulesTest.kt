package dev.lily.app.relationship

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 「小习惯」建议的几条规矩：只挑作息、挑最近的一条、已有的不再提、太长的不当习惯名。
 */
class HabitRulesTest {

    @Test
    fun `no routine means no suggestion`() {
        assertNull(HabitRules.suggest(emptyList(), emptyList()))
        assertNull(HabitRules.suggest(listOf("  "), emptyList()))
    }

    @Test
    fun `the newest routine wins`() {
        // 他刚说的作息最可能是他现在真在过的日子。
        val suggest = HabitRules.suggest(listOf("每天六点起", "每天七点起"), emptyList())
        assertEquals("每天七点起", suggest)
    }

    @Test
    fun `a habit that already exists is not suggested again`() {
        // 不然加完还挂在页面上，点第二次也没反应。
        val habits = listOf(Habit("每天七点起"))
        assertNull(HabitRules.suggest(listOf("每天七点起"), habits))
    }

    @Test
    fun `a rephrased habit still counts as the same one`() {
        val habits = listOf(Habit("每天七点起，晚上十一点睡"))
        assertNull(HabitRules.suggest(listOf("每天七点起"), habits))
    }

    @Test
    fun `it falls back to an older routine when the newest is taken`() {
        val habits = listOf(Habit("每天七点起"))
        assertEquals("每天六点起", HabitRules.suggest(listOf("每天六点起", "每天七点起"), habits))
    }

    @Test
    fun `a whole sentence is too long to be a habit name`() {
        // 事实里常常是一整句作息，搬过来当标题念不通。
        val long = "每天早上七点二十起床洗漱然后走十分钟去坐地铁上班"
        assertNull(HabitRules.suggest(listOf(long), emptyList()))
    }

    @Test
    fun `surrounding spaces are trimmed`() {
        assertEquals("每天七点起", HabitRules.suggest(listOf("  每天七点起  "), emptyList()))
    }
}