package dev.lily.app

import android.app.Application
import android.content.Context
import dev.lily.api.AgentListener
import dev.lily.api.ChatRequest
import dev.lily.api.ChatResponse
import dev.lily.api.ChatRole
import dev.lily.api.LlmClient
import dev.lily.api.ModelConfig
import dev.lily.app.chat.GroupRoom
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.settings.SettingsStore
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * 角色级近期经历：私聊与群共享要点，但不共享逐字原文。
 *
 * 走真实装配：AppGraph → Conversation / GroupRoom → LilyAgent，只看模型真正收到的请求。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RecentExperienceWindowTest {

    private class Recorder {
        val requests = CopyOnWriteArrayList<ChatRequest>()
    }

    private fun factory(recorder: Recorder): LlmClientFactory = LlmClientFactory { config ->
        object : LlmClient {
            override val config: ModelConfig = config
            override suspend fun complete(request: ChatRequest): ChatResponse {
                recorder.requests += request
                return ChatResponse("收到")
            }
        }
    }

    /** Robolectric 没有 Android Keystore；测试用同一份普通偏好同时充当 plain/secret。 */
    private fun settingsFor(app: Application): SettingsStore {
        val prefs = app.getSharedPreferences("test-settings-${System.nanoTime()}", Context.MODE_PRIVATE)
        return SettingsStore(prefs, prefs)
    }

    private fun configure(graph: AppGraph) {
        val current = graph.settings.current
        graph.settings.save(
            current.copy(
                chat = current.chat.copy(model = "test-chat", apiKey = "test-key"),
                operator = current.operator.copy(model = "test-operator", apiKey = "test-key"),
            ),
        )
    }

    private fun unique(prefix: String) = "$prefix-${System.nanoTime()}"

    private suspend fun awaitIdle(room: GroupRoom) {
        withTimeout(15_000) {
            while (room.busy.value) delay(20)
        }
    }

    private fun systemOf(request: ChatRequest): String =
        request.messages.firstOrNull { it.role == ChatRole.SYSTEM }?.text.orEmpty()

    @Test
    fun `private topic is a sourced gist in the group window without the raw text`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val conversation = assertNotNull(graph.conversation(first.id))

            val marker = unique("私聊聊到苹果")
            val privateText = "$marker。" + "后面是很长的私聊细节，不应该被搬进群里。".repeat(8)
            assertNotNull(conversation.agent())
                .handle(privateText, AgentListener {}, conversation.session.stopSignal)

            val group = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val room = assertNotNull(graph.groupRoom(group.id))
            val groupQuestion = "群里顺便问问：$marker 后来怎么样了"
            assertTrue(room.send(groupQuestion))
            awaitIdle(room)

            val groupRequests = recorder.requests.filter { request ->
                request.messages.any { it.text.contains(groupQuestion) } &&
                    systemOf(request).contains("你是甲")
            }
            assertTrue(groupRequests.isNotEmpty(), "群聊没有真正调用模型")
            groupRequests.forEach { request ->
                val system = systemOf(request)
                assertTrue("最近的经历" in system, "群窗口没有注入角色级近期经历")
                assertTrue("私聊" in system, "近期经历缺少来源标注：$system")
                assertTrue(marker in system, "群窗口看不到私聊里的要点：$system")
                assertTrue(
                    request.messages.none { it.text.contains(privateText) },
                    "私聊逐字原文被搬进了群窗口",
                )
            }
            room.stop()
        } finally {
            graph.scope.cancel()
        }
    }

    @Test
    fun `group topic is a sourced gist in the private window without the raw text`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val conversation = assertNotNull(graph.conversation(first.id))

            val marker = unique("群里说到海边")
            val groupText = "$marker。" + "群里后面还聊了很多别的细节，私聊里不该逐字出现。".repeat(8)
            val group = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val room = assertNotNull(graph.groupRoom(group.id))
            assertTrue(room.send(groupText))
            awaitIdle(room)

            val before = recorder.requests.size
            assertNotNull(conversation.agent())
                .handle("刚才在群里说的 $marker 是什么", AgentListener {}, conversation.session.stopSignal)
            val privateRequest = recorder.requests.drop(before).first()

            val system = systemOf(privateRequest)
            assertTrue("最近的经历" in system, "私聊窗口没有注入角色级近期经历")
            assertTrue("群聊" in system, "近期经历缺少群来源标注：$system")
            assertTrue(marker in system, "私聊窗口看不到群里的要点：$system")
            assertTrue(
                privateRequest.messages.none { it.text.contains(groupText) },
                "群聊逐字原文被搬进了私聊窗口",
            )
            room.stop()
        } finally {
            graph.scope.cancel()
        }
    }

    /** 近期经历落盘：进程重启后仍在，并继续注入两个窗口。 */
    @Test
    fun `recent experiences survive a restart`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val marker = unique("重启后还记得")
            val group = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val room = assertNotNull(graph.groupRoom(group.id))
            assertTrue(room.send("群里说一句 $marker"))
            awaitIdle(room)
            room.stop()

            // 模拟进程被杀后重启。
            graph.refreshAfterRestore()
            configure(graph)

            val conversation = assertNotNull(graph.conversation(first.id))
            val before = recorder.requests.size
            assertNotNull(conversation.agent())
                .handle("你还记得吗", AgentListener {}, conversation.session.stopSignal)
            val system = systemOf(recorder.requests.drop(before).first())
            assertTrue("最近的经历" in system, "重启后近期经历没有恢复：$system")
            assertTrue(marker in system && "群聊" in system, "重启后群来源的要点没恢复：$system")
        } finally {
            graph.scope.cancel()
        }
    }
}
