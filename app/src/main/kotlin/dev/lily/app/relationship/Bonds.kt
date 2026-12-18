package dev.lily.app.relationship
import dev.lily.app.diagnostics.FailureLog

import dev.lily.api.ChatMessage
import dev.lily.api.ChatRequest
import dev.lily.app.settings.ModelTuning
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.runtime
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.security.MessageDigest

/**
 * 一次抽取的结果：一段共同经历、一件还悬着的话题。哪一样没有就是空串。
 *
 * 这两样都不进「关于他」——那份档案记的是"他是谁"，这里记的是"我们之间"。
 * 分开的理由很实际：他换工作要覆盖，你们的第一晚不会被覆盖。
 */
internal data class Bond(
    val moment: String = "",
    val topic: String = "",
) {
    val isEmpty: Boolean get() = moment.isEmpty() && topic.isEmpty()
}

/**
 * 把聊天里"我们之间的东西"挖出来，填进关系档案的三节之一。
 *
 * 起因：`relationship/profile.md` 的「共同经历」「未完成的话题」两节一直是空的——
 * 写入只有关系页上两个手动输入框，没人点；而主动开口那一层已经在读它们
 * （关心悬着的话题、拿共同经历当背景），等于一直在问一份永远空着的档案。
 *
 * 边界，写死在这里：
 * - 只挖"两个人一起"和"他说以后再说"，他一个人的事归 [dev.lily.app.memory.PersonFacts]。
 * - 不是每轮都调：没有线索词的寒暄直接跳过，省一次模型调用。
 * - 失败就跳过，不重试、不落假的；不阻塞回复。
 * - 一轮最多一样，档案上限见 [BondRules]，多了淘汰最旧的。
 */
internal class BondMiner(
    private val store: RelationshipStore,
    private val settings: () -> RoleSettings,
    private val llm: LlmClientFactory,
    private val scope: CoroutineScope,
) {
    /** 同一句话只挖一次：重试和重新生成会产生同样的输入。 */
    private val seen = ArrayDeque<String>()

    /**
     * 他说了一句话：里面有"我们之间"的东西就记下来。
     *
     * [context] 是这句之前的一两句，只用来消解"那次""那个人"这种指代。
     */
    fun observe(utterance: String, context: List<String> = emptyList()) {
        val text = utterance.trim()
        if (!BondRules.worthMining(text)) return
        val key = digest(text)
        if (seen.contains(key)) return
        seen.addLast(key)
        while (seen.size > 64) seen.removeFirst()

        if (!settings().runtime.chat().available) return

        scope.launch(Dispatchers.IO) {
            val bond = try {
                extract(text, context)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { FailureLog.record("bonds", e)
                return@launch
            }
            if (bond.isEmpty) return@launch
            if (bond.moment.isNotEmpty()) runCatching { store.rememberMoment(bond.moment) }
            if (bond.topic.isNotEmpty()) runCatching { store.rememberTopic(bond.topic) }
        }
    }

    private suspend fun extract(text: String, context: List<String>): Bond {
        val runtime = settings().runtime
        val client = llm.create(runtime.backgroundModel().copy(temperature = ModelTuning.MEMORY))
        val history = context.takeLast(2).joinToString("\n") { it.trim().take(120) }
        val user = buildString {
            if (history.isNotBlank()) append("前几句：\n").append(history).append("\n\n")
            append("他刚说：").append(text)
        }
        val response = client.complete(
            ChatRequest(
                listOf(
                    ChatMessage.system(BondRules.EXTRACT_PROMPT),
                    ChatMessage.user(user.take(MAX_INPUT_CHARS)),
                ),
                jsonMode = true,
            )
        )
        return BondRules.parse(response.text)
    }

    private fun digest(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
        .take(16)

    private companion object {
        const val MAX_INPUT_CHARS = 600
    }
}

/**
 * [BondMiner] 的纯逻辑：什么时候值得挖、挖出来的怎么收、怎么判重。
 *
 * 单独拎出来是因为这几条规则就是这个功能的全部正确性——
 * 挖错人、重复堆、把"回头聊"记成一条空话，都能在这里一条条钉死，不用起模型。
 */
internal object BondRules {
    /** 共同经历最多留这么多条：档案是给人回头看的，不是流水账。 */
    const val MAX_MOMENTS = 40

    /** 悬着的话题留这么多：再多回音也没法一件件问。 */
    const val MAX_TOPICS = 20

    /** 一条一句话，写不下就说明这件事还不够具体。 */
    const val MAX_CHARS = 28

    /**
     * 值得挖的最短长度。四个字的"嗯""好的""哈哈哈哈"不用起模型——
     * 这一层是唯一会额外调一次模型的地方，得挑着用。
     */
    const val MIN_CHARS = 8

    /** 悬着的信号：他说了以后要接着说的，才叫未完成的话题。 */
    private val LEADS = listOf(
        "改天", "下次", "回头", "过阵子", "有空", "以后", "等会儿",
        "还没来得及", "一直想说", "回头再说", "到时候",
        // 他也会用英文说话（真机上就打过 "I have a health check next Monday"），
        // 只认中文会把这一半的"我们之间"全漏掉。
        "next time", "later on", "someday", "one of these days", "have to tell you",
    )

    /** 两个人的信号：一起发生过的，才叫共同经历。 */
    private val SHARED = listOf(
        "第一次", "上次", "那天", "当时", "那时候", "后来", "我们一起",
        "记得", "陪我", "跟你", "和你", "咱", "之前我们",
        "remember when", "remember the", "last time", "that day", "together", "back then", "we were", "we talked",
    )

    private val PUNCT = charArrayOf(
        '，', '。', '、', '；', '：', '！', '？', ',', '.', ';', ':', '!', '?',
        '“', '”', '"', '‘', '’', '\'',
    )

    /**
     * 这句话值不值得起一次模型。
     *
     * 两层：短句直接放过（信息量不够），命中悬置词或共同词才挖。
     * 日常寒暄占绝大多数回合，挡在这里比挖完再扔便宜得多。
     */
    fun worthMining(text: String): Boolean {
        val value = text.trim()
        if (value.length < MIN_CHARS) return false
        val lower = value.lowercase()
        return LEADS.any { lower.contains(it) } || SHARED.any { lower.contains(it) }
    }

    /** 模型给的 JSON → 一条 [Bond]。两样都空就是没东西可记。 */
    fun parse(raw: String): Bond {
        val root = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return Bond()
        fun field(name: String): String =
            clean(root[name]?.jsonPrimitive?.content.orEmpty()).orEmpty()
        return Bond(moment = field("moment"), topic = field("topic"))
    }

    /**
     * 收成一条能存进档案的短句：折行、去掉竖线（格式里它是分隔符）、截到 [MAX_CHARS]。
     *
     * 太短（两个字）就不要——那不是一件事，是模型硬凑的。
     */
    fun clean(text: String): String? {
        val value = text.replace('\n', ' ').replace("|", "／").trim()
        if (value.length < 3) return null
        return value.take(MAX_CHARS).trim().ifEmpty { null }
    }

    /** 字面重合够多就算同一件事：模型每次都换个说法，说的还是那天那件事。 */
    fun same(a: String, b: String): Boolean {
        val x = normalize(a)
        val y = normalize(b)
        if (x.isEmpty() || y.isEmpty()) return false
        if (x == y) return true
        if (x.length < 4 || y.length < 4) return false
        return x.contains(y) || y.contains(x)
    }

    /** 存盘时按顺序挑：超上限就从最旧的开始丢。 */
    fun keep(list: List<String>, limit: Int): List<String> = list.takeLast(limit)

    /** 同上，话题带日期，单独一个口子。 */
    fun keepTopics(list: List<OpenTopic>, limit: Int = MAX_TOPICS): List<OpenTopic> = list.takeLast(limit)

    private fun normalize(text: String): String = text.filterNot { it.isWhitespace() || it in PUNCT }

    const val EXTRACT_PROMPT = """你在整理两个人的关系档案。只看他刚说的这句（加前几句），挑两样东西。

一、共同经历 moment：他们**一起**经历过的、以后能想起来的具体一刻。
- 必须是两个人都参与、都在场的。他自己一个人做的事不算。
- 要具体：时间、地点、动作、情绪转折，至少要有一样。
- 好的样子：「第一晚聊到三点，他那边在下雨」「一起把沙发挪到窗边」。
- 寒暄、一次性的吃喝（这顿吃了面）不算。

二、未完成的话题 topic：他提起来、但明显还悬着、以后要接着说的事。
- 只认他自己表示过"以后再说"的：改天、下次、回头、过阵子、还没来得及、等……
- 要能看出是什么事。只说「回头聊」而看不出内容的，不要。

规矩：
- 每样最多 1 条，没有就给空字符串。宁可空着，别硬凑。
- 不超过 22 字，用陈述句，不要出现「用户」「他说」「他告诉我」。
- 写成两个人之间的样子，不要写成旁白。
- 跟他本人有关的事（工作、城市、作息、喜好、答应的事）不归这里，那有另一份档案在记。
- 不确定是不是"一起"的，别写 moment。

只输出 JSON，不要别的话：
{"moment":"第一晚聊到三点，他那边在下雨","topic":"他要把小时候那件事讲给我听"}"""
}
