package dev.lily.app.web

import android.util.Log
import dev.lily.app.settings.CapabilityTransport
import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.settings.VendorCapability
import dev.lily.llm.LlmClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.TimeUnit

/** 聊天里「联网搜索」与「读链接」的统一入口；具体走哪家由厂商整包决定。 */
interface WebCapability {
    suspend fun search(query: String): String
    suspend fun read(url: String): String
}

/** 按当前生效的整包挑实现；没接这一项就返回 null，聊天工具也会相应隐藏。 */
object WebCapabilityFactory {
    fun of(runtime: RuntimeCapabilities): WebCapability? {
        val search = runtime.of(VendorCapability.WEB_SEARCH)
        val read = runtime.of(VendorCapability.READ_URL)
        if (!search.available && !read.available) return null
        val searcher = when (search.transport) {
            CapabilityTransport.DEEPSEEK_SEARCH -> DeepSeekWeb(search.apiKey, search.baseUrl)
            CapabilityTransport.ARK_WEB_SEARCH -> ArkWeb(search.apiKey, search.baseUrl, search.model)
            else -> null
        }
        val reader = when (read.transport) {
            CapabilityTransport.DEEPSEEK_FETCH -> DeepSeekWeb(read.apiKey, read.baseUrl)
            else -> null
        }
        return object : WebCapability {
            override suspend fun search(query: String): String =
                searcher?.search(query) ?: throw IOException("这一家没有接入联网搜索。")

            override suspend fun read(url: String): String =
                reader?.read(url) ?: PageReader.read(url)
        }
    }
}

/**
 * DeepSeek 原生搜索与抓取：
 * - `POST /v1/tools/search`，body `{query, count, need_content}`，返回 `results[]`
 * - `POST /v1/tools/fetch`，body `{url}`，返回 `{title, content}`
 */
private class DeepSeekWeb(
    private val apiKey: String,
    baseUrl: String,
) : WebCapability {

    private val base = baseUrl.trim().trimEnd('/')
    private val client = LlmClients.sharedHttp.newBuilder()
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    override suspend fun search(query: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("query", query)
            .put("count", SEARCH_COUNT)
            // 摘要够模型判断了；正文留给 read，避免一次拉回一堆大页面。
            .put("need_content", false)
        val root = post("/v1/tools/search", body)
        val results = root.optJSONArray("results") ?: JSONArray()
        if (results.length() == 0) return@withContext "没有搜到「$query」的结果。"
        buildString {
            append("搜索「").append(query).append("」的结果：\n")
            for (i in 0 until minOf(results.length(), SEARCH_COUNT)) {
                val item = results.optJSONObject(i) ?: continue
                append(i + 1).append(". ").append(item.optString("title").ifBlank { "未命名页面" }).append("\n")
                append("   ").append(item.optString("url")).append("\n")
                val summary = item.optString("summary").ifBlank { item.optString("snippet") }
                if (summary.isNotBlank()) append("   ").append(summary.take(900)).append("\n")
                val site = item.optString("site_name")
                if (site.isNotBlank()) append("   来源：").append(site).append("\n")
                val date = item.optString("date")
                if (date.length >= 10) append("   时间：").append(date.take(10)).append("\n")
            }
        }.trim()
    }

    override suspend fun read(url: String): String = withContext(Dispatchers.IO) {
        val target = validUrl(url) ?: throw IllegalArgumentException("这不是一个可读取的网页链接：$url")
        val root = post("/v1/tools/fetch", JSONObject().put("url", target))
        val content = root.optString("content")
        if (content.isBlank()) throw IllegalStateException("这个链接没有可读的正文：$target")
        val title = root.optString("title")
        buildString {
            if (title.isNotBlank()) append("《").append(title).append("》\n")
            append(target).append("\n\n")
            append(content.take(MAX_PAGE_CHARS))
            if (content.length > MAX_PAGE_CHARS) append("\n……（后面还很长，先读到这里）")
        }
    }

    private fun post(path: String, body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url(base + path)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("DeepSeek ${path.substringAfterLast('/')} 失败（${response.code}）：${errorMessage(text)}")
            }
            return JSONObject(text)
        }
    }

    private companion object {
        const val SEARCH_COUNT = 6
        const val MAX_PAGE_CHARS = 12_000
    }
}

/**
 * 火山方舟：搜索走 Chat API 的 `web_search_options`（内置联网搜索）。
 *
 * 方舟没有单页解析的 REST 接口，读链接用通用抓取补上。
 */
private class ArkWeb(
    private val apiKey: String,
    baseUrl: String,
    private val model: String,
) : WebCapability {

    private val base = baseUrl.trim().trimEnd('/')
    private val client = LlmClients.sharedHttp.newBuilder()
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    override suspend fun search(query: String): String = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("model", model)
            .put("temperature", 0)
            .put("max_completion_tokens", 900)
            .put(
                "messages",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put(
                            "content",
                            "联网搜索：$query\n" +
                                "用三到五条结果回答，每条按「要点 | 来源链接」写一行；" +
                                "没有搜到就直说没有。",
                        ),
                ),
            )
            // 空对象即开启内置联网搜索；这是方舟 Chat API 的官方开关。
            .put("web_search_options", JSONObject())
        val root = post(body)
        val message = root.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")
            ?: throw IOException("方舟联网搜索没有返回内容")
        val content = message.optString("content")
        if (content.isBlank()) throw IOException("方舟联网搜索没有返回内容")
        val links = linksOf(message)
        buildString {
            append("搜索「").append(query).append("」：\n")
            append(content.trim())
            if (links.isNotEmpty()) {
                append("\n\n来源：\n")
                links.forEach { append("- ").append(it).append("\n") }
            }
        }.trim()
    }

    override suspend fun read(url: String): String = withContext(Dispatchers.IO) {
        // 方舟没有网页解析的 REST 接口；用通用抓取保证「读链接」这项整包不缺。
        PageReader.read(url)
    }

    private fun post(body: JSONObject): JSONObject {
        val request = Request.Builder()
            .url("$base/chat/completions")
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IOException("方舟联网搜索失败（${response.code}）：${errorMessage(text)}")
            }
            return JSONObject(text)
        }
    }

    /** 从 message.annotations 里取引用链接；字段形态各版本略有差异，能取到就取。 */
    private fun linksOf(message: JSONObject): List<String> {
        val annotations = message.optJSONArray("annotations") ?: return emptyList()
        val links = LinkedHashSet<String>()
        for (i in 0 until annotations.length()) {
            val item = annotations.optJSONObject(i) ?: continue
            val direct = item.optString("url")
            if (direct.startsWith("http")) links.add(direct)
            val citation = item.optJSONObject("url_citation")
            val nested = citation?.optString("url").orEmpty()
            if (nested.startsWith("http")) links.add(nested)
        }
        return links.toList()
    }

    private companion object {
        val JSON = "application/json".toMediaType()
    }
}

/** 通用网页抓取：只给方舟包补「读链接」这一项，不依赖任何第三方服务。 */
private object PageReader {

    private val client = LlmClients.sharedHttp.newBuilder()
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun read(url: String): String = withContext(Dispatchers.IO) {
        val target = validUrl(url) ?: throw IllegalArgumentException("这不是一个可读取的网页链接：$url")
        val request = Request.Builder()
            .url(target)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) Lily/1.0")
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.8,*/*;q=0.5")
            .get()
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("读取网页失败（${response.code}）：$target")
            val type = response.header("Content-Type").orEmpty()
            if (type.startsWith("application/pdf") || type.startsWith("image/")) {
                throw IOException("这个链接不是网页正文（$type），暂时读不了：$target")
            }
            val body = response.body?.string().orEmpty()
            val text = if (type.contains("html", ignoreCase = true) || body.trimStart().startsWith("<")) {
                htmlToText(body)
            } else {
                body
            }
            if (text.isBlank()) throw IOException("这个链接没有可读的正文：$target")
            buildString {
                append(target).append("\n\n")
                append(text.take(MAX_CHARS))
                if (text.length > MAX_CHARS) append("\n……（后面还很长，先读到这里）")
            }
        }
    }

    private fun htmlToText(html: String): String {
        var s = html
            .replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
            .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
            .replace(Regex("(?is)<noscript[^>]*>.*?</noscript>"), " ")
            .replace(Regex("(?is)<!--.*?-->"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li|h[1-6]|tr|section|article)>"), "\n")
            .replace(Regex("(?is)<[^>]+>"), " ")
        s = s.replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
        s = s.replace(Regex("[\\t\\x0B\\f\\r]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .replace(Regex(" {2,}"), " ")
        return s.trim()
    }

    private const val MAX_CHARS = 12_000
}

private val JSON = "application/json".toMediaType()

private fun validUrl(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty() || text.length > 8_192) return null
    return try {
        val uri = URI(text)
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        uri.toASCIIString()
    } catch (e: Exception) {
        Log.w("Lily", "web: invalid url ${text.take(80)}")
        null
    }
}

/** OpenAI 兼容错误体里的一句可读原因。 */
private fun errorMessage(body: String): String = try {
    val root = JSONObject(body)
    root.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
        ?: root.optString("message").takeIf { it.isNotBlank() }
        ?: body.take(200)
} catch (e: Exception) {
    body.take(200).ifBlank { "没有返回内容" }
}
