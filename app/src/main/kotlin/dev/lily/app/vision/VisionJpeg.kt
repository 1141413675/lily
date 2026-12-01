package dev.lily.app.vision

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * 把相机取到的原始 JPEG 压到 720p：长边不超过 1280、短边不超过 720，质量 72。
 * 只在采样线程里调用；解码失败返回 null，由调用方当作这一帧没取到。
 */
object VisionJpeg {
    const val MAX_LONG_EDGE = 1280
    const val MAX_SHORT_EDGE = 720
    const val QUALITY = 72

    fun normalize(raw: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
        }
        val decoded = BitmapFactory.decodeByteArray(raw, 0, raw.size, options) ?: return null
        val scaled = scaleDown(decoded)
        return try {
            ByteArrayOutputStream().use { out ->
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)) return null
                out.toByteArray()
            }
        } finally {
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
        }
    }

    fun normalize(file: File): ByteArray? =
        runCatching { normalize(file.readBytes()) }.getOrNull()

    /** 先按整数倍降采样解码，避免超大原图占满内存。 */
    internal fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= MAX_LONG_EDGE && height / (sample * 2) >= MAX_SHORT_EDGE) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDown(source: Bitmap): Bitmap {
        val longEdge = maxOf(source.width, source.height)
        val shortEdge = minOf(source.width, source.height)
        if (longEdge <= MAX_LONG_EDGE && shortEdge <= MAX_SHORT_EDGE) return source
        val ratio = minOf(
            MAX_LONG_EDGE.toFloat() / longEdge,
            MAX_SHORT_EDGE.toFloat() / shortEdge,
        )
        val width = (source.width * ratio).toInt().coerceAtLeast(1)
        val height = (source.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, width, height, true)
    }
}
