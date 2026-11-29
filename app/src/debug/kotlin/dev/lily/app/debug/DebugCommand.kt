package dev.lily.app.debug

import dev.lily.app.RunIds

/** A parsed debug-bridge broadcast (docs/ARCHITECTURE.md, Debug bridge). */
sealed class DebugCommand {
    data class Run(val goal: String, val skill: String?, val runId: String) : DebugCommand()

    /** A RUN that cannot run; the receiver still ends the run with Failed so `xiaoman run --follow` returns. */
    data class InvalidRun(val runId: String, val message: String) : DebugCommand()

    data object Stop : DebugCommand()

    data object ReloadSkills : DebugCommand()

    /** Types [text] into the chat as if the user sent it (recording demos without the soft keyboard). */
    data class Say(val text: String) : DebugCommand()

    /** Posts the call notification once, to check whether the system promotes it to a live update. */
    data object CallNotification : DebugCommand()

    /** Triggers one of her own abilities directly, without going through the model. */
    data class CompanionTool(val tool: String, val text: String) : DebugCommand()

    /** 用真实的识别链路测一次，把服务端原始原因写文件。 */
    data object AsrTest : DebugCommand()

    /** 逐项体检火山引擎的各项能力。 */
    data object Capability : DebugCommand()

    /** 读一次健康数据，把结果写文件。 */
    data object Health : DebugCommand()

    /** 读一次日程，把结果写文件。 */
    data object Calendar : DebugCommand()

    /** 读一次音乐状态，把结果写文件。 */
    data object Media : DebugCommand()

    /** 点一次歌：搜 → 挑 → 播，把结果写文件。 */
    data class Song(val query: String) : DebugCommand()

    /** 灌几条少样本，看挑选结果。 */
    data object Style : DebugCommand()

    /** 走一遍 MCP 配置解析，把结果写文件——正则在真机上和 JVM 上不一样，只能在这儿验。 */
    data object Mcp : DebugCommand()

    /** 探一次实时通道的建连，把服务端真实原因写文件。 */


    companion object {
        const val ACTION_RUN = "dev.lily.debug.RUN"
        const val ACTION_STOP = "dev.lily.debug.STOP"
        const val ACTION_RELOAD_SKILLS = "dev.lily.debug.RELOAD_SKILLS"
        const val ACTION_SAY = "dev.lily.debug.SAY"
        const val ACTION_CALL_NOTIFICATION = "dev.lily.debug.CALL_NOTIFICATION"
        const val ACTION_COMPANION_TOOL = "dev.lily.debug.COMPANION_TOOL"
        const val ACTION_ASR_TEST = "dev.lily.debug.ASR_TEST"
        const val ACTION_CAPABILITY = "dev.lily.debug.CAPABILITY"
        const val ACTION_HEALTH = "dev.lily.debug.HEALTH"
        const val ACTION_CALENDAR = "dev.lily.debug.CALENDAR"
        const val ACTION_MEDIA = "dev.lily.debug.MEDIA"
        const val ACTION_SONG = "dev.lily.debug.SONG"
            const val ACTION_STYLE = "dev.lily.debug.STYLE"
        const val ACTION_MCP = "dev.lily.debug.MCP"
        const val EXTRA_TEXT = "text"
        const val EXTRA_GOAL = "goal"
        const val EXTRA_SKILL = "skill"
        const val EXTRA_RUN_ID = "run_id"
        const val EXTRA_TOOL = "tool"

        /**
         * @param extra string extra lookup (`Intent::getStringExtra`)
         * @param newRunId used when `run_id` is missing; an invalid `run_id` is rejected.
         * @return null for an unknown action.
         */
        fun parse(action: String?, extra: (String) -> String?, newRunId: () -> String): DebugCommand? = when (action) {
            ACTION_RUN -> parseRun(extra, newRunId)
            ACTION_STOP -> Stop
            ACTION_RELOAD_SKILLS -> ReloadSkills
            ACTION_SAY -> extra(EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.let(::Say)
            ACTION_CALL_NOTIFICATION -> CallNotification
            ACTION_ASR_TEST -> AsrTest
            ACTION_CAPABILITY -> Capability
            ACTION_HEALTH -> Health
            ACTION_CALENDAR -> Calendar
            ACTION_MEDIA -> Media
            ACTION_SONG -> extra(EXTRA_TEXT)?.trim()?.takeIf { it.isNotEmpty() }?.let(::Song)
            ACTION_STYLE -> Style
            ACTION_MCP -> Mcp
            ACTION_COMPANION_TOOL -> extra(EXTRA_TOOL)?.trim()?.takeIf { it.isNotEmpty() }
                ?.let { CompanionTool(it, extra(EXTRA_TEXT).orEmpty()) }
            else -> null
        }

        private fun parseRun(extra: (String) -> String?, newRunId: () -> String): DebugCommand {
            val rawId = extra(EXTRA_RUN_ID)?.trim()?.takeIf { it.isNotEmpty() }
            if (rawId != null && !RunIds.isValid(rawId)) {
                return InvalidRun(newRunId(), "invalid run_id '$rawId': use letters, digits, '.', '_' or '-'")
            }
            val runId = rawId ?: newRunId()
            val goal = extra(EXTRA_GOAL)?.trim()?.takeIf { it.isNotEmpty() } ?: return InvalidRun(runId, "missing extra 'goal'")
            val skill = extra(EXTRA_SKILL)?.trim()?.takeIf { it.isNotEmpty() }
            return Run(goal, skill, runId)
        }
    }
}
