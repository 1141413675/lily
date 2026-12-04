package dev.lily.app.schedule

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.ModelRole
import dev.lily.app.life.LifeClock
import dev.lily.app.life.LifeSettings
import dev.lily.app.persona.PersonaSettings
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RoleSettings
import dev.lily.llm.LlmClientFactory
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/** 生成一天日程要用的档案，不含用户聊天内容。 */
data class DayPlanRequest(
    val date: LocalDate,
    val name: String,
    val persona: PersonaSettings,
    val life: LifeSettings,
)

/**
 * 日程的唯一来源。
 *
 * 实现方可以调模型，也可以在测试里返回固定结果；
 * **生成失败必须返回 null 或抛异常**，绝不能返回一份编造的默认日程。
 */
interface DayPlanSource {
    suspend fun generate(request: DayPlanRequest): DayPlan?

    /**
     * 同一个时段里，她判断手头的事做完了/变了时，给出新的「现在在做什么」。
     *
     * 默认不可用：测试或没有模型能力的来源不用实现，宁可不改也不要编。
     */
    suspend fun revise(
        request: DayPlanRequest,
        part: SchedulePart,
        currentDoing: String,
        recentContext: String,
    ): DayPlanRevision = DayPlanRevision.Unavailable
}

/** 时段内活动更新的结果：真的改了、保持原样、或模型这边给不出来。 */
sealed class DayPlanRevision {
    data class Changed(val doing: String) : DayPlanRevision()
    data object Keep : DayPlanRevision()
    data object Unavailable : DayPlanRevision()
}

/** 让角色按自己的档案与作息排一天；模型不可用或输出不可解析时返回 null。 */
class LlmDayPlanSource(
    private val llm: LlmClientFactory,
    private val settings: () -> RoleSettings,
    private val clock: () -> Long = System::currentTimeMillis,
) : DayPlanSource {

    override suspend fun generate(request: DayPlanRequest): DayPlan? {
        val current = settings()
        val runtime = current.runtime
        if (!runtime.chat().available) return null
        val client = llm.create(runtime.chatModel(ModelRole.CHAT).copy(temperature = ModelTuning.FEED))
        val response = client.complete(
            ChatRequest(
                messages = listOf(
                    ChatMessage.system(systemPrompt(request)),
                    ChatMessage.user(userPrompt(request)),
                ),
                jsonMode = true,
            ),
        )
        return DayPlanParser.parse(response.text, request.date, clock())
    }

    override suspend fun revise(
        request: DayPlanRequest,
        part: SchedulePart,
        currentDoing: String,
        recentContext: String,
    ): DayPlanRevision {
        val current = settings()
        val runtime = current.runtime
        if (!runtime.chat().available) return DayPlanRevision.Unavailable
        return try {
            val client = llm.create(runtime.chatModel(ModelRole.CHAT).copy(temperature = ModelTuning.FEED))
            val response = client.complete(
                ChatRequest(
                    messages = listOf(
                        ChatMessage.system(
                            revisionPrompt(request, part, currentDoing, recentContext),
                        ),
                    ),
                ),
            )
            parseRevision(response.text)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            DayPlanRevision.Unavailable
        }
    }

    private fun revisionPrompt(
        r: DayPlanRequest,
        part: SchedulePart,
        currentDoing: String,
        recentContext: String,
    ): String = buildString {
        append("你是「").append(r.name).append("」本人。今天是 ").append(r.date)
        append("，现在是").append(part.label).append("。\n")
        append("你原本给自己排的是：「").append(currentDoing).append("」。\n")
        if (recentContext.isNotBlank()) {
            append("最近发生的事：\n").append(recentContext.trim()).append('\n')
        }
        append("如果你觉得这件事已经做完，或者现在实际在做别的，用第一人称写你现在在做的事：")
        append("10–30 个汉字，只输出这一句，不要解释，不要加引号。\n")
        append("如果没有变化，只输出 KEEP。")
    }

    private fun parseRevision(raw: String): DayPlanRevision {
        val line = raw.trim()
            .lineSequence()
            .firstOrNull()
            .orEmpty()
            .trim()
            .removeSurrounding("「", "」")
            .removeSurrounding("\"")
            .trim()
        if (line.isEmpty()) return DayPlanRevision.Unavailable
        if (line.equals("KEEP", ignoreCase = true) ||
            line in setOf("不变", "没变", "保持", "没有变化", "暂无变化")
        ) {
            return DayPlanRevision.Keep
        }
        return DayPlanRevision.Changed(line.take(60))
    }

    private fun systemPrompt(r: DayPlanRequest): String = buildString {
        append("你是「").append(r.name).append("」本人。今天是 ").append(r.date)
        append("，请只按你自己的性格、生活与作息，给自己安排这一天。\n")
        append("只输出一个 JSON 对象，不要解释，不要代码块：\n")
        append(
            """{"wakeAt":"HH:mm","sleepAt":"HH:mm","blocks":[""" +
                """{"part":"清晨","doing":"..."},{"part":"上午","doing":"..."},""" +
                """{"part":"中午","doing":"..."},{"part":"下午","doing":"..."},""" +
                """{"part":"傍晚","doing":"..."},{"part":"夜晚","doing":"..."}]}""",
        )
        append("\n要求：\n")
        append("- part 固定六个、顺序不变：清晨、上午、中午、下午、傍晚、夜晚。\n")
        append("- doing 是这个时段你在做的事，第一人称，10–30 个汉字，具体、像真实的一天；六个时段不要写成同一句套话。\n")
        append("- wakeAt/sleepAt 是你今天的起床和睡觉时间，要符合你的作息与人设；不要套用一个和设定无关的统一时间。\n")
        append("- 只写你自己的一天，不要安排和用户一起做的事，也不要编造档案里没有的城市、职业、宠物。\n")
    }

    private fun userPrompt(r: DayPlanRequest): String = buildString {
        val weekday = r.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.SIMPLIFIED_CHINESE)
        append("今天的日期：").append(r.date).append("（").append(weekday).append("）\n")
        val facts = profileFacts(r)
        if (facts.isEmpty()) {
            append("你的档案：暂无更多设定，按自己的性格自然安排一天的作息。\n")
        } else {
            append("你的档案：\n")
            facts.forEach { append("- ").append(it).append('\n') }
        }
    }

    /** 只取能帮助排日程的事实，逐条截短，避免把整份人设塞进请求。 */
    private fun profileFacts(r: DayPlanRequest): List<String> = buildList {
        fun fact(label: String, raw: String, max: Int = 80) {
            val value = raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }
                .joinToString("；").take(max)
            if (value.isNotEmpty()) add("$label：$value")
        }
        val p = r.persona
        val life = r.life
        fact("昵称", r.name)
        fact("家乡", p.hometown)
        fact("常驻城市", life.city)
        fact("此刻在哪", life.currentCity)
        fact("在做什么", life.doing)
        fact("作息", life.routine)
        fact("起床时间", life.wakeAt)
        fact("睡觉时间", life.sleepAt)
        fact("工作时段", life.workHours)
        fact("宠物", life.pet)
        fact("在读 / 在追", life.media)
        fact("性格设定", p.personality)
        fact("说话语气", p.speechStyle)
        fact("生活偏好", p.lifestyle)
        fact("经历补充", p.background)
        fact("人设", p.bio, max = 240)
    }
}

/**
 * 把模型的文本解析成 [DayPlan]。只收六个时段里能认出来的条目；
 * 条目为空、JSON 坏掉、没有可读时段都返回 null，交给调用方标为未知。
 */
internal object DayPlanParser {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }
    private const val MAX_DOING = 60

    @Serializable
    private data class RawPlan(
        val wakeAt: String = "",
        val sleepAt: String = "",
        val blocks: List<RawBlock> = emptyList(),
    )

    @Serializable
    private data class RawBlock(
        val part: String = "",
        val doing: String = "",
    )

    fun parse(text: String, date: LocalDate, generatedAt: Long): DayPlan? {
        val body = jsonBody(text) ?: return null
        val raw = runCatching { json.decodeFromString<RawPlan>(body) }.getOrNull() ?: return null
        val blocks = raw.blocks
            .mapNotNull { block ->
                val part = SchedulePart.of(block.part) ?: return@mapNotNull null
                val doing = block.doing.trim().take(MAX_DOING)
                if (doing.isEmpty()) return@mapNotNull null
                DayBlock(part = part, doing = doing)
            }
            .distinctBy { it.part }
            .sortedBy { it.part.ordinal }
        if (blocks.isEmpty()) return null
        return DayPlan(
            date = date.toString(),
            wakeAt = validTime(raw.wakeAt),
            sleepAt = validTime(raw.sleepAt),
            blocks = blocks,
            generatedAt = generatedAt,
            status = DayPlan.STATUS_READY,
        )
    }

    /** 从可能带代码块或前后缀文字的回复里取出 JSON 主体。 */
    private fun jsonBody(text: String): String? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return text.substring(start, end + 1)
    }

    private fun validTime(raw: String): String {
        val text = raw.trim()
        val parsed = LifeClock.parseTime(text) ?: return ""
        return "%02d:%02d".format(parsed.hour, parsed.minute)
    }
}
