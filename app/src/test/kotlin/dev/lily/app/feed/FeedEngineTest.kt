package dev.lily.app.feed

import dev.lily.app.image.FeedPhotoKind
import dev.lily.app.image.ImageGenerationException
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.ImageSettings
import dev.lily.app.settings.ModelSettings
import dev.lily.app.settings.RoleSettings
import dev.lily.app.settings.roleSettings
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedEngineTest {
    @get:Rule val folder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun explicitPostIgnoresAutomaticGapButKeepsDailyCap() {
        val store = FeedStore(folder.root)
        store.add("刚自动发过一条", at(12), FeedStore.SOURCE_TEMPLATE)
        val engine = engine(store)

        // 自动发动态仍守 4 小时间隔。
        assertFalse(engine.shouldPost(at(13), store.posts.value))
        // 用户当面让她发，不再被刚发过的那条挡住。
        assertTrue(engine.shouldPostExplicit(at(13), store.posts.value))

        repeat(2) { store.add("今天第 ${it + 2} 条", at(14 + it), FeedStore.SOURCE_TEMPLATE) }
        // 每天上限仍然有效。
        assertFalse(engine.shouldPostExplicit(at(16), store.posts.value))
    }

    @Test
    fun postWithoutPhotoStaysPlainText() = kotlinx.coroutines.runBlocking {
        val store = FeedStore(folder.root)
        var generated = 0
        val engine = engine(store, generate = { _, _, _ ->
            generated++
            ByteArray(8)
        })

        val result = engine.post("今天去了书店", photo = null, explicit = true, at = at(10))

        val saved = result as FeedEngine.PostResult.Saved
        assertTrue(saved.post.images.isEmpty())
        assertEquals(0, generated)
        assertTrue(File(folder.root, "images").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun specifiedPhotoIsGeneratedAndAttached() = kotlinx.coroutines.runBlocking {
        val store = FeedStore(folder.root)
        val engine = engine(store, generate = { _, _, _ -> ByteArray(8) })

        val result = engine.post(
            "今天去了书店",
            photo = FeedEngine.PhotoSpec(FeedPhotoKind.SCENE, "书架和一杯茶"),
            explicit = true,
            at = at(10),
        )

        val saved = result as FeedEngine.PostResult.Saved
        assertEquals(listOf(FeedPhotoKind.SCENE), listOfNotNull(saved.photo?.kind))
        assertEquals(1, saved.post.images.size)
        assertTrue(File(saved.post.images.single()).isFile)
        assertEquals(1, store.posts.value.single().images.size)
    }

    @Test
    fun photoFailureIsReportedInsteadOfPostingPlainText() = kotlinx.coroutines.runBlocking {
        val store = FeedStore(folder.root)
        val engine = engine(store, generate = { _, _, _ ->
            throw ImageGenerationException("doubao-seedream-4-0", "HTTP 429：rate limited")
        })

        val result = engine.post(
            "今天去了书店",
            photo = FeedEngine.PhotoSpec(FeedPhotoKind.SCENE, "书架"),
            explicit = true,
            at = at(10),
        )

        val failed = result as FeedEngine.PostResult.Failed
        assertTrue("HTTP 429" in failed.reason, failed.reason)
        assertTrue(store.posts.value.isEmpty())
        assertTrue(File(folder.root, "images").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun facePhotoWithoutReferenceBecomesSceneAndSaysWhy() = kotlinx.coroutines.runBlocking {
        val store = FeedStore(folder.root)
        val engine = engine(store, generate = { _, _, _ -> ByteArray(8) })

        val result = engine.post(
            "今天去了书店",
            photo = FeedEngine.PhotoSpec(FeedPhotoKind.SELFIE, "举着手机自拍"),
            explicit = true,
            at = at(10),
        )

        val saved = result as FeedEngine.PostResult.Saved
        assertEquals(FeedPhotoKind.SCENE, assertNotNull(saved.photo).kind)
        assertTrue("外貌参考图" in saved.photo!!.note.orEmpty(), saved.photo.note)
    }

    @Test
    fun disabledImageIsAnExplicitFailureNotAPlainPost() = kotlinx.coroutines.runBlocking {
        val store = FeedStore(folder.root)
        val engine = engine(
            store,
            settings = { roleSettings(base = AppSettings(image = ImageSettings(enabled = false))) },
            generate = { _, _, _ -> ByteArray(8) },
        )

        val result = engine.post(
            "今天去了书店",
            photo = FeedEngine.PhotoSpec(FeedPhotoKind.SCENE, "书架"),
            explicit = true,
            at = at(10),
        )

        val failed = result as FeedEngine.PostResult.Failed
        assertTrue("发图没有开启" in failed.reason, failed.reason)
        assertTrue(store.posts.value.isEmpty())
    }

    @Test
    fun missingGeneratorIsAnExplicitFailure() = kotlinx.coroutines.runBlocking {
        val store = FeedStore(folder.root)
        val engine = engine(store, generate = null)

        val result = engine.post(
            "今天去了书店",
            photo = FeedEngine.PhotoSpec(FeedPhotoKind.SCENE, "书架"),
            explicit = true,
            at = at(10),
        )

        val failed = result as FeedEngine.PostResult.Failed
        assertTrue("没有可用的生图模型" in failed.reason, failed.reason)
        assertTrue(store.posts.value.isEmpty())
    }

    private fun engine(
        store: FeedStore,
        settings: () -> RoleSettings = {
            roleSettings(base = AppSettings(chat = ModelSettings(), image = ImageSettings(enabled = true)))
        },
        generate: (suspend (String, List<File>, String) -> ByteArray?)? = null,
    ): FeedEngine = FeedEngine(
        store = store,
        settings = settings,
        zone = zone,
        generate = generate,
    )

    private fun at(hour: Int): Long =
        ZonedDateTime.of(2026, 11, 22, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
}
