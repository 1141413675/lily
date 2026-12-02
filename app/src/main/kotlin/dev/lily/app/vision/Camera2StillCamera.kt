package dev.lily.app.vision

import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Size
import android.view.Surface
import android.view.TextureView
import android.view.WindowManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 通话里「给角色看」的相机：只取静帧，不录像、不录音。
 *
 * 用 Camera2 直接取 JPEG，不引入额外依赖；预览只用于让用户对准。
 * 相机开关、拍照、压缩都在独立线程上，任何一步失败都返回 null，交给上层静默降级。
 */
class Camera2StillCamera(private val context: Context) : StillFrameSource {
    private val manager: CameraManager? = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("lily-vision-camera").apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile
    private var device: CameraDevice? = null

    @Volatile
    private var session: CameraCaptureSession? = null

    @Volatile
    private var reader: ImageReader? = null
    private var preview: TextureView? = null
    private var previewSurface: Surface? = null
    @Volatile
    private var previewSize: Size = Size(1280, 720)
    private var lensFacing = CameraCharacteristics.LENS_FACING_BACK
    private var sensorOrientation = 0
    @Volatile
    private var pending: CompletableDeferred<ByteArray?>? = null
    private var sessionReady = CompletableDeferred<Unit>()

    @Volatile
    private var released = false

    /** 前/后镜头；通话里默认后置，用户可换到前置看自己。 */
    fun useLens(front: Boolean) {
        val facing = if (front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        if (facing == lensFacing) return
        lensFacing = facing
        // 取景框还没就绪时不用主动开：surface 可用时会按新镜头打开。
        if (preview?.isAvailable == true) handler.post { openInternal() }
    }

    fun bindPreview(view: TextureView) {
        preview = view
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
                handler.post { openInternal() }
            }

            override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
                applyCenterCrop(view, width, height)
            }

            override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
                if (preview === view) preview = null
                return true
            }

            override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
        }
        // 复用的 TextureView 可能已经有 SurfaceTexture，这时不会再回调 available，得主动开一次。
        if (view.isAvailable) handler.post { openInternal() }
    }

    fun clearPreview() {
        preview = null
    }

    override suspend fun captureJpeg(): ByteArray? {
        if (released) return null
        withTimeoutOrNull(OPEN_TIMEOUT_MS) { sessionReady.await() } ?: return null
        val captureSession = session ?: return null
        val captureReader = reader ?: return null
        val target = device ?: return null
        val deferred = CompletableDeferred<ByteArray?>()
        pending = deferred
        return try {
            val request = target.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(captureReader.surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
                set(CaptureRequest.JPEG_QUALITY, 85)
                set(CaptureRequest.JPEG_ORIENTATION, jpegOrientation())
            }.build()
            captureSession.capture(request, null, handler)
            withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { deferred.await() }
        } catch (e: Exception) {
            null
        } finally {
            if (pending === deferred) pending = null
        }
    }

    override fun release() {
        // 一次「给角色看」结束时只关相机，不销毁对象：用户随时可以再按一次。
        preview = null
        handler.post { closeInternal() }
    }

    /** 离开通话页才彻底退出线程；之后这个实例不再复用。 */
    fun shutdown() {
        if (released) return
        released = true
        preview = null
        handler.post { closeInternal() }
        handler.postDelayed({ thread.quitSafely() }, RELEASE_DELAY_MS)
    }

    private fun openInternal() {
        if (released) return
        closeInternal()
        sessionReady = CompletableDeferred()
        val cameraManager = manager ?: run {
            sessionReady.complete(Unit)
            return
        }
        try {
            val id = cameraManager.cameraIdList.firstOrNull { candidate ->
                cameraManager.getCameraCharacteristics(candidate)
                    .get(CameraCharacteristics.LENS_FACING) == lensFacing
            } ?: cameraManager.cameraIdList.firstOrNull() ?: run {
                sessionReady.complete(Unit)
                return
            }
            val characteristics = cameraManager.getCameraCharacteristics(id)
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0
            val sizes = characteristics
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(ImageFormat.JPEG)
                ?.toList()
                .orEmpty()
            val jpegSize = chooseJpegSize(sizes)
            val previewSizes = characteristics
                .get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                ?.getOutputSizes(SurfaceTexture::class.java)
                ?.toList()
                .orEmpty()
            previewSize = choosePreviewSize(previewSizes, jpegSize)
            val jpegReader = ImageReader.newInstance(jpegSize.width, jpegSize.height, ImageFormat.JPEG, 2)
            jpegReader.setOnImageAvailableListener(::onImageAvailable, handler)
            reader = jpegReader

            @Suppress("MissingPermission")
            cameraManager.openCamera(
                id,
                object : CameraDevice.StateCallback() {
                    override fun onOpened(camera: CameraDevice) {
                        if (released) {
                            camera.close()
                            return
                        }
                        device = camera
                        createSession(camera, jpegReader)
                    }

                    override fun onDisconnected(camera: CameraDevice) {
                        camera.close()
                        if (device === camera) device = null
                        sessionReady.complete(Unit)
                    }

                    override fun onError(camera: CameraDevice, error: Int) {
                        camera.close()
                        if (device === camera) device = null
                        sessionReady.complete(Unit)
                    }
                },
                handler,
            )
        } catch (e: Exception) {
            sessionReady.complete(Unit)
        }
    }

    private fun createSession(camera: CameraDevice, jpegReader: ImageReader) {
        try {
            val surfaceTexture = preview?.surfaceTexture
            val outputs = buildList {
                add(jpegReader.surface)
                if (surfaceTexture != null) {
                    surfaceTexture.setDefaultBufferSize(previewSize.width, previewSize.height)
                    val surface = Surface(surfaceTexture)
                    previewSurface = surface
                    add(surface)
                }
            }
            camera.createCaptureSession(
                outputs,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(configured: CameraCaptureSession) {
                        if (released) {
                            configured.close()
                            return
                        }
                        session = configured
                        preview?.let { applyCenterCrop(it, it.width, it.height) }
                        startPreview(configured, camera)
                        sessionReady.complete(Unit)
                    }

                    override fun onConfigureFailed(configured: CameraCaptureSession) {
                        configured.close()
                        sessionReady.complete(Unit)
                    }
                },
                handler,
            )
        } catch (e: Exception) {
            sessionReady.complete(Unit)
        }
    }

    /**
     * 取景框不是自动亮的：会话里必须有持续请求把帧送到预览 Surface。
     * 之前只发了拍照请求，所以采集正常、屏幕全黑。
     */
    private fun startPreview(session: CameraCaptureSession, camera: CameraDevice) {
        val surface = previewSurface ?: return
        runCatching {
            val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            }.build()
            session.setRepeatingRequest(request, null, handler)
        }
    }

    private fun onImageAvailable(source: ImageReader) {
        // 无论有没有人在等，都必须把这一帧取走关掉，否则 ImageReader 的缓冲会被占满。
        val raw = try {
            source.acquireLatestImage()?.use { image ->
                val buffer = image.planes.firstOrNull()?.buffer ?: return@use null
                ByteArray(buffer.remaining()).also { buffer.get(it) }
            }
        } catch (e: Exception) {
            null
        }
        val jpeg = raw?.let { VisionJpeg.normalize(it) }
        val deferred = pending
        pending = null
        if (deferred != null && !deferred.isCompleted) deferred.complete(jpeg)
    }

    private fun closeInternal() {
        runCatching { session?.close() }
        session = null
        runCatching { device?.close() }
        device = null
        runCatching { reader?.close() }
        reader = null
        runCatching { previewSurface?.release() }
        previewSurface = null
        pending?.let { if (!it.isCompleted) it.complete(null) }
        pending = null
    }

    private fun chooseJpegSize(sizes: List<Size>): Size {
        val usable = sizes.filter { it.width > 0 && it.height > 0 }
        if (usable.isEmpty()) return Size(1280, 720)
        // 优先挑长边刚过 1280 的档位：够清楚，又不会让解码太慢。
        return usable.minByOrNull { size ->
            val longEdge = maxOf(size.width, size.height)
            val shortEdge = minOf(size.width, size.height)
            when {
                longEdge < VisionJpeg.MAX_LONG_EDGE || shortEdge < VisionJpeg.MAX_SHORT_EDGE ->
                    (VisionJpeg.MAX_LONG_EDGE - longEdge).coerceAtLeast(0) + 10_000
                else -> longEdge - VisionJpeg.MAX_LONG_EDGE
            }
        } ?: usable.first()
    }

    /**
     * 预览只用来看清有没有对准，跟拍照帧保持同一宽高比即可；
     * 尺寸别太大，省带宽也省 GPU（有些机器对超大 preview buffer 会直接出黑帧）。
     */
    private fun choosePreviewSize(sizes: List<Size>, jpegSize: Size): Size {
        val usable = sizes.filter { it.width > 0 && it.height > 0 }
        if (usable.isEmpty()) return jpegSize
        val ratio = jpegSize.width.toFloat() / jpegSize.height
        val sameRatio = usable.filter { candidate ->
            val r = candidate.width.toFloat() / candidate.height
            kotlin.math.abs(r - ratio) <= ratio * 0.02f
        }
        val pool = sameRatio.ifEmpty { usable }
        return pool.minByOrNull { size ->
            val longEdge = maxOf(size.width, size.height)
            (longEdge - PREVIEW_LONG_EDGE).let { if (it >= 0) it else -it + 10_000 }
        } ?: jpegSize
    }

    private fun jpegOrientation(): Int {
        val degrees = when (context.getSystemService(WindowManager::class.java)?.defaultDisplay?.rotation) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }
        return if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            (sensorOrientation + degrees) % 360
        } else {
            (sensorOrientation - degrees + 360) % 360
        }
    }

    /**
     * 预览变换：先按传感器朝向旋转，再对前置做镜像，最后等比放大到铺满并居中裁切。
     * 只缩放不拉伸，竖屏下不会把 4:3 的画面拉变长。
     */
    private fun applyCenterCrop(view: TextureView, viewWidth: Int, viewHeight: Int) {
        if (viewWidth <= 0 || viewHeight <= 0) return
        val degrees = displayDegrees(view)
        val rotation = if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
            (sensorOrientation + degrees) % 360
        } else {
            (sensorOrientation - degrees + 360) % 360
        }
        val centerX = viewWidth / 2f
        val centerY = viewHeight / 2f
        val matrix = Matrix().apply {
            postRotate(rotation.toFloat(), centerX, centerY)
            if (lensFacing == CameraCharacteristics.LENS_FACING_FRONT) {
                postScale(-1f, 1f, centerX, centerY)
            }
            // 旋转 90°/270° 后，缓冲区在屏幕坐标系里的宽高互换。
            val bufferWidth = if (rotation % 180 == 90) previewSize.height else previewSize.width
            val bufferHeight = if (rotation % 180 == 90) previewSize.width else previewSize.height
            val scale = maxOf(viewWidth.toFloat() / bufferWidth, viewHeight.toFloat() / bufferHeight)
            postScale(scale, scale, centerX, centerY)
        }
        view.setTransform(matrix)
    }

    private fun displayDegrees(view: TextureView): Int =
        when (view.display?.rotation ?: Surface.ROTATION_0) {
            Surface.ROTATION_90 -> 90
            Surface.ROTATION_180 -> 180
            Surface.ROTATION_270 -> 270
            else -> 0
        }

    private companion object {
        const val OPEN_TIMEOUT_MS = 4_000L
        const val CAPTURE_TIMEOUT_MS = 4_000L
        const val RELEASE_DELAY_MS = 600L
        const val PREVIEW_LONG_EDGE = 1280
    }
}
