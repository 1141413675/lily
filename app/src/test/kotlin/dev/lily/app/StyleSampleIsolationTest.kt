package dev.lily.app

import android.app.Application
import dev.lily.app.persona.AgentDirectory
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 少样本示例：单角色下只维护主角色这一份池子。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class StyleSampleIsolationTest {

    @Test
    fun `主角色示例池是同一实例并能钉住`() {
        val graph = AppGraph(RuntimeEnvironment.getApplication())
        try {
            val primary = graph.styleSamplesFor(AgentDirectory.PRIMARY_ID)
            assertTrue(primary === graph.styleSamplesFor(AgentDirectory.PRIMARY_ID))
            primary.collect("在吗", "在的，你说。")

            assertEquals(listOf("在的，你说。"), primary.candidates.value.map { it.reply })
            primary.togglePin(primary.candidates.value.first())
            assertEquals(1, primary.pinned.value.size)
        } finally {
            graph.scope.cancel()
        }
    }

    @Test
    fun `示例只从自己的池子里挑`() {
        val graph = AppGraph(RuntimeEnvironment.getApplication())
        try {
            val store = graph.styleSamplesFor(AgentDirectory.PRIMARY_ID)
            store.collect("在吗", "在的，你说。")

            val selected = store.selected()
            assertTrue(selected.none { it.reply.contains("月光") })
            assertFalse(selected.isEmpty())

            store.remove(store.candidates.value.first())
            assertTrue(store.candidates.value.isEmpty())
        } finally {
            graph.scope.cancel()
        }
    }

    @Test
    fun `口头禅从反复出现的短句里长出来`() {
        val graph = AppGraph(RuntimeEnvironment.getApplication())
        try {
            val store = graph.styleSamplesFor(AgentDirectory.PRIMARY_ID)

            store.collect("累不累", "没事没事")
            store.collect("又加班", "没事没事")
            store.collect("回来啦", "没事没事")
            store.collect("咋啦", "这一句特别特别长已经远超口头禅的长度上限了")

            val phrases = store.catchphrases()
            assertTrue(phrases.contains("没事没事"), "反复出现的短句应成为口头禅，实际：$phrases")
            assertFalse(phrases.contains("这一句特别特别长已经远超口头禅的长度上限了"), "长句不该是口头禅，实际：$phrases")
        } finally {
            graph.scope.cancel()
        }
    }
}
