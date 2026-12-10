package dev.lily.app.town

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs

/**
 * 小镇的像素底座。
 *
 * 世界固定 352×800 个虚拟像素（32px 瓦片 × 11×25），运行时按整数倍放大到屏幕。
 * 角色用 LPC 64×64 帧（脚底在帧内 y=62、中线 x=32），场景布景由 [TownScene] 直接画。
 */

internal const val TILE = 32
internal const val MAP_COLS = 11
internal const val MAP_ROWS = 25
internal const val WORLD_W = MAP_COLS * TILE // 352
internal const val WORLD_H = MAP_ROWS * TILE // 800

/** 竖向分区；布局变化只改这里。 */
internal const val WALL_BOTTOM = 320f
internal const val UPPER_WALK = 320f
internal const val ROAD_TOP = 384f
internal const val ROAD_BOTTOM = 480f
internal const val LOWER_WALK = 480f
internal const val PARK_TOP = 544f

internal const val BENCH_Y = 632f
internal const val BENCH_PLAYER_X = 158f
internal const val BENCH_GIRL_X = 194f

/** 稳定的伪随机：同一格永远得到同一个数，不会每帧闪。 */
internal fun noise2(x: Int, y: Int): Int {
    var h = x * 374761393 + y * 668265263
    h = (h xor (h shr 13)) * 1274126177
    return abs(h xor (h shr 16))
}

/** 全场景共用的调色板：只允许出现这些颜色。 */
internal object Palette {
    val stoneDark = Color(0xFF8B8072)
    val stone = Color(0xFFA99C8A)
    val stoneLit = Color(0xFFBFB2A0)
    val mortar = Color(0xFF7A7064)
    val archIn = Color(0xFF3E3A40)

    val roofDark = Color(0xFF8A4A3A)
    val roof = Color(0xFFAB5F49)
    val roofLit = Color(0xFFC47A5F)

    val wallWarm = Color(0xFFE8D6BA)
    val wallWarmShade = Color(0xFFD2BE9F)
    val wallCool = Color(0xFFD5DDE0)
    val wallCoolShade = Color(0xFFBCC7CC)

    val wood = Color(0xFF8A5A3C)
    val woodDark = Color(0xFF6A422A)
    val woodLit = Color(0xFFA87752)

    val glass = Color(0xFF7FA4B8)
    val glassDark = Color(0xFF527488)
    val frame = Color(0xFF5E4B3B)

    val pave = Color(0xFFCFC5B2)
    val paveAlt = Color(0xFFC3B8A4)
    val paveDark = Color(0xFFA79C89)

    val roadBase = Color(0xFF8E8A80)
    val roadDark = Color(0xFF84807A)
    val roadLit = Color(0xFF98938A)
    val roadGap = Color(0xFF6F6B62)

    val grass = Color(0xFF7FAE5C)
    val grassDark = Color(0xFF689549)
    val grassLit = Color(0xFF95C070)

    val metal = Color(0xFF4B4E58)
    val metalLit = Color(0xFF6B6F7C)

    val leafDark = Color(0xFF3E6B3C)
    val leaf = Color(0xFF4F8449)
    val leafLit = Color(0xFF6BA05B)

    val trunk = Color(0xFF6B4A34)
    val trunkLit = Color(0xFF7E5940)

    val glow = Color(0xFFFFE9A8)
}

/**
 * 一张 LPC 图集：64×64 一帧，[cols]×[rows] 帧。
 * 行序固定为 上 / 左 / 下 / 右。
 */
internal class LpcSheet(val image: ImageBitmap, val cols: Int, val rows: Int) {
    fun frameOf(facing: Facing): Int = when (facing) {
        Facing.UP -> 0
        Facing.LEFT -> 1
        Facing.DOWN -> 2
        Facing.RIGHT -> 3
    }
}

/** 把一个 LPC 帧按「脚底中心」画到世界坐标 (x, y)。 */
internal fun DrawScope.drawLpc(
    sheet: LpcSheet,
    x: Float,
    y: Float,
    col: Int,
    facing: Facing
) {
    val row = sheet.frameOf(facing)
    val c = col.coerceIn(0, sheet.cols - 1)
    drawImage(
        image = sheet.image,
        srcOffset = IntOffset(c * 64, row * 64),
        srcSize = IntSize(64, 64),
        dstOffset = IntOffset((x - 32f).toInt(), (y - 62f).toInt()),
        dstSize = IntSize(64, 64),
        filterQuality = FilterQuality.None
    )
}