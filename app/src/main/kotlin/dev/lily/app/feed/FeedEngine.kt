package dev.lily.app.feed

import dev.lily.app.image.FeedImagePrompt
import dev.lily.app.image.FeedPhotoKind
import dev.lily.app.image.ImageReferences
import dev.lily.app.settings.RoleSettings
import kotlinx.coroutines.CancellationException
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 角色的动态：只负责角色通过 `post_dynamic` 工具发出去的那一条，
 * 以及回音在同一次调用里自己决定要不要配的图。
 *
 * 不再在发布后追问画面规格、也不再自动补图：没指定配图，这条动态就是纯文字。
 */
class FeedEngine(
    private val store: FeedStore,
    private val settings: () -> RoleSettings,
    private val zone: ZoneId = ZoneId.systemDefault(),
    /** 昵称为空时的回退名（当前应用名）。 */
    private val appName: String = "",
    /** 角色的头像：没有外貌参考图时拿它当身份锚点。 */
    private val portraitFile: () -> File? = { null },
    /** 角色的外貌参考图：有就优先用它们锁脸。 */
    private val appearanceRefs: () -> List<File> = { emptyList() },
    /** 生图链路：成功返回字节；null 表示调用方没接这条链路。 */
    private val generate: (suspend (prompt: String, references: List<File>, size: String) -> ByteArray?)? = null,
) {
    /** 角色指定的画面规格。 */
    data class PhotoSpec(val kind: FeedPhotoKind, val description: String)

    /**
     * 生成好的配图。
     *
     * [note] 只在能力限制把画面改成景物时才有内容，用来如实告诉角色发生了什么。
     */
    data class Photo(val path: String, val kind: FeedPhotoKind, val note: String?)

    /** 一次发动态的结果：成功、被上限拦下，或真的失败。 */
    sealed interface PostResult {
        data class Saved(val post: FeedStore.Post, val photo: Photo?) : PostResult

        data class Rejected(val reason: String) : PostResult

        data class Failed(val reason: String) : PostResult
    }

    companion object {
        const val MAX_PER_DAY = 3
        const val MIN_GAP_MILLIS = 4 * 60 * 60 * 1000L
    }

    fun shouldPost(now: Long, posts: List<FeedStore.Post>): Boolean {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val characterPosts = posts.filter { it.author == FeedStore.AUTHOR_HER }
        val todayCount = characterPosts.count { localDate(it.at) == today }
        if (todayCount >= MAX_PER_DAY) return false
        val last = characterPosts.maxOfOrNull { it.at } ?: 0L
        return last == 0L || now - last >= MIN_GAP_MILLIS
    }

    /**
     * 用户明确让角色发一条时用：只守每天上限，不再被「刚发过一条」的 4 小时间隔挡住。
     */
    fun shouldPostExplicit(now: Long, posts: List<FeedStore.Post>): Boolean {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val todayCount = posts.count { it.author == FeedStore.AUTHOR_HER && localDate(it.at) == today }
        return todayCount < MAX_PER_DAY
    }

    private fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    /**
     * 发一条动态。
     *
     * 配不配图由调用方（角色）在同一次调用里给出：[photo] 为 null 时落库的就是纯文字；
     * 指定了配图但生成失败时不落一条纯文字动态顶替，直接把失败原因返回给调用方。
     */
    suspend fun post(text: String, photo: PhotoSpec?, explicit: Boolean, at: Long): PostResult {
        val body = text.trim()
        if (body.isEmpty()) return PostResult.Failed("内容为空")
        val allowed = if (explicit) {
            shouldPostExplicit(at, store.posts.value)
        } else {
            shouldPost(at, store.posts.value)
        }
        if (!allowed) {
            return PostResult.Rejected(if (explicit) "今天已到发布上限" else "距上一条太近或已到上限")
        }
        val rendered = try {
            photo?.let { render(it, at) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return PostResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "配图没有生成")
        }
        val post = store.addHer(
            body,
            at,
            FeedStore.SOURCE_MODEL,
            images = listOfNotNull(rendered?.path),
        )
        if (post == null) {
            // 图已经落盘、动态却没存上：这张图没人引用，删掉，不留孤儿。
            rendered?.path?.let { runCatching { File(it).delete() } }
            return PostResult.Failed("动态没有落库")
        }
        return PostResult.Saved(post, rendered)
    }

    /**
     * 按回音指定的画面规格生一张图并落盘；失败原样抛出，由调用方记事件并告诉用户。
     *
     * 自拍/他拍要参考图锁长相；没有参考图、或设置里不许露脸时改拍景物。
     * 这是生图能力的边界，会在 [Photo.note] 里说清楚，不是替角色改主意。
     */
    suspend fun render(spec: PhotoSpec, at: Long): Photo {
        val current = settings()
        if (!current.image.enabled) throw IllegalStateException("发图没有开启")
        val generator = generate ?: throw IllegalStateException("没有可用的生图模型")
        // 和 referenceImages 同一口径：只看真实存在的图，索引里残留的失效路径不算。
        val hasReference = ImageReferences.usable(appearanceRefs()).isNotEmpty() ||
            ImageReferences.usable(listOfNotNull(portraitFile())).isNotEmpty()
        val adjusted = spec.kind != FeedPhotoKind.SCENE && (!hasReference || !current.image.includeSelfie)
        val kind = if (adjusted) FeedPhotoKind.SCENE else spec.kind
        val note = when {
            !adjusted -> null
            !hasReference -> "没有可用的外貌参考图，拍不了露脸的照片，只能拍场景图"
            else -> "设置里没允许露脸，只能拍场景图"
        }
        val references = referenceImages(kind)
        val prompt = FeedImagePrompt.build(
            kind = kind,
            description = spec.description,
            name = current.persona.nameOr(appName),
            life = current.life.trimmed(),
            at = Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime(),
            referenceCount = references.size,
        )
        val bytes = generator.invoke(
            prompt,
            references,
            // 人像竖图 4:5（1536×1920）；景物横图 4:3（2048×1536）。
            if (kind == FeedPhotoKind.SCENE) "2048x1536" else "1536x1920",
        ) ?: throw IllegalStateException("生图没有返回图片")
        val path = store.saveImage(bytes) ?: throw IllegalStateException("图片保存失败")
        return Photo(path, kind, note)
    }

    /**
     * 景物照不需要人像参考图；其余有角色外貌参考图就以它们为准（可多张），
     * 没有才用头像。用户自己发的动态照片不参与，免得把角色锁成另一个人的长相。
     */
    private fun referenceImages(kind: FeedPhotoKind): List<File> {
        if (kind == FeedPhotoKind.SCENE) return emptyList()
        val appearance = ImageReferences.usable(appearanceRefs())
        if (appearance.isNotEmpty()) return appearance
        return ImageReferences.usable(listOfNotNull(portraitFile()))
    }
}
