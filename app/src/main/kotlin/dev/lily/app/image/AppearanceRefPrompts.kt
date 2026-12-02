package dev.lily.app.image

/**
 * 标准参考图：用户手里通常没有角色的清晰正面照，靠上传容易卡住或传一张糊的。
 * 所以由模型按人设生成一组身份锚点，一次生成后固定下来，之后的生图都拿它锁脸。
 *
 * 四张共用同一段身份描述与风格约束，只换景别；这样才可能是同一个人。
 * 注意：不要拿已有参考图再生成参考图，否则偏差会一路累积（自引用漂移）。
 */
internal enum class RefShot(val label: String, val framing: String) {
    FACE("正脸特写", "正脸特写，肩上景别，头部居中，脸占画面一半，五官清晰。"),
    HALF("半身", "半身照，腰部以上，正面站姿，双手自然下垂，不挡脸。"),
    FULL("全身", "全身照，站直，正面，从头顶到脚完整入画，双手自然下垂。"),
    PROFILE("侧脸", "侧脸照，头部向右转九十度，露出耳廓与下颌线，不要拍成背影。"),
}

internal object AppearanceRefPrompts {

    private const val LOOK_LIMIT = 80

    /** 四张共用的画面约束：干净、无遮挡、便于当参考图。 */
    private const val STYLE =
        "真实照片，柔和均匀的自然光，浅灰纯色背景，脸部无遮挡、无硬阴影，" +
            "表情平静，直视镜头，淡妆，无滤镜，无文字水印。"

    /** 没有写外貌时的兜底，保证每张描述一致。 */
    private const val FALLBACK_LOOK = "自然的长相，二十岁出头，五官清爽"

    val shots: List<RefShot> get() = RefShot.entries

    /**
     * 生成其中一张的提示词。身份描述与风格约束对四张完全相同，只换 [shot] 的景别，
     * 这是「同一个人」的唯一保证；总长仍控制在官方建议的 300 字内。
     */
    fun prompt(shot: RefShot, name: String, appearance: String): String {
        // 没有名字就省略主语，不默认成任何性别。
        val who = name.trim().ifBlank { "角色" }
        val look = appearance.trim().take(LOOK_LIMIT).ifBlank { FALLBACK_LOOK }
        return "$who，$look。$STYLE${shot.framing}".take(PhotoPrompt.MAX_LENGTH)
    }
}
