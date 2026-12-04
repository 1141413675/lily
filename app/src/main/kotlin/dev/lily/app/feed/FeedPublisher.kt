package dev.lily.app.feed

import dev.lily.app.media.PhotoStore
import java.io.File

/**
 * 「发一条动态」是一个事务：附件先复制进图片目录，再落文字，成功后通知记忆。
 *
 * 以前这套顺序和失败清理写在界面里（先落文字、再补图、失败再删孤儿图），
 * 换个入口（工具、自动发帖）就得再写一遍，漏一步就会留下没人引用的图片，
 * 或者把「动态没存上」误报成「图片没发出去」。现在界面只负责发起和展示结果。
 */
class FeedPublisher(
    private val store: FeedStore,
    private val photos: PhotoStore,
    /** 动态真正落库之后才回调：抽取记忆；互动由角色自己在对话里决定。 */
    private val onPublished: (FeedStore.Post) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
) {

    /** 用户选中的附件：把内容复制进动态图片目录，读不出来返回 null，不留半截文件。 */
    fun interface AttachmentSource {
        fun copyTo(directory: File): File?
    }

    sealed interface Result {
        data class Saved(val post: FeedStore.Post) : Result

        /** 有附件读不进来：已复制的图都清掉了，文字也没有落库。 */
        data object AttachmentFailed : Result

        /** 动态没能落库：已复制的图都清掉了。 */
        data object StoreFailed : Result

        /** 没文字也没图，什么都没发生。 */
        data object Empty : Result
    }

    /**
     * 发布用户动态。
     *
     * 失败语义是分开的：[Result.AttachmentFailed] 只表示附件读不出来；
     * 动态没存上是 [Result.StoreFailed]，界面不能把它说成图片的问题。
     * 两种情况都会把已经复制进来的图删掉，不留孤儿。
     */
    fun publishMine(text: String, attachments: List<AttachmentSource>): Result {
        if (text.isBlank() && attachments.isEmpty()) return Result.Empty
        val staged = mutableListOf<File>()
        var committed = false
        try {
            for (source in attachments.take(FeedStore.MAX_IMAGES)) {
                val file = source.copyTo(store.imagesDir()) ?: return Result.AttachmentFailed
                staged += file
            }
            val post = store.addMine(text, staged.map { it.absolutePath }, clock())
                ?: return Result.StoreFailed
            committed = true
            onPublished(post)
            return Result.Saved(post)
        } finally {
            if (!committed) staged.forEach { photos.delete(it.absolutePath) }
        }
    }
}
