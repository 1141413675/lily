package dev.lily.app.schedule

import dev.lily.app.experience.ExperienceLog
import dev.lily.app.life.LifeSettings
import dev.lily.app.persona.PersonaSettings
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 日程只按天生成一次；跨天重生成；失败也如实记为未知，不拿默认日程顶上。
 */
class DayPlanServiceTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 4)

    private fun at(hour: Int, minute: Int = 0, date: LocalDate = day): Long =
        LocalDateTime.of(date, LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private fun plan(date: LocalDate, wake: String = "07:20", sleep: String = "23:10"): DayPlan =
        DayPlan(
            date = date.toString(),
            wakeAt = wake,
            sleepAt = sleep,
            blocks = listOf(
                DayBlock(SchedulePart.DAWN, "在洗漱，煮了一杯咖啡"),
                DayBlock(SchedulePart.MORNING, "在整理这周的稿子"),
                DayBlock(SchedulePart.NOON, "在楼下吃午饭"),
                DayBlock(SchedulePart.AFTERNOON, "在改一段稿子"),
                DayBlock(SchedulePart.EVENING, "在收尾，顺手收拾屋子"),
                DayBlock(SchedulePart.NIGHT, "在灯下看书，准备睡了"),
            ),
            generatedAt = 0L,
        )

    private fun service(
        source: DayPlanSource,
        now: () -> Long,
        experience: ExperienceLog? = null,
    ): DayPlanService = DayPlanService(
        store = DayPlanStore(File(tmp.root, "schedule")),
        source = source,
        experience = experience,
        clock = now,
        zone = { zone },
        request = { date -> DayPlanRequest(date, "小安", PersonaSettings(nickname = "小安"), LifeSettings()) },
    )

    @Test
    fun `generates once per day and reuses the stored plan`() = runTest {
        var calls = 0
        val source = object : DayPlanSource {
            override suspend fun generate(request: DayPlanRequest): DayPlan? {
                calls++
                return plan(request.date)
            }
        }
        val log = ExperienceLog(dir = File(tmp.root, "events"), zone = zone, clock = { at(10) })
        val service = service(source, now = { at(10) }, experience = log)

        val first = service.context()
        val second = service.context()

        assertEquals(1, calls, "当天只应该生成一次")
        assertEquals(first, second)
        assertTrue(first.contains("上午"), first)
        assertTrue(first.contains("在整理这周的稿子"), first)
        assertTrue(first.contains("07:20"), first)
        assertTrue(File(tmp.root, "schedule/2026-12-04.json").isFile)
        assertEquals(listOf("day_plan"), log.eventsOn(day).map { it.action })
    }

    @Test
    fun `regenerates after the day changes`() = runTest {
        var calls = 0
        var now = at(10)
        val source = object : DayPlanSource {
            override suspend fun generate(request: DayPlanRequest): DayPlan? {
                calls++
                return plan(request.date)
            }
        }
        val service = service(source, now = { now })

        service.context()
        now = at(10, date = day.plusDays(1))
        service.context()

        assertEquals(2, calls)
        assertTrue(File(tmp.root, "schedule/2026-12-05.json").isFile)
    }

    @Test
    fun `sleep comes from her own wake and sleep times`() {
        val plan = plan(day)

        assertEquals(false, DayPlanText.now(plan, at(6, 30), zone)?.awake, "起床前应该在睡")
        assertEquals(true, DayPlanText.now(plan, at(10), zone)?.awake)
        assertEquals(false, DayPlanText.now(plan, at(23, 30), zone)?.awake, "睡觉后应该在睡")

        // 夜班作息：22:00 起、06:00 睡，睡眠区间是早上到晚上。
        val night = plan.copy(wakeAt = "22:00", sleepAt = "06:00")
        assertEquals(false, DayPlanText.now(night, at(10), zone)?.awake, "6 点睡下后应该在睡")
        assertEquals(true, DayPlanText.now(night, at(23), zone)?.awake)

        // 时间缺失时不猜，返回 null。
        val unknown = plan.copy(wakeAt = "", sleepAt = "")
        assertNull(DayPlanText.now(unknown, at(10), zone)?.awake)
    }

    @Test
    fun `wake signal only fires while she is asleep`() {
        val plan = plan(day)

        val signal = DayPlanText.wakeSignal(plan, at(6, 30), zone)
        assertNotNull(signal)
        assertTrue(signal.line.contains("被用户的消息叫醒"), signal.line)
        assertTrue(signal.line.contains("23:10"), signal.line)

        assertNull(DayPlanText.wakeSignal(plan, at(10), zone))
        assertNull(DayPlanText.wakeSignal(null, at(10), zone))
    }

    @Test
    fun `context is a short narration and silent when unknown`() {
        val awake = DayPlanText.promptLine(plan(day), at(10), zone)
        assertTrue(awake.contains("## 你今天的作息与安排"), awake)
        assertTrue(awake.contains("此刻（上午）：在整理这周的稿子"), awake)

        val asleep = DayPlanText.promptLine(plan(day), at(6), zone)
        assertTrue(asleep.contains("本来已经睡了"), asleep)

        assertEquals("", DayPlanText.promptLine(null, at(10), zone))
        assertEquals("", DayPlanText.promptLine(DayPlan(day.toString(), status = DayPlan.STATUS_FAILED), at(10), zone))
    }

    @Test
    fun `failed generation is recorded as unknown and not retried`() = runTest {
        var calls = 0
        val source = object : DayPlanSource {
            override suspend fun generate(request: DayPlanRequest): DayPlan? {
                calls++
                return null
            }
        }
        val log = ExperienceLog(dir = File(tmp.root, "events"), zone = zone, clock = { at(10) })
        val service = service(source, now = { at(10) }, experience = log)

        val first = service.planFor()
        assertFalse(first.isUsable, "失败时不能编造一份可用的日程")
        assertEquals(DayPlan.STATUS_FAILED, first.status)
        assertEquals("", service.context())
        assertNull(service.now())
        assertNull(service.wakeSignal())

        // 同一天再次需要时仍然复用失败记录，不再打模型。
        service.context()
        assertEquals(1, calls)

        val failed = log.eventsOn(day).single()
        assertEquals("failed", failed.outcome)
        assertTrue(failed.reason!!.isNotBlank())
    }

    @Test
    fun `parser rejects garbage and normalizes what it can read`() {
        assertNull(DayPlanParser.parse("模型今天没给出 JSON", day, 0L))
        assertNull(DayPlanParser.parse("""{"blocks":[]}""", day, 0L))

        val parsed = DayPlanParser.parse(
            """
            ```json
            {"wakeAt":"7:20","sleepAt":"23:10","blocks":[
              {"part":"清晨","doing":"在洗漱"},
              {"part":"上午","doing":"在写东西"},
              {"part":"夜晚","doing":"在看书"}
            ]}
            ```
            """.trimIndent(),
            day,
            0L,
        )
        assertNotNull(parsed)
        assertEquals("07:20", parsed.wakeAt)
        assertEquals(listOf(SchedulePart.DAWN, SchedulePart.MORNING, SchedulePart.NIGHT), parsed.blocks.map { it.part })
    }
}
