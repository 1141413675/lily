package dev.lily.app.schedule

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 「日程与作息状态」的入口。
 *
 * - 按天惰性生成：当天第一次被需要时才找 [source] 要一份；已有（磁盘或内存）就复用。
 * - 失败如实标为未知：不返回默认日程，注入空串，查询返回 null。
 * - 生成与失败都写进角色自己的经历事件流（[EventChannel.MEMORY]）。
 *
 * 不排定时任务，也不决定角色要不要回消息——睡眠时的「被叫醒」只在这里产出一个信号。
 */
class DayPlanService(
    private val store: DayPlanStore,
    private val source: DayPlanSource,
    private val experience: ExperienceLog? = null,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    private val request: (LocalDate) -> DayPlanRequest,
) {
    private val mutex = Mutex()

    /** 当天已经定下来的那一份（成功或失败）；只在内存里做一次并发收口。 */
    @Volatile
    private var cached: DayPlan? = null

    /** 注入上下文的一小节；没生成出来就返回空串。 */
    suspend fun context(nowMillis: Long = clock()): String =
        DayPlanText.promptLine(planFor(nowMillis), nowMillis, zone())

    /** 给定时间返回当前时段、在做什么、是否醒着；日程不可用返回 null。 */
    suspend fun now(nowMillis: Long = clock()): ScheduleNow? =
        DayPlanText.now(planFor(nowMillis), nowMillis, zone())

    /** 睡眠时段收到用户消息的「被叫醒」信号；醒着或作息未知返回 null。 */
    suspend fun wakeSignal(nowMillis: Long = clock()): WakeSignal? =
        DayPlanText.wakeSignal(planFor(nowMillis), nowMillis, zone())

    /**
     * 取某一天的日程，没有就生成一次。
     *
     * 返回值永远非空：失败时是一份 [DayPlan.STATUS_FAILED] 的记录，
     * 调用方据此说「不知道」，不要当成有内容。
     */
    suspend fun planFor(nowMillis: Long = clock()): DayPlan {
        val date = localDate(nowMillis)
        cached?.takeIf { it.date == date.toString() }?.let { return it }
        mutex.lock()
        try {
            cached?.takeIf { it.date == date.toString() }?.let { return it }
            val stored = store.read(date)
            if (stored != null) {
                cached = stored
                return stored
            }
            val plan = generate(date, nowMillis)
            cached = plan
            return plan
        } finally {
            mutex.unlock()
        }
    }

    private suspend fun generate(date: LocalDate, nowMillis: Long): DayPlan {
        val generated = try {
            source.generate(request(date))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val plan = if (generated != null && generated.isUsable) {
            generated.copy(date = date.toString(), generatedAt = nowMillis)
        } else {
            DayPlan(
                date = date.toString(),
                generatedAt = nowMillis,
                status = DayPlan.STATUS_FAILED,
                error = "日程生成失败",
            )
        }
        store.write(plan)
        record(plan)
        return plan
    }

    /** 生成与失败都留一笔，方便事后核对「那天为什么不知道」。 */
    private fun record(plan: DayPlan) {
        val log = experience ?: return
        if (plan.isUsable) {
            val blocks = plan.blocks.joinToString("；") { "${it.part.label}：${it.doing}" }
            log.record(
                actor = EventActor.SELF,
                channel = EventChannel.MEMORY,
                action = EventAction.DAY_PLAN,
                target = plan.date,
                summary = "给自己排了 ${plan.date} 的作息与日程：${plan.wakeAt} 起床、${plan.sleepAt} 睡觉；$blocks",
                artifacts = listOf("schedule/${plan.date}.json"),
                meta = buildMap {
                    put("wakeAt", plan.wakeAt)
                    put("sleepAt", plan.sleepAt)
                },
            )
        } else {
            log.record(
                actor = EventActor.SELF,
                channel = EventChannel.MEMORY,
                action = EventAction.DAY_PLAN,
                target = plan.date,
                summary = "${plan.date} 的日程没有生成，按未知处理",
                outcome = EventOutcome.FAILED,
                reason = plan.error ?: "情形未知",
            )
        }
    }

    private fun localDate(millis: Long): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate()
}
