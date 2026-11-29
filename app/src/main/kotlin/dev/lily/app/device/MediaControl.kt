package dev.lily.app.device

import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.view.KeyEvent

/**
 * 控制手机上的音乐播放。
 *
 * 两条路：
 * - **媒体键**（默认）：`AudioManager.dispatchMediaKeyEvent` 模拟按耳机上的播放键。
 *   **不需要任何权限**，系统会把事件发给当前正在放音的那个 App。
 * - **MediaSession**（可选）：拿到活跃会话后能读出「现在在放什么歌」，
 *   也能精确控制。需要在系统里开「通知使用权」。
 *
 * 只做**控制**：播放、暂停、切歌。不碰任何音乐文件，也不下载。
 */
class MediaControl(private val context: Context) {

    private val audio: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** 现在有没有东西在放。 */
    fun isPlaying(): Boolean = activeSession()?.playbackState?.state == PlaybackState.STATE_PLAYING

    /** 现在在放的歌名；读不到就空。 */
    fun currentTitle(): String {
        val metadata = activeSession()?.metadata ?: return ""
        return metadata.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?.trim()
            .orEmpty()
    }

    /** 现在在放的歌手。 */
    fun currentArtist(): String {
        val metadata = activeSession()?.metadata ?: return ""
        return metadata.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?.trim()
            .orEmpty()
    }

    /** 播放 / 暂停 / 切歌。 */
    fun command(action: MediaAction): Boolean {
        // 有会话就精确控制，没有就退回媒体键。
        val controller = activeSession()
        if (controller != null) {
            val controls = controller.transportControls
            when (action) {
                MediaAction.PLAY -> controls.play()
                MediaAction.PAUSE -> controls.pause()
                // TransportControls 没有 playPause()，得自己看当前状态。
                MediaAction.TOGGLE ->
                    if (controller.playbackState?.state == PlaybackState.STATE_PLAYING) {
                        controls.pause()
                    } else {
                        controls.play()
                    }
                MediaAction.NEXT -> controls.skipToNext()
                MediaAction.PREVIOUS -> controls.skipToPrevious()
                MediaAction.STOP -> controls.stop()
            }
            return true
        }
        return dispatchMediaKey(action)
    }

    /** 模拟耳机上的媒体键：不需要权限，系统会转给当前活跃的媒体会话。 */
    private fun dispatchMediaKey(action: MediaAction): Boolean {
        val manager = audio ?: return false
        val keyCode = when (action) {
            MediaAction.PLAY, MediaAction.TOGGLE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            MediaAction.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            MediaAction.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            MediaAction.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            MediaAction.STOP -> KeyEvent.KEYCODE_MEDIA_STOP
        }
        val now = android.os.SystemClock.uptimeMillis()
        return runCatching {
            manager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            manager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true
        }.getOrDefault(false)
    }

    /**
     * 当前活跃的媒体会话。
     *
     * 没有「通知使用权」时拿不到列表——`getActiveSessions` 会抛安全异常，
     * 这时退回媒体键方案（依然能用，只是不知道歌名）。
     */
    private fun activeSession(): MediaController? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        // 没有「通知使用权」时 getActiveSessions 会抛安全异常——退回媒体键方案。
        val sessions = runCatching { manager.getActiveSessions(null) }.getOrNull()
            ?: return null
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.playbackState != null }
    }
}

/** 能对播放器下的指令。 */
enum class MediaAction {
    PLAY, PAUSE, TOGGLE, NEXT, PREVIOUS, STOP;

    /** 给她看的说法。 */
    val label: String
        get() = when (this) {
            PLAY -> "继续播放"
            PAUSE -> "暂停播放"
            TOGGLE -> "切一下播放状态"
            NEXT -> "下一首"
            PREVIOUS -> "上一首"
            STOP -> "停止播放"
        }
}
