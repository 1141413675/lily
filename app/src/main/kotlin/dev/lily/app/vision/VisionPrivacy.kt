package dev.lily.app.vision

import android.content.Context

/**
 * 「看一眼画面」的隐私说明。只在第一次开启时弹一次完整说明；
 * 摄像头浮层上一直显示一句短说明，随时能看到、随时能停。
 */
object VisionPrivacy {
    const val DISCLOSURE_TITLE = "看一下画面"

    /** 第一次开启时的完整说明。 */
    const val DISCLOSURE = "开启后，只会把压缩过的单张画面发出去，用来描述看到了什么。\n\n" +
        "不会上传视频，也不会录音或上传声音。\n\n" +
        "随时点「先不看了」就能停，一次最多看十几秒，到时间会自动停。"

    /** 聊天里拍一张提问时的说明：只发一次，不存在持续采集。 */
    const val CHAT_DISCLOSURE = "拍照提问时，只会把这一张压缩后的画面发过去，用来回答你的问题。\n\n" +
        "不会上传视频，也不会录音或上传声音；照片发不发由你决定。"

    /** 摄像头浮层上的常驻短说明。 */
    const val OVERLAY_NOTE = "只上传压缩静帧 · 不上传视频和声音 · 随时可停"

    private const val PREFS = "lily_vision"
    private const val KEY_SEEN = "disclosure_seen_v1"

    fun seen(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_SEEN, false)

    fun markSeen(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_SEEN, true).apply()
    }
}
