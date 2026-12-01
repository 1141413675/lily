package dev.lily.app.vision

/**
 * 静帧来源。通话页由 Camera2 实现，聊天页由系统相机拍下的一张照片实现；
 * 视觉链路只认「给我一张已经压好的 JPEG」，不关心相机怎么打开。
 */
interface StillFrameSource {
    /** 取一张 720p 的 JPEG；取不到返回 null，绝不抛异常打断通话。 */
    suspend fun captureJpeg(): ByteArray?

    /** 停止取帧并释放相机；重复调用无副作用。 */
    fun release()
}
