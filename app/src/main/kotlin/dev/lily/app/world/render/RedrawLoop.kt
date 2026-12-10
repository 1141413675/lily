package dev.lily.app.world.render

/**
 * 重绘闸门：画面没变就一帧都不画。
 *
 * 世界里大部分内容在烘焙里，但**不画**和**画了没变**是两件事：
 * 只要没有新事件（人物挪动、时段切换、镜头移动、编辑），
 * [nextFrame] 就该返回 false，让上层不必往 Canvas 上再推一次。
 *
 * 纯 Kotlin，时间从外面喂进来，所以「静止 3 秒」能直接单测。
 */
class RedrawLoop {

    private var dirty = true
    private var lastMs = -1L

    var frames: Int = 0
        private set

    /** 有东西变了；同一帧内重复调用只算一次 */
    fun invalidate() {
        dirty = true
    }

    /**
     * 推一次时钟。返回 true 表示这一帧需要重绘。
     * 每帧最多画一次，哪怕这 16 毫秒里被 invalidate 了十次。
     */
    fun nextFrame(nowMs: Long): Boolean {
        if (!dirty) {
            lastMs = nowMs
            return false
        }
        dirty = false
        frames++
        lastMs = nowMs
        return true
    }

    val lastFrameMs: Long get() = lastMs

    /** 距离上一帧过了多久；用于动画帧的自适应降帧 */
    fun idleMs(nowMs: Long): Long = if (lastMs < 0) 0 else nowMs - lastMs
}