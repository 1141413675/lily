package dev.lily.app.device

import dev.lily.device.SongCandidate
import dev.lily.device.SongPicker

/**
 * 点歌。
 *
 * 把「搜 → 挑 → 播」串起来，并给出能直接读给用户的结果说明。
 *
 * 边界要说清：**播的是 30 秒试听片段**，不是整首。iTunes 官方接口给的
 * 就是这个，整首歌的音频没有公开可直连的地方。
 */
class SongService(
    private val search: SongSearchClient,
    /**
     * 播这一首。返回 true 表示已经在放了。
     *
     * 只收一个函数而不是整个 [MediaControl]——点歌只需要「播」这一件事，
     * 别的（暂停、切歌、读当前会话）不归它管。
     */
    private val play: suspend (SongCandidate) -> Boolean,
) {

    /** 搜歌但不播——用户问「有没有这首歌」。 */
    suspend fun find(query: String, limit: Int = 12): List<SongCandidate> =
        search.search(query, limit)

    /**
     * 点歌：搜 → 挑最像的 → 播。
     *
     * @return 播放结果，说明文字可直接读给用户
     */
    suspend fun playSong(query: String): SongResult {
        val keyword = query.trim()
        if (keyword.isEmpty()) {
            return SongResult.Failed("用户没说想听什么歌")
        }
        val candidates = search.search(keyword)
        if (candidates.isEmpty()) {
            return SongResult.Failed("没搜到「$keyword」")
        }
        val picked = SongPicker.pick(keyword, candidates)
        if (picked == null) {
            return SongResult.Failed(
                "搜到几首都不太像「$keyword」",
                candidates = candidates,
            )
        }
        if (picked.previewUrl.isBlank()) {
            return SongResult.Failed(
                "「${picked.title}」没有能播的试听",
                candidates = candidates,
            )
        }
        val ok = play(picked)
        return if (ok) {
            SongResult.Playing(picked)
        } else {
            SongResult.Failed("「${picked.title}」播不出来", candidates = candidates)
        }
    }
}

/** 点歌的结果。 */
sealed interface SongResult {

    /** 播起来了。 */
    data class Playing(val song: SongCandidate) : SongResult

    /** 没播成。带候选，方便告诉角色有哪些选择。 */
    data class Failed(
        val reason: String,
        val candidates: List<SongCandidate> = emptyList(),
    ) : SongResult

    /**
     * 能直接读给用户的一句话。
     *
     * 带链接是故意的：真人聊天里分享音乐，发的就是链接。用户点开能在
     * 音乐 App 里听完整版——试听片段只是此刻先让角色有声音。
     */
    fun say(): String = when (this) {
        is Playing -> {
            val who = song.artist.ifBlank { "不知道是谁" }
            val text = "给你放了「${song.title}」（$who），这是三十秒的试听片段"
            if (song.linkUrl.isNotBlank()) "$text：${song.linkUrl}" else text
        }
        is Failed -> if (candidates.isEmpty()) {
            reason
        } else {
            "$reason。倒是搜到这些：${SongPicker.describe(candidates)}"
        }
    }
}
