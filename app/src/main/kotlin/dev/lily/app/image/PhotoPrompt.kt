package dev.lily.app.image

/** 生图的拍摄方式：聊天发图与动态配图共用这一套分类。 */
internal enum class PhotoShot {
    /** 手机前置自拍，人出镜。 */
    SELFIE,

    /** 别人替她拍，人出镜。 */
    CANDID,

    /** 景物、房间、街景、宠物，画面里没有人物正脸。 */
    SCENE,

    /** 第一人称凑近拍物件：杯子、书、屏幕、桌上的东西。 */
    OBJECT,
}

/**
 * 所有生图入口共用的一套提示词模板。
 *
 * 公共规则只写一份：锁脸、禁镜面自拍、禁手机入画、真实摄影风格。
 * 各拍摄方式只挂一小段差异（镜头几何、第三人称、正常视角、凑近拍物件）。
 * 聊天发图与动态配图都从这里取，改一次两个入口同时生效。
 */
internal object PhotoPrompt {
    private const val MAX_LENGTH = 1000

    private const val FACE_LOCK =
        "脸必须和参考图完全一致：同一张脸、同样的五官、脸型、发型、肤色与年龄，" +
            "不许换脸、不许美化成另一个人；只换衣服、场景和动作。"

    private const val NO_MIRROR =
        "不要对镜自拍：画面里不要出现镜子、镜面、玻璃或橱窗里的反射影像，" +
            "不要伸着胳膊举手机对着镜子拍。"

    private const val NO_PHONE = "手机本体在画框外，不要把手机拍进画面。"

    private const val REAL_PHOTO =
        "真实手机照片，纪实摄影，自然光，轻微手持感与手机噪点，" +
            "非插画、非二次元、非3D渲染、非CG、非AI绘画风；不过度美颜，不加滤镜；" +
            "画面里不要出现文字、水印、logo。"

    /**
     * @param name 角色名；空串时用「她」。
     * @param moment / [light] 由调用方按本机时间算好。
     * @param life 生活设定摘要，可空。
     * @param context 这一张具体拍什么（动态的画面描述 / 聊天里的动作与物件）。
     * @param extra 调用方额外的锚点句（聊天用来锁对话细节），可空。
     * @param frame 画幅前缀，如「竖构图 4:5，」「横构图 4:3，」；聊天不指定时传空。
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
    ): String {
        val who = name.ifBlank { "角色" }
        val body = buildString {
            append(lead(shot, who, frame))
            if (context.isNotBlank()) append("画面内容：$context。")
            if (shot == PhotoShot.SELFIE || shot == PhotoShot.CANDID) {
                append(FACE_LOCK)
                append(NO_MIRROR)
                append(NO_PHONE)
            }
            if (moment.isNotBlank() || light.isNotBlank()) {
                append("此刻是$moment")
                if (light.isNotBlank()) append("，$light")
                append("。")
            }
            if (life.isNotBlank()) append("你的生活：$life。")
            if (extra.isNotBlank()) append(extra)
            append(REAL_PHOTO)
        }
        return body.take(MAX_LENGTH)
    }

    /** 每种拍摄方式只在这里写一小段差异。 */
    private fun lead(shot: PhotoShot, who: String, frame: String): String = when (shot) {
        PhotoShot.SELFIE ->
            "手机前置摄像头自拍：${who}自己举着手机前摄拍的，不是别人拍的，也不是对镜自拍。" +
                "镜头就是${who}手里那台手机：离脸 40–60 厘米，镜头与眼睛同高或高 5–10 厘米；" +
                "脸离镜头最近，肩膀和胸口后缩，近大远小、轻微广角。" +
                "${frame}画面一侧下角只露出一小截伸向镜头的前臂和手腕，肩线一高一低，身体略侧。" +
                "构图可以略歪，不端坐、不摆拍，不像写真或证件照；" +
                "背景在你身后自然退开，桌面最多在画面最下缘露一点，不要横在镜头和你之间。" +
                "头部完整。不要第三人称视角、不要摄影师站在对面、不要双手对称端坐。"
        PhotoShot.CANDID ->
            "别人用手机替${who}拍的日常照片：第三人称视角，摄影师站在一两米外，" +
                "${frame}半身或全身，画面里是${who}本人。" +
                "画面要能看出是当时在场的另一个人拍的（背景里可以带一点对方的手、影子或半个身位），" +
                "不摆拍、不看镜头也可以；头顶留一点空间，手脚不要切出画外。"
        PhotoShot.SCENE ->
            "${frame}正常的手机随手拍视角（平视或稍俯视），像站在现场用手机拍了一张，" +
                "画面里没有人物正脸（最多出现手或背影的一角）。"
        PhotoShot.OBJECT ->
            "第一人称近距离拍摄：像${who}拿着手机凑近拍下眼前的东西，镜头离物件很近，" +
                "日常随手拍，${who}本人不出镜。"
    }
}
