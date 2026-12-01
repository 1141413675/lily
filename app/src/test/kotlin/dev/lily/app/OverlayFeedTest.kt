package dev.lily.app

import dev.lily.api.Action
import dev.lily.api.ActionResult
import dev.lily.api.AgentEvent
import dev.lily.api.Decision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 悬浮窗里的步骤行：说人话，成没成写清楚，不把坐标和英文状态丢给用户看。 */
class OverlayFeedTest {

    @Test
    fun executedStepsReadLikeSentences() {
        assertEquals(
            "开始：找一首歌",
            OverlayFeed.line(AgentEvent.PhoneTaskStarted("t", "找一首歌", null)),
        )
        assertEquals(
            "点击 搜索",
            OverlayFeed.line(AgentEvent.StepExecuted("t", 0, Action.Tap(nodeId = 3, target = "搜索"), ActionResult(true))),
        )
        assertEquals(
            "输入「七里香」（输入框没找到）",
            OverlayFeed.line(
                AgentEvent.StepExecuted("t", 1, Action.TypeText("七里香"), ActionResult(false, "输入框没找到")),
            ),
        )
    }

    @Test
    fun blockedStepsSayItWasNotDone() {
        assertEquals(
            "点击 发送：没做",
            OverlayFeed.line(
                AgentEvent.StepBlocked("t", 2, Action.Tap(target = "发送"), Decision.Deny("需要你自己确认")),
            ),
        )
    }

    @Test
    fun chatOnlyEventsStayOutOfThePill() {
        assertNull(OverlayFeed.line(AgentEvent.Reply("t", "好呀")))
        assertNull(OverlayFeed.line(AgentEvent.Notice("t", "这句被模型拦了")))
    }
}
