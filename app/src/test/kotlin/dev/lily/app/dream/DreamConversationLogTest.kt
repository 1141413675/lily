package dev.lily.app.dream

import dev.lily.app.MessageSource
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DreamConversationLogTest {
    @get:Rule
    val files = TemporaryFolder()

    @Test fun `recent conversation reads both formats and recall only removes the intended record`() {
        val store = DreamStore(files.root)
        val now = System.currentTimeMillis()
        val file = File(files.root, "${DreamStore.LOGS}/${store.today()}.jsonl")
        check(file.parentFile?.mkdirs() == true)
        file.writeText(
            """
            {
                "t": ${now - 1000},
                "r": "user",
                "x": "旧内容\n第二行"
            }
            {
                "t": ${now - 500},
                "r": "assistant",
                "x": "另一条旧内容"
            }
            {
                "t": $now
            """.trimIndent() + "\n",
        )
        store.record("assistant", "这是一条新记录")
        val recent = store.recentConversation()
        assertTrue("旧内容\n第二行" in recent)
        assertTrue("另一条旧内容" in recent)
        assertTrue("这是一条新记录" in recent)
        assertTrue(file.readLines().last().startsWith("{\"t\""))

        store.forget("user", "旧内容\n第二行")
        val afterRecall = store.recentConversation()
        assertFalse("第二行" in afterRecall)
        assertTrue("另一条旧内容" in afterRecall)
        assertTrue("这是一条新记录" in afterRecall)
        assertTrue("\"t\": $now" in file.readText())
    }

    @Test fun `a user line is found by the words the user actually said`() {
        var now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        val id = store.record("user", "下周搬家，记得问我进度")
        now += 1_000
        store.record("assistant", "好呀，搬完拍张照")
        now += 1_000
        store.record("user", "今天天气不错")

        val found = store.findUserLine("下周搬家", now)
        assertNotNull(found)
        assertEquals(id, found.id)
        assertEquals("下周搬家，记得问我进度", found.text)

        // 用户没说过的话找不到——不能把一句没说过的话当成原话。
        assertNull(store.findUserLine("我下周要结婚", now))
    }

    @Test fun `the latest user line anchors a note taken mid conversation`() {
        var now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        store.record("user", "第一句")
        now += 1_000
        val second = store.record("user", "第二句")

        val latest = store.latestUserLine(now)
        assertNotNull(latest)
        assertEquals(second, latest.id)
    }

    @Test fun `the conversation around a line can be read back`() {
        var now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        repeat(5) { index ->
            store.record("user", "很久以前的一句$index")
            now += 1_000
        }
        val middle = store.record("user", "下周搬家")
        now += 1_000
        store.record("assistant", "搬完拍张照")
        now += 1_000
        store.record("user", "今天天气不错")

        val context = store.contextText(middle!!)
        assertTrue("下周搬家" in context)
        assertTrue("搬完拍张照" in context)
        // 只取前后几句，不会把整段聊天都塞进去。
        assertFalse("很久以前的一句0" in context)
    }


    @Test fun `every line gets a stable id and keeps its source`() {
        var now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        val replyId = assertNotNull(store.record("user", "你今天忙吗"))
        val proactiveId = assertNotNull(store.record("assistant", "刚醒，在阳台上", MessageSource.PROACTIVE))
        now += 1000
        val followUpId = assertNotNull(store.record("assistant", "上次那件事怎么样了", MessageSource.FOLLOW_UP))

        val reply = assertNotNull(store.findLine(replyId))
        assertEquals("你今天忙吗", reply.text)
        assertEquals("user", reply.role)
        assertNull(reply.source)

        val proactive = assertNotNull(store.findLine(proactiveId))
        assertEquals(MessageSource.PROACTIVE, proactive.source)

        val followUp = assertNotNull(store.findLine(followUpId))
        assertEquals(MessageSource.FOLLOW_UP, followUp.source)

        // id 里带着日期，钩子登记簿可以只凭它回到那天的日志里。
        assertTrue(proactiveId.startsWith("${store.today()}#"))
        assertTrue(proactiveId != followUpId)
    }

    @Test fun `ids survive removing another line`() {
        var now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        val first = assertNotNull(store.record("user", "第一句"))
        now += 1000
        val second = assertNotNull(store.record("assistant", "第二句"))
        now += 1000
        val third = assertNotNull(store.record("user", "第三句"))

        store.forget("user", "第一句")

        // 别的行被删掉，剩下的 id 不跟着漂移——不然钩子登记簿指着的东西就找不到了。
        assertNull(store.findLine(first))
        assertEquals("第二句", store.findLine(second)?.text)
        assertEquals("第三句", store.findLine(third)?.text)
    }

    @Test fun `context around an id reads the neighbouring lines`() {
        var now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        store.record("user", "开头")
        now += 1000
        val middle = assertNotNull(store.record("assistant", "中间那句"))
        now += 1000
        store.record("user", "结尾")

        val around = store.contextAround(middle, before = 1, after = 1)
        assertEquals(listOf("开头", "中间那句", "结尾"), around.map { it.text })
    }

    @Test fun `the same line twice in one millisecond still gets two ids`() {
        val now = 1_700_000_000_000L
        val store = DreamStore(files.root, clock = { now })
        val first = assertNotNull(store.record("assistant", "同一句"))
        val second = assertNotNull(store.record("assistant", "同一句"))
        assertTrue(first != second)
        assertEquals("同一句", store.findLine(second)?.text)
    }

    @Test fun `logs survive thirty days but not older`() {
        val store = DreamStore(files.root)
        val dir = File(files.root, DreamStore.LOGS).apply { mkdirs() }
        val today = java.time.LocalDate.now()
        val keep = File(dir, "${today.minusDays(10)}.jsonl").apply { writeText("{}\n") }
        val drop = File(dir, "${today.minusDays(40)}.jsonl").apply { writeText("{}\n") }

        store.cleanup()

        assertTrue(keep.exists(), "十天前的对话还要留着，钩子才指得到")
        assertFalse(drop.exists())
    }
}
