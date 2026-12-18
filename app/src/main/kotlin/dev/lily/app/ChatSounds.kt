package dev.lily.app

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool

/**
 * 送出一条消息时的那一下「呼」。
 *
 * 用 SoundPool 而不是 MediaPlayer：90ms 的短音，按下就要响，不能等加载。
 * 系统静音或媒体音量是 0 的时候自然听不见，不需要额外判断 —— 这是用户的选择。
 */
class ChatSounds(context: Context) {
    private val pool = SoundPool.Builder()
        .setMaxStreams(3)
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        .build()

    private val whoosh = pool.load(context, R.raw.send_whoosh, 1)
    private val touch = pool.load(context, R.raw.ui_touch, 1)
    private val sweep = pool.load(context, R.raw.ui_sweep, 1)

    fun sent() {
        runCatching { pool.play(whoosh, 0.34f, 0.34f, 1, 0, 1f) }
    }

    /** 每一次落指的一声很轻的玻璃响；全局只响这一下，不做重复叠加。 */
    fun touch() {
        runCatching { pool.play(touch, 0.22f, 0.22f, 2, 0, 1f) }
    }

    /** 转场、导航切换、面板展开：一层很薄的气流声。 */
    fun sweep() {
        runCatching { pool.play(sweep, 0.18f, 0.18f, 1, 0, 1f) }
    }

    fun release() {
        runCatching { pool.release() }
    }
}
