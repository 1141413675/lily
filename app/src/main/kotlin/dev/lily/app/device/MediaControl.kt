package dev.lily.app.device

import android.content.ComponentName
import android.content.Context
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent

/**
 * 控制手机上的音乐播放。
 *
 * 三条路，从稳到稳：
 * - **媒体键**（默认）：`AudioManager.dispatchMediaKeyEvent` 模拟按耳机上的播放键。
 *   **不需要任何权限**，系统会把事件发给当前正在放音的那个 App。
 * - **MediaSession + 通知使用权**：拿到活跃会话后能读出「现在在放什么歌」，
 *   也能精确控制。用户要在系统里给「通知使用权」。
 * - 没有会话可用时退回媒体键——照样能控，只是不知道歌名。
 *
 * 只做**控制**：播放、暂停、切歌。不碰任何音乐文件，也不下载。
 */
class MediaControl(private val context: Context) {

    /** 自己播歌用的播放器——搜到歌后由它出声。 */
    val songPlayer: SongPlayer = SongPlayer(context)

    private val audio: AudioManager? =
        context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    /** 系统是否已把「通知使用权」给了我们。 */
    fun hasNotificationAccess(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return false
        val enabled = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        }.getOrNull() ?: return false
        val me = ComponentName(context, LilyNotificationListener::class.java)
        return enabled.split(":").any { entry ->
            ComponentName.unflattenFromString(entry)?.let {
                it.packageName == me.packageName && it.className == me.className
            } == true
        }
    }

    /** 现在有没有东西在放。 */
    fun isPlaying(): Boolean = songPlayer?.isPlaying() == true ||
        session()?.playbackState?.state == PlaybackState.STATE_PLAYING

    /** 现在在放的歌名；读不到就空。 */
    fun currentTitle(): String =
        songPlayer?.currentSong()?.title?.takeIf { it.isNotBlank() }
            ?: metadata()?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()

    /** 现在在放的歌手。 */
    fun currentArtist(): String =
        songPlayer?.currentSong()?.artist?.takeIf { it.isNotBlank() }
            ?: metadata()?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty()

    /**
     * 唱针状态：歌名、歌手、在不在放。
     *
     * 有缓存——会话列表是跨进程查询，每轮对话都查会拖慢响应。
     */
    fun nowPlaying(): NowPlaying? {
        // 自己播的优先——那是最新放上的，用户刚让角色点的歌。
        songPlayer?.currentSong()?.let { song ->
            return NowPlaying(
                title = song.title,
                artist = song.artist,
                playing = songPlayer.isPlaying(),
            )
        }
        val now = SystemClock.elapsedRealtime()
        val cached = cache
        if (cached != null && now - cached.at < CACHE_MS) return cached.value
        val controller = session() ?: return null
        val title = controller.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
        if (title.isEmpty()) return null
        val value = NowPlaying(
            title = title,
            artist = controller.metadata?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim().orEmpty(),
            playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING,
        )
        cache = Cache(value, now)
        return value
    }

    /** 播放 / 暂停 / 切歌。 */
    fun command(action: MediaAction): Boolean {
        // 自己播的歌优先——那是刚点的那首，暂停它比暂停别的 App 更符合预期。
        if (songPlayer.currentSong() != null) {
            when (action) {
                // 暂停过就接着放；否则从头放。
                MediaAction.PLAY ->
                    if (songPlayer.isPlaying()) {
                        runCatching { songPlayer.resume() }
                    } else {
                        runCatching { songPlayer.play(songPlayer.currentSong()!!) }
                    }
                MediaAction.PAUSE -> runCatching { songPlayer.pause() }
                MediaAction.TOGGLE -> if (songPlayer.isPlaying()) {
                    runCatching { songPlayer.pause() }
                } else {
                    runCatching { songPlayer.play(songPlayer.currentSong()!!) }
                }
                // 试听片段只有一首，没有下一首。
                MediaAction.NEXT, MediaAction.PREVIOUS, MediaAction.STOP -> runCatching { songPlayer.stop() }
            }
            invalidate()
            return true
        }
        val controller = session()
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
            invalidate()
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
        val now = SystemClock.uptimeMillis()
        return runCatching {
            manager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            manager.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true
        }.getOrDefault(false)
    }

    /**
     * 当前活跃的媒体会话。
     *
     * 传**我们自己的**通知监听组件：系统只返回该组件被授权可见的会话。
     * 没有通知使用权时返回空列表（不抛异常）——这时退回媒体键方案。
     */
    private fun session(): MediaController? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP) return null
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val component = ComponentName(context, LilyNotificationListener::class.java)
        val sessions = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        return sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING }
            ?: sessions.firstOrNull { it.playbackState != null }
    }

    private fun metadata(): MediaMetadata? = session()?.metadata

    private data class Cache(val value: NowPlaying, val at: Long)

    companion object {
        private const val CACHE_MS = 5_000L

        @Volatile
        private var cache: Cache? = null

        /** 通知监听接上了——现在能读到歌名了。 */
        fun onListenerConnected() {
            invalidate()
        }

        fun onListenerDisconnected() {
            invalidate()
        }

        /** 媒体通知变了，缓存作废。 */
        fun invalidate() {
            cache = null
        }
    }
}

/** 现在在放什么。 */
data class NowPlaying(
    val title: String,
    val artist: String,
    val playing: Boolean,
)

/** 能对播放器下的指令。 */
enum class MediaAction {
    PLAY, PAUSE, TOGGLE, NEXT, PREVIOUS, STOP;

    /** 给角色看的说法。 */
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
