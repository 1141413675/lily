package dev.lily.app.relationship

import kotlinx.serialization.Serializable

/** 一次主动检查由谁触发；手动检查与闹钟共用同一条记录链。 */
@Serializable
enum class ProactiveSource { ALARM, MANUAL, HOOK_WATCHDOG }

/** 这次检查最终发生了什么；SKIPPED 表示规则或开关提前拦下。 */
@Serializable
enum class ProactiveAction {
    SPEAK,
    SILENT,
    WAIT,
    SKIPPED,
    DEFERRED,
    FAILED,

    /** 进程中断的诊断终态；成功率/失败率统计应单列，不把它并入两者分母。 */
    INCOMPLETE,
}

/** 系统通知这一步的结果；与聊天气泡是否已追加分开记录。 */
@Serializable
enum class ProactiveNotificationStatus {
    /** 应用在前台，本来就不需要系统通知。 */
    NOT_REQUIRED,

    /** 已发起通知，但运行在确认结果前中断。 */
    PENDING,
    SHOWN,
    FAILED,

    /**
     * 进程在 PENDING 期间被杀，无法确认通知到底有没有展示。
     * 统计时与 INCOMPLETE 一样单列，不计入通知成功/失败率。
     */
    UNKNOWN,
}

/**
 * 本次检查实际读取到的感知事实。
 *
 * 只放计数、状态和 id，不复制未完成话题/钩子的原文，也不放密钥、健康原始数据或完整记忆。
 */
@Serializable
data class ProactivePerception(
    val now: Long,
    val timeZone: String = "",
    val localDate: String = "",
    val situationPart: String = "",
    val situationDoing: String = "",
    val awake: Boolean? = null,
    val busy: Boolean = false,
    val userDrafting: Boolean = false,
    val uiVisible: Boolean = true,
    val relationshipTier: Int = 0,
    val interactions: Int = 0,
    val lastContactAt: Long = 0,
    val previousContactAt: Long = 0,
    val lastProactiveAt: Long = 0,
    val mood: String = "",
    val moodAt: Long = 0,
    val openTopicCandidates: Int = 0,
    val habitCandidates: Int = 0,
    val dueHookIds: List<String> = emptyList(),
    val occasionKeys: List<String> = emptyList(),
    val lastOpportunityKey: String = "",
    val retryAt: Long = 0,
    val silentCountToday: Int = 0,
    val silentStreak: Int = 0,
    val recentExperienceCount: Int = 0,
    val snapshotHash: String = "",
)

/** 运行中的关键阶段；detail 只放短文本，不拼完整提示词。 */
@Serializable
data class ProactiveTraceEvent(
    val at: Long,
    val stage: String,
    val detail: String = "",
)

/**
 * 一次检查的完整记录。status 只区分 running/finished；
 * 业务结果看 [action] 与 [conclusion]，避免把“规则沉默”误记为失败。
 */
@Serializable
data class ProactiveRunRecord(
    val schemaVersion: Int = 1,
    val runId: String,
    val agentId: String,
    val source: ProactiveSource,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val durationMs: Long? = null,
    val status: String = "running",
    val action: ProactiveAction? = null,
    val conclusion: String = "",
    val trigger: String? = null,
    val blocker: String? = null,
    val opportunityKey: String? = null,
    val perception: ProactivePerception? = null,
    val diagnosis: ProactiveDiagnosis? = null,
    val stages: List<ProactiveTraceEvent> = emptyList(),
    val chatAppended: Boolean = false,
    /** 保留布尔值便于直接筛选；具体失败/未要求原因看 [notification]。 */
    val notificationShown: Boolean = false,
    // 新记录总是显式编码枚举；旧记录没有该字段时，从旧布尔值推导，避免自相矛盾。
    val notification: ProactiveNotificationStatus =
        if (notificationShown) ProactiveNotificationStatus.SHOWN else ProactiveNotificationStatus.NOT_REQUIRED,
    val error: String? = null,
    val text: String? = null,
) {
    companion object {
        const val STATUS_RUNNING = "running"
        const val STATUS_FINISHED = "finished"
    }
}
