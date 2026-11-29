package dev.lily.app.device

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.lily.device.SongCandidate

/**
 * 播搜到的歌。
 *
 * 播的是 **30 秒试听片段**（iTunes 官方接口给的直链），不是整首——
 * 整首歌的音频不在任何公开可直连的地方。
 *
 * 播的时候注册成一个 `MediaSession`，这样：
 * - 系统音量键、通知栏、耳机按键都能控制它
 * - 它会出现在「正在放什么」的查询里，和用户自己 App 里的歌混在一起
 */
class SongPlayer(private val context: Context) {

    private var player: MediaPlayer? = null
    private var session: MediaSession? = null
    private var current: SongCandidate? = null

    /**
     * 本源「应该」是播放中还是停着。
     *
     * 不能靠 [MediaPlayer.isPlaying] 反推：那是**准备完成之后**才是准的，
     * 刚调 [play] 时它还是 false。会话是异步建的，要过一会儿才回写状态，
     * 那时如果用 isPlaying 去算，就会把「正在播」误报成「暂停」。
     */
    private var wantsPlaying = false

    /** 主线程的 Handler——MediaSession 要在主线程建。 */
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 现在在放的这首（自己播的）。 */
    fun currentSong(): SongCandidate? = current

    /**
     * 播一首。
     *
     * @return 成功返回 true；失败（直链不通、格式不支持）返回 false
     */
    fun play(song: SongCandidate): Boolean {
        if (song.previewUrl.isBlank()) return false
        stop()
        return runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                setDataSource(song.previewUrl)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { finished() }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "play error what=$what extra=$extra")
                    finished()
                    true
                }
                prepareAsync()
            }
            player = mp
            current = song
            wantsPlaying = true
            ensureSession()
            updateState(true)
            true
        }.getOrElse {
            Log.w(TAG, "play failed: ${it.message}")
            player?.release()
            player = null
            current = null
            false
        }
    }

    /**
     * 播完了或出错了——清干净播放器，别留一个放不动的。
     *
     * 歌名留着：片段只有三十秒，播完了用户很可能想再听一遍，
     * 这时按播放键要能从头来。
     */
    private fun finished() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        wantsPlaying = false
        updateState(false)
    }

    /** 停：连歌名一起清掉。 */
    fun stop() {
        runCatching { player?.stop() }
        runCatching { player?.release() }
        player = null
        current = null
        wantsPlaying = false
        updateState(false)
    }

    /**
     * 暂停。
     *
     * 和 stop 不一样：**暂停保留当前这首**，还能接着放。
     * 试听片段本来就短，用户说「等一下」多半是想接着听，不是想换歌。
     */
    fun pause(): Boolean {
        val mp = player ?: return false
        return runCatching {
            if (mp.isPlaying) mp.pause()
            wantsPlaying = false
            updateState(false)
            true
        }.getOrDefault(false)
    }

    /** 接着放刚才暂停的那首。 */
    fun resume(): Boolean {
        val mp = player ?: return false
        return runCatching {
            mp.start()
            wantsPlaying = true
            updateState(true)
            true
        }.getOrDefault(false)
    }

    /**
     * 现在在放吗（自己这一路）。
     *
     * 按**意图**报，不是按 MediaPlayer 的实际状态——刚调 [play] 时播放器
     * 还没准备好，实际状态是 false，但那明明是要在播。
     */
    fun isPlaying(): Boolean = wantsPlaying && player != null

    /**
     * 注册媒体会话。
     *
     * 不注册的话，系统不认识这个播放源——音量键按不动，通知栏也不显示。
     *
     * **必须在主线程创建**：MediaSession 内部会建 Handler，而 Handler 要
     * 当前线程有 Looper。后台线程上建会直接抛
     *「Attempt to read from field 'android.os.Looper.mQueue' on a null object」，
     * 结果是会话没注册上，音量键按不动、也读不到歌名。
     */
    private fun ensureSession() {
        if (session != null) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { ensureSession() }
            return
        }
        runCatching {
            val s = MediaSession(context, "LilySongPlayer").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() {
                        // 片段播完了播放器就被释放了，这时候按播放键得从头来，
                        // 不然就是「按了没反应」。
                        val song = current
                        if (player == null && song != null) {
                            play(song)
                            return
                        }
                        runCatching { player?.start() }
                        wantsPlaying = true
                        updateState(true)
                    }

                    override fun onPause() {
                        runCatching { player?.pause() }
                        wantsPlaying = false
                        updateState(false)
                    }

                    override fun onStop() { stop() }
                })
                isActive = true
            }
            session = s
            // 会话是异步建好的（可能要切主线程），建好后补一次当前状态——
            // 否则「已经开播、会话后建好」时状态就丢了，系统那边显示的是空的。
            updateState(wantsPlaying)
        }.onFailure { Log.w(TAG, "session failed: ${it.message}") }
    }

    private fun updateState(playing: Boolean) {
        // 会话可能在主线程才建好；没建好就等它建好时再补状态。
        val s = session ?: run {
            mainHandler.post { updateState(playing) }
            return
        }
        val state = if (playing) {
            PlaybackState.STATE_PLAYING
        } else if (player != null) {
            // 播放器还在，只是暂停了——别报成「停」。
            PlaybackState.STATE_PAUSED
        } else {
            PlaybackState.STATE_STOPPED
        }
        val position = runCatching { (player?.currentPosition ?: 0).toLong() }.getOrDefault(0L)
        runCatching {
            s.setPlaybackState(
                PlaybackState.Builder()
                    .setState(state, position, 1f)
                    // 不声明 actions，系统就不会把媒体键转给我们——
                    // 耳机上的暂停键按下去一点反应都没有。
                    .setActions(
                        PlaybackState.ACTION_PLAY or
                            PlaybackState.ACTION_PAUSE or
                            PlaybackState.ACTION_PLAY_PAUSE or
                            PlaybackState.ACTION_STOP,
                    )
                    .build(),
            )
        }
        val song = current
        if (song != null) {
            runCatching {
                s.setMetadata(
                    android.media.MediaMetadata.Builder()
                        .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, song.title)
                        .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, song.artist)
                        .putString(android.media.MediaMetadata.METADATA_KEY_ALBUM, song.album)
                        .build(),
                )
            }
        }
    }

    private companion object {
        const val TAG = "Lily"
    }
}
