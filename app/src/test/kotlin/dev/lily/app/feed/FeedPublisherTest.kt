package dev.lily.app.feed

import dev.lily.app.media.PhotoStore
import dev.lily.app.storage.Persistence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * 「发一条动态」是一个事务：先落图、再落文字；任一步失败都清掉已复制的图，
 * 界面拿到的失败原因必须和真实原因一致。
 */
class FeedPublisherTest {

    @Before
    fun resetPersistence() {
        Persistence.clearForTest()
    }

    private class TempFeed {
        val root: File = createTempDirectory("feed-publish").toFile()
        val store = FeedStore(File(root, "feed"))
        val photos = PhotoStore(File(root, "feed/images"))
        var clock = 1_000L
        val published = mutableListOf<String>()
        val publisher = FeedPublisher(
            store = store,
            photos = photos,
            onPublished = { published += it.id },
            clock = { clock },
        )

        fun source(bytes: String) = FeedPublisher.AttachmentSource { dir ->
            if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return@AttachmentSource null
            File(dir, "img-${bytes.hashCode()}.jpg").apply { writeText(bytes) }
        }

        fun brokenSource() = FeedPublisher.AttachmentSource { null }

        fun files(): List<File> = File(root, "feed/images").listFiles()?.filter { it.isFile }.orEmpty()

        fun close() = root.deleteRecursively()
    }

    @Test
    fun `text and attachments become one post`() {
        val feed = TempFeed()
        try {
            val result = feed.publisher.publishMine("今天去了海边", listOf(feed.source("a"), feed.source("b")))
            val saved = result as FeedPublisher.Result.Saved
            assertEquals("今天去了海边", saved.post.text)
            assertEquals(2, saved.post.images.size)
            assertEquals(1_000L, saved.post.at)
            assertEquals("落库成功后才通知回应与记忆", listOf(saved.post.id), feed.published)
            assertEquals(2, feed.files().size)
            assertEquals(2, FeedStore(File(feed.root, "feed")).posts.value.single().images.size)
        } finally {
            feed.close()
        }
    }

    @Test
    fun `attachment failure leaves no orphan image and no post`() {
        val feed = TempFeed()
        try {
            val result = feed.publisher.publishMine("发不出去", listOf(feed.source("ok"), feed.brokenSource()))
            assertEquals(FeedPublisher.Result.AttachmentFailed, result)
            assertTrue("这张不该落库", feed.store.posts.value.isEmpty())
            assertTrue("已复制的图要清掉", feed.files().isEmpty())
            assertTrue(feed.published.isEmpty())
        } finally {
            feed.close()
        }
    }

    @Test
    fun `store failure deletes copied images and is not reported as an attachment problem`() {
        val root = createTempDirectory("feed-store-fail").toFile()
        try {
            // 读不回来时 FeedStore 拒绝一切写入，模拟落库失败。
            File(root, "feed/posts.json").apply {
                parentFile?.mkdirs()
                writeText("{unfinished")
            }
            val store = FeedStore(File(root, "feed"))
            assertTrue(store.loadFailed.value)
            val photos = PhotoStore(File(root, "feed/images"))
            var published = 0
            val publisher = FeedPublisher(store, photos, onPublished = { published++ })

            val result = publisher.publishMine("存不上", listOf(FeedPublisher.AttachmentSource { dir ->
                if (!dir.isDirectory && !dir.mkdirs() && !dir.isDirectory) return@AttachmentSource null
                File(dir, "img-x.jpg").apply { writeText("x") }
            }))

            assertEquals(FeedPublisher.Result.StoreFailed, result)
            assertEquals(0, published)
            assertTrue(File(root, "feed/images").listFiles().orEmpty().none { it.isFile })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `empty draft changes nothing`() {
        val feed = TempFeed()
        try {
            assertEquals(FeedPublisher.Result.Empty, feed.publisher.publishMine("   ", emptyList()))
            assertTrue(feed.store.posts.value.isEmpty())
            assertTrue(feed.files().isEmpty())
            assertTrue(feed.published.isEmpty())
        } finally {
            feed.close()
        }
    }

    @Test
    fun `attaching to a missing or already illustrated post deletes the file`() {
        val feed = TempFeed()
        try {
            val orphan = File(feed.store.imagesDir().apply { mkdirs() }, "orphan.jpg").apply { writeText("x") }
            assertFalse(feed.store.attachImage("fd-missing", orphan.absolutePath))
            assertFalse("没人引用的图不能留下", orphan.exists())

            val post = requireNotNull(feed.store.addMine("纯文字", emptyList(), 1L))
            val first = File(feed.store.imagesDir(), "first.jpg").apply { writeText("1") }
            assertTrue(feed.store.attachImage(post.id, first.absolutePath))
            assertEquals(listOf(first.absolutePath), feed.store.posts.value.single().images)

            val second = File(feed.store.imagesDir(), "second.jpg").apply { writeText("2") }
            assertFalse("已有图就不再补", feed.store.attachImage(post.id, second.absolutePath))
            assertFalse(second.exists())
            assertEquals(listOf(first.absolutePath), feed.store.posts.value.single().images)
        } finally {
            feed.close()
        }
    }
}
