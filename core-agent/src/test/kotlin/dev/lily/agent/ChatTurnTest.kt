package dev.lily.agent

import dev.lily.api.AgentEvent
import dev.lily.api.ChatRole
import dev.lily.api.Note
import dev.lily.api.Observation
import dev.lily.api.ToolCall
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChatTurnTest {
    @Test
    fun replyWithSkillIndexMemoryHitsAndHistory() = runTest {
        val h = Harness(skills = FakeSkills(skill("taxi-home", "打车回家")))
        h.memory.write(Note(title = "家", permalink = "places/家", observations = listOf(Observation("address", "北京市海淀区某某路 1 号"))))
        h.chat.reply("你好，我是Lily。").reply("你家在海淀。")

        h.agent.handle("你好，某某路是我家吗", h.events, h.stop)
        assertEquals(listOf("你好，我是Lily。"), h.events.of<AgentEvent.Reply>().map { it.text })
        val first = h.chat.requests[0]
        val system = first.messages[0].text
        assertTrue(system.startsWith("你是Lily"))
        assertTrue("[[sing:情绪]]" in system)
        assertTrue("- taxi-home: 打车回家" in system)
        assertTrue("places/家" in system && "某某路" in system)
        assertEquals(builtInToolNames(), first.tools.map { it.name })

        h.agent.handle("再说一遍", h.events, h.stop)
        val second = h.chat.requests[1].messages
        assertEquals(listOf(ChatRole.SYSTEM, ChatRole.USER, ChatRole.ASSISTANT, ChatRole.USER), second.map { it.role })
        assertEquals("你好，某某路是我家吗", second[1].text)
    }

    @Test
    fun timeContextIsInjectedEveryTurn() = runTest {
        val lateNight = java.time.ZonedDateTime.of(2026, 11, 22, 2, 0, 0, 0, java.time.ZoneId.systemDefault())
            .toInstant().toEpochMilli()
        val h = Harness(clock = { lateNight }, lastInteraction = { lateNight - 2 * 3_600_000L })
        h.chat.reply("嗯").reply("在的")
        h.agent.handle("在吗", h.events, h.stop)
        h.agent.handle("睡了吗", h.events, h.stop)
        val system = h.chat.requests[0].messages[0].text
        assertTrue("深夜" in system)
        assertTrue("上次对话 2 小时前" in system)
        assertTrue("问候错时段" in system && "不假定用户所在时区" in system)
        // 第二轮仍要带时间，不只在首轮注入。
        assertTrue("深夜" in h.chat.requests[1].messages[0].text)
        // 请求里的本轮 user 内容带时空坐标；它只属于请求，不该进历史。
        assertTrue("[此刻 " in h.chat.requests[1].messages.last().text)
    }

    @Test
    fun historyIsBounded() = runTest {
        val h = Harness()
        h.chat.fallback = { dev.lily.api.ChatResponse("嗯") }
        repeat(15) { h.agent.handle("消息 $it", h.events, h.stop) }
        val last = h.chat.requests.last().messages
        assertEquals(1 + LilyAgent.HISTORY_LIMIT + 1, last.size)
        assertEquals(ChatRole.USER, last[1].role)
    }

    @Test
    fun trimmedHistoryIsSummarizedIntoTheSystemPrompt() = runTest {
        val h = Harness()
        h.chat.fallback = { dev.lily.api.ChatResponse("嗯") }
        repeat(15) { h.agent.handle("消息 $it", h.events, h.stop) }
        val system = h.chat.requests.last().messages[0].text
        assertTrue("## 更早的对话（摘要）" in system)
        // 最早的一轮已滑出原始窗口，但仍以摘要形式留在提示里。
        assertTrue("用户：消息 0" in system)
        assertTrue(system.indexOf("## 更早的对话（摘要）") < system.indexOf("## 可能相关的记忆").let { if (it < 0) Int.MAX_VALUE else it })
    }

    @Test
    fun stablePrefixStaysIdenticalBetweenTurns() = runTest {
        val h = Harness()
        h.chat.reply("嗯").reply("好")
        h.agent.handle("在吗", h.events, h.stop)
        h.agent.handle("再说", h.events, h.stop)
        fun stable(text: String) = text.substringBefore(Prompts.NOW_HEADER)
        assertEquals(stable(h.chat.requests[0].messages[0].text), stable(h.chat.requests[1].messages[0].text))
        // 时间与记忆都在稳定段之后，切换一轮不会改动前缀。
        assertTrue(Prompts.NOW_HEADER in h.chat.requests[1].messages[0].text)
    }

    @Test
    fun memoryWriteTool() = runTest {
        val h = Harness()
        h.chat.tools(
            ToolCall(
                "c1", AgentTools.MEMORY_WRITE,
                """{"title": "家", "permalink": "places/家", "type": "place", "observations": [{"category": "address", "content": "北京市海淀区某某路 1 号", "tags": ["常用"], "context": "用户告知"}], "relations": [{"type": "lives_in", "target": "北京"}]}""",
            ),
        ).reply("记住了。")

        h.agent.handle("我家在北京市海淀区某某路 1 号", h.events, h.stop)

        val note = assertNotNull(h.memory.notes["places/家"])
        assertEquals("place", note.type)
        assertEquals(listOf(Observation("address", "北京市海淀区某某路 1 号", listOf("常用"), "用户告知")), note.observations)
        assertTrue("- [address] 北京市海淀区某某路 1 号 #常用 (用户告知)" in note.body)
        assertTrue("- lives_in [[北京]]" in note.body)
        assertEquals(listOf("places/家"), h.events.of<AgentEvent.MemoryUpdated>().map { it.permalink })
        assertEquals("记住了。", h.events.of<AgentEvent.Reply>().single().text)

        val toolMsg = h.chat.requests[1].messages.last()
        assertEquals(ChatRole.TOOL, toolMsg.role)
        assertEquals("c1", toolMsg.toolCallId)
        assertTrue("\"ok\":true" in toolMsg.text)
        assertTrue(h.chat.requests[1].messages.any { it.role == ChatRole.ASSISTANT && it.toolCalls.isNotEmpty() })

        // Writing the same observation again does not duplicate it.
        h.chat.tools(ToolCall("c2", AgentTools.MEMORY_WRITE, """{"title": "家", "observations": [{"category": "address", "content": "北京市海淀区某某路 1 号"}, {"category": "note", "content": "小区东门"}]}""")).reply("好")
        h.agent.handle("家在东门", h.events, h.stop)
        assertEquals(2, h.memory.notes["places/家"]!!.observations.size)
    }

    @Test
    fun badToolArgumentsGoBackToTheModel() = runTest {
        val h = Harness()
        h.chat.tools(
            ToolCall("c1", AgentTools.MEMORY_WRITE, "{not json"),
            ToolCall("c2", AgentTools.MEMORY_READ, "{}"),
            ToolCall("c3", "no_such_tool", "{}"),
        // 带角色语气，别让拒答兜底把它当成客服式拒答替换掉。
        ).reply("抱歉呀，出错了。")

        h.agent.handle("记一下", h.events, h.stop)

        val tools = h.chat.requests[1].messages.filter { it.role == ChatRole.TOOL }
        assertEquals(3, tools.size)
        assertTrue(tools.all { "\"error\"" in it.text })
        assertTrue("identifier" in tools[1].text)
        assertEquals("抱歉呀，出错了。", h.events.of<AgentEvent.Reply>().single().text)
    }

    @Test
    fun searchReadForgetAndListSkills() = runTest {
        val h = Harness(skills = FakeSkills(skill("taxi-home", "打车回家")))
        h.memory.write(Note(title = "家", permalink = "places/家", observations = listOf(Observation("address", "海淀区"))))
        h.chat.tools(
            ToolCall("a", AgentTools.MEMORY_SEARCH, """{"query": "海淀区"}"""),
            ToolCall("b", AgentTools.MEMORY_READ, """{"identifier": "家"}"""),
            ToolCall("c", AgentTools.LIST_SKILLS, ""),
        ).tools(ToolCall("d", AgentTools.MEMORY_FORGET, """{"identifier": "places/家"}""")).reply("忘掉了")

        h.agent.handle("忘掉我家", h.events, h.stop)
        val r1 = h.chat.requests[1].messages.filter { it.role == ChatRole.TOOL }.map { it.text }
        assertTrue("places/家" in r1[0])
        assertTrue("\"found\":true" in r1[1] && "- [address] 海淀区" in r1[1])
        assertTrue("taxi-home" in r1[2])
        assertTrue("\"deleted\":true" in h.chat.requests[2].messages.last().text)
        assertTrue(h.memory.notes.isEmpty())
        assertEquals(listOf("places/家"), h.events.of<AgentEvent.MemoryUpdated>().map { it.permalink })
    }

    @Test
    fun toolRoundsAreBounded() = runTest {
        val h = Harness()
        h.chat.fallback = { dev.lily.api.ChatResponse("", listOf(ToolCall("x", AgentTools.LIST_SKILLS, "{}"))) }
        h.agent.handle("循环", h.events, h.stop)
        assertEquals(LilyAgent.MAX_TOOL_ROUNDS + 1, h.chat.requests.size)
        assertTrue(h.chat.requests.last().tools.isEmpty())
        assertEquals(Prompts.TOOL_ROUNDS_EXCEEDED, h.events.of<AgentEvent.Reply>().single().text)
    }

    @Test
    fun llmFailureBecomesFriendlyFailed() = runTest {
        val h = Harness()
        h.chat.fail()
        h.agent.handle("你好", h.events, h.stop)
        val failed = h.events.of<AgentEvent.Failed>().single()
        assertTrue(failed.message.startsWith(Prompts.LLM_FAILED))
        assertTrue(h.events.of<AgentEvent.Reply>().isEmpty())
    }

    @Test
    fun textBeforeAToolCallIsNotAFinalReply() = runTest {
        val h = Harness()
        h.chat.respond { dev.lily.api.ChatResponse("我先看一眼。", listOf(ToolCall("c1", AgentTools.LIST_SKILLS, "{}"))) }
            .reply("看完了。")

        h.agent.handle("你会做什么", h.events, h.stop)

        val replies = h.events.of<AgentEvent.Reply>()
        assertEquals(listOf(false, true), replies.map { it.final })
        assertEquals("看完了。", replies.single { it.final }.text)
        // 过程文字不进对话历史，下一轮只该看见正式回复。
        h.chat.reply("嗯")
        h.agent.handle("再说", h.events, h.stop)
        val history = h.chat.requests.last().messages
        assertTrue(history.none { it.text == "我先看一眼。" })
        assertTrue(history.any { it.text == "看完了。" })
    }

    @Test
    fun normallyEmptyReplyIsRecordedButNotAFailure() = runTest {
        val h = Harness()
        h.chat.reply("")

        h.agent.handle("在吗", h.events, h.stop)

        assertEquals(listOf(Prompts.EMPTY_REPLY), h.events.of<AgentEvent.Notice>().map { it.text })
        assertTrue(h.events.of<AgentEvent.Reply>().isEmpty())
        assertTrue(h.events.of<AgentEvent.Failed>().isEmpty())
        // 用户那句仍进历史，下一轮能接得上。
        h.chat.reply("嗯")
        h.agent.handle("再说", h.events, h.stop)
        assertTrue(h.chat.requests.last().messages.any { it.role == ChatRole.USER && it.text == "在吗" })
    }

    @Test
    fun brokenStreamWithNoContentBecomesRetryableFailure() = runTest {
        val h = Harness()
        h.chat.brokenStream()

        h.agent.handle("在吗", h.events, h.stop)

        val failed = h.events.of<AgentEvent.Failed>().single()
        assertEquals(Prompts.EMPTY_REPLY_FAILED, failed.message)
        assertTrue(h.events.of<AgentEvent.Reply>().isEmpty())
        assertTrue(h.events.of<AgentEvent.Notice>().isEmpty())
    }

    @Test
    fun sharedHistorySurvivesAgentRebuildWithoutDuplication() = runTest {
        val shared = ChatMemory()
        val first = Harness(history = shared)
        first.chat.reply("第一句回复。")
        first.agent.handle("第一句", first.events, first.stop)

        // 改设置后重建 Agent：新实例拿同一个 ChatMemory，应该接得上且只出现一次。
        val second = Harness(history = shared)
        second.chat.reply("第二句回复。")
        second.agent.handle("第二句", second.events, second.stop)

        val messages = second.chat.requests.single().messages
        assertEquals(1, messages.count { it.text == "第一句" }, "重建后旧用户消息应只出现一次")
        assertEquals(1, messages.count { it.text == "第一句回复。" }, "重建后旧回复应只出现一次")
        assertTrue(messages.last().text.endsWith("第二句"))
    }

    @Test
    fun aBrokenStreamStillRemembersTheUserLine() = runTest {
        val h = Harness()
        h.chat.brokenStream()

        h.agent.handle("在吗", h.events, h.stop)
        assertEquals(1, h.events.of<AgentEvent.Failed>().size)

        // 用户不点重试、直接接着聊：上一句仍在上下文里，模型不会像没看见一样跳过。
        h.chat.reply("嗯")
        h.agent.handle("再说", h.events, h.stop)
        assertTrue(h.chat.requests.last().messages.any { it.role == ChatRole.USER && it.text == "在吗" })
    }

    /** 主动开口不在模型回合里发生：也要写进上下文，下一轮她得看见自己刚说了什么。 */
    @Test
    fun openingRecordedOutsideATurnIsVisibleNextTurn() = runTest {
        val h = Harness()
        h.history.noteAssistant("我先说一句。")
        h.chat.reply("嗯，我在。")

        h.agent.handle("在吗", h.events, h.stop)

        val messages = h.chat.requests.single().messages
        assertTrue(
            messages.any { it.role == ChatRole.ASSISTANT && it.text == "我先说一句。" },
            "下一轮模型没看见主动开口：${messages.map { it.role to it.text }}",
        )
    }

    @Test
    fun retryDoesNotScheduleTheSameReminderTwice() = runTest {
        val h = Harness()
        val call = ToolCall("c1", AgentTools.REMINDER_SET, """{"text":"喝水","at":"2099-11-03T18:30"}""")
        h.chat.tools(call).reply("好")
        h.agent.handle("提醒我喝水", h.events, h.stop)
        assertEquals(1, h.reminders.scheduled.size)

        h.agent.forgetTurn("提醒我喝水")
        h.chat.tools(ToolCall("c2", AgentTools.REMINDER_SET, """{"text":"喝水","at":"2099-11-03T18:30"}""")).reply("好")
        h.agent.handleRetry("提醒我喝水", h.events, h.stop)
        assertEquals(1, h.reminders.scheduled.size)
    }

    @Test
    fun retryDoesNotRegisterTheSameFollowUpTwice() = runTest {
        var registered = 0
        val h = Harness(noteFollowUp = {
            registered += 1
            "记下了。"
        })
        val args = """{"topic":"搬家","quote":"下周搬家","at":"2099-12-01T09:00"}"""
        h.chat.tools(ToolCall("c1", AgentTools.NOTE_FOLLOWUP, args)).reply("好")
        h.agent.handle("记着问我搬家", h.events, h.stop)
        assertEquals(1, registered)

        h.agent.forgetTurn("记着问我搬家")
        h.chat.tools(ToolCall("c2", AgentTools.NOTE_FOLLOWUP, args)).reply("好")
        h.agent.handleRetry("记着问我搬家", h.events, h.stop)
        assertEquals(1, registered)
    }

    @Test
    fun retryDoesNotLikeOrCommentTwice() = runTest {
        var likes = 0
        var comments = 0
        val h = Harness(
            feedRead = { "动态" },
            feedLike = { likes += 1; "已经赞了这条动态。" },
            feedComment = { _, _ -> comments += 1; "评论已经发出去了。" },
            feedReply = { _, _, _ -> "回复已经发出去了。" },
        )
        h.chat.tools(
            ToolCall("c1", AgentTools.FEED_LIKE, """{"post_id":"p1"}"""),
            ToolCall("c2", AgentTools.FEED_COMMENT, """{"post_id":"p1","text":"好看"}"""),
        ).reply("好")
        h.agent.handle("看看动态", h.events, h.stop)
        assertEquals(1, likes)
        assertEquals(1, comments)

        h.agent.forgetTurn("看看动态")
        h.chat.tools(
            ToolCall("c3", AgentTools.FEED_LIKE, """{"post_id":"p1"}"""),
            ToolCall("c4", AgentTools.FEED_COMMENT, """{"post_id":"p1","text":"真好看"}"""),
        ).reply("好")
        h.agent.handleRetry("看看动态", h.events, h.stop)
        assertEquals(1, likes)
        assertEquals(1, comments)
    }

    @Test
    fun retryDoesNotWriteTheSameMemoryNoteTwice() = runTest {
        val h = Harness()
        val args = """{"title":"家","observations":[{"category":"地址","content":"北京"}]}"""
        h.chat.tools(ToolCall("c1", AgentTools.MEMORY_WRITE, args)).reply("记住了")
        h.agent.handle("记一下我家", h.events, h.stop)
        assertEquals(1, h.events.of<AgentEvent.MemoryUpdated>().size)

        h.agent.forgetTurn("记一下我家")
        h.chat.tools(ToolCall("c2", AgentTools.MEMORY_WRITE, args)).reply("记住了")
        h.agent.handleRetry("记一下我家", h.events, h.stop)
        // 第二次直接复用上次结果，不再重复更新、也不再多出一条 MemoryUpdated。
        assertEquals(1, h.events.of<AgentEvent.MemoryUpdated>().size)
    }

    @Test
    fun retryDoesNotRepeatAlreadyDoneSideEffects() = runTest {
        var sends = 0
        val h = Harness(sendImage = { _, _ ->
            sends += 1
            "已经发出去了。"
        })
        h.chat.tools(ToolCall("c1", AgentTools.SEND_IMAGE, """{"description":"自拍"}""")).reply("发好了。")
        h.agent.handle("发张自拍", h.events, h.stop)
        assertEquals(1, sends)

        // 重新生成：同一句话再来一次，发图不应再执行。
        h.agent.forgetTurn("发张自拍")
        h.chat.tools(ToolCall("c2", AgentTools.SEND_IMAGE, """{"description":"自拍"}""")).reply("发好了。")
        h.agent.handleRetry("发张自拍", h.events, h.stop)

        assertEquals(1, sends)
        val toolResult = h.chat.requests[1].messages.last { it.role == ChatRole.TOOL }
        assertEquals("已经发出去了。", toolResult.text)
    }
}
