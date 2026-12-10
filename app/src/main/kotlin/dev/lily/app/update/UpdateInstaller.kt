package dev.lily.app.update

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** 下载或安装失败；[message] 可以直接展示给用户。 */
class UpdateException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 下载并用系统安装器安装新版本。
 *
 * APK 落在应用私有目录 `files/updates/`，由 [FileProvider] 以 `content://` 暴露；
 * 安装前先比对包名与签名，签名不一致时直接给出原因，而不是让系统安装器弹一句看不懂的错误。
 */
class UpdateInstaller(private val context: Context) {
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** 「安装未知应用」的系统设置页。 */
    fun installPermissionIntent(): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** 下载到应用私有目录。失败抛 [UpdateException]，message 带原因（网络、空间、文件为空）。 */
    fun download(info: UpdateInfo): File {
        val dir = File(context.filesDir, "updates").apply { mkdirs() }
        // 资产名来自远端，只取文件名，避免带路径分隔符写出目录。
        val fallbackName = "lily-${info.versionName}.apk"
        val fileName = File(info.apkName.ifBlank { fallbackName }).name.ifBlank { fallbackName }
        val target = File(dir, fileName)
        // 上一次没装成的旧包不占地方。
        dir.listFiles()?.forEach { old -> if (old.isFile && old != target) old.delete() }
        val request = Request.Builder()
            .url(info.apkUrl)
            .header("User-Agent", "lily-android")
            .build()
        try {
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw UpdateException("下载失败：HTTP ${response.code}")
                }
                val body = response.body ?: throw UpdateException("下载失败：响应为空")
                val expected = body.contentLength().takeIf { it > 0 } ?: info.apkSize
                if (expected > 0) {
                    val free = dir.usableSpace
                    if (free in 1 until expected) {
                        throw UpdateException(
                            "存储空间不足：需要约 ${formatBytes(expected)}，可用 ${formatBytes(free)}",
                        )
                    }
                }
                body.byteStream().use { input ->
                    FileOutputStream(target).use { output -> input.copyTo(output) }
                }
            }
        } catch (e: UpdateException) {
            throw e
        } catch (e: IOException) {
            throw UpdateException("下载失败：${e.message ?: e::class.simpleName}", e)
        }
        if (target.length() <= 0L) throw UpdateException("下载失败：文件为空")
        return target
    }

    /**
     * 安装前校验包名与签名。
     *
     * 返回 null 表示可以交给系统安装器；否则返回可展示的原因（签名不一致、包名不符、无法解析）。
     */
    fun verifyApk(file: File): String? {
        val manager = context.packageManager
        @Suppress("DEPRECATION")
        val archive = manager.getPackageArchiveInfo(
            file.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return "安装包无法解析，可能下载不完整"
        if (archive.packageName != context.packageName) {
            return "安装包属于 ${archive.packageName}，不是本应用"
        }
        val remote = archive.signingInfo?.apkContentsSigners
            ?.map { it.toByteArray().sha256() }
            ?.toSet()
            .orEmpty()
        @Suppress("DEPRECATION")
        val local = manager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo?.apkContentsSigners
            ?.map { it.toByteArray().sha256() }
            ?.toSet()
            .orEmpty()
        if (remote.isEmpty() || local.isEmpty()) {
            return "无法读取签名信息，不能确认能否覆盖安装"
        }
        return if (remote == local) null else "下载的 APK 与已安装版本签名不一致，系统会拒绝覆盖安装"
    }

    /** 交给系统安装器的 Intent；调用方负责处理 Activity 结果。 */
    fun installIntent(file: File): Intent {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun ByteArray.sha256(): String =
        MessageDigest.getInstance("SHA-256").digest(this).joinToString("") { "%02x".format(it) }
}

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.0f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
