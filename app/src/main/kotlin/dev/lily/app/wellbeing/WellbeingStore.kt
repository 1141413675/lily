package dev.lily.app.wellbeing

import dev.lily.app.storage.AtomicFile
import dev.lily.app.storage.Persistence
import dev.lily.app.usage.UsageStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * 陪伴时长的本地账本：今天用了多久、这一轮连续用了多久、提醒发过没有。
 *
 * 只存在本机（`<files>/wellbeing.json`），不上传、不参与任何模型调用。
 * 和 [UsageStore] 分开记：那个算 token 花费，这个算「人在这里待了多久」。
 *
 * 写盘先写 `.tmp` 再改名，进程写到一半被杀也不会留下半截 JSON。
 */
class WellbeingStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {

    /** 提醒开关与未成年人模式。默认全开，但未成年人模式要用户主动打开。 */
    data class Settings(
        val dependenceReminder: Boolean = true,
        val continuousReminder: Boolean = true,
        val minorMode: Boolean = false,
        val minorDailyLimitMinutes: Int = DEFAULT_MINOR_LIMIT_MINUTES,
    )

    /** 一天的累计与「今天已经提醒过」的标记；跨天自动清空。 */
    data class Day(
        val date: String = "",
        val totalMs: Long = 0,
        val dependenceNotified: Boolean = false,
        val continuousNotified: Boolean = false,
        val minorNotified: Boolean = false,
    )

    /**
     * 当前状态。
     *
     * [sessionStartedAt] 为 0 表示没有进行中的连续使用；[lastSeenAt] 是最后一次
     * 记到的时间，用来判断「离开一会儿」还是「真的断开了」。
     */
    data class State(
        val settings: Settings = Settings(),
        val day: Day = Day(),
        val sessionStartedAt: Long = 0,
        val sessionMs: Long = 0,
        val lastSeenAt: Long = 0,
    )

    private val _state = MutableStateFlow(read())
    val state: StateFlow<State> = _state.asStateFlow()
    private val issueKey = "wellbeing:${file.absolutePath}"

    /** 导入 / 恢复后重新读账本；计时器之后照常在这一份状态上累加。 */
    @Synchronized
    fun reload() {
        _state.value = read()
    }

    @Synchronized
    fun setSettings(settings: Settings) {
        val current = _state.value
        // 改了上限或重新打开未成年人模式，之前的「已提醒」就不算数了，
        // 否则今天会一直锁着却不给任何提示。
        val minorChanged = settings.minorMode != current.settings.minorMode ||
            settings.minorDailyLimitMinutes != current.settings.minorDailyLimitMinutes
        _state.value = rollover(current, now()).copy(
            settings = settings,
            day = if (minorChanged) current.day.copy(minorNotified = false) else current.day,
        )
        persist()
    }

    /**
     * 进入前台。离开时间不超过 [SESSION_GRACE_MS] 就接着算同一次连续使用：
     * 去倒杯水、看一眼消息，不该把「连续两小时」重新计时。
     */
    @Synchronized
    fun enterForeground() {
        val t = now()
        val current = rollover(_state.value, t)
        val resuming = current.sessionStartedAt > 0 && t - current.lastSeenAt <= SESSION_GRACE_MS
        _state.value = current.copy(
            sessionStartedAt = if (resuming) current.sessionStartedAt else t,
            sessionMs = if (resuming) current.sessionMs else 0,
            day = if (resuming) current.day else current.day.copy(continuousNotified = false),
            lastSeenAt = t,
        )
        persist()
    }

    /** 离开前台；时长由 tick 逐段记过，这里只更新「最后看到的时间」。 */
    @Synchronized
    fun leaveForeground() {
        val t = now()
        _state.value = rollover(_state.value, t).copy(lastSeenAt = t)
        persist()
    }

    /** 记一段前台时长。单次最多算 [MAX_STEP_MS]，防止时钟跳变把一天灌满。 */
    @Synchronized
    fun recordForeground(deltaMs: Long) {
        if (deltaMs <= 0) return
        val t = now()
        val delta = deltaMs.coerceAtMost(MAX_STEP_MS)
        // 日切按这一分钟的**起点**算：23:59→00:00 记在昨天，新的一天从 00:00 之后才开始。
        // 若按终点算，跨零点的那一分钟会凭空记到新的一天，两边对不上。
        val current = rollover(_state.value, t - delta)
        _state.value = current.copy(
            day = current.day.copy(totalMs = current.day.totalMs + delta),
            sessionMs = if (current.sessionStartedAt > 0) current.sessionMs + delta else current.sessionMs,
            lastSeenAt = t,
        )
        persist()
    }

    @Synchronized
    fun markDependenceNotified() = mutateDay { it.copy(dependenceNotified = true) }

    @Synchronized
    fun markContinuousNotified() = mutateDay { it.copy(continuousNotified = true) }

    @Synchronized
    fun markMinorNotified() = mutateDay { it.copy(minorNotified = true) }

    /** 清空今天的累计（彻底删除数据后用）。 */
    @Synchronized
    fun resetToday() {
        val t = now()
        _state.value = _state.value.copy(
            day = Day(date = UsageStore.dateOf(t)),
            sessionStartedAt = 0,
            sessionMs = 0,
            lastSeenAt = t,
        )
        persist()
    }

    private fun mutateDay(transform: (Day) -> Day) {
        val t = now()
        val current = rollover(_state.value, t)
        _state.value = current.copy(day = transform(current.day))
        persist()
    }

    /** 跨天就把当天计数清掉；连续会话不因过零点而断。 */
    private fun rollover(state: State, t: Long): State {
        val key = UsageStore.dateOf(t)
        if (state.day.date == key) return state
        return state.copy(day = Day(date = key))
    }

    private fun read(): State {
        val fallback = State(day = Day(date = UsageStore.dateOf(now())))
        if (!file.isFile) return fallback
        return runCatching {
            val root = JSONObject(file.readText())
            val s = root.optJSONObject("settings")
            val d = root.optJSONObject("day")
            val session = root.optJSONObject("session")
            val state = State(
                settings = Settings(
                    dependenceReminder = s?.optBoolean("dependence", true) ?: true,
                    continuousReminder = s?.optBoolean("continuous", true) ?: true,
                    minorMode = s?.optBoolean("minor", false) ?: false,
                    minorDailyLimitMinutes = s?.optInt("minorLimit", DEFAULT_MINOR_LIMIT_MINUTES)
                        ?: DEFAULT_MINOR_LIMIT_MINUTES,
                ),
                day = Day(
                    date = d?.optString("date").orEmpty(),
                    totalMs = d?.optLong("totalMs") ?: 0,
                    dependenceNotified = d?.optBoolean("dependenceNotified", false) ?: false,
                    continuousNotified = d?.optBoolean("continuousNotified", false) ?: false,
                    minorNotified = d?.optBoolean("minorNotified", false) ?: false,
                ),
                sessionStartedAt = session?.optLong("startedAt") ?: 0,
                sessionMs = session?.optLong("ms") ?: 0,
                lastSeenAt = session?.optLong("lastSeenAt") ?: 0,
            )
            // 读回来的可能是昨天的文件：先按今天滚一次，避免一打开就显示昨天的时长。
            rollover(state, now())
        }.getOrDefault(fallback)
    }

    private fun persist(): Boolean {
        val state = _state.value
        val payload = runCatching {
            val root = JSONObject()
                .put(
                    "settings",
                    JSONObject()
                        .put("dependence", state.settings.dependenceReminder)
                        .put("continuous", state.settings.continuousReminder)
                        .put("minor", state.settings.minorMode)
                        .put("minorLimit", state.settings.minorDailyLimitMinutes),
                )
                .put(
                    "day",
                    JSONObject()
                        .put("date", state.day.date)
                        .put("totalMs", state.day.totalMs)
                        .put("dependenceNotified", state.day.dependenceNotified)
                        .put("continuousNotified", state.day.continuousNotified)
                        .put("minorNotified", state.day.minorNotified),
                )
                .put(
                    "session",
                    JSONObject()
                        .put("startedAt", state.sessionStartedAt)
                        .put("ms", state.sessionMs)
                        .put("lastSeenAt", state.lastSeenAt),
                )
            root.toString()
        }.getOrNull()
        if (payload == null || !AtomicFile.write(file, payload)) {
            Persistence.failed(issueKey, "陪伴时长保存", retry = { persist() })
            return false
        }
        Persistence.resolved(issueKey)
        return true
    }

    companion object {
        /** 未成年人模式默认每天 40 分钟。 */
        const val DEFAULT_MINOR_LIMIT_MINUTES = 40

        /** 离开多久算「这一次连续使用结束了」。 */
        const val SESSION_GRACE_MS = 15 * 60_000L

        /** 单次最多记 10 分钟：tick 每分钟一次，超过说明中间休眠了或时钟被改过。 */
        const val MAX_STEP_MS = 10 * 60_000L
    }
}
