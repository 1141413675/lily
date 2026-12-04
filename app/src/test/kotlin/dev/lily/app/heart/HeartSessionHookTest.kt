package dev.lily.app.heart

import dev.lily.api.Agent
import dev.lily.api.AgentEvent
import dev.lily.api.AgentListener
import dev.lily.api.StopSignal
import dev.lily.app.RunIds
import dev.lily.app.session.AgentSession
import dev.lily.hands.MutableStopSignal
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class HeartSessionHookTest {

    private class FixedAgent(private val reply: String) : Agent {
        override suspend fun handle(userMessage: String, listener: AgentListener, stop: StopSignal) {
            listener.onEvent(AgentEvent.Reply("t", reply))
        }

        override suspend fun runPhoneTask(
            goal: String,
            skillName: String?,
            listener: AgentListener,
            stop: StopSignal,
        ): AgentEvent.PhoneTaskFinished = AgentEvent.PhoneTaskFinished("t", false, "", 0)

        override suspend fun forgetTurn(userMessage: String) = Unit
    }

    private class RecordingHeart : HeartConversationListener {
        val userMessages = mutableListOf<String>()
        val replies = mutableListOf<Pair<String, String>>()
        override fun onUserMessage(text: String) {
            userMessages += text
        }
        override fun onAssistantReply(userText: String, replyText: String) {
            replies += userText to replyText
        }
    }

    @Test
    fun aChatTurnFeedsBothUserImpulseAndReplyJudgement() = runTest {
        val heart = RecordingHeart()
        val session = AgentSession(
            scope = this,
            agent = { FixedAgent("在的") },
            runIds = RunIds(),
            stopSignal = MutableStopSignal(),
            trace = AgentListener {},
            heart = heart,
        )

        session.submit("你怎么啦")
        advanceUntilIdle()

        assertEquals(listOf("你怎么啦"), heart.userMessages)
        assertEquals(listOf("你怎么啦" to "在的"), heart.replies)
    }
}
