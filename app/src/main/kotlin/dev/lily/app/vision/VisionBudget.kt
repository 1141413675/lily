package dev.lily.app.vision

/**
 * 一次「给角色看」的成本上限：只在用户主动开启时采样，单次最多拍几张、最多看多久、
 * 最多请模型描述几次。全部用完就自动停，不需要用户再操作。
 */
data class VisionBudget(
    /** 两帧之间至少隔多久；1.5 秒一帧，画面不会太跳，也不会太耗流量。 */
    val intervalMs: Long = 1_500,
    /** 一次会话最长多久；到点自动停。 */
    val maxDurationMs: Long = 12_000,
    /** 一次会话最多取多少张静帧。 */
    val maxFrames: Int = 8,
    /** 每取几张才送一次模型：不是每一帧都上传，控制调用次数。 */
    val describeEveryFrames: Int = 2,
    /** 一次会话最多描述几次，避免角色一直碎碎念。 */
    val maxDescriptions: Int = 3,
)

/**
 * 采样节奏的唯一判定处，纯 Kotlin，不碰相机与网络，方便单测。
 * 时间与帧数都由调用方显式传入，不在内部读系统时钟。
 */
class VisionPacer(
    private val budget: VisionBudget,
    private val clock: () -> Long,
) {
    private var startedAt = 0L

    var frames: Int = 0
        private set

    var descriptions: Int = 0
        private set

    fun start() {
        startedAt = clock()
        frames = 0
        descriptions = 0
    }

    /** 还能不能继续取帧：时长、帧数、描述次数任意一个用满就停。 */
    fun canCapture(): Boolean =
        clock() - startedAt < budget.maxDurationMs &&
            frames < budget.maxFrames &&
            descriptions < budget.maxDescriptions

    fun onFrameCaptured() {
        frames++
    }

    /** 刚才那一帧要不要真正送给模型。 */
    fun shouldDescribe(): Boolean =
        descriptions < budget.maxDescriptions && frames > 0 && frames % budget.describeEveryFrames == 0

    fun onDescribed() {
        descriptions++
    }

    fun nextDelayMs(): Long = budget.intervalMs
}
