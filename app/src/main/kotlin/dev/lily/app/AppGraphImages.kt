package dev.lily.app

import dev.lily.app.settings.RuntimeCapabilities
import dev.lily.app.settings.VendorCapability
import kotlinx.coroutines.CancellationException
import java.io.File

/** 发图与参考图生成：从 AppGraph 主文件拆出。 */
/**
 * 按「发图」页的设置生成一张图。聊天发图与动态配图共用这一条链路。
 *
 * 生图用哪家由「发图」页决定；只有**发图厂商就是聊天厂商**时，
 * 才沿用聊天那家的 Key——否则会把别家的 Key 发到不认的接口上。
 *
 * 聊天默认 1K：手机屏幕上与 2K 看不出差别，单张成本低四成以上；
 * 动态配图仍按画面需要传高清像素。
 */
internal suspend fun AppGraph.generateImage(
    prompt: String,
    references: List<File>,
    size: String = "1K",
): ByteArray? {
    val image = RuntimeCapabilities(settings.current).of(VendorCapability.IMAGE)
    // 整包里这家本来能生图、但用户没选模型：按「未配置」报出来，不悄悄用包里的默认顶上。
    if (image.model.isBlank()) {
        val reason = if (settings.current.usesVendorPack &&
            !settings.current.unified.vendor.supportsImage
        ) {
            "未配置生图模型：当前服务方没有生图能力，请在统一接入面板单独配置生图"
        } else {
            "未配置生图模型，请先在统一接入面板选择生图模型"
        }
        throw dev.lily.app.image.ImageGenerationException("", reason)
    }
    if (!image.available) {
        val reason = when {
            image.apiKey.isBlank() -> "未配置生图密钥"
            image.baseUrl.isBlank() -> "未配置生图服务地址"
            else -> "生图能力未配置"
        }
        throw dev.lily.app.image.ImageGenerationException(image.model, reason)
    }
    // 生成链路的失败统一抛 ImageGenerationException，带上实际模型与供应商返回片段；
    // 不在这里吞成 null，调用方才能区分「未配置」与「调用失败」。
    val result = imageGenerator.generate(
        baseUrl = image.baseUrl,
        apiKey = image.apiKey,
        model = image.model,
        prompt = prompt,
        references = references,
        size = size,
        safetyIdentifier = imageIdentity.value(),
    ) ?: throw dev.lily.app.image.ImageGenerationException(image.model, "接口没有返回图片数据")
    // 接口返回的 usage 接进本机用量账，生图成本也能按月统计。
    usageStore.recordImage(
        model = image.model,
        generatedImages = result.usage.generatedImages,
        inputImages = result.usage.inputImages,
        outputTokens = result.usage.outputTokens,
    )
    return result.bytes
}

/** 一套标准参考图共几张。 */
val AppGraph.appearanceRefCount: Int get() = dev.lily.app.image.AppearanceRefPrompts.shots.size

/** 生成一套标准参考图的预计花费；价格表里没有当前生图模型时返回 null。 */
fun AppGraph.appearanceRefCostLabel(): String? {
    val model = RuntimeCapabilities(settings.current).of(VendorCapability.IMAGE).model
    val perImage = dev.lily.app.settings.ArkCatalog.byId(model)?.perImage ?: return null
    return "约 ¥%.2f".format(perImage * appearanceRefCount)
}

/**
 * 生成一套标准参考图（正脸特写 / 半身 / 全身 / 侧脸），直接写进角色的外貌参考图。
 *
 * 只按人设文字生成，不拿已有参考图当参考——用上一轮参考图再生成会自引用漂移，
 * 越生成越不像。四张全部成功才替换旧的一组；只成一部分时保留旧图，避免越换越少。
 * 返回最终保存的张数，0 表示这次没有改动。
 */
suspend fun AppGraph.generateAppearanceRefs(
    store: dev.lily.app.portrait.AppearanceRefsStore,
    name: String,
    appearance: String,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
): Int {
    val shots = dev.lily.app.image.AppearanceRefPrompts.shots
    val dir = File(app.cacheDir, "refgen")
    dir.mkdirs()
    val created = mutableListOf<File>()
    shots.forEachIndexed { index, shot ->
        val bytes = try {
            generateImage(
                prompt = dev.lily.app.image.AppearanceRefPrompts.prompt(shot, name, appearance),
                references = emptyList(),
                // 参考图会被反复用，给一档更清晰的尺寸；成本在生成前已告知用户。
                size = "2K",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 参考图生成失败按张计入结果；四张不全就保留旧的一组。
            null
        }
        if (bytes != null) {
            val file = File(dir, "ref-${shot.name.lowercase()}-${System.currentTimeMillis()}.jpg")
            if (runCatching { file.writeBytes(bytes) }.isSuccess && file.length() > 0) {
                created += file
            }
        }
        onProgress(index + 1, shots.size)
    }
    val complete = created.size == shots.size
    val saved = if (complete || store.refs.value.isEmpty()) {
        if (complete) store.refs.value.forEach { store.remove(it.path) }
        created.forEach { store.add(it) }
        store.refs.value.size
    } else {
        0
    }
    created.forEach { runCatching { it.delete() } }
    return saved
}
