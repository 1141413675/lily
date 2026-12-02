package dev.lily.app.feed

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

/**
 * 相册选中的图片：复制进动态图片目录。
 *
 * 这一步只负责「把一张图变成文件」；顺序与失败清理由 [FeedPublisher] 负责，
 * 界面不再关心自己复制了几张、失败后要删哪些。
 */
class UriAttachmentSource(
    private val context: Context,
    private val uri: Uri,
) : FeedPublisher.AttachmentSource {

    override fun copyTo(directory: File): File? {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) return null
        val file = runCatching { File.createTempFile("img-", ".jpg", directory) }.getOrNull() ?: return null
        val copied = runCatching {
            val input = context.contentResolver.openInputStream(uri) ?: return@runCatching false
            input.use { source ->
                FileOutputStream(file).use { output ->
                    val bytes = source.copyTo(output)
                    output.fd.sync()
                    bytes > 0
                }
            }
        }.getOrDefault(false)
        if (copied) return file
        runCatching { file.delete() }
        return null
    }
}
