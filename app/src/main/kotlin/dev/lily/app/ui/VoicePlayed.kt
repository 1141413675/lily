package dev.lily.app.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 语音播过没有（进程内）。
 *
 * 角色发来的语音没听过时，气泡右上角带一个红点；点一下播放就消。
 * 只存在内存里：重启后红点会回来，这只是界面状态，不值得为它落盘。
 */
internal object VoicePlayed {
    private val _ids = MutableStateFlow<Set<Long>>(emptySet())
    val ids: StateFlow<Set<Long>> = _ids.asStateFlow()

    fun mark(id: Long) {
        if (id !in _ids.value) _ids.value = _ids.value + id
    }
}
