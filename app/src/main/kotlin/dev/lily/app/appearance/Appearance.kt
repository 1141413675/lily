package dev.lily.app.appearance

import kotlinx.serialization.Serializable

/** 明暗三选一；暗色是单独配色，不是亮色反相。 */
enum class ThemeMode(val label: String) { SYSTEM("跟随系统"), LIGHT("一直亮"), DARK("一直暗") }

/** 没有自定义图片时的两套内置聊天背景。 */
enum class ChatBackdrop(val label: String) {
    GLOW("淡紫柔光"),
    XIAOMAN("隐百合暗纹"),
}

/**
 * 聊天背景本身：内置底色优先，上传本地图片后以图片为准。
 *
 * 单独拆出来，是因为**明暗是全局的、背景可以是每个角色各自的**：
 * 主题跟着系统走，但「跟小安聊天用暖色壁纸、跟 Momo 用暗色」是合理的。
 */
@Serializable
data class ChatBackground(
    /** 本地图片副本路径，空表示未选。 */
    val imagePath: String = "",
    /** 暗化 0–70%。 */
    val dim: Int = 0,
    /** 模糊 0–14。 */
    val blur: Int = 0,
    /** 没有图片时使用的内置背景。 */
    val backdrop: ChatBackdrop = ChatBackdrop.GLOW,
) {
    val hasImage: Boolean get() = imagePath.isNotBlank()
}

/**
 * 外观设置：主题模式是全局的，聊天背景可以每个角色单独定。
 *
 * 背景相关的 getter 保留在���面上，调用处不用改。
 */
data class AppearanceSettings(
    val mode: ThemeMode = ThemeMode.SYSTEM,
    val background: ChatBackground = ChatBackground(),
) {
    val imagePath: String get() = background.imagePath
    val dim: Int get() = background.dim
    val blur: Int get() = background.blur
    val backdrop: ChatBackdrop get() = background.backdrop
    val hasImage: Boolean get() = background.hasImage
}
