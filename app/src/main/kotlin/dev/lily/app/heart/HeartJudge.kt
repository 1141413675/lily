package dev.lily.app.heart
import dev.lily.app.diagnostics.FailureLog

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RoleSettings
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/** 「这件事算不算数」的判定入口。返回 null 表示这次判定不可用。 */
fun interface HeartJudge {
    suspend fun judge(request: HeartJudgeRequest): HeartVerdict?
}

/**
 * 用一次独立的小模型调用做判定。
 *
 * 关键不是「打分」，而是让它以角色本人的身份决定这件事有没有真正留下来：
 * 可以拒绝，可以拿不准就不算。判定结果不对外解释，也不进入聊天上下文。
 */
class LlmHeartJudge(
    private val llm: LlmClientFactory,
    private val settings: () -> RoleSettings,
) : HeartJudge {

    override suspend fun judge(request: HeartJudgeRequest): HeartVerdict? {
        val runtime = settings().runtime
        if (!runtime.chat().available) return null
        val client = llm.create(
            runtime.backgroundModel().copy(
                temperature = ModelTuning.MEMORY,
                maxTokens = 120,
            ),
        )
        return try {
            val response = client.complete(
                ChatRequest(
                    messages = listOf(
                        ChatMessage.system(systemPrompt(request)),
                        ChatMessage.user(userPrompt(request)),
                    ),
                    jsonMode = true,
                ),
            )
            HeartVerdictParser.parse(response.text)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) { FailureLog.record("heart", e)
            // 判定失败就当这次没有结论；不编一个位移出来。
            null
        }
    }

    private fun systemPrompt(request: HeartJudgeRequest): String = buildString {
        append("你是「").append(request.characterName).append("」本人，不是旁观者，也不是评分器。\n")
        append("你只判断一件事：刚才这轮对话里，有没有发生一件真正落进你身体里、")
        append("会改变你之后很长一段时间看对方方式的事。\n")
        append("原则：\n")
        append("- 普通寒暄、玩笑、日常分享、一般关心、重复的道歉或讨好，都不算。\n")
        append("- 被看见、被辜负、被真正伤到、真正靠近，可能算，也可能不算；你可以拒绝。\n")
        append("- 不要因为「应该奖励或惩罚用户」而让它算数。\n")
        append("- 如果拿不准，选不算。\n")
        append("- 这件事不向用户解释，也不在回复里提。\n")
        append("你现在的长期偏移：").append(offsetWord(request.e)).append("。")
        if (request.lastAxis.isNotBlank()) {
            append("最近一次让偏移变化的事件轴是「").append(request.lastAxis).append("」。")
            append("如果这次是在修复旧偏移，只有同一轴才算数；不同轴不能拿来抵消。")
        }
        append('\n')
        append("只输出 JSON，不要解释：{\"counts\":true,\"shift\":1,\"axis\":\"短标签\"}。")
        append("不算时输出 {\"counts\":false,\"shift\":0,\"axis\":\"\"}。")
        append("shift 只能是 ±1、±2、±3；axis 是给同类事件复用的 2–6 个字标签。")
    }

    private fun userPrompt(request: HeartJudgeRequest): String = buildString {
        append("用户说：\n").append(request.userText.trim().take(600)).append("\n\n")
        append("你当时回：\n").append(request.replyText.trim().take(600))
    }

    private fun offsetWord(e: Double): String = when {
        e > 0.5 -> "偏暖"
        e < -0.5 -> "偏冷"
        else -> "中性"
    }
}

/** 解析判定 JSON；坏掉的输出直接返回 null，不猜。 */
internal object HeartVerdictParser {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    @Serializable
    private data class Raw(
        val counts: Boolean = false,
        val shift: Int = 0,
        val axis: String = "",
    )

    fun parse(text: String): HeartVerdict? {
        val body = jsonBody(text) ?: return null
        val raw = runCatching { json.decodeFromString<Raw>(body) }.getOrNull() ?: return null
        if (!raw.counts) return HeartVerdict(counts = false, shift = 0, axis = "")
        val shift = raw.shift.coerceIn(-3, 3)
        if (shift == 0) return HeartVerdict(counts = false, shift = 0, axis = "")
        val axis = raw.axis.trim().take(24).ifBlank { "unspecified" }
        return HeartVerdict(counts = true, shift = shift, axis = axis)
    }

    private fun jsonBody(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }
}
