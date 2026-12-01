package dev.lily.app.media

import android.content.Context
import android.content.Intent
import android.net.Uri
import dev.lily.llm.LlmClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** 分享链接来自哪个音乐平台。 */
enum class MusicPlatform(val label: String) {
    QQ("QQ音乐"),
    NETEASE("网易云音乐"),
    QISHUI("汽水音乐"),
    KUGOU("酷狗音乐"),
    KUWO("酷我音乐"),
    MIGU("咪咕音乐"),
    SPOTIFY("Spotify"),
    APPLE_MUSIC("Apple Music"),
    YOUTUBE_MUSIC("YouTube Music"),
}

/**
 * 聊天里的一条音乐分享。
 *
 * 原始链接留在 [url]，卡片只显示歌名、歌手、封面与来源；
 * 点开走平台自己的深链，App 不在就退回网页。不做内置播放器。
 */
data class MusicShare(
    val platform: MusicPlatform,
    val url: String,
    val title: String = "",
    val artist: String = "",
    /** 本机缓存下来的封面路径；拿不到时卡片画一个音符占位。 */
    val coverFile: String = "",
    /** 平台内的歌曲标识：网易云数字 id、QQ 音乐 songmid、Spotify/YouTube 的 track id 等。 */
    val trackId: String = "",
    /** 聊天里除了链接之外的那句话；纯分享文案会被清空，不会重复显示。 */
    val caption: String = "",
)

/** 从一段聊天文字里认出各平台的分享链接。 */
object MusicShareParser {

    private val urlPattern = Regex("""https?://[^\s"'<>，。]+""")
    private val neteaseId = Regex("""[?&#]id=(\d+)""")
    private val qqMid = Regex("""/songDetail/([A-Za-z0-9]+)""")
    private val qqQueryMid = Regex("""[?&]songmid=([A-Za-z0-9]+)""")
    private val qqLegacyMid = Regex("""/song/([A-Za-z0-9]+)\.html""")
    private val qishuiId = Regex("""track_id=(\d+)""")
    private val qishuiPathId = Regex("""/song/(\d+)""")
    private val kugouId = Regex("""[?&]id=([A-Za-z0-9]+)""")
    private val kuwoId = Regex("""/(?:play_detail|yinyue|newh5app/play_detail)/(\d+)""")
    private val kuwoQueryId = Regex("""[?&]musicId=(\d+)""")
    private val miguQueryId = Regex("""[?&]id=(\d+)""")
    private val miguPathId = Regex("""/song/([A-Za-z0-9]+)""")
    private val spotifyId = Regex("""/track/([A-Za-z0-9]+)""")
    private val appleQueryId = Regex("""[?&]i=(\d+)""")
    private val applePathId = Regex("""/(?:album|song)/(?:[^/]+/)?(\d+)""")
    private val youtubeQueryId = Regex("""[?&]v=([A-Za-z0-9_-]+)""")
    private val youtubeShortId = Regex("""youtu\.be/([A-Za-z0-9_-]+)""")
    private val spaces = Regex("""\s+""")
    private val zeroWidth = Regex("""[\u200B-\u200F\uFEFF]""")
    private val sharePrefix = Regex("""分享\s*(.{1,30}?)\s*的\s*单曲""")
    private val shareSingle = Regex("""分享\s*单曲""")
    private val quotedTitle = Regex("""[《「]([^》」]{1,80})[》」]""")
    private val atTag = Regex("""@\S+""")
    private val brackets = Regex("""[()（）]""")
    private val punctuation = Regex("""[\s:：\-—–|·,，.。!！?？]+""")
    private val leadingDashes = Regex("""^[\s\-—–:：|·]+""")
    private val leadingDashesPlain = Regex("""^[\s:：\-—–|·]+""")
    private val artistCut = Regex("""[\s@（(].*$""")
    private val dashSplit = Regex("""^(.{1,60}?)\s*[-—–]\s*(.{1,40})$""")

    /** 不是音乐分享就返回 null，消息仍然按普通文字气泡显示。 */
    fun detect(text: String): MusicShare? {
        val cleaned = text.replace(zeroWidth, "")
        // 酷狗等平台的分享文案常把「（@酷狗音乐）」紧贴在链接后面，不能当成链接的一部分。
        val raw = urlPattern.find(cleaned)?.value
            ?.substringBefore('（')
            ?.trimEnd('.', ',', '，', '。', ')', '）', '】', ']', '》')
            ?: return null
        val platform = platformOf(raw) ?: return null
        val id = idOf(platform, raw)
        val rest = cleaned.replace(raw, " ").replace(spaces, " ").trim()
        val (title, artist) = names(rest)
        // 附言如果只剩歌名或歌手，卡片里已经显示，不再重复一行。
        val caption = captionOf(rest, artist).takeIf { it.isNotBlank() && it != title && it != artist }.orEmpty()
        return MusicShare(
            platform = platform,
            url = raw,
            title = title,
            artist = artist,
            trackId = id,
            caption = caption,
        )
    }

    /**
     * 链接之外真正想说的那句。
     *
     * 分享文案本身（「分享单曲《晴天》- 周杰伦」）在卡片里已经拆成歌名和歌手，
     * 这里把书名号、分享前缀、平台署名去掉；剩下的才当成附言显示。
     */
    internal fun captionOf(raw: String, artist: String = ""): String {
        var cleaned = raw
            .replace(zeroWidth, "")
            .replace(sharePrefix, " ")
            .replace(shareSingle, " ")
            .replace(quotedTitle, " ")
            .replace(atTag, " ")
            .replace(brackets, " ")
            .replace(punctuation, " ")
            .trim()
        // 歌手名已经在卡片里单独显示，附言里不再重复。
        if (artist.isNotBlank()) cleaned = cleaned.replace(artist, " ").trim()
        return cleaned.replace(spaces, " ").take(60)
    }

    internal fun platformOf(url: String): MusicPlatform? = when {
        url.contains("music.163.com", ignoreCase = true) || url.contains("163cn.tv", ignoreCase = true) ->
            MusicPlatform.NETEASE
        url.contains("y.qq.com", ignoreCase = true) || url.contains("i.y.qq.com", ignoreCase = true) ||
            url.contains("c6.y.qq.com", ignoreCase = true) ->
            MusicPlatform.QQ
        url.contains("qishui", ignoreCase = true) ->
            MusicPlatform.QISHUI
        url.contains("kugou.com", ignoreCase = true) ->
            MusicPlatform.KUGOU
        url.contains("kuwo.cn", ignoreCase = true) ->
            MusicPlatform.KUWO
        url.contains("migu.cn", ignoreCase = true) ->
            MusicPlatform.MIGU
        url.contains("open.spotify.com", ignoreCase = true) || url.contains("spotify.link", ignoreCase = true) ||
            url.contains("spoti.fi", ignoreCase = true) ->
            MusicPlatform.SPOTIFY
        url.contains("music.apple.com", ignoreCase = true) || url.contains("itunes.apple.com", ignoreCase = true) ->
            MusicPlatform.APPLE_MUSIC
        url.contains("music.youtube.com", ignoreCase = true) || url.contains("youtube.com", ignoreCase = true) ||
            url.contains("youtu.be", ignoreCase = true) ->
            MusicPlatform.YOUTUBE_MUSIC
        else -> null
    }

    internal fun idOf(platform: MusicPlatform, url: String): String = when (platform) {
        MusicPlatform.NETEASE -> neteaseId.find(url)?.groupValues?.get(1).orEmpty()
        MusicPlatform.QQ -> qqMid.find(url)?.groupValues?.get(1)
            ?: qqQueryMid.find(url)?.groupValues?.get(1)
            ?: qqLegacyMid.find(url)?.groupValues?.get(1)
            ?: ""
        MusicPlatform.QISHUI -> qishuiId.find(url)?.groupValues?.get(1)
            ?: qishuiPathId.find(url)?.groupValues?.get(1)
            ?: ""
        MusicPlatform.KUGOU -> kugouId.find(url)?.groupValues?.get(1).orEmpty()
        MusicPlatform.KUWO -> kuwoId.find(url)?.groupValues?.get(1)
            ?: kuwoQueryId.find(url)?.groupValues?.get(1)
            ?: ""
        MusicPlatform.MIGU -> miguQueryId.find(url)?.groupValues?.get(1)
            ?: miguPathId.find(url)?.groupValues?.get(1)
            ?: ""
        MusicPlatform.SPOTIFY -> spotifyId.find(url)?.groupValues?.get(1).orEmpty()
        MusicPlatform.APPLE_MUSIC -> appleQueryId.find(url)?.groupValues?.get(1)
            ?: applePathId.find(url)?.groupValues?.get(1)
            ?: ""
        MusicPlatform.YOUTUBE_MUSIC -> youtubeQueryId.find(url)?.groupValues?.get(1)
            ?: youtubeShortId.find(url)?.groupValues?.get(1)
            ?: ""
    }

    /**
     * 从分享文案里取歌名与歌手。
     *
     * 各家文案大致同一形状：
     * - 网易云：`分享单曲《晴天》- 周杰伦 (@网易云音乐)`
     * - QQ 音乐 / 酷狗：`分享周杰伦的单曲《晴天》: https://...`
     * - 汽水音乐：`《山水一程》@汽水音乐 https://...`
     * - 酷我：`分享单曲《Remedy》- 蔡徐坤 https://...`
     * 取不到就退回「去掉分享前缀后的那一小段」，不硬编歌名。
     */
    internal fun names(raw: String): Pair<String, String> {
        val text = raw.replace(zeroWidth, "")
        val titleMatch = quotedTitle.find(text)
        val title = titleMatch?.groupValues?.get(1)?.trim().orEmpty()
        val artistBefore = sharePrefix.find(text)?.groupValues?.get(1)?.trim().orEmpty()
        val after = if (titleMatch != null) text.substring(titleMatch.range.last + 1) else text
        val artistAfter = after
            .replace(leadingDashes, "")
            .replace(artistCut, "")
            .trim()
        if (title.isNotBlank()) return title.take(80) to artistBefore.ifBlank { artistAfter }.take(40)

        // 没有书名号：按「歌名 - 歌手」拆；拆不开就整段当歌名。
        val plain = text
            .replace(shareSingle, "")
            .replace(leadingDashesPlain, "")
            .trim()
        val dash = dashSplit.find(plain)
        if (dash != null) return dash.groupValues[1].trim() to dash.groupValues[2].trim()
        return plain.take(40).trim() to ""
    }
}

/**
 * 把分享卡片补成「有封面、有歌名、有歌手」。
 *
 * 先用文案里能读到的信息垫底，再去平台公开的详情接口补；接口不通就停在垫底版本，
 * 卡片照样能点开，不会因为网络问题退回一条裸链接。
 */
class MusicShareLoader(
    context: Context,
    private val http: OkHttpClient = LlmClients.sharedHttp,
) {
    private val coversDir = File(context.cacheDir, "music-covers")
    private val cache = ConcurrentHashMap<String, MusicShare>()

    suspend fun load(share: MusicShare): MusicShare = withContext(Dispatchers.IO) {
        // 同一首歌被转来转去：封面与歌曲信息复用，附言仍取这一次这句话。
        cache[share.url]?.let { return@withContext it.copy(caption = share.caption) }
        val enriched = runCatching { enrich(share) }.getOrDefault(share)
        // 歌名和封面都没补上（多半是网络没通）就先不缓存，下次进聊天还能再试。
        if (enriched.title.isNotBlank() || enriched.coverFile.isNotBlank()) cache[share.url] = enriched
        enriched.copy(caption = share.caption)
    }

    private fun enrich(share: MusicShare): MusicShare {
        var url = share.url
        var id = share.trackId
        // 短链（163cn.tv / qishui.douyin.com / t1.kugou.com / spotify.link）先跟到最终地址。
        // 酷狗的分享 id 只是 chain，必须跟到分享页才拿得到歌曲 hash。
        if (id.isBlank() || share.platform == MusicPlatform.KUGOU) {
            url = resolve(url) ?: url
            id = MusicShareParser.idOf(share.platform, url).ifBlank { id }
        }
        // 汽水短链跳转后的地址带着 auto_play_bgm=1，浏览器打开会自动外放，换成干净的歌曲页。
        if (share.platform == MusicPlatform.QISHUI && id.isNotBlank()) {
            url = "https://music.douyin.com/qishui/share/track?track_id=$id"
        }
        val detailed = when (share.platform) {
            MusicPlatform.NETEASE -> netease(share, id)
            MusicPlatform.QQ -> qq(share, id)
            MusicPlatform.QISHUI -> qishui(share, id)
            MusicPlatform.KUGOU -> kugou(share, url)
            MusicPlatform.KUWO -> kuwo(share, id)
            MusicPlatform.MIGU -> migu(share)
            MusicPlatform.SPOTIFY -> spotify(share, url)
            MusicPlatform.APPLE_MUSIC -> apple(share, id)
            MusicPlatform.YOUTUBE_MUSIC -> youtube(share, id)
        }.copy(url = url, trackId = id)
        val cover = cacheCover(detailed.coverFile, coverReferer(share.platform))
        return detailed.copy(coverFile = cover)
    }

    private fun netease(base: MusicShare, id: String): MusicShare {
        if (id.isBlank()) return base
        val body = get("https://music.163.com/api/song/detail?ids=[$id]") ?: return base
        val song = JSONObject(body).optJSONArray("songs")?.optJSONObject(0) ?: return base
        val title = song.optString("name").trim().ifBlank { base.title }
        val artists = joiner(song.optJSONArray("artists"))
        val cover = song.optJSONObject("album")?.optString("picUrl").orEmpty()
            .replaceFirst("http://", "https://")
        return base.copy(title = title, artist = artists.ifBlank { base.artist }, coverFile = cover)
    }

    private fun qq(base: MusicShare, mid: String): MusicShare {
        if (mid.isBlank()) return base
        val url = "https://c.y.qq.com/v8/fcg-bin/fcg_play_single_song.fcg?songmid=$mid&format=json"
        val body = get(url, referer = "https://y.qq.com/") ?: return base
        val song = JSONObject(body).optJSONArray("data")?.optJSONObject(0) ?: return base
        val title = song.optString("name").trim().ifBlank { base.title }
        val artists = joiner(song.optJSONArray("singer"))
        val albumMid = song.optJSONObject("album")?.optString("mid").orEmpty()
        val cover = if (albumMid.isBlank()) "" else "https://y.gtimg.cn/music/photo_new/T002R300x300M000$albumMid.jpg"
        return base.copy(title = title, artist = artists.ifBlank { base.artist }, coverFile = cover)
    }

    /** 汽水：歌曲页把歌名、歌手、封面写进了内嵌数据，读页面即可，不需要额外接口。 */
    private fun qishui(base: MusicShare, id: String): MusicShare {
        val pageUrl = if (id.isNotBlank()) "https://music.douyin.com/qishui/share/track?track_id=$id" else base.url
        val page = get(pageUrl) ?: return base
        val title = jsonField(page, "trackName").ifBlank {
            metaContent(page, "og:title")?.let { tag ->
                Regex("""[《「]([^》」]{1,80})[》」]""").find(tag)?.groupValues?.get(1)
                    ?: tag.substringBefore('@')
            }.orEmpty()
        }.trim().ifBlank { base.title }
        val artist = jsonField(page, "artistName").trim().ifBlank { base.artist }
        val cover = Regex(""""images"\s*:\s*\[\s*"(https?://[^"]+)"""")
            .find(page)?.groupValues?.get(1).orEmpty()
        return base.copy(title = title, artist = artist, coverFile = cover)
    }

    /**
     * 酷狗：分享页 → 页面里的歌曲 hash → 公开的 playInfo 接口。
     * 接口只稳定给歌名、歌手和歌手头像；专辑封面为空就留空，不拿头像冒充封面。
     */
    private fun kugou(base: MusicShare, pageUrl: String): MusicShare {
        val page = get(pageUrl) ?: return base
        val hash = Regex(""""hash"\s*:\s*"([A-Fa-f0-9]{32})"""")
            .find(page)?.groupValues?.get(1) ?: return base
        val body = get("https://m.kugou.com/app/i/getSongInfo.php?cmd=playInfo&hash=$hash") ?: return base
        val song = JSONObject(body)
        val title = song.optString("songName").trim().ifBlank { base.title }
        val artist = song.optString("author_name").trim().ifBlank { base.artist }
        val cover = song.optString("album_img").trim().replaceFirst("http://", "https://")
        return base.copy(title = title, artist = artist, coverFile = cover)
    }

    private fun kuwo(base: MusicShare, id: String): MusicShare {
        if (id.isBlank()) return base
        val url = "https://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId=$id"
        val body = get(url, referer = "https://m.kuwo.cn/") ?: return base
        val info = JSONObject(body).optJSONObject("data")?.optJSONObject("songinfo") ?: return base
        val title = info.optString("songName").trim().ifBlank { base.title }
        val artist = info.optString("artist").trim().ifBlank { base.artist }
        // img1.kwcdn.kuwo.cn 的证书和域名对不上，换成同图的 img1.kuwo.cn。
        val cover = info.optString("pic").trim()
            .replaceFirst("http://", "https://")
            .replace("kwcdn.kuwo.cn", "kuwo.cn")
            .replace("/240/", "/500/")
        return base.copy(title = title, artist = artist, coverFile = cover)
    }

    /**
     * 咪咕：网页和接口都改过几轮，没有稳定的按 id 查询入口。
     * 只有文案里带了歌名时才用公开搜索接口核对：歌名必须完全一致，
     * 文案里有歌手还要求歌手也对得上；匹配不唯一就放弃，不猜。
     */
    private fun migu(base: MusicShare): MusicShare {
        val title = base.title.trim()
        if (title.isBlank()) return base
        val url = "https://app.u.nf.migu.cn/pc/resource/song/item/search/v1.0" +
            "?text=${encode(title)}&pageSize=10"
        val body = get(url, referer = "https://music.migu.cn/") ?: return base
        val songs = runCatching { JSONArray(body) }.getOrNull() ?: return base
        val matches = (0 until songs.length()).mapNotNull { songs.optJSONObject(it) }
            .filter { it.optString("songName").trim() == title }
            .filter { song ->
                base.artist.isBlank() || singers(song).any { name ->
                    name == base.artist || name.contains(base.artist) || base.artist.contains(name)
                }
            }
        val song = matches.singleOrNull() ?: return base
        val artist = singers(song).joinToString(" / ").ifBlank { base.artist }
        val cover = song.optString("img1").trim().let { path ->
            if (path.startsWith("/")) "https://d.musicapp.migu.cn$path" else path
        }
        return base.copy(title = title, artist = artist, coverFile = cover)
    }

    /** Spotify 的 oEmbed 只给歌名和封面，歌手取不到就保留文案里的。 */
    private fun spotify(base: MusicShare, url: String): MusicShare {
        val body = get("https://open.spotify.com/oembed?url=${encode(url)}") ?: return base
        val json = JSONObject(body)
        val title = json.optString("title").trim().ifBlank { base.title }
        val cover = json.optString("thumbnail_url").trim()
        return base.copy(title = title, coverFile = cover)
    }

    private fun apple(base: MusicShare, id: String): MusicShare {
        if (id.isBlank()) return base
        // 链接里带哪个地区的店就用哪个，免得只在中国区查不到。
        val country = Regex("""music\.apple\.com/([a-z]{2})/""").find(base.url)
            ?.groupValues?.get(1) ?: "cn"
        val body = get("https://itunes.apple.com/lookup?id=$id&entity=song&country=$country") ?: return base
        val results = JSONObject(body).optJSONArray("results") ?: return base
        val rows = (0 until results.length()).mapNotNull { results.optJSONObject(it) }
        // 带 i= 的是单曲；只给专辑链接时退回专辑信息。
        val row = rows.firstOrNull { it.optString("wrapperType") == "track" } ?: rows.firstOrNull() ?: return base
        val title = row.optString("trackName").ifBlank { row.optString("collectionName") }
            .trim().ifBlank { base.title }
        val artist = row.optString("artistName").trim().ifBlank { base.artist }
        val cover = row.optString("artworkUrl100").replace("100x100", "600x600")
        return base.copy(title = title, artist = artist, coverFile = cover)
    }

    private fun youtube(base: MusicShare, id: String): MusicShare {
        val watch = if (id.isNotBlank()) "https://www.youtube.com/watch?v=$id" else base.url
        val body = get("https://www.youtube.com/oembed?url=${encode(watch)}&format=json") ?: return base
        val json = JSONObject(body)
        val title = json.optString("title").trim().ifBlank { base.title }
        // 自动生成的歌手频道叫「XXX - Topic」，去掉这层壳。
        val artist = json.optString("author_name").trim().removeSuffix(" - Topic").trim()
        val cover = json.optString("thumbnail_url").trim()
        return base.copy(title = title, artist = artist.ifBlank { base.artist }, coverFile = cover)
    }

    private fun joiner(array: JSONArray?): String = array?.let { arr ->
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.trim() }
            .filter { it.isNotEmpty() }
    }.orEmpty().joinToString(" / ")

    private fun singers(song: JSONObject): List<String> {
        val list = song.optJSONArray("singerList") ?: return emptyList()
        return (0 until list.length()).mapNotNull { list.optJSONObject(it)?.optString("name")?.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun jsonField(html: String, key: String): String =
        Regex(""""$key"\s*:\s*"([^"]*)"""").find(html)?.groupValues?.get(1).orEmpty()

    private fun metaContent(html: String, key: String): String? =
        Regex("""<meta[^>]*(?:property|name)\s*=\s*["']${Regex.escape(key)}["'][^>]*content\s*=\s*["']([^"']*)""")
            .find(html)?.groupValues?.get(1)

    /** 只取最终地址，不读正文；短链一跳就到歌曲页。 */
    private fun resolve(url: String): String? = runCatching {
        http.newCall(request(url)).execute().use { it.request.url.toString() }
    }.getOrNull()

    private fun get(url: String, referer: String? = null): String? = runCatching {
        http.newCall(request(url, referer)).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }.getOrNull()

    private fun request(url: String, referer: String? = null): Request = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .apply { referer?.let { header("Referer", it) } }
        .get()
        .build()

    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    private fun coverReferer(platform: MusicPlatform): String? = when (platform) {
        MusicPlatform.QQ -> "https://y.qq.com/"
        MusicPlatform.KUGOU -> "https://www.kugou.com/"
        else -> null
    }

    /** 封面落进缓存目录：卡片走本地文件，不依赖 Coil 的网络加载能力。 */
    private fun cacheCover(cover: String, referer: String?): String {
        if (cover.isBlank()) return ""
        val target = File(coversDir, hash(cover) + ".jpg")
        if (target.isFile && target.length() > 0) return target.absolutePath
        val bytes = runCatching {
            http.newCall(request(cover, referer)).execute().use { response ->
                if (!response.isSuccessful) return@use null
                val body = response.body ?: return@use null
                if (body.contentLength() > MAX_COVER_BYTES) return@use null
                body.bytes()
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return ""
        return runCatching {
            coversDir.mkdirs()
            target.writeBytes(bytes)
            target.absolutePath
        }.getOrDefault("")
    }

    private fun hash(value: String): String =
        MessageDigest.getInstance("MD5").digest(value.toByteArray())
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        const val MAX_COVER_BYTES = 4L * 1024 * 1024
    }
}

/** 点卡片：先试平台自己的深链，没装 App 就退回网页。没有核实过的深链不写。 */
object MusicShareLauncher {
    fun open(context: Context, share: MusicShare) {
        val id = share.trackId
        val deeplink = when (share.platform) {
            MusicPlatform.NETEASE -> id.takeIf { it.isNotBlank() }
                ?.let { "orpheum://music.163.com/song?id=$it" }
            MusicPlatform.QQ -> id.takeIf { it.isNotBlank() }?.let { mid ->
                runCatching { URLEncoder.encode("""{"songmid":"$mid","songid":0}""", "UTF-8") }
                    .getOrNull()?.let { "qqmusic://qq.com/ui/songDetail?p=$it" }
            }
            MusicPlatform.SPOTIFY -> id.takeIf { it.isNotBlank() }?.let { "spotify:track:$it" }
            MusicPlatform.YOUTUBE_MUSIC -> id.takeIf { it.isNotBlank() }?.let { "youtubemusic://watch?v=$it" }
            // 汽水、酷狗、酷我、咪咕、Apple Music 没有核实过的安卓深链：
            // 直接用它们自己的分享页，页面会引导打开 App。
            else -> null
        }
        val uris = listOfNotNull(deeplink) + share.url
        uris.forEach { candidate ->
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(candidate))
            if (runCatching { context.startActivity(intent) }.isSuccess) return
        }
    }
}
