package dev.lily.app.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 更新入口读取的固定地址：仓库最新一次正式 Release。 */
const val GITHUB_LATEST_RELEASE_API =
    "https://api.github.com/repos/1141413675/lily/releases/latest"

/** release 列表；只用来区分「仓库不可见」和「仓库可访问但还没有 release」。 */
const val GITHUB_RELEASES_API =
    "https://api.github.com/repos/1141413675/lily/releases"

/** GitHub Release 里我们关心的字段。 */
@Serializable
data class GithubRelease(
    @SerialName("tag_name") val tagName: String = "",
    val name: String = "",
    val body: String = "",
    @SerialName("html_url") val htmlUrl: String = "",
    @SerialName("draft") val draft: Boolean = false,
    @SerialName("prerelease") val prerelease: Boolean = false,
    val assets: List<GithubAsset> = emptyList(),
)

@Serializable
data class GithubAsset(
    val name: String = "",
    @SerialName("browser_download_url") val downloadUrl: String = "",
    val size: Long = 0,
)

/** 可以下载安装的版本信息。 */
data class UpdateInfo(
    /** Release 说明里显式声明的 versionCode；缺失时按版本名比较。 */
    val versionCode: Int?,
    val versionName: String,
    val notes: String,
    val htmlUrl: String,
    val apkUrl: String,
    val apkName: String,
    val apkSize: Long,
)

/** 失败分类；保留下来是为了后续定位，而不是只给用户看一句原始报错。 */
enum class UpdateErrorKind(val label: String) {
    NETWORK("网络失败"),
    REPO_NOT_FOUND("仓库不存在或未公开"),
    RATE_LIMITED("GitHub 限流"),
    SERVER("GitHub 服务异常"),
    PARSE("响应解析失败"),
    RELEASE_INVALID("发布内容不完整"),
}

/** 检查结果。失败也带着可直接展示的原因，不吞掉。 */
sealed interface UpdateCheck {
    data class Available(val info: UpdateInfo) : UpdateCheck
    data class UpToDate(val versionName: String) : UpdateCheck

    /**
     * 仓库能公开访问，但还没有已发布的正式 Release。
     *
     * 对应 GitHub `/releases/latest` 的 404：这是正常状态，不是错误。
     */
    data object NoRelease : UpdateCheck

    data class Failed(val kind: UpdateErrorKind, val reason: String) : UpdateCheck
}

/**
 * 版本比较规则。
 *
 * Android 只认 versionCode，但 GitHub Release 标签只有版本名，所以：
 * 1. 优先读 Release 说明里的 `versionCode: N`（CI 会写进去）；
 * 2. 没有就尝试从 APK 文件名里的 `-N.apk` 读；
 * 3. 都没有才退回语义化版本名比较，避免直接判定「有更新」。
 */
object UpdateVersion {
    fun stripPrefix(tag: String): String = tag.trim().removePrefix("v").removePrefix("V")

    fun versionCodeFromNotes(body: String): Int? =
        Regex("""(?im)^\s*versionCode\s*[:=]\s*(\d+)\s*$""")
            .find(body)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()

    fun versionCodeFromAsset(name: String): Int? =
        // 只认 `名字-1.0.0-7.apk` 这种显式追加的版本码；
        // 不能把 `lily-1.0.0.apk` 里的 `0` 当成版本码，点号是版本名的一部分。
        Regex("""(?:^|[-_])(\d+)\.apk$""", RegexOption.IGNORE_CASE)
            .find(name)
            ?.groupValues
            ?.get(1)
            ?.toIntOrNull()

    /** 语义化版本比较；[a] 比 [b] 新返回正数，旧返回负数，相同返回 0，非法返回 null。 */
    fun compareVersions(a: String, b: String): Int? {
        val left = parts(a) ?: return null
        val right = parts(b) ?: return null
        for (index in 0 until maxOf(left.size, right.size)) {
            val l = left.getOrElse(index) { 0 }
            val r = right.getOrElse(index) { 0 }
            if (l != r) return l.compareTo(r)
        }
        return 0
    }

    fun isNewer(remoteCode: Int?, remoteName: String, currentCode: Int, currentName: String): Boolean {
        val compared = compareVersions(remoteName, currentName)
        // 版本码相同不代表没更新：app/build.gradle.kts 里的 versionCode 目前是写死的 1，
        // 发布时只在 CI 里改了版本名，此时必须退回版本名比较，否则永远提示「已是最新」。
        if (remoteCode != null && remoteCode != currentCode) return remoteCode > currentCode
        return (compared ?: 0) > 0
    }

    private fun parts(version: String): List<Int>? {
        val cleaned = stripPrefix(version).substringBefore('-').substringBefore('+')
        if (cleaned.isBlank()) return null
        return cleaned.split('.').map { it.toIntOrNull() ?: return null }
    }
}

/**
 * 把一次 GitHub Release 响应解释成「有新版本 / 已最新 / 失败」。
 *
 * 提到单独的函数里，方便用假响应做单测，不需要起网络。
 */
fun parseRelease(release: GithubRelease, currentCode: Int, currentName: String): UpdateCheck {
    val versionName = UpdateVersion.stripPrefix(release.tagName).ifBlank { release.name.trim() }
    if (versionName.isBlank()) {
        return UpdateCheck.Failed(UpdateErrorKind.RELEASE_INVALID, "这个 Release 没有可识别的版本号")
    }
    val apk = release.assets.firstOrNull {
        it.name.endsWith(".apk", ignoreCase = true) && !it.name.contains("debug", ignoreCase = true)
    } ?: release.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }
    val remoteCode = UpdateVersion.versionCodeFromNotes(release.body)
        ?: apk?.let { UpdateVersion.versionCodeFromAsset(it.name) }

    if (!UpdateVersion.isNewer(remoteCode, versionName, currentCode, currentName)) {
        return UpdateCheck.UpToDate(versionName)
    }
    if (apk == null || apk.downloadUrl.isBlank()) {
        return UpdateCheck.Failed(UpdateErrorKind.RELEASE_INVALID, "最新版本 $versionName 没有可下载的 APK")
    }
    return UpdateCheck.Available(
        UpdateInfo(
            versionCode = remoteCode,
            versionName = versionName,
            notes = release.body.trim(),
            htmlUrl = release.htmlUrl,
            apkUrl = apk.downloadUrl,
            apkName = apk.name,
            apkSize = apk.size,
        ),
    )
}

/** 访问 GitHub Releases 的轻量客户端。 */
class UpdateClient(
    private val client: OkHttpClient = defaultUpdateHttpClient(),
    private val apiUrl: String = GITHUB_LATEST_RELEASE_API,
    private val releasesUrl: String = GITHUB_RELEASES_API,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    fun latest(currentCode: Int, currentName: String): UpdateCheck = try {
        client.newCall(request(apiUrl)).execute().use { response ->
            when {
                response.isSuccessful -> parseBody(response, currentCode, currentName)

                // 没有已发布 Release 时 GitHub 也返回 404，要和「仓库不存在」区分开。
                response.code == 404 -> resolveMissingLatest()

                response.code == 403 || response.code == 429 -> UpdateCheck.Failed(
                    UpdateErrorKind.RATE_LIMITED,
                    "GitHub 限流（HTTP ${response.code}），请稍后再试",
                )

                else -> UpdateCheck.Failed(
                    UpdateErrorKind.SERVER,
                    "GitHub 返回 HTTP ${response.code}",
                )
            }
        }
    } catch (e: IOException) {
        UpdateCheck.Failed(UpdateErrorKind.NETWORK, "网络错误：${e.message ?: e::class.simpleName}")
    }

    private fun parseBody(
        response: okhttp3.Response,
        currentCode: Int,
        currentName: String,
    ): UpdateCheck {
        val text = response.body?.string().orEmpty()
        if (text.isBlank()) return UpdateCheck.Failed(UpdateErrorKind.PARSE, "GitHub 返回了空响应")
        return try {
            parseRelease(json.decodeFromString<GithubRelease>(text), currentCode, currentName)
        } catch (e: SerializationException) {
            UpdateCheck.Failed(UpdateErrorKind.PARSE, "解析 GitHub 响应失败：${e.message ?: e::class.simpleName}")
        }
    }

    /**
     * `/releases/latest` 的 404 有两种含义：
     * 1. 仓库不存在或不可匿名访问；
     * 2. 仓库公开，但还没有已发布的正式 Release。
     *
     * 再读一次 release 列表来区分：列表能读（哪怕是空数组）说明仓库可见，只是还没有版本。
     * 这一步不再需要 token——仓库当前是公开的，匿名请求即可。
     */
    private fun resolveMissingLatest(): UpdateCheck = try {
        client.newCall(request(releasesUrl)).execute().use { response ->
            when {
                response.isSuccessful -> UpdateCheck.NoRelease
                response.code == 404 -> UpdateCheck.Failed(
                    UpdateErrorKind.REPO_NOT_FOUND,
                    "仓库不存在或无法公开访问（HTTP 404）",
                )
                response.code == 403 || response.code == 429 -> UpdateCheck.Failed(
                    UpdateErrorKind.RATE_LIMITED,
                    "GitHub 限流（HTTP ${response.code}），请稍后再试",
                )
                else -> UpdateCheck.Failed(
                    UpdateErrorKind.SERVER,
                    "GitHub 返回 HTTP ${response.code}",
                )
            }
        }
    } catch (e: IOException) {
        UpdateCheck.Failed(UpdateErrorKind.NETWORK, "网络错误：${e.message ?: e::class.simpleName}")
    }

    private fun request(url: String): Request = Request.Builder()
        .url(url)
        .header("Accept", "application/vnd.github+json")
        .header("User-Agent", "lily-android")
        .build()
}

private fun defaultUpdateHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()
