package dev.lily.app.device

import dev.lily.device.SongCandidate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * 搜歌。
 *
 * 用的是 **iTunes 官方公开接口**（`itunes.apple.com/search`）：
 * - 不用申请任何 Key，不用登录，不碰任何私有接口
 * - 返回的结果带 30 秒试听直链（`previewUrl`）——这是**唯一**能直接出声的路
 *
 * 为什么不接国内的音乐平台：
 * - 网易云的播放地址要登录态，公开接口只有搜索、拿不到可播的音频
 * - 抖音系的接口要签名，第三方调不通
 * - 汽水的曲库在应用私有目录里，`MediaBrowserService` 又要它自己签名的权限，连不上
 *
 * 所以：**能播的是 iTunes 试听片段**（三十秒），不是整首歌。
 * 这是能力边界，不是偷工减料——想听整首，还是让用户在音乐 App 里放。
 *
 * ## 为什么是台湾区
 *
 * CN 区（大陆）实测**搜不到任何歌曲**——接口返回 0 条。
 * 台湾区反而最全：中文歌返回原名（繁体），欧美歌也返回原名，
 * 且结果按「正片优先」排序。繁体由 [dev.lily.device.SongPicker] 归一成简体再比对。
 */
class SongSearchClient(
    private val http: OkHttpClient,
    private val country: String = "TW",
    /** 备用区：主区搜不到时再试一个。 */
    private val fallbackCountry: String = "US",
    /** 测试时指向本地 MockWebServer；生产留空走官方域名。 */
    private val hostOverride: String = "",
) {

    /**
     * 搜歌。
     *
     * @param query 歌名，可能带歌手（「稻香 周杰伦」）
     * @param limit 最多取几个结果
     */
    suspend fun search(query: String, limit: Int = 12): List<SongCandidate> =
        withContext(Dispatchers.IO) {
            val keyword = query.trim()
            if (keyword.isEmpty()) return@withContext emptyList()
            val primary = searchIn(keyword, country, limit)
            if (primary.isNotEmpty()) return@withContext primary
            // 主区没有就换个区再试一次——有些歌只在某个区的商店上架。
            if (fallbackCountry.isNotEmpty() && fallbackCountry != country) {
                searchIn(keyword, fallbackCountry, limit)
            } else {
                emptyList()
            }
        }

    private fun searchIn(keyword: String, country: String, limit: Int): List<SongCandidate> {
        val base = if (hostOverride.isNotEmpty()) {
            "http://$hostOverride/search"
        } else {
            "https://itunes.apple.com/search"
        }
        val url = base.toHttpUrl().newBuilder()
            .addQueryParameter("term", keyword)
            .addQueryParameter("media", "music")
            .addQueryParameter("entity", "song")
            .addQueryParameter("country", country)
            .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
            .build()
        val request = Request.Builder().url(url).get().build()
        return runCatching {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                parseResults(response.body?.string().orEmpty())
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 解析结果。
     *
     * 只留真正是「一首歌」的条目：Apple Music 里有些条目是专辑或书，
     * 它们的 `previewUrl` 为空，播不出来。
     */
    private fun parseResults(body: String): List<SongCandidate> {
        if (body.isBlank()) return emptyList()
        val root = runCatching { JSONObject(body) }.getOrNull() ?: return emptyList()
        val results = root.optJSONArray("results") ?: return emptyList()
        val out = ArrayList<SongCandidate>(results.length())
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val kind = item.optString("kind")
            val wrapper = item.optString("wrapperType")
            if (kind.isNotEmpty() && kind != "song") continue
            if (wrapper.isNotEmpty() && wrapper != "track") continue
            val title = item.optString("trackName").trim()
            if (title.isEmpty()) continue
            val artist = item.optString("artistName").trim()
            val preview = item.optString("previewUrl").trim()
            out += SongCandidate(
                title = title,
                artist = artist,
                album = item.optString("collectionName").trim(),
                previewUrl = preview,
                artworkUrl = item.optString("artworkUrl100").trim(),
                durationMillis = item.optLong("trackTimeMillis"),
                linkUrl = item.optString("trackViewUrl").trim(),
            )
        }
        return out
    }
}
