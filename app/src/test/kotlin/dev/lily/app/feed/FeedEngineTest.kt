package dev.lily.app.feed

import dev.lily.api.ChatRequest
import dev.lily.api.ChatResponse
import dev.lily.api.LlmClient
import dev.lily.app.life.LifeSettings
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.ModelSettings
import dev.lily.llm.LlmClientFactory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FeedEngineTest {
    @get:Rule val folder = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun userPostsDoNotUseCharactersAllowanceOrCooldown() = runBlocking {
        val store = FeedStore(folder.root)
        store.add("角色早些时候发的动态", at(8), FeedStore.SOURCE_TEMPLATE)
        repeat(FeedEngine.MAX_PER_DAY) { store.addMine("用户动态 $it", emptyList(), at(12)) }
        val engine = engine(this, store, now = at(12))

        val post = assertNotNull(engine.refreshNow())
        assertEquals(FeedStore.AUTHOR_HER, post.author)
        assertNull(engine.refreshNow())
    }

    @Test
    fun legacyCharacterPostsStillUseTheDailyLimit() = runBlocking {
        folder.root.resolve("posts.json").writeText(
            """{"posts":[{"id":"a","text":"早晨","at":${at(6)}},{"id":"b","text":"午前","at":${at(10)}},{"id":"c","text":"下午","at":${at(14)}}]}""",
        )
        val store = FeedStore(folder.root)
        assertEquals(FeedEngine.MAX_PER_DAY, store.posts.value.size)
        assertTrue(store.posts.value.all { it.author == FeedStore.AUTHOR_HER })

        assertNull(engine(this, store, now = at(22)).refreshNow())
    }

    @Test
    fun concurrentRefreshesOnlyRequestAndPublishOnePost() = runBlocking {
        val store = FeedStore(folder.root)
        val release = CompletableDeferred<Unit>()
        var modelCalls = 0
        val engine = engine(this, store, model = {
            if (++modelCalls == 1) release.await()
            ChatResponse("今天在书店读了几页书。")
        })

        val first = async(start = CoroutineStart.UNDISPATCHED) { engine.refreshNow() }
        assertTrue(engine.writing.value)
        val second = async(start = CoroutineStart.UNDISPATCHED) { engine.refreshNow() }
        assertEquals(1, modelCalls)
        release.complete(Unit)

        assertNotNull(first.await())
        assertNull(second.await())
        assertEquals(1, store.posts.value.size)
        assertFalse(engine.writing.value)
    }

    @Test
    fun cancellationReleasesGenerationWithoutPostingATemplate() = runBlocking {
        val store = FeedStore(folder.root)
        var modelCalls = 0
        val engine = engine(this, store, model = {
            if (++modelCalls == 1) awaitCancellation()
            ChatResponse("今天在书店读了几页书。")
        })

        val first = launch(start = CoroutineStart.UNDISPATCHED) { engine.refreshNow() }
        assertTrue(engine.writing.value)
        first.cancelAndJoin()
        assertTrue(store.posts.value.isEmpty())
        assertFalse(engine.writing.value)

        assertNotNull(engine.refreshNow())
        assertEquals(2, modelCalls)
    }

    @Test
    fun explicitPostIgnoresAutomaticGapButKeepsDailyCap() = runBlocking {
        val store = FeedStore(folder.root)
        store.add("刚自动发过一条", at(12), FeedStore.SOURCE_TEMPLATE)
        val engine = engine(this, store, now = at(12))

        // 自动发动态仍守 4 小时间隔。
        assertFalse(engine.shouldPost(at(13), store.posts.value))
        // 用户当面让她发，不再被刚发过的那条挡住。
        assertTrue(engine.shouldPostExplicit(at(13), store.posts.value))

        repeat(2) { store.add("今天第 ${it + 2} 条", at(14 + it), FeedStore.SOURCE_TEMPLATE) }
        // 每天上限仍然有效。
        assertFalse(engine.shouldPostExplicit(at(16), store.posts.value))
    }

    @Test
    fun refreshPublishesTextEvenWhenPhotoGenerationFails() = runBlocking {
        val store = FeedStore(folder.root)
        val engine = engine(
            this,
            store,
            model = {
                ChatResponse("""{"text":"傍晚在咖啡馆坐了一会儿。","photo":{"kind":"selfie","description":"窗边自拍"}}""")
            },
            generate = { _, _, _ -> null },
        )

        val post = assertNotNull(engine.refreshNow())
        assertEquals("傍晚在咖啡馆坐了一会儿。", post.text)
        assertTrue(post.images.isEmpty())
        assertEquals(1, store.posts.value.size)
        // 生图失败不留孤儿文件。
        assertTrue(store.imagesDir().listFiles().orEmpty().isEmpty())
    }

    private fun engine(
        scope: CoroutineScope,
        store: FeedStore,
        now: Long = at(12),
        model: (suspend () -> ChatResponse)? = null,
        generate: (suspend (prompt: String, references: List<java.io.File>, size: String) -> ByteArray?)? = null,
    ): FeedEngine = FeedEngine(
        store = store,
        settings = {
            dev.lily.app.settings.roleSettings(
                life = LifeSettings(city = "杭州", doing = "在书店看书"),
                base = AppSettings(
                    chat = if (model == null) ModelSettings() else ModelSettings(model = "test", apiKey = "test"),
                ),
            )
        },
        llm = LlmClientFactory { config ->
            object : LlmClient {
                override val config = config
                override suspend fun complete(request: ChatRequest) = checkNotNull(model).invoke()
            }
        },
        scope = scope,
        clock = { now },
        zone = zone,
        generate = generate,
    )

    private fun at(hour: Int): Long =
        ZonedDateTime.of(2026, 11, 22, hour, 0, 0, 0, zone).toInstant().toEpochMilli()
}
