package dev.lily.app.memory
import dev.lily.app.diagnostics.FailureLog

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.api.MemoryStore
import dev.lily.api.Note
import dev.lily.api.Observation
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.runtime
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest
import java.time.LocalDate

/** 一条关于他的事实。类别只有几种，免得模型自由发挥写出一堆同义标题。 */
internal data class PersonFact(
    val category: String,
    val content: String,
    /** 哪天记下的（他说的那天），用于排序与"这都好几周前的事了"这类分寸。 */
    val since: String,
    /** 承诺类才有：约好的那天（`yyyy-MM-dd`）。别的类别一律空。 */
    val due: String = "",
)

/**
 * 关于他的事实：从他说的话里抽出来、以后还用得上的那些。
 *
 * 这层跟「近期经历」不同——经历是"我们刚聊了什么"，事实是"他是谁、他在过什么日子"。
 * 上一版只有前者，于是回音既不知道他在哪座城市上班，也不记得他约了几点的体检，
 * 只能靠一段段对话原文硬撑，撑不住就开始编。
 *
 * 边界，写死在这里：
 * - 只认他**亲口说的**。模型推断、猜测、"像他这样的人应该…"一律不要。
 * - 只存稳定的与有兑现时间的；情绪、一次性日常、玩笑不进。
 * - 失败就跳过，不重试、不落一条假的；调用不阻塞回复。
 * - 每次最多 3 条，整份档案最多 [MAX_FACTS] 条，多了淘汰最旧的。
 */
internal class PersonFacts(
    private val memory: MemoryStore,
    private val settings: () -> RoleSettings,
    private val llm: LlmClientFactory,
    private val scope: CoroutineScope,
    private val today: () -> String = { LocalDate.now().toString() },
    /**
     * 抽到一条带日期的承诺：记进档案的同时落一条钩子，到那天回音主动来问。
     *
     * 参数是（这件事、约好的那天 `yyyy-MM-dd`、他当时那句话）。
     * 落钩子失败不影响记事实——问不出口，至少还记着。
     */
    private val onPromise: (topic: String, due: String, quote: String) -> Unit = { _, _, _ -> },
) {
    private val _facts = MutableStateFlow<List<PersonFact>>(emptyList())

    /** 已经记下的事实，按记下的先后排列。注入提示词时同步读取，不等 IO。 */
    val facts: StateFlow<List<PersonFact>> = _facts.asStateFlow()

    private val lock = Mutex()
    private var loaded = false
    private var loading = false
    /** 同一句话只抽一次：重试、重新生成会产生同样的输入。 */
    private val seen = ArrayDeque<String>()

    /** 第一次用到时把档案读进内存；之后只跟着写入更新。 */
    fun load() {
        if (loaded || loading) return
        loading = true
        scope.launch(Dispatchers.IO) {
            try {
                val note = memory.read(PERMALINK)
                _facts.value = note?.observations.orEmpty().mapNotNull(::toFact)
                loaded = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { FailureLog.record("person-facts", e)
                // 读不出来就当空的：这层缺了只是少记得几件事，不该影响对话。
            } finally {
                loading = false
            }
        }
    }

    /**
     * 他刚说了一句话：值得记的就记下来。
     *
     * 不阻塞回复，也不因为失败去重试；[context] 是这句话之前的几句，只用来消解"那边""那个"。
     */
    fun observe(utterance: String, context: List<String> = emptyList()) {
        val text = utterance.trim()
        if (text.length < 4) return
        val key = digest(text)
        if (seen.contains(key)) return
        seen.addLast(key)
        while (seen.size > 64) seen.removeFirst()
        val config = settings().runtime.chat()
        if (!config.available) return
        load()

        scope.launch(Dispatchers.IO) {
            val extracted = try {
                extract(text, context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { FailureLog.record("person-facts", e)
                return@launch
            }
            if (extracted.isEmpty()) return@launch
            lock.withLock { merge(extracted, text) }
        }
    }

    /** 进提示词的易变段。回音看得到自己记下的事，也知道这只是记下来的部分。 */
    fun section(limit: Int = FactRules.MAX_CHARS): String = FactRules.section(_facts.value, limit)

    /**
     * 作息类的原文，只给关系页做「要不要记成习惯」的建议用。
     *
     * 别的类别不在这里出——只有作息像能一起坚持的事，工作城市搬去当习惯名就是笑话。
     */
    fun routines(): List<String> = _facts.value.filter { it.category == ROUTINE }.map { it.content }

    private suspend fun extract(text: String, context: List<String>): List<PersonFact> {
        val runtime = settings().runtime
        val client = llm.create(runtime.backgroundModel().copy(temperature = ModelTuning.MEMORY))
        val history = context.takeLast(2).joinToString("\n") { it.trim().take(120) }
        val user = buildString {
            // 日期不能省：回音说「下周一」，模型得知道今天是哪天才算得对。
            append("今天是 ").append(today()).append('\n')
            if (history.isNotBlank()) append("前几句：\n").append(history).append("\n\n")
            append("他刚说：").append(text)
        }
        val response = client.complete(
            ChatRequest(
                listOf(
                    ChatMessage.system(EXTRACT_PROMPT),
                    ChatMessage.user(user.take(MAX_INPUT_CHARS)),
                ),
                jsonMode = true,
            )
        )
        return FactRules.parse(response.text, today())
    }

    /** Cross-day duplicates are the norm here: the same job comes up every week. */
    private suspend fun merge(incoming: List<PersonFact>, quote: String) {
        val current = _facts.value.toMutableList()
        val fresh = mutableListOf<PersonFact>()
        for (fact in incoming) {
            if (current.any { FactRules.same(it, fact) }) continue
            current += fact
            fresh += fact
        }
        if (fresh.isEmpty()) return
        val kept = current.takeLast(FactRules.MAX_FACTS)
        _facts.value = kept
        persist(kept)
        // 只在真正新增时落钩子：改一次档案就重落一遍，回音会把同一件事问三遍。
        for (fact in fresh) {
            if (fact.category != PROMISE) continue
            if (fact.due.isEmpty()) continue
            runCatching { onPromise(fact.content, fact.due, quote) }
        }
    }

    private suspend fun persist(list: List<PersonFact>) {
        try {
            memory.write(
                Note(
                    title = TITLE,
                    permalink = PERMALINK,
                    type = "person",
                    tags = listOf("关于他"),
                    // 正文留空：让 Basic Memory 按 observations 生成 `- [类别] 内容 #标签 (日期)`，
                    // 这样下次 read 回来还能解析成一批 Observation，不会只能当纯文本看。
                    observations = list.map { Observation(it.category, it.content, listOf("关于他"), FactRules.stamp(it)) },
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { FailureLog.record("person-facts", e)
            // 写不进去就留在内存里，这一轮照样用得上。
        }
    }

    @Suppress("unused")
    private fun render(list: List<PersonFact>): String = FactRules.render(list)

    private fun toFact(observation: Observation): PersonFact? {
        val category = observation.category.trim()
        val content = observation.content.trim()
        if (category !in FactRules.CATEGORIES || content.isEmpty()) return null
        val context = observation.context.orEmpty()
        val since = context.take(10).takeIf { it.length == 10 } ?: ""
        return PersonFact(category, content, since, FactRules.dueIn(context))
    }

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(16)

    private companion object {
        const val PERMALINK = "people/me"
        const val TITLE = "他"
        const val MAX_INPUT_CHARS = 600

        /** 唯一会落钩子的类别：别的记着就行，承诺得到那天回来问。 */
        const val PROMISE = "承诺"

        /** 唯一能变成「习惯」建议的类别，见 [routines]。 */
        const val ROUTINE = "作息"

        const val EXTRACT_PROMPT = """你在往一份「关于他」的小档案里记东西：从他说的话里，挑出以后还用得上、并且确定是关于他自己的事实。

只收这六类，别的不收：
- 工作：职业、公司、岗位、正在推进的事（找工作、面试、项目）
- 地点：常驻城市、住处、常去的地方
- 作息：几点起、几点睡、上班或休息时间的习惯
- 喜好：明确说喜欢的食物、剧、音乐、做的事
- 承诺：他答应要做的、或你们约好的事，并且说得出是哪天
- 忌讳：明确说过不喜欢、别问的

一律不收：
- 情绪和一时状态（今天累、有点烦、困了）
- 一次性的日常（这顿吃了面、刚洗完澡）
- 反问、玩笑、假设、引用别人的话
- 指代不清、看不出是不是他的事、你不确定的

规矩：
- 最多 3 条；没有就返回空数组，宁可少记也别硬凑。
- content 用陈述句写他自己，不超过 25 字，不要出现「用户」两个字，不要加「他说」。
- 同一件事已经有过的，别换个说法再记一遍。
- 只有「承诺」要给 due：把他说的时间换算成 yyyy-MM-dd，按我给你的今天来算「明天」「下周一」「这周五」。
- due 只能是具体日期。说不出哪天、或者只是「有空」「过阵子」，就别给 due——这件事记着，但别编一个日子。
- 别的类别不要 due。

只输出 JSON，不要别的话：
{"facts":[{"category":"工作","content":"在贵阳做 GEO 运营"},{"category":"承诺","content":"下周一上午去体检","due":"2026-12-14"}]}"""
    }
}
/**
 * 「关于他」的纯逻辑：解析、判重、渲染、拼提示词。
 *
 * 单独拎出来是因为这四条规则是这个功能的全部正确性所在——
 * 抽错了、重了、注进去太长，都能在这里一条条钉死，不用起模型。
 */
internal object FactRules {
    const val MAX_FACTS = 60
    const val MAX_INJECTED = 24
    const val MAX_PER_TURN = 3
    const val MAX_FACT_CHARS = 30
    const val MAX_CHARS = 700
    const val HEADER = "## 关于他（你自己记下来的，不是他填的档案）"

    val CATEGORIES = listOf("工作", "地点", "作息", "喜好", "承诺", "忌讳")

    /** 只收这么远的承诺：太远的日子模型算不准，先当普通事实记着。 */
    const val MAX_DUE_DAYS = 60

    private val DUE = Regex("(\\d{4}-\\d{2}-\\d{2}) 到")

    private val PUNCT = charArrayOf(
        '，', '。', '、', '；', '：', '！', '？', ',', '.', ';', ':', '!', '?',
        '“', '”', '"', '‘', '’', '\'',
    )

    /** 模型给的 JSON → 事实。类别不在表里的、空的、超量的一律丢掉。 */
    fun parse(raw: String, today: String): List<PersonFact> {
        val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return emptyList()
        val array = root["facts"] as? JsonArray ?: return emptyList()
        val base = runCatching { LocalDate.parse(today.trim()) }.getOrNull()
        return array.mapNotNull { element ->
            val item = element as? JsonObject ?: return@mapNotNull null
            val category = item["category"]?.jsonPrimitive?.content?.trim().orEmpty()
            val content = item["content"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (category !in CATEGORIES || content.isBlank()) return@mapNotNull null
            val due = item["due"]?.jsonPrimitive?.content?.trim().orEmpty()
            PersonFact(category, content.take(MAX_FACT_CHARS), today, dueOf(category, due, base))
        }.take(MAX_PER_TURN)
    }

    /**
     * 承诺的到期日：只认今天往后、[MAX_DUE_DAYS] 以内的具体日期。
     *
     * 算不准的日子（"过阵子""忙完"）宁可空着——记着这件事，到不了点就问不出口，
     * 总好过回音按一个瞎猜的日期跑来问。
     */
    private fun dueOf(category: String, due: String, today: LocalDate?): String {
        if (category != "承诺" || due.isEmpty() || today == null) return ""
        val date = runCatching { LocalDate.parse(due) }.getOrNull() ?: return ""
        if (date.isBefore(today)) return ""
        if (date.isAfter(today.plusDays(MAX_DUE_DAYS.toLong()))) return ""
        return date.toString()
    }

    /** 存盘用的括号内容：记下的那天，承诺再加一句到期日。 */
    fun stamp(fact: PersonFact): String = buildString {
        append(fact.since).append(" 他说的")
        if (fact.due.isNotEmpty()) append("，").append(fact.due).append(" 到")
    }

    /** 从存盘的括号内容里读回到期日。 */
    fun dueIn(context: String): String = DUE.find(context)?.groupValues?.get(1).orEmpty()

    /** 同一类里字面重合够多就算同一条：模型每次都换说法，说的还是同一件事。 */
    fun same(a: PersonFact, b: PersonFact): Boolean {
        if (a.category != b.category) return false
        val x = normalize(a.content)
        val y = normalize(b.content)
        if (x == y) return true
        if (x.length < 4 || y.length < 4) return false
        return x.contains(y) || y.contains(x)
    }

    /** 存进 memory 的正文：按类别分节，带上记下的日期。 */
    fun render(list: List<PersonFact>): String = buildString {
        append("# 他\n")
        CATEGORIES.forEach { category ->
            val items = list.filter { it.category == category }
            if (items.isEmpty()) return@forEach
            append("\n## ").append(category).append('\n')
            items.forEach { append("- ").append(it.content).append("（").append(it.since).append(" 他说的）\n") }
        }
    }

    /** 提示词小节：只给最近的几条，超长就停，不截半句。 */
    fun section(list: List<PersonFact>, limit: Int = MAX_CHARS): String {
        if (list.isEmpty()) return ""
        // 一条说明不要省：日程、日历这类工具只看得见被记进系统的事，
        // 查不到不等于没有——否则回音会拿工具结果去否定自己亲耳听过的话。
        val builder = StringBuilder(HEADER).append("\n- 这些是你亲耳听过、记下来的；工具查不到的事，不代表没发生过。")
        for (fact in list.takeLast(MAX_INJECTED)) {
            val next = "\n- ${fact.category}：${fact.content}${if (fact.due.isNotEmpty()) "（${fact.due}）" else ""}"
            if (builder.length + next.length > limit) break
            builder.append(next)
        }
        return builder.toString()
    }

    private fun normalize(text: String): String = text.filterNot { it.isWhitespace() || it in PUNCT }
}
