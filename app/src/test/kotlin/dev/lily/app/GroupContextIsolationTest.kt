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
import dev.lily.app.session.AgentSession
import dev.lily.app.session.ChatItem
import dev.lily.app.settings.SettingsStore
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * 私聊与群聊共用同一个角色，但窗口必须分开。
 *
 * 这些用例走真实装配：AppGraph → Conversation → GroupRoom → LilyAgent → ChatMemory，
 * 不用假的 ask，也没有直接读写 ChatMemory；只看模型真正收到的请求和落盘文件。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class GroupContextIsolationTest {

    private class Recorder {
        val requests = CopyOnWriteArrayList<ChatRequest>()
        @Volatile
        var blockOn: String? = null
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
    }

    private fun factory(recorder: Recorder): LlmClientFactory = LlmClientFactory { config ->
        object : LlmClient {
            override val config: ModelConfig = config

            override suspend fun complete(request: ChatRequest): ChatResponse {
                recorder.requests += request
                val marker = recorder.blockOn
                if (marker != null && request.messages.any { it.text.contains(marker) }) {
                    recorder.blocked.complete(Unit)
                    recorder.release.await()
                }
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

    private suspend fun awaitIdle(room: GroupRoom, until: () -> Boolean = { true }) {
        withTimeout(15_000) {
            while (room.busy.value || !until()) delay(20)
        }
    }

    private fun systemOf(request: ChatRequest): String =
        request.messages.firstOrNull { it.role == ChatRole.SYSTEM }?.text.orEmpty()

    @Test
    fun `group context does not leak into private and vice versa`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val privateMarker = unique("私聊暗号")
            val groupMarker = unique("群聊暗号")
            val privateRaw = "$privateMarker。" + "这段私聊原文很长，不应该被搬进群窗口。".repeat(8)
            val groupRaw = "$groupMarker。" + "这段群聊原文很长，不应该被搬进私聊窗口。".repeat(8)

            val private = assertNotNull(graph.conversation(first.id))
            val privateAgent = assertNotNull(private.agent())
            privateAgent.handle(privateRaw, AgentListener {}, private.session.stopSignal)

            val group = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val room = assertNotNull(graph.groupRoom(group.id))
            assertTrue(room.send(groupRaw), "群消息应能发出")
            awaitIdle(room) { room.items.value.count { it is ChatItem.Assistant } >= 2 }

            // 群回复的模型请求里不能出现整段私聊原文（近期经历只允许带要点）。
            val groupRequests = recorder.requests.filter { request ->
                request.messages.any { it.text.contains(groupRaw) }
            }
            assertTrue(groupRequests.isNotEmpty(), "群聊没有真正调用模型：${recorder.requests.size}")
            groupRequests.forEach { request ->
                assertTrue(
                    request.messages.none { it.text.contains(privateRaw) },
                    "私聊逐字原文串进了群上下文：${request.messages.map { it.text }}",
                )
            }

            // 私聊那一本也没有被群里的提问与回复污染。
            val privateFile = File(File(app.filesDir, "agents/${first.id}/chat"), "history.memory.json")
            val privateText = privateFile.readText()
            assertTrue(privateMarker in privateText, "私聊上下文没有落盘")
            assertFalse(groupMarker in privateText, "群聊写进了私聊上下文")

            // 群有自己的第二本上下文，二者互不包含。
            val groupFile = File(File(app.filesDir, "chat"), "group-${group.id}.memory.json")
            assertTrue(groupFile.isFile, "群上下文没有落盘：${groupFile.absolutePath}")
            val groupText = groupFile.readText()
            assertTrue(groupMarker in groupText)
            assertFalse(privateMarker in groupText, "私聊历史写进了群上下文")

            // 群里说完再回私聊：私聊的下一轮模型请求里也不能看见群聊原文。
            val before = recorder.requests.size
            privateAgent.handle("后来呢", AgentListener {}, private.session.stopSignal)
            val privateRequest = recorder.requests.drop(before).first()
            assertTrue(
                privateRequest.messages.none { it.text.contains(groupRaw) },
                "群聊逐字原文串进了私聊上下文：${privateRequest.messages.map { it.text }}",
            )
            room.stop()
        } finally {
            graph.scope.cancel()
        }
    }

    /** 每个群一本：A 群的原文不能出现在 B 群的请求/上下文里。 */
    @Test
    fun `two groups keep separate contexts`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val markerA = unique("A 群的暗号")
            val markerB = unique("B 群的暗号")
            val rawA = "$markerA。" + "这是 A 群很长的原文，不应该出现在 B 群。".repeat(8)

            val groupA = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val roomA = assertNotNull(graph.groupRoom(groupA.id))
            assertTrue(roomA.send(rawA))
            awaitIdle(roomA) { roomA.items.value.count { it is ChatItem.Assistant } >= 2 }

            val groupB = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val roomB = assertNotNull(graph.groupRoom(groupB.id))
            val rawB = "$markerB。" + "这是 B 群很长的原文，不应该出现在 A 群。".repeat(8)
            val before = recorder.requests.size
            assertTrue(roomB.send(rawB))
            awaitIdle(roomB) { roomB.items.value.count { it is ChatItem.Assistant } >= 2 }

            val groupBRequests = recorder.requests.drop(before)
            assertTrue(groupBRequests.isNotEmpty(), "B 群没有真正调用模型")
            groupBRequests.forEach { request ->
                assertTrue(
                    request.messages.none { it.text.contains(rawA) },
                    "A 群的逐字原文串进了 B 群：${request.messages.map { it.text }}",
                )
            }

            val fileA = File(File(app.filesDir, "chat"), "group-${groupA.id}.memory.json").readText()
            val fileB = File(File(app.filesDir, "chat"), "group-${groupB.id}.memory.json").readText()
            assertFalse(markerB in fileA, "B 群写进了 A 群上下文")
            assertFalse(markerA in fileB, "A 群写进了 B 群上下文")
            roomA.stop()
            roomB.stop()
        } finally {
            graph.scope.cancel()
        }
    }

    /** 群上下文重启后从自己的文件里恢复，不靠私聊那一本。 */
    @Test
    fun `group context survives a restart`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val groupId = unique("group")
            val firstLine = unique("群里第一句")
            val privateLine = unique("私聊不该出现") + "。" + "这是很长的私聊原文，只允许要点跨窗口。".repeat(8)

            val conversation = assertNotNull(graph.conversation(first.id))
            assertNotNull(conversation.agent())!!.handle(privateLine, AgentListener {}, conversation.session.stopSignal)
            assertNotNull(conversation.sayInGroup(groupId, firstLine))

            // 模拟进程被杀后重启：丢掉所有会话对象，快照从盘上重新读。
            graph.refreshAfterRestore()
            configure(graph)
            val revived = assertNotNull(graph.conversation(first.id))
            val before = recorder.requests.size
            assertNotNull(revived.sayInGroup(groupId, unique("群里第二句")))

            val request = recorder.requests.drop(before).first()
            assertTrue(
                request.messages.any { it.text.contains(firstLine) },
                "重启后群上下文没有恢复：${request.messages.map { it.text }}",
            )
            assertTrue(
                request.messages.none { it.text.contains(privateLine) },
                "恢复群上下文时带进了私聊那一本：${request.messages.map { it.text }}",
            )
        } finally {
            graph.scope.cancel()
        }
    }

    /** 群聊正在说话时，私聊先上屏排队，不能和同一个角色的模型回合并发。 */
    @Test
    fun `a running group turn queues private input instead of rejecting it`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            graph.start()
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val groupMarker = unique("群聊阻塞")
            recorder.blockOn = groupMarker

            val group = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val room = assertNotNull(graph.groupRoom(group.id))
            assertTrue(room.send(groupMarker))
            withTimeout(10_000) { recorder.blocked.await() }

            val conversation = assertNotNull(graph.conversation(first.id))
            assertIs<AgentSession.Submit.Started>(conversation.session.submit("私聊插一句"))
            assertEquals(1, conversation.session.items.value.count {
                it is ChatItem.User && it.text == "私聊插一句"
            })

            recorder.release.complete(Unit)
            awaitIdle(room)
            withTimeout(10_000) {
                while (recorder.requests.none { request ->
                        request.messages.any { it.text.contains("私聊插一句") }
                    }
                ) {
                    delay(50)
                }
            }
            room.stop()
        } finally {
            graph.scope.cancel()
        }
    }

    /** 私聊/通话占着角色时，群聊也必须被拒绝，而不是偷偷并行跑模型。 */
    @Test
    fun `a running private turn rejects group replies`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val second = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "乙")))
            val privateMarker = unique("私聊阻塞")
            val groupMarker = unique("群聊被拒")
            recorder.blockOn = privateMarker

            val conversation = assertNotNull(graph.conversation(first.id))
            val privateTurn = async(Dispatchers.Default) {
                conversation.session.exclusive {
                    assertNotNull(conversation.agent())
                        .handle(privateMarker, AgentListener {}, conversation.session.stopSignal)
                }
            }
            withTimeout(10_000) { recorder.blocked.await() }

            val group = assertNotNull(graph.groupChats.create(listOf(first.id, second.id)))
            val room = assertNotNull(graph.groupRoom(group.id))
            assertTrue(room.send(groupMarker))
            awaitIdle(room)

            // 甲被私聊占着，不能替群聊跑模型；乙没有被占，可以正常接一句。
            val firstGroupRequests = recorder.requests.filter { systemOf(it).contains("你是甲") }
            assertTrue(
                firstGroupRequests.none { request -> request.messages.any { it.text.contains(groupMarker) } },
                "私聊忙碌时甲仍然替群聊调用了模型",
            )
            val replies = room.items.value.filterIsInstance<ChatItem.Assistant>()
            assertTrue(replies.none { it.from == first.id }, "甲在私聊忙碌时仍然回了群聊")
            assertTrue(replies.any { it.from == second.id }, "没被占用的乙应该能正常回复")

            recorder.release.complete(Unit)
            privateTurn.await()
            room.stop()
        } finally {
            graph.scope.cancel()
        }
    }

    /** 主动开口只写聊天行，也必须写进私聊上下文，下一轮模型看得见。 */
    @Test
    fun `proactive opening is visible in the next private turn`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val recorder = Recorder()
        val graph = AppGraph(app, factory(recorder), settingsOverride = settingsFor(app))
        try {
            configure(graph)
            val first = assertNotNull(graph.agentDirectory.create(PersonaSettings(nickname = "甲")))
            val conversation = assertNotNull(graph.conversation(first.id))
            val opening = unique("她主动说的")

            conversation.session.postAssistant(opening)
            assertNotNull(conversation.agent())
                .handle("在吗", AgentListener {}, conversation.session.stopSignal)

            val request = recorder.requests.last()
            assertTrue(
                request.messages.any { it.role == ChatRole.ASSISTANT && it.text == opening },
                "下一轮模型没看见主动开口：${request.messages.map { it.role to it.text }}",
            )
        } finally {
            graph.scope.cancel()
        }
    }
}
