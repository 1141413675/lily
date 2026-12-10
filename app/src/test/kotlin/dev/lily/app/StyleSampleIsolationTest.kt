package dev.lily.app

import android.app.Application
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.persona.PersonaSettings
import kotlinx.coroutines.cancel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 少样本示例的跨角色隔离。
 *
 * 小安的示范里混进 Momo 的口气，她的语气就会跑偏——
 * 所以每个人一份池子，谁的示范也不进谁的池子。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class StyleSampleIsolationTest {

    @Test
    fun `每个角色有自己的示例池，互不串味`() {
        val graph = AppGraph(RuntimeEnvironment.getApplication())
        try {
            val firstId = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "海风"))).id
            val secondId = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "月光"))).id

            val first = graph.styleSamplesFor(firstId)
            val second = graph.styleSamplesFor(secondId)
            val primary = graph.styleSamplesFor(AgentDirectory.PRIMARY_ID)

            // 同一个 id 永远是同一个实例：页面上看到的和说话时收集的是同一份。
            assertTrue(first === graph.styleSamplesFor(firstId))
            first.collect("在吗", "海风在这儿，你说。")
            second.collect("在吗", "月光也在的，说吧。")

            // 各自的池子里只有自己的话。
            assertEquals(listOf("海风在这儿，你说。"), first.candidates.value.map { it.reply })
            assertEquals(listOf("月光也在的，说吧。"), second.candidates.value.map { it.reply })
            assertTrue(primary.candidates.value.isEmpty())

            // 钉住也各钉各的。
            first.togglePin(first.candidates.value.first())
            assertEquals(1, first.pinned.value.size)
            assertTrue(second.pinned.value.isEmpty())
        } finally {
            graph.scope.cancel()
        }
    }

    @Test
    fun `示范只从这个角色自己的池子里挑`() {
        val graph = AppGraph(RuntimeEnvironment.getApplication())
        try {
            val firstId = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "海风"))).id
            val secondId = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "月光"))).id

            val first = graph.styleSamplesFor(firstId)
            val second = graph.styleSamplesFor(secondId)
            first.collect("在吗", "海风在这儿，你说。")
            second.collect("在吗", "月光也在的，说吧。")

            val selected = first.selected()
            assertTrue(selected.none { it.reply.contains("月光") }, "不该挑到别人的话")
            assertFalse(selected.isEmpty())

            // 删掉的示例也从池子里消失，不会再被挑中。
            first.remove(first.candidates.value.first())
            assertTrue(first.candidates.value.isEmpty())
        } finally {
            graph.scope.cancel()
        }
    }

    @Test
    fun `口头禅从反复出现的短句里长出来`() {
        val graph = AppGraph(RuntimeEnvironment.getApplication())
        try {
            val id = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "海风"))).id
            val store = graph.styleSamplesFor(id)

            // 反复出现的短句会沉淀成口头禅；只出现一次、带工具痕迹或太长的都不算。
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
