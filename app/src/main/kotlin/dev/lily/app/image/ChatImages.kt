package dev.lily.app.image

import dev.lily.app.experience.EventAction
import dev.lily.app.experience.EventActor
import dev.lily.app.experience.EventChannel
import dev.lily.app.experience.EventOutcome
import dev.lily.app.experience.ExperienceLog
import dev.lily.app.session.ChatItem
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import java.io.File

/**
 * 发图失败提示：只在这一轮确实尝试发图后才出现。
 *
 * [openSettings] 为 true 表示这是「没配置」这类事实，提示里要带一个去统一接入面板的入口。
 */
data class ImageNotice(val text: String, val openSettings: Boolean)

/**
 * 角色发图：只在角色自己调用 `send_image` 工具时生成一张并贴到聊天里。
 *
 * 不再按用户话里的关键词自动预热或补图，也没有图库兜底：没说发就不发，
 * 生成失败就把失败原因交回给模型，不拿旧图冒充这次结果。
 */
data class ImageSendReceipt(
    val status: String,
    val message: String,
    val imageId: String? = null,
) {
    val sent: Boolean get() = status == "sent"

    fun toToolResult(): String = JSONObject()
        .put("status", status)
        .put("sent", sent)
        .put("message", message)
        .apply { if (!imageId.isNullOrBlank()) put("image_id", imageId) }
        .toString()
}

class ChatImages(
    private val settings: () -> dev.lily.app.settings.RoleSettings,
    private val items: () -> List<ChatItem>,
    private val portraitFile: () -> File?,
    /** 角色的外貌参考图：有就优先用它们锁脸；为空才退回头像。 */
    private val appearanceRefs: () -> List<File> = { emptyList() },
    private val store: ChatImageStore,
    private val post: (String) -> Unit,
    /** 生成链路：成功返回字节，失败抛 [ImageGenerationException]；null 表示调用方没接这条链路。 */
    private val generate: (suspend (prompt: String, references: List<File>) -> ByteArray?)? = null,
    private val promptFor: (selfie: Boolean, context: String, referenceCount: Int) -> String = { _, _, _ -> "" },
    /** 角色经历事件流；null 表示不记录。 */
    private val experience: ExperienceLog? = null,
) {
    private val sharing = Mutex()

    private val _notice = MutableStateFlow<ImageNotice?>(null)

    /** 最近一次发图失败；界面在输入框上方如实展示，不用浮层。 */
    val notice: StateFlow<ImageNotice?> = _notice.asStateFlow()

    fun dismissNotice() {
        _notice.value = null
    }

    /**
     * 回音主动发图：按回音自己给的描述生成一张并直接贴到聊天里。
     *
     * [description] 是回音对这张图的描述；留空则按当前对话语境决定拍什么。
     *
     * @return 给模型看的一句话：成功说明已发出，失败说明原因。
     */
    suspend fun generateAndPost(description: String, selfie: Boolean?): String =
        send(description, selfie).message

    /** 真实发送结果；只有图片落盘并插入聊天后才返回 sent。 */
    suspend fun send(description: String, selfie: Boolean?): ImageSendReceipt {
        val image = settings().image
        if (!image.enabled) {
            val hint = "没有开启生图，这次没发图。可在「设置 → 模型接入 → 统一接入面板」里配置生图。"
            showNotice(hint, openSettings = true)
            note(EventOutcome.BLOCKED, "发图开关关着", description)
            return ImageSendReceipt("failed", hint)
        }
        if (generate == null) {
            val hint = "没有可用的生图通道，这次没发图。可在「设置 → 模型接入 → 统一接入面板」里配置生图。"
            showNotice(hint, openSettings = true)
            note(EventOutcome.BLOCKED, "没有可用的生图通道", description)
            return ImageSendReceipt("failed", hint)
        }
        // 冷却：回音主动发图也不能连着刷屏，间隔太短就不发。这是回音自己的节奏，不是失败。
        if (!store.canShare(SHARE_COOLDOWN_MS)) {
            note(EventOutcome.BLOCKED, "发图冷却中", description)
            return ImageSendReceipt("skipped", "刚发过一张，等一会儿再发。")
        }
        if (!sharing.tryLock()) {
            note(EventOutcome.BLOCKED, "上一张还在生成", description)
            return ImageSendReceipt("failed", "正在发上一张，这次没发出去。")
        }
        try {
            val canLockFace = hasFaceReference()
            val wantSelfie = selfie ?: (image.includeSelfie && canLockFace)
            val useSelfie = wantSelfie && canLockFace
            val context = description.ifBlank { recentContext() }
            val references = if (useSelfie) referenceImages() else emptyList()
            val prompt = promptFor(useSelfie, context, references.size)
            if (prompt.isBlank()) {
                val hint = "这次没生成图片：没有可用的画面描述。"
                showNotice(hint, openSettings = false)
                note(EventOutcome.FAILED, "没有可用的画面描述", description)
                return ImageSendReceipt("failed", hint)
            }
            var failure: ImageGenerationException? = null
            var other: String? = null
            val bytes = try {
                generate.invoke(prompt, references)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ImageGenerationException) {
                failure = e
                null
            } catch (e: Exception) {
                other = e.message
                null
            }
            if (bytes == null) {
                val (hint, openSettings) = describeFailure(failure, other)
                showNotice(hint, openSettings)
                note(
                    EventOutcome.FAILED,
                    failure?.let { if (it.model.isBlank()) it.reason else "${it.model}：${it.reason}" }
                        ?: other?.takeIf { it.isNotBlank() }
                        ?: "图片生成失败",
                    description,
                )
                return ImageSendReceipt("failed", hint)
            }
            val saved = store.save(bytes)
            if (saved == null) {
                val hint = "生图失败：图片已经生成，但没能保存到本机。"
                showNotice(hint, openSettings = false)
                note(EventOutcome.FAILED, "图片保存失败", description)
                return ImageSendReceipt("failed", hint)
            }
            store.markShared(saved.absolutePath)
            post(saved.absolutePath)
            _notice.value = null
            note(EventOutcome.SUCCESS, null, description, listOf(saved.absolutePath))
            return ImageSendReceipt("sent", "已经发出去了。", saved.name)
        } finally {
            sharing.unlock()
        }
    }

    /**
     * 把生图失败翻译成用户能核对的一句话。
     *
     * 「未配置」是事实，指向统一接入面板；「调用失败」必须带上是哪个模型、供应商回了什么，
     * 不能含糊成「网络不好」。
     */
    private fun describeFailure(
        failure: ImageGenerationException?,
        other: String?,
    ): Pair<String, Boolean> {
        if (failure != null && failure.reason.startsWith("未配置")) {
            val what = failure.reason.substringBefore("，").substringBefore("：")
            return "$what，这次没发图。请在「设置 → 模型接入 → 统一接入面板」里选择生图模型并填好密钥。" to true
        }
        if (failure != null) {
            val model = failure.model.ifBlank { "未知模型" }
            return "生图失败（模型：$model）：${failure.reason}" to false
        }
        val reason = other?.trim().takeUnless { it.isNullOrEmpty() } ?: "图片生成失败"
        return "生图失败：$reason" to false
    }

    private fun showNotice(text: String, openSettings: Boolean) {
        _notice.value = ImageNotice(text = text, openSettings = openSettings)
    }

    /** 发图出口的事件：成功带图片路径，失败/被拦都写原因。 */
    private fun note(
        outcome: String,
        reason: String?,
        description: String,
        artifacts: List<String> = emptyList(),
    ) {
        val log = experience ?: return
        val what = description.trim().take(120)
        val summary = when (outcome) {
            EventOutcome.SUCCESS -> if (what.isBlank()) "发了一张图" else "发了一张图：$what"
            else -> "这次没发图：${reason ?: "未知原因"}"
        }
        log.record(
            actor = EventActor.SELF,
            channel = EventChannel.IMAGE,
            action = EventAction.SEND_IMAGE,
            target = "chat",
            summary = summary,
            outcome = outcome,
            reason = reason,
            artifacts = artifacts,
        )
    }

    /** 最近几轮对话的文字，用作发图语境。 */
    private fun recentContext(): String = items().takeLast(6).mapNotNull { item ->
        when (item) {
            is ChatItem.User -> item.text
            is ChatItem.Assistant -> item.text
            else -> null
        }
    }.joinToString("\n").takeLast(400)

    /**
     * 人像照的参考图：有角色外貌参考图就以它们为准（可多张），没有才用头像。
     *
     * 外貌参考图是用户给角色准备的照片，属于角色资料；用户自己在聊天里发的图不参与，
     * 免得把角色锁成另一个人的长相。去重、体积、数量限制由 [ImageReferences] 统一处理。
     */
    private fun referenceImages(): List<File> {
        val appearance = ImageReferences.usable(appearanceRefs())
        if (appearance.isNotEmpty()) return appearance
        return ImageReferences.usable(listOfNotNull(portraitFile()))
    }

    /** 有没有能锁脸的参考图；只看真实存在的图，索引里残留的失效路径不算。 */
    private fun hasFaceReference(): Boolean = referenceImages().isNotEmpty()

    private companion object {
        /** 主动发图之间至少隔这么久，防止回音连着刷屏。 */
        const val SHARE_COOLDOWN_MS = 30_000L
    }
}
