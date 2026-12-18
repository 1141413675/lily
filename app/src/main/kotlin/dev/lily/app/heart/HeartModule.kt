package dev.lily.app.heart
import dev.lily.app.diagnostics.FailureLog

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.random.Random

/** 情绪记忆里「发生了什么」最多截多少字，避免把整段原话塞进落盘。 */
private const val NOTE_CHARS = 60

/**
 * 会话层只需要这两个通知；它不认识心率引擎，也不接触任何数值。
 */
interface HeartConversationListener {
    /** 用户发来一句话：注入一次瞬时应激。 */
    fun onUserMessage(text: String)

    /** 一轮回复完成：交给角色自己判定这次要不要留下永久位移。 */
    fun onAssistantReply(userText: String, replyText: String)
}

/**
 * 一个角色的心率模块。
 *
 * 负责把引擎、落盘、模型判定和经历事件流缝在一起：
 * - 读数只以 [HeartRenderState] 出去，界面拿不到整数 BPM；
 * - E 的写入必须经过 [HeartJudge]；判定不可用时不写；
 * - 真写成了就记一条 ExperienceLog；落盘失败就回滚并记失败。
 */
class HeartModule(
    private val scope: CoroutineScope,
    private val store: HeartStore,
    private val experience: ExperienceLog?,
    private val judge: HeartJudge?,
    private val characterName: () -> String,
    private val clock: () -> Long = System::currentTimeMillis,
    zone: ZoneId = ZoneId.systemDefault(),
    random: Random = Random.Default,
    anomalies: HeartEngine.AnomalyChances = HeartEngine.AnomalyChances(),
) : HeartConversationListener {

    private val engine: HeartEngine

    init {
        engine = when (val loaded = store.load()) {
            is HeartLoadResult.Loaded -> HeartEngine(loaded.state, zone, random, anomalies)
            HeartLoadResult.Missing -> HeartEngine(HeartPersistedState(), zone, random, anomalies)
            is HeartLoadResult.Corrupt -> {
                // 读不出来就按初始状态起，但把这件事记下来，不假装从没坏过。
                record(
                    summary = "心跳的长期状态没有读出来，只能先从头开始",
                    outcome = EventOutcome.FAILED,
                    reason = loaded.reason,
                )
                HeartEngine(HeartPersistedState(), zone, random, anomalies)
            }
        }
    }

    override fun onUserMessage(text: String) {
        val impulse = HeartImpulseRules.classify(text) ?: return
        engine.onImpulse(impulse, clock())
    }

    override fun onAssistantReply(userText: String, replyText: String) {
        val judge = judge ?: return
        if (replyText.isBlank()) return
        val now = clock()
        // 锁定期内不再调用模型：这七天里任何事都不能写。
        if (!engine.canWrite(now)) return
        val state = engine.state()
        val request = HeartJudgeRequest(
            userText = userText,
            replyText = replyText,
            characterName = characterName(),
            e = state.e,
            lastAxis = state.lastAxis,
        )
        scope.launch {
            val verdict = try {
                judge.judge(request)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) { FailureLog.record("heart", e)
                null
            } ?: return@launch
            if (!verdict.counts) return@launch
            applyVerdict(verdict, userText)
        }
    }

    /** 当前渲染参数；界面按帧取，但采样与平滑仍按引擎自己的 4 秒节拍走。 */
    fun renderState(now: Long = clock()): HeartRenderState = engine.renderState(now)

    internal fun state(): HeartPersistedState = engine.state()

    private fun applyVerdict(verdict: HeartVerdict, userText: String) {
        val now = clock()
        val direction = if (verdict.shift > 0) "warm" else "cold"
        // 这件事算数，就把「为什么算数」也留下来，作为情绪记忆与基线一起落盘。
        val memory = EmotionMemory(
            axis = verdict.axis.trim().ifBlank { "unspecified" },
            direction = direction,
            note = userText.trim().take(NOTE_CHARS),
            at = now,
        )
        when (val result = engine.applyShift(verdict.shift, verdict.axis, now, memory)) {
            is HeartShiftResult.Applied -> {
                if (!store.save(result.current)) {
                    engine.restore(result.previous)
                    record(
                        summary = "这次的变化没有留下来",
                        outcome = EventOutcome.FAILED,
                        reason = "心跳状态写入失败",
                    )
                    return
                }
                record(
                    summary = if (direction == "warm") {
                        "有件事真正留了下来，身体的基线偏暖了一点"
                    } else {
                        "有件事沉了下去，身体的基线偏冷了一点"
                    },
                    outcome = EventOutcome.SUCCESS,
                    meta = mapOf("axis" to verdict.axis, "direction" to direction),
                )
            }
            is HeartShiftResult.Rejected -> {
                if (result.reason == HeartRejectReason.LOWER_BOUND) {
                    record(
                        summary = "有件事想再往下压，但身体先停住了",
                        outcome = EventOutcome.BLOCKED,
                        reason = "低于保护下限",
                    )
                }
            }
        }
    }

    /** 「回音怎么看你」的一句话印象；没有情绪记忆时返回空串，供提示词注入。 */
    fun impressionText(now: Long = clock()): String = engine.state().impressionText()

    private fun record(
        summary: String,
        outcome: String,
        reason: String? = null,
        meta: Map<String, String> = emptyMap(),
    ) {
        experience?.record(
            actor = EventActor.SELF,
            channel = EventChannel.HEART,
            action = EventAction.HEART_SHIFT,
            summary = summary,
            outcome = outcome,
            reason = reason,
            meta = meta,
        )
    }
}
