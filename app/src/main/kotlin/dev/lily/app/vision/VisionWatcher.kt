package dev.lily.app.vision

import kotlinx.coroutines.delay

data class WatchResult(val frames: Int, val descriptions: Int, val failed: Boolean)

/**
 * 一次「给角色看」的采样循环：按预算取帧、按节奏请模型描述、把描述交给通话去念。
 * 纯协程，不绑定 Android；相机和模型都以函数传入，方便单测与替换。
 */
class VisionWatcher(
    private val budget: VisionBudget = VisionBudget(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun run(
        source: StillFrameSource,
        active: () -> Boolean,
        describe: suspend (jpeg: ByteArray, previous: String?) -> String?,
        onLine: suspend (String) -> Unit,
    ): WatchResult {
        val pacer = VisionPacer(budget, clock)
        pacer.start()
        var previous: String? = null
        var captureMisses = 0
        var describeMisses = 0
        var spoken = 0
        while (active() && pacer.canCapture()) {
            val jpeg = source.captureJpeg()
            if (jpeg == null) {
                captureMisses++
                if (captureMisses >= MAX_MISSES) break
                delay(pacer.nextDelayMs())
                continue
            }
            captureMisses = 0
            pacer.onFrameCaptured()
            if (pacer.shouldDescribe()) {
                val line = describe(jpeg, previous)
                pacer.onDescribed()
                if (line != null) {
                    previous = line
                    describeMisses = 0
                    spoken++
                    onLine(line)
                } else {
                    describeMisses++
                    if (describeMisses >= MAX_MISSES) break
                }
            }
            delay(pacer.nextDelayMs())
        }
        return WatchResult(pacer.frames, spoken, spoken == 0)
    }

    companion object {
        /** 连续这么多次取不到帧或描述失败就停，不在坏掉的链路上空转。 */
        const val MAX_MISSES = 2

        const val CALL_QUESTION = "镜头里现在是什么？如果是我，就说说你看到我什么样子；如果是别的东西，就说你看到了什么。"
    }
}
