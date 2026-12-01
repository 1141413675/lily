package dev.lily.app.wellbeing

/**
 * 使用时长规则：把「进了前台多久」算成今天用了多久、这一轮连续多久，并决定要不要提醒。
 *
 * 规则本身不碰 Android，时钟从外面传进来——这样单测能直接推时间，不用真的等两小时。
 *
 * 三条线：
 * - 当天累计满两小时 → 过度依赖提醒，一天只提一次；
 * - 连续使用满两小时 → 连续使用提醒，一次会话只提一次；
 * - 未成年人模式到每日上限 → 提醒并锁住界面，关掉模式或改上限才解除。
 */
class WellbeingTracker(
    private val store: WellbeingStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val onReminder: (Reminder) -> Unit = {},
) {

    enum class Reminder {
        /** 当天累计太久。 */
        DEPENDENCE,

        /** 这一轮连续太久。 */
        CONTINUOUS,

        /** 未成年人模式今天的时间用完了。 */
        MINOR_LIMIT,
    }

    /** 界面要显示的一份快照。 */
    data class Snapshot(
        val settings: WellbeingStore.Settings,
        val totalMs: Long,
        val sessionMs: Long,
        val locked: Boolean,
        val remainingMs: Long,
    )

    private var foreground = false
    private var lastTickAt = now()

    @Synchronized
    fun onForeground() {
        store.enterForeground()
        foreground = true
        lastTickAt = now()
    }

    @Synchronized
    fun onBackground() {
        if (!foreground) return
        tick()
        store.leaveForeground()
        foreground = false
    }

    /**
     * 每分钟调一次：先把这分钟记进账，再看要不要提醒。
     *
     * 一次只发一条——未成年人上限优先，其次依赖提醒，最后连续使用；
     * 其余条件仍成立的话，下一分钟接着判断，不会丢。
     */
    @Synchronized
    fun tick(): Snapshot {
        val t = now()
        if (foreground) {
            val delta = (t - lastTickAt).coerceIn(0L, WellbeingStore.MAX_STEP_MS)
            lastTickAt = t
            if (delta > 0) store.recordForeground(delta)
        }
        val state = store.state.value
        val settings = state.settings
        val limit = limitMs(settings)
        val reminder = when {
            settings.minorMode && state.day.totalMs >= limit && !state.day.minorNotified ->
                Reminder.MINOR_LIMIT

            settings.dependenceReminder && state.day.totalMs >= DEPENDENCE_MS &&
                !state.day.dependenceNotified -> Reminder.DEPENDENCE

            settings.continuousReminder && state.sessionMs >= CONTINUOUS_MS &&
                !state.day.continuousNotified -> Reminder.CONTINUOUS

            else -> null
        }
        if (reminder != null) {
            when (reminder) {
                Reminder.MINOR_LIMIT -> store.markMinorNotified()
                Reminder.DEPENDENCE -> store.markDependenceNotified()
                Reminder.CONTINUOUS -> store.markContinuousNotified()
            }
            onReminder(reminder)
        }
        return snapshot()
    }

    /** 只读当前状态，不计时、不发提醒。 */
    fun snapshot(): Snapshot {
        val state = store.state.value
        val limit = limitMs(state.settings)
        val locked = state.settings.minorMode && state.day.totalMs >= limit
        return Snapshot(
            settings = state.settings,
            totalMs = state.day.totalMs,
            sessionMs = state.sessionMs,
            locked = locked,
            remainingMs = (limit - state.day.totalMs).coerceAtLeast(0),
        )
    }

    companion object {
        /** 当天累计两小时算「用得有点多」。 */
        const val DEPENDENCE_MS = 120 * 60_000L

        /** 连续两小时提醒站起来活动。 */
        const val CONTINUOUS_MS = 120 * 60_000L

        fun limitMs(settings: WellbeingStore.Settings): Long =
            settings.minorDailyLimitMinutes.coerceIn(1, 24 * 60) * 60_000L
    }
}
