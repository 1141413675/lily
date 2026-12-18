package dev.lily.app.image

/** 生图的拍摄方式：聊天发图与动态配图共用这一套分类。 */
internal enum class PhotoShot {
    /** 手机前置自拍，人出镜。 */
    SELFIE,

    /** 别人替回音拍，人出镜。 */
    CANDID,

    /** 景物、房间、街景、宠物，画面里没有人物正脸。 */
    SCENE,

    /** 第一人称凑近拍物件：杯子、书、屏幕、桌上的东西。 */
    OBJECT,
}

/**
 * 所有生图入口共用的一套提示词模板。
 *
 * 官方建议中文提示词不超过 300 字：堆到五百多字时模型只抓重点、丢细节，
 * 锁脸写在里面也会被其他规则稀释。所以模板只保留核心约束（锁脸、禁镜面、禁手机入画、
 * 真实摄影），其余额度按「这一张拍什么 → 生活设定 → 额外锚点」的顺序分配，放不下就截断。
 * 聊天发图与动态配图都从这里取，改一次两个入口同时生效。
 */
internal object PhotoPrompt {
    const val MAX_LENGTH = 300

    /** 放不下的尾巴至少留这么多字才值得写，否则整段跳过。 */
    private const val MIN_SEGMENT = 8

    private const val RULES =
        "脸必须和参考图是同一个人：五官、脸型、年龄、气质一致，不换脸不美颜；" +
            "发型、衣服、姿态、场景都随这一张变；" +
            "不要对镜自拍，不要镜子玻璃反光，手机不入画；" +
            "真实手机照，自然光，轻微噪点，非插画非CG，无滤镜无文字水印。"

    /** 多参考图时说明每张图的关系，避免模型把不同的人拼在一起。 */
    private const val MULTI_REF = "几张参考图是同一个人，只用它们的五官与脸型。"

    /**
     * @param name 角色名；空串时用「角色」。
     * @param moment / [light] 由调用方按本机时间算好。
     * @param life 生活设定摘要，可空。
     * @param context 这一张具体拍什么（动态的画面描述 / 聊天里的动作与物件）。
     * @param extra 调用方额外的锚点句（聊天用来锁对话细节），可空。
     * @param frame 画幅前缀，如「竖构图 4:5，」「横构图 4:3，」；聊天不指定时传空。
     * @param referenceCount 随请求一起传的参考图张数；大于 1 时补一句多图关系说明。
     */
    fun build(
        shot: PhotoShot,
        name: String,
        moment: String,
        light: String,
        life: String,
        context: String,
        extra: String = "",
        frame: String = "",
        referenceCount: Int = 0,
    ): String {
        val who = name.ifBlank { "角色" }
        val body = StringBuilder()
        body.append(lead(shot, who, frame))
        if (shot == PhotoShot.SELFIE || shot == PhotoShot.CANDID) {
            body.append(RULES)
            if (referenceCount > 1) body.append(MULTI_REF)
        }
        if (moment.isNotBlank() || light.isNotBlank()) {
            body.append("此刻").append(moment)
            if (light.isNotBlank()) body.append("，").append(light)
            body.append("。")
        }
        // 剩余额度先给这一张的具体内容，再给生活设定，最后才是额外锚点。
        appendSegment(body, "画面：", context)
        appendSegment(body, "生活：", life)
        appendSegment(body, "", extra)
        return body.toString().take(MAX_LENGTH)
    }

    /** 在总字数上限内补一段；超了就截断，不够 [MIN_SEGMENT] 就不写。 */
    private fun appendSegment(body: StringBuilder, label: String, text: String) {
        val clean = text.trim().trimEnd('。', '；', '，', '、')
        if (clean.isBlank()) return
        val room = MAX_LENGTH - body.length - label.length - 1
        if (room < MIN_SEGMENT) return
        body.append(label).append(clean.take(room)).append("。")
    }

    /** 每种拍摄方式只在这里写一小段差异。 */
    private fun lead(shot: PhotoShot, who: String, frame: String): String = when (shot) {
        PhotoShot.SELFIE ->
            "${frame}${who}用手机前置摄像头自拍：离脸半米，脸离镜头最近，肩胸后退，" +
                "画面下角露一截前臂，构图略歪，背景自然退开，不要第三人称视角。"
        PhotoShot.CANDID ->
            "${frame}别人用手机替${who}拍：第三人称，一米外，半身或全身，" +
                "不摆拍，头顶留空，手脚不出画。"
        PhotoShot.SCENE ->
            "${frame}平视手机随手拍，像站在现场拍下，画面里没有人物正脸。"
        PhotoShot.OBJECT ->
            "第一人称凑近拍眼前物件，${who}本人不出镜。"
    }
}
