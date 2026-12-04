package dev.lily.app.feed

import dev.lily.agent.DayPart
import dev.lily.app.life.FeedTexts
import dev.lily.app.life.LifeSettings
import dev.lily.app.settings.AppSettings
import dev.lily.app.settings.SettingsForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.io.path.createTempDirectory

/** 动态流：点赞评论落盘、模板不越时段、收藏与关系状态。 */
class FeedTest {

    private val zone = ZoneId.of("Asia/Shanghai")
    private val life = LifeSettings(
        city = "杭州",
        doing = "在小书店选书",
        routine = "七点起，十一点半睡",
        pet = "一只叫年糕的橘猫",
        media = "在读《夜航西飞》",
        bio = "不太会安慰人，但会一直听",
    )

    private fun at(hour: Int, minute: Int = 0): Long =
        ZonedDateTime.of(2026, 11, 22, hour, minute, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun templateNeverUsesWrongGreeting() {
        DayPart.entries.forEach { part ->
            val text = FeedTexts.template(life, part, at(part.ordinal + 6))
            assertTrue("模板为空：$part", text.isNotBlank())
            FeedTexts.FORBIDDEN.forEach { word ->
                assertFalse("$part 模板出现「$word」：$text", text.contains(word))
            }
        }
    }

    @Test
    fun lateNightTemplateStaysUp() {
        val text = FeedTexts.template(life, DayPart.LATE_NIGHT, at(23, 30))
        assertTrue(text.contains("夜深") || text.contains("醒着") || text.contains("灯"))
        assertFalse(text.contains("早"))
    }

    @Test
    fun commentReplyQuotesUserAndRespectsPart() {
        val reply = FeedTexts.commentReply("那张图好看", DayPart.LATE_NIGHT)
        assertTrue(reply.contains("那张图好看"))
        FeedTexts.FORBIDDEN.forEach { word -> assertFalse(reply.contains(word)) }
        assertTrue(reply.contains("还没睡"))
    }

    @Test
    fun likesAndCommentsSurviveReload() {
        val dir = createTempDirectory("feed").toFile()
        val store = FeedStore(dir)
        val post = store.add("今天在书店待了一下午。", at(15), FeedStore.SOURCE_TEMPLATE)!!
        store.toggleLike(post.id)
        store.addComment(post.id, "你", "哪家书店？", at(16))

        val reloaded = FeedStore(dir).posts.value.single()
        assertEquals(1, reloaded.likes)
        assertTrue(reloaded.liked)
        assertEquals(1, reloaded.comments.size)
        assertEquals("哪家书店？", reloaded.comments.first().text)
    }

    @Test
    fun likeCanBeCancelledOnEitherAuthor() {
        val store = FeedStore(createTempDirectory("feed").toFile())
        val mine = store.addMine("我的动态", emptyList(), at(14))!!
        val hers = store.add("她的动态", at(15), FeedStore.SOURCE_TEMPLATE)!!

        listOf(mine.id, hers.id).forEach { id ->
            store.toggleLike(id)
            assertTrue(store.posts.value.first { it.id == id }.liked)
            assertEquals(1, store.posts.value.first { it.id == id }.likes)
            store.toggleLike(id)
            assertFalse(store.posts.value.first { it.id == id }.liked)
            assertEquals(0, store.posts.value.first { it.id == id }.likes)
        }
    }

    @Test
    fun repliesNestUnderTheirParentAndSurviveReload() {
        val dir = createTempDirectory("feed").toFile()
        val store = FeedStore(dir)
        val post = store.add("今天在书店待了一下午。", at(15), FeedStore.SOURCE_TEMPLATE)!!
        val root = store.addComment(post.id, "你", "哪家书店？", at(16))!!.comments.single()
        assertTrue(root.id.isNotBlank())
        assertNull(root.parentId)

        val reply = store.addComment(post.id, "你", "我也想问", at(17), root.id)!!.comments.last()
        assertEquals(root.id, reply.parentId)
        assertTrue(reply.id != root.id)

        // 回复一条回复时仍然只挂一级，父级回退到顶层评论。
        val deep = store.addComment(post.id, "她", "补一句", at(18), reply.id)!!.comments.last()
        assertEquals(root.id, deep.parentId)

        val reloaded = FeedStore(dir).posts.value.single()
        assertEquals(3, reloaded.comments.size)
        assertEquals(root.id, reloaded.comments[1].parentId)
        assertEquals(root.id, reloaded.comments[2].parentId)
    }

    @Test
    fun oldCommentsGetAStableAnchorWithoutParent() {
        val dir = createTempDirectory("feed").toFile()
        java.io.File(dir, "posts.json").writeText(
            """{"posts":[{"id":"old","text":"旧动态","at":1000,"comments":[{"who":"你","text":"嗯","at":1100}]}]}""",
        )
        val store = FeedStore(dir)
        val comment = store.posts.value.single().comments.single()
        assertTrue(comment.id.isNotBlank())
        assertNull(comment.parentId)
        // 旧评论补出的锚点必须是稳定的，重读后还能被回复引用。
        assertEquals(comment.id, FeedStore(dir).posts.value.single().comments.single().id)
        store.addComment("old", "你", "回一句", at(12), comment.id)
        val reloaded = FeedStore(dir).posts.value.single().comments.last()
        assertEquals(comment.id, reloaded.parentId)
    }

    @Test
    fun `life settings are not part of the global settings form`() {
        // 生活设定跟着角色走，不再经由全局表单保存。
        val saved = SettingsForm.of(AppSettings()).toSettings()
        assertNotNull(saved)
        assertEquals(AppSettings().chat, saved!!.chat)
    }

    @Test
    fun oldPostsLoadAsHerAndAlreadyChecked() {
        val dir = createTempDirectory("feed").toFile()
        java.io.File(dir, "posts.json").writeText(
            """{"posts":[{"id":"old","text":"旧动态","at":1000,"likes":2,"liked":true,"comments":[{"who":"你","text":"嗯","at":1100}]}]}""",
        )
        val post = FeedStore(dir).posts.value.single()
        assertEquals(FeedStore.AUTHOR_HER, post.author)
        assertTrue(post.images.isEmpty())
        assertTrue(post.memoryChecked)
        assertEquals(1, post.comments.size)
    }

    @Test
    fun mineSurvivesReloadWithImagesAndMemory() {
        val dir = createTempDirectory("feed").toFile()
        val images = java.io.File(dir, FeedStore.IMAGE_DIR).apply { mkdirs() }
        val image = java.io.File(images, "one.jpg").apply { writeText("x") }
        val store = FeedStore(dir)
        val post = store.addMine("下班路上拍的。", listOf(image.absolutePath), at(18))!!
        assertEquals(FeedStore.AUTHOR_ME, post.author)
        assertFalse(post.memoryChecked)
        store.likeByHer(post.id)
        store.setMemory(post.id, listOf("places/杭州"))

        val reloaded = FeedStore(dir).posts.value.single()
        assertEquals(FeedStore.AUTHOR_ME, reloaded.author)
        assertEquals(listOf(image.absolutePath), reloaded.images)
        assertTrue(reloaded.likedByHer)
        assertTrue(reloaded.memoryChecked)
        assertEquals(listOf("places/杭州"), reloaded.memoryIds)
    }

    @Test
    fun deletePostRemovesItsImagesOnly() {
        val dir = createTempDirectory("feed").toFile()
        val images = java.io.File(dir, FeedStore.IMAGE_DIR).apply { mkdirs() }
        val image = java.io.File(images, "one.jpg").apply { writeText("x") }
        val outside = java.io.File(dir, "outside.jpg").apply { writeText("x") }
        val store = FeedStore(dir)
        val post = store.addMine("图", listOf(image.absolutePath, outside.absolutePath), at(18))!!
        store.delete(post.id)
        assertTrue(store.posts.value.isEmpty())
        assertFalse(image.exists())
        assertTrue(outside.exists())
    }

    @Test
    fun petNameExtractsName() {
        assertEquals("年糕", FeedTexts.petName("一只叫年糕的橘猫"))
        assertEquals("年糕", FeedTexts.petName("年糕"))
    }

    @Test
    fun likeAndCommentAreIndependentChoices() {
        val store = FeedStore(createTempDirectory("feed").toFile())
        val post = store.addMine("刚发的动态", emptyList(), at(14))!!
        val reactions = FeedReactions(store, clock = { at(15) }, zone = zone)

        assertTrue(reactions.like(post.id, experience = null).ok)
        val likedOnly = store.posts.value.single()
        assertTrue(likedOnly.likedByHer)
        assertTrue("只点赞不该自动评论", likedOnly.comments.isEmpty())

        val second = store.addMine("又一条", emptyList(), at(16))!!
        assertTrue(reactions.comment(second.id, "看到了", "她", experience = null).ok)
        val commentedOnly = store.posts.value.first { it.id == second.id }
        assertEquals(1, commentedOnly.comments.size)
        assertFalse("只评论不该自动点赞", commentedOnly.likedByHer)
    }

    @Test
    fun sheCanKeepReplyingAsDeepAsSheChooses() {
        val store = FeedStore(createTempDirectory("feed").toFile())
        val post = store.addMine("今天走了很远。", emptyList(), at(14))!!
        val root = store.addComment(post.id, "你", "去了哪？", at(15), null)!!.comments.single()
        val reactions = FeedReactions(store, clock = { at(16) }, zone = zone)

        assertTrue(reactions.reply(post.id, root.id, "城西的河边", "她", experience = null).ok)
        val herReply = store.posts.value.single().comments.last()
        // 用户接着回，她还能再跟——跟不跟、跟几层由她决定，没有强制层数。
        store.addComment(post.id, "你", "那边好看吗", at(17), herReply.id)
        val userReply = store.posts.value.single().comments.last()
        assertTrue(reactions.reply(post.id, userReply.id, "傍晚很好看", "她", experience = null).ok)
        assertEquals(4, store.posts.value.single().comments.size)
    }

    @Test
    fun feedReadShowsUserPostAndCommentsForHer() {
        val store = FeedStore(createTempDirectory("feed").toFile())
        val post = store.addMine("今天加班到现在。", emptyList(), at(21))!!
        store.addComment(post.id, "你", "辛苦了", at(22), null)
        val reactions = FeedReactions(store, clock = { at(22) }, zone = zone)

        val text = reactions.read()

        assertTrue(post.id in text)
        assertTrue("用户" in text)
        assertTrue("今天加班到现在" in text)
        assertTrue("辛苦了" in text)
    }

    @Test
    fun noLikeOrCommentHappensWithoutTheTool() {
        val store = FeedStore(createTempDirectory("feed").toFile())
        val post = store.addMine("刚发的动态", emptyList(), at(14))!!
        val reactions = FeedReactions(store, clock = { at(15) }, zone = zone)

        // 只看一眼不会自动互动。
        reactions.read()
        val untouched = store.posts.value.single()
        assertFalse(untouched.likedByHer)
        assertTrue(untouched.comments.isEmpty())

        // 她真的调了工具才生效。
        assertTrue(reactions.like(post.id, experience = null).ok)
        assertTrue(reactions.comment(post.id, "拍得真好", "她", experience = null).ok)
        val acted = store.posts.value.single()
        assertTrue(acted.likedByHer)
        assertEquals(listOf("拍得真好"), acted.comments.map { it.text })
    }

    @Test
    fun replyTargetsTheCommentAndUnknownIdsFailLoudly() {
        val store = FeedStore(createTempDirectory("feed").toFile())
        val post = store.addMine("今天走了很远。", emptyList(), at(14))!!
        val root = store.addComment(post.id, "你", "去了哪？", at(15), null)!!.comments.single()
        val reactions = FeedReactions(store, clock = { at(16) }, zone = zone)

        assertTrue(reactions.reply(post.id, root.id, "城西的河边", "她", experience = null).ok)
        val reply = store.posts.value.single().comments.last()
        assertEquals(root.id, reply.parentId)
        assertEquals("城西的河边", reply.text)

        val missing = reactions.reply(post.id, "c-missing", "回一句", "她", experience = null)
        assertFalse(missing.ok)
        assertTrue(missing.message, "没有这条评论" in missing.message)
        assertEquals(2, store.posts.value.single().comments.size)
    }

    @Test
    fun actionsWriteFeedEventsForSuccessAndFailure() {
        val root = createTempDirectory("feed").toFile()
        val store = FeedStore(root)
        val post = store.addMine("今天有点累。", emptyList(), at(14))!!
        val experience = dev.lily.app.experience.ExperienceLog(java.io.File(root, "events"))
        val reactions = FeedReactions(store, clock = { at(15) }, zone = zone)

        assertTrue(reactions.like(post.id, experience).ok)
        assertTrue(reactions.comment(post.id, "早点休息", "她", experience).ok)
        assertFalse(reactions.comment("fd-missing", "在吗", "她", experience).ok)

        val events = experience.recent(10)
        assertTrue(events.all { it.channel == dev.lily.app.experience.EventChannel.FEED })
        assertEquals(
            setOf(
                dev.lily.app.experience.EventAction.LIKE,
                dev.lily.app.experience.EventAction.COMMENT,
            ),
            events.filter { it.outcome == dev.lily.app.experience.EventOutcome.SUCCESS }
                .map { it.action }.toSet(),
        )
        val failed = events.last { it.outcome == dev.lily.app.experience.EventOutcome.FAILED }
        assertEquals(dev.lily.app.experience.EventAction.COMMENT, failed.action)
        assertTrue(failed.reason.orEmpty(), "没有这条动态" in failed.reason.orEmpty())
    }
}
