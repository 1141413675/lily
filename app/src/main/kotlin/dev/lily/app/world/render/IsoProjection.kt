package dev.lily.app.world.render

import kotlin.math.floor

/**
 * 等距投影：一套写死的规则，所有物件都从它长出来。
 *
 * 与 `docs/world/pixel-spec.md` 对齐的数字：
 *  - 1 米 = 32 像素；斜 45° + 俯 30°，画面斜率 2:1，透视线 ±26.6°
 *  - 1 米格投影 32×16，2 米地砖 64×32
 *  - 高度直接乘 32：一层楼 2.6 米 = 83 像素，台阶 0.1 米 = 3 像素
 *
 * 这个文件是纯 Kotlin：不碰 Canvas，也不碰 Android，
 * 所以镜头换算、深度、光照都能在 JVM 单测里直接算，不用起模拟器。
 */
object Iso {
    const val PX_PER_M = 32f

    /** (i - j) 每米在屏幕上的横移：1 米格宽 32px，所以半宽 16 */
    const val X_PER_M = 16f

    /** (i + j) 每米在屏幕上的纵移：2:1 斜率，所以是 8 */
    const val Y_PER_M = 8f

    /** 台阶固定 3 像素（0.1 米 × 32） */
    const val STEP_PX = 3

    fun sx(i: Float, j: Float): Float = (i - j) * X_PER_M

    fun sy(i: Float, j: Float, z: Float = 0f): Float = (i + j) * Y_PER_M - z * PX_PER_M
}

/**
 * 24 色调色板。明暗靠换色，不靠半透明，也不用渐变。
 * 名字沿用阶段 0 文档里的叫法，改色只改这里。
 */
object Pal {
    val INK = 0xFF2B2129.toInt()
    val SHADE = 0xFF4A5364.toInt()

    val GRASS = 0xFF7FAE5C.toInt()
    val GRASS_D = 0xFF699749.toInt()
    val GRASS_L = 0xFF95C070.toInt()

    val PAVE = 0xFFCDC2AC.toInt()
    val PAVE_D = 0xFFAEA391.toInt()
    val PAVE_L = 0xFFDCD2BC.toInt()

    val ROAD = 0xFF8B8780.toInt()
    val ROAD_D = 0xFF6F6B60.toInt()
    val ROAD_L = 0xFF9E9A8E.toInt()

    val WATER = 0xFF8FBDC6.toInt()
    val WATER_D = 0xFF6C9BA6.toInt()
    val WATER_L = 0xFFB6DADF.toInt()

    val SAND = 0xFFCBB98A.toInt()

    val WALL = 0xFFF0E6CE.toInt()
    val WALL_D = 0xFFD3C4A6.toInt()
    val WALL_DD = 0xFFB2A38A.toInt()

    val ROOF = 0xFFA75C46.toInt()
    val ROOF_D = 0xFF86483A.toInt()
    val ROOF_L = 0xFFC4805E.toInt()

    val WOOD = 0xFF8A5A3C.toInt()
    val WOOD_D = 0xFF6A422A.toInt()
    val WOOD_L = 0xFFA87752.toInt()

    val CLOTH = 0xFF6E8FA8.toInt()
    val CLOTH_D = 0xFF54718A.toInt()

    val SKIN = 0xFFF0C9A8.toInt()
    val SKIN_D = 0xFFD3A887.toInt()

    val GLASS = 0xFF7FA4B8.toInt()
    val GLASS_L = 0xFFB6D2DD.toInt()

    val METAL = 0xFF4A4D57.toInt()
    val METAL_L = 0xFF6E7280.toInt()

    val LEAF = 0xFF4E8448.toInt()
    val LEAF_D = 0xFF3C6A3B.toInt()

    val GLOW = 0xFFFFE7A6.toInt()
}

/**
 * 镜头：世界坐标（米）↔ 屏幕坐标（像素）。
 *
 * 只做平移和整数倍缩放，不旋转、不倾斜——等距的角度已经在投影里了，
 * 镜头再转就会让像素对不齐。
 */
class Camera(
    var centerI: Float = 6f,
    var centerJ: Float = 6f,
    var zoom: Float = 2f,
) {
    fun screenX(i: Float, j: Float, viewW: Float): Float =
        viewW / 2f + (Iso.sx(i, j) - Iso.sx(centerI, centerJ)) * zoom

    fun screenY(i: Float, j: Float, z: Float, viewH: Float): Float =
        viewH / 2f + (Iso.sy(i, j, z) - Iso.sy(centerI, centerJ, 0f)) * zoom

    /** 屏幕点 → 地面米坐标（z = 0 平面），点地面、点家具都靠它 */
    fun groundAt(x: Float, y: Float, viewW: Float, viewH: Float): Pair<Float, Float> {
        val wx = (x - viewW / 2f) / zoom + Iso.sx(centerI, centerJ)
        val wy = (y - viewH / 2f) / zoom + Iso.sy(centerI, centerJ, 0f)
        // sx = (i-j)*16, sy = (i+j)*8 → 解方程
        val a = wx / Iso.X_PER_M      // i - j
        val b = wy / Iso.Y_PER_M      // i + j
        return (a + b) / 2f to (b - a) / 2f
    }

    fun copy(): Camera = Camera(centerI, centerJ, zoom)
}

/**
 * 纵深键：等距下「越靠前越后画」，用 i+j 再加占地深度。
 * 同一纵深用 id 收尾，保证每帧顺序完全一致（截图回归不能有随机抖动）。
 */
data class DepthKey(val depth: Float, val tie: String) : Comparable<DepthKey> {
    override fun compareTo(other: DepthKey): Int {
        val d = depth.compareTo(other.depth)
        return if (d != 0) d else tie.compareTo(other.tie)
    }
}

fun depthOf(i: Float, j: Float, w: Float = 0f, d: Float = 0f): Float = i + j + (w + d) / 4f

/** 确定性噪声：同一格每帧画得一模一样，不会闪 */
fun noise2(a: Int, b: Int): Int {
    var x = a * 73856093 xor b * 19349663 xor 0x5f3759df
    x = x xor (x ushr 13)
    return x * 1274126177
}

fun noiseUnit(a: Int, b: Int): Float = ((noise2(a, b) and 0xFFFF).toFloat() / 65535f)

/** 地板格到屏幕矩形的粗略外框，供剔除与遮挡判定用 */
data class ScreenRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun overlaps(o: ScreenRect): Boolean =
        right > o.left && o.right > left && bottom > o.top && o.bottom > top

    fun contains(x: Float, y: Float): Boolean = x in left..right && y in top..bottom

    companion object {
        fun around(i: Float, j: Float, w: Float, d: Float, h: Float = 0f): ScreenRect {
            val xs = floatArrayOf(
                Iso.sx(i, j), Iso.sx(i + w, j), Iso.sx(i + w, j + d), Iso.sx(i, j + d),
            )
            val ysTop = floatArrayOf(
                Iso.sy(i, j, h), Iso.sy(i + w, j, h), Iso.sy(i + w, j + d, h), Iso.sy(i, j + d, h),
            )
            val ysBottom = floatArrayOf(
                Iso.sy(i, j), Iso.sy(i + w, j), Iso.sy(i + w, j + d), Iso.sy(i, j + d),
            )
            return ScreenRect(xs.min(), ysTop.min(), xs.max(), ysBottom.max())
        }
    }
}

internal fun Float.roundToPx(): Float = floor(this + 0.5f)