package dev.lily.app.voice

import dev.lily.app.session.ChatItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs

@OptIn(ExperimentalCoroutinesApi::class)
class CallReplyWaiterTest {

    @Test
    fun `empty voice placeholder waits until the audio file is ready`() = runTest {
        val voice = ChatItem.AssistantVoice(2, "", 0, spokenText = "我在")
        val items = MutableStateFlow<List<ChatItem>>(listOf(ChatItem.User(1, "喂"), voice))
        val busy = MutableStateFlow(false)

        val waiting = async { CallReplyWaiter.await(items, busy, before = 1) }
        runCurrent()
        assertFalse(waiting.isCompleted, "空路径不能直接交给播放器")

        items.value = listOf(ChatItem.User(1, "喂"), voice.copy(file = "/tmp/reply.wav", durationMs = 800))
        val reply = waiting.await()

        val ready = assertIs<CallReply.Voice>(reply)
        assertEquals("/tmp/reply.wav", ready.file)
        assertEquals("我在", ready.spokenText)
    }

    @Test
    fun `voice synthesis failure replacing the row with text ends the wait`() = runTest {
        val voice = ChatItem.AssistantVoice(2, "", 0, spokenText = "我在")
        val items = MutableStateFlow<List<ChatItem>>(listOf(voice))
        val busy = MutableStateFlow(false)

        val waiting = async { CallReplyWaiter.await(items, busy, before = 0) }
        runCurrent()
        assertFalse(waiting.isCompleted)

        items.value = listOf(ChatItem.Assistant(2, "我在，刚刚嗓子不舒服。"))
        val reply = assertIs<CallReply.Text>(waiting.await())
        assertEquals("我在，刚刚嗓子不舒服。", reply.text)
    }

    @Test
    fun `voice timeout reads the spoken text instead of staying silent`() = runTest {
        val items = MutableStateFlow<List<ChatItem>>(
            listOf(ChatItem.AssistantVoice(1, "", 0, spokenText = "这句先直接念")),
        )

        val reply = CallReplyWaiter.await(
            items = items,
            busy = MutableStateFlow(false),
            before = 0,
            voiceReadyTimeoutMs = 50,
        )

        assertEquals(CallReply.Text("这句先直接念"), reply)
    }
}
