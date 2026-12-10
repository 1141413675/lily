package dev.lily.app.tiles64

import android.graphics.Bitmap

/**
 * iso2x 贴图层：opengameart 的 CC0 素材
 * （Isometric Buildings #1 的建筑件 + isometricLandscape 的地形件）。
 *
 * 原图 132px 宽就是一个 2 米瓦片，这里统一 ×2 成 264px：
 *  - 一个物件 4 米见方、约 4 米高，压在 64px/米 的网格上不糊；
 *  - ×2 是整数倍，像素还是整齐的方块，缩放之后不会出现半像素毛边。
 *
 * 锚点约定：图里那个菱形的**底顶点**，就是这块地皮的南角 (i0, j0) 的地面点。
 * 所以一块 4 米见方的楼 = i∈[i0-4, i0]、j∈[j0-4, j0]，锚在 (i0, j0)。
 */
internal object IsoArt {

    private var opener: ((String) -> Bitmap?)? = null
    private val cache = HashMap<String, Bitmap>()

    var ready = false
        private set

    /** App 里传 assets，JVM 预览图里传 File，都走这一个口子 */
    fun install(f: (String) -> Bitmap?) {
        opener = f
        ready = true
    }

    /** 按名字取一张，取到就往 cache 里塞，之后每帧不再碰 IO */
    fun bmp(name: String): Bitmap? {
        cache[name]?.let { return it }
        val b = opener?.invoke(name) ?: return null
        cache[name] = b
        return b
    }

    /** 一块 4 米瓦片的边长（世界像素），264 / 64 = 4.125 米 */
    fun spanPx(bmp: Bitmap): Float = bmp.width.toFloat()

    /** 这块地皮在网格里占多宽（米） */
    fun spanM(bmp: Bitmap): Float = bmp.width / PXM64

    /**
     * 楼顶凹口有多宽（像素）。
     *
     * 这批 132 宽的楼是「带底座的陈列件」：上面一栋楼，下面一大块台阶基座。
     * 所以不能拿图宽当楼宽 —— 扫上半幅的 alpha 轮廓，取最宽那一行，就是屋檐外沿的宽度。
     */
    fun rimWidthPx(bmp: Bitmap): Float {
        val w = bmp.width
        val yEnd = (bmp.height * 0.45f).toInt()
        var best = 0
        for (y in 0 until yEnd) {
            var l = -1
            var r = -1
            for (x in 0 until w) {
                if (bmp.getPixel(x, y) ushr 24 > 16) {
                    if (l < 0) l = x
                    r = x
                }
            }
            if (l >= 0 && r - l + 1 > best) best = r - l + 1
        }
        return if (best > 0) best.toFloat() else w * 0.75f
    }

    /** 楼顶平面的高度（米）：图的顶行是屋面远角，屋面近角在图里 rimWidth/2 处 */
    fun roofZ(bmp: Bitmap, rimPx: Float): Float = (bmp.height - rimPx / 2f) / PXM64
}