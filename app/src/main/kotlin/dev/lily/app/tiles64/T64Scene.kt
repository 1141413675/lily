package dev.lily.app.tiles64

import dev.lily.app.tiles64.C64.BRICK
import dev.lily.app.tiles64.C64.GLASS
import dev.lily.app.tiles64.C64.GLASS_L
import dev.lily.app.tiles64.C64.GRASS
import dev.lily.app.tiles64.C64.GRASS_D
import dev.lily.app.tiles64.C64.GRASS_L
import dev.lily.app.tiles64.C64.INK
import dev.lily.app.tiles64.C64.LEAF
import dev.lily.app.tiles64.C64.LEAF_D
import dev.lily.app.tiles64.C64.LEAF_L
import dev.lily.app.tiles64.C64.METAL
import dev.lily.app.tiles64.C64.PAVE
import dev.lily.app.tiles64.C64.PAVE_D
import dev.lily.app.tiles64.C64.PAVE_L
import dev.lily.app.tiles64.C64.ROAD
import dev.lily.app.tiles64.C64.ROAD_D
import dev.lily.app.tiles64.C64.ROAD_L
import dev.lily.app.tiles64.C64.ROOF
import dev.lily.app.tiles64.C64.ROOF_D
import dev.lily.app.tiles64.C64.ROOF_L
import dev.lily.app.tiles64.C64.TEAL
import dev.lily.app.tiles64.C64.TEAL_D
import dev.lily.app.tiles64.C64.TEAL_L
import dev.lily.app.tiles64.C64.TRUNK
import dev.lily.app.tiles64.C64.WALL
import dev.lily.app.tiles64.C64.WALL_D
import dev.lily.app.tiles64.C64.WALL_L
import dev.lily.app.tiles64.C64.WHITE
import dev.lily.app.tiles64.C64.WOOD
import dev.lily.app.tiles64.C64.WOOD_D

/** 地面瓦片编号 —— 这一层就是将来塞素材包的地方 */
const val T_GRASS = 0
const val T_PAVE = 1
const val T_ROAD = 2

const val MAP_TI = 8          // 8 格 × 2 米 = 16 米宽
const val MAP_TJ = 11         // 11 格 × 2 米 = 22 米深

fun groundId(ti: Int, tj: Int): Int = when (tj) {
    2, 5, 8, 9, 10 -> T_PAVE
    3, 4 -> T_ROAD
    else -> T_GRASS
}

// ---------- 地面 ----------

/** 地面可以按任意格范围烘：范围超出街区的一律算草地，用来把屏幕填满 */
internal fun drawGround(p: P64, ti0: Int = 0, ti1: Int = MAP_TI, tj0: Int = 0, tj1: Int = MAP_TJ) {
    for (tj in tj0 until tj1) {
        for (ti in ti0 until ti1) {
            val i0 = ti * 2f
            val j0 = tj * 2f
            val id = if (ti in 0 until MAP_TI && tj in 0 until MAP_TJ) groundId(ti, tj) else T_GRASS
            // 2 米一格 = 128×64，四个角
            when (id) {
                T_GRASS -> grass(p, ti, tj, i0, j0)
                T_PAVE -> pave(p, ti, tj, i0, j0)
                else -> road(p, ti, tj, i0, j0)
            }
            // 格与格之间不留缝：菱形边缘再补一条同色，避免浮点取整露黑边
            p.quad(
                when (id) {
                    T_GRASS -> GRASS
                    T_PAVE -> PAVE
                    else -> ROAD
                },
                pt(i0, j0), pt(i0 + 2f, j0), pt(i0 + 2f, j0 + 2f), pt(i0, j0 + 2f)
            )
            when (id) {
                T_GRASS -> grassDetail(p, ti, tj, i0, j0)
                T_PAVE -> paveDetail(p, ti, tj, i0, j0)
                else -> roadDetail(p, ti, tj, i0, j0)
            }
        }
    }
}

/** 世界坐标里 (i0 + 2u, j0 + 2v) 这个点，u/v ∈ [0,1] */
private fun wp(i0: Float, j0: Float, u: Float, v: Float, z: Float = 0f) =
    pt(i0 + u * 2f, j0 + v * 2f, z)

private fun grass(p: P64, ti: Int, tj: Int, i0: Float, j0: Float) {
    p.quad(GRASS, pt(i0, j0), pt(i0 + 2f, j0), pt(i0 + 2f, j0 + 2f), pt(i0, j0 + 2f))
}

private fun grassDetail(p: P64, ti: Int, tj: Int, i0: Float, j0: Float) {
    val seed = ti * 71 + tj * 37
    for (k in 0 until 60) {
        val u = rnd(seed + k, 11, 1f)
        val v = rnd(seed + k, 23, 1f)
        val s = wp(i0, j0, u, v)
        val col = when (k % 5) {
            0 -> GRASS_L
            1, 2 -> GRASS_D
            3 -> 0xFF6B9C42.toInt()
            else -> GRASS_D
        }
        p.px(s.x.toInt().toFloat(), s.y.toInt().toFloat(), col)
    }
    // 几簇草尖，比散点更像草
    for (k in 0 until 5) {
        val u = rnd(seed + k * 13, 31, 1f)
        val v = rnd(seed + k * 13, 41, 1f)
        val s = wp(i0, j0, u, v)
        val x = s.x.toInt().toFloat()
        val y = s.y.toInt().toFloat()
        p.px(x, y, GRASS_D)
        p.px(x, y - 1f, GRASS_L)
        p.px(x + 1f, y, GRASS_D)
        p.px(x - 1f, y - 1f, GRASS_L)
    }
}

private fun pave(p: P64, ti: Int, tj: Int, i0: Float, j0: Float) {
    p.quad(PAVE, pt(i0, j0), pt(i0 + 2f, j0), pt(i0 + 2f, j0 + 2f), pt(i0, j0 + 2f))
}

private fun paveDetail(p: P64, ti: Int, tj: Int, i0: Float, j0: Float) {
    // 1 米见方的石板缝：格内横竖各一条，和邻格合起来正好 1m×1m
    p.line(wp(i0, j0, 0.5f, 0f).x, wp(i0, j0, 0.5f, 0f).y, wp(i0, j0, 0.5f, 1f).x, wp(i0, j0, 0.5f, 1f).y, PAVE_D)
    p.line(wp(i0, j0, 0f, 0.5f).x, wp(i0, j0, 0f, 0.5f).y, wp(i0, j0, 1f, 0.5f).x, wp(i0, j0, 1f, 0.5f).y, PAVE_D)
    // 上边沿一道高光，石板有厚度感
    val a = wp(i0, j0, 0f, 0f)
    val b = wp(i0, j0, 1f, 0f)
    p.line(a.x, a.y, b.x, b.y, PAVE_L)
    val seed = ti * 53 + tj * 29
    for (k in 0 until 22) {
        val s = wp(i0, j0, rnd(seed + k, 7, 1f), rnd(seed + k, 19, 1f))
        p.px(s.x.toInt().toFloat(), s.y.toInt().toFloat(), if (k % 3 == 0) PAVE_L else PAVE_D)
    }
}

private fun road(p: P64, ti: Int, tj: Int, i0: Float, j0: Float) {
    p.quad(ROAD, pt(i0, j0), pt(i0 + 2f, j0), pt(i0 + 2f, j0 + 2f), pt(i0, j0 + 2f))
}

private fun roadDetail(p: P64, ti: Int, tj: Int, i0: Float, j0: Float) {
    val seed = ti * 97 + tj * 43
    for (k in 0 until 46) {
        val s = wp(i0, j0, rnd(seed + k, 3, 1f), rnd(seed + k, 17, 1f))
        p.px(s.x.toInt().toFloat(), s.y.toInt().toFloat(), if (k % 4 == 0) ROAD_L else ROAD_D)
    }
    // 路肩：j = 6 和 j = 10 两条边，一条亮一条暗，路就"陷"下去了
    if (tj == 3) p.line(wp(i0, j0, 0f, 0f).x, wp(i0, j0, 0f, 0f).y, wp(i0, j0, 1f, 0f).x, wp(i0, j0, 1f, 0f).y, PAVE_L)
    if (tj == 4) {
        val a = wp(i0, j0, 0f, 1f)
        val b = wp(i0, j0, 1f, 1f)
        p.line(a.x, a.y, b.x, b.y, PAVE_L)
    }
    // 中心虚线：j = 8
    if (j0 <= 7.9f && j0 + 2f >= 8.1f) {
        val z = 8f
        var i = i0
        while (i < i0 + 2f) {
            p.quad(
                0xFFD9D5C6.toInt(),
                pt(i, z - 0.07f), pt(i + 1f, z - 0.07f), pt(i + 1f, z + 0.07f), pt(i, z + 0.07f)
            )
            i += 2f
        }
    }
    // 斑马线：ti 3、4 两格
    if ((ti == 3 || ti == 4) && (tj == 3 || tj == 4)) {
        var jj = 6.15f
        while (jj < 9.85f) {
            p.quad(
                WHITE,
                pt(i0 + 0.25f, jj), pt(i0 + 1.75f, jj), pt(i0 + 1.75f, jj + 0.5f), pt(i0 + 0.25f, jj + 0.5f)
            )
            jj += 0.95f
        }
    }
}

// ---------- 投影与建筑 ----------

internal fun shadowOf(p: P64, i: Float, j: Float, w: Float, d: Float, z: Float) {
    val k = z * 0.26f
    p.quad(
        0x33000000,
        pt(i - k, j + k * 0.6f), pt(i + w - k, j + k * 0.6f),
        pt(i + w - k, j + d + k * 0.6f), pt(i - k, j + d + k * 0.6f)
    )
}

/** 墙上的窗：i1..i2 是横向范围，jc 是窗所在的墙面（j 常数），z1..z2 是高度范围 */
internal fun windowOnFront(p: P64, i1: Float, i2: Float, jc: Float, z1: Float, z2: Float) {
    p.quad(INK, pt(i1, jc, z1), pt(i2, jc, z1), pt(i2, jc, z2), pt(i1, jc, z2))
    p.quad(GLASS, pt(i1 + 0.04f, jc, z1 + 0.04f), pt(i2 - 0.04f, jc, z1 + 0.04f), pt(i2 - 0.04f, jc, z2 - 0.04f), pt(i1 + 0.04f, jc, z2 - 0.04f))
    val mx = (i1 + i2) / 2f
    val mz = (z1 + z2) / 2f
    p.line(sx(mx, jc), sy(mx, jc, z1 + 0.04f), sx(mx, jc), sy(mx, jc, z2 - 0.04f), INK)
    p.line(sx(i1 + 0.04f, jc), sy(i1 + 0.04f, jc, mz), sx(i2 - 0.04f, jc), sy(i2 - 0.04f, jc, mz), INK)
    // 玻璃反光：一小块斜的亮面，不做渐变
    val a = pt(i1 + 0.1f, jc, z2 - 0.12f)
    val b = pt(i1 + 0.34f, jc, z2 - 0.12f)
    val c2 = pt(i1 + 0.22f, jc, z1 + 0.16f)
    p.tri(GLASS_L, a, b, c2)
    // 窗台
    p.quad(WALL_L, pt(i1 - 0.05f, jc, z1), pt(i2 + 0.05f, jc, z1), pt(i2 + 0.05f, jc, z1 - 0.08f), pt(i1 - 0.05f, jc, z1 - 0.08f))
    p.line(sx(i1 - 0.05f, jc), sy(i1 - 0.05f, jc, z1 - 0.08f), sx(i2 + 0.05f, jc), sy(i2 + 0.05f, jc, z1 - 0.08f), INK)
}

internal fun doorOnFront(p: P64, i1: Float, i2: Float, jc: Float, h: Float) {
    p.quad(INK, pt(i1, jc, 0f), pt(i2, jc, 0f), pt(i2, jc, h), pt(i1, jc, h))
    p.quad(WOOD, pt(i1 + 0.04f, jc, 0f), pt(i2 - 0.04f, jc, 0f), pt(i2 - 0.04f, jc, h - 0.04f), pt(i1 + 0.04f, jc, h - 0.04f))
    // 门板分格
    p.line(sx((i1 + i2) / 2f, jc), sy((i1 + i2) / 2f, jc, 0.1f), sx((i1 + i2) / 2f, jc), sy((i1 + i2) / 2f, jc, h - 0.1f), WOOD_D)
    p.line(sx(i1 + 0.06f, jc), sy(i1 + 0.06f, jc, h * 0.55f), sx(i2 - 0.06f, jc), sy(i2 - 0.06f, jc, h * 0.55f), WOOD_D)
    p.px(sx(i2 - 0.16f, jc), sy(i2 - 0.16f, jc, h * 0.45f), 0xFFD8B45C.toInt())
}

/** 店面遮阳棚：从墙面探出 0.5 米，条纹 4px 一条 */
internal fun awning(p: P64, i1: Float, i2: Float, jc: Float, z: Float, cA: Int, cB: Int) {
    val steps = ((i2 - i1) / 0.34f).toInt().coerceAtLeast(3)
    val step = (i2 - i1) / steps
    for (k in 0 until steps) {
        val a = i1 + k * step
        p.quad(
            if (k % 2 == 0) cA else cB,
            pt(a, jc, z), pt(a + step, jc, z),
            pt(a + step, jc + 0.5f, z - 0.22f), pt(a, jc + 0.5f, z - 0.22f)
        )
    }
    // 前沿一道 1px 深色，撑起来
    val l0 = pt(i1, jc + 0.5f, z - 0.22f)
    val l1 = pt(i2, jc + 0.5f, z - 0.22f)
    p.line(l0.x, l0.y, l1.x, l1.y, INK)
    val t0 = pt(i1, jc, z)
    val t1 = pt(i2, jc, z)
    p.line(t0.x, t0.y, t1.x, t1.y, INK)
}

internal fun house(
    p: P64, i: Float, j: Float, w: Float, d: Float, z: Float,
    teal: Boolean = false, shop: Boolean = false
) {
    val rc = if (teal) TEAL else ROOF
    val rcL = if (teal) TEAL_L else ROOF_L
    val rcD = if (teal) TEAL_D else ROOF_D
    val jd = j + d

    shadowOf(p, i, j, w, d, z)

    // 右墙（+i 面，背光）
    p.quad(WALL_D, pt(i + w, j, 0f), pt(i + w, jd, 0f), pt(i + w, jd, z), pt(i + w, j, z))
    // 前墙（+j 面，迎光）
    p.quad(WALL, pt(i, jd, 0f), pt(i + w, jd, 0f), pt(i + w, jd, z), pt(i, jd, z))

    // 砖缝：每 0.3 米一道 1px 横线，错缝
    var zc = 0.3f
    while (zc < z) {
        p.line(sx(i, jd), sy(i, jd, zc), sx(i + w, jd), sy(i + w, jd, zc), BRICK)
        val zr = zc
        p.line(sx(i + w, j), sy(i + w, j, zr), sx(i + w, jd), sy(i + w, jd, zr), 0xFFB0A288.toInt())
        zc += 0.3f
    }
    // 墙角一道竖线
    p.line(sx(i + w, jd), sy(i + w, jd, 0f), sx(i + w, jd), sy(i + w, jd, z), 0xFF9C8F76.toInt())

    if (shop) {
        // 店面：大玻璃 + 遮阳棚
        p.quad(INK, pt(i + 0.3f, jd, 0.25f), pt(i + w - 0.3f, jd, 0.25f), pt(i + w - 0.3f, jd, 1.95f), pt(i + 0.3f, jd, 1.95f))
        p.quad(GLASS, pt(i + 0.36f, jd, 0.31f), pt(i + w - 0.36f, jd, 0.31f), pt(i + w - 0.36f, jd, 1.89f), pt(i + 0.36f, jd, 1.89f))
        val cx0 = i + 0.36f
        var x = cx0 + 0.55f
        while (x < i + w - 0.4f) {
            p.line(sx(x, jd), sy(x, jd, 0.31f), sx(x, jd), sy(x, jd, 1.89f), INK)
            x += 0.55f
        }
        p.tri(GLASS_L, pt(i + 0.45f, jd, 1.8f), pt(i + 1.0f, jd, 1.8f), pt(i + 0.62f, jd, 0.6f))
        awning(p, i + 0.2f, i + w - 0.2f, jd, 2.1f, 0xFFD9584A.toInt(), 0xFFF2E6CE.toInt())
    } else {
        // 住宅：两扇窗 + 门
        val dw = 0.8f
        val dx = i + w / 2f - dw / 2f
        windowOnFront(p, i + 0.45f, i + 1.35f, jd, 1.25f, 2.05f)
        windowOnFront(p, i + w - 1.35f, i + w - 0.45f, jd, 1.25f, 2.05f)
        doorOnFront(p, dx, dx + dw, jd, 1.95f)
    }



    // 四坡屋顶
    val o = 0.18f
    val ei = i - o; val ej = j - o; val ew = w + o * 2f; val ed = d + o * 2f
    val ins = 0.42f
    val zr = z + 1.25f
    val ridL = ei + ins + 0.1f
    val ridR = ei + ew - ins - 0.1f
    val ridJ = ej + ed / 2f
    // 檐口下的阴影（屋顶挑出来，墙面就该暗一点）
    p.quad(0x44000000, pt(i, jd, z), pt(i + w, jd, z), pt(i + w, jd, z - 0.22f), pt(i, jd, z - 0.22f))
    // 右坡（+i）
    p.tri(rcD, pt(ei + ew, ej, z), pt(ei + ew, ej + ed, z), pt(ridR, ridJ, zr))
    // 前坡（+j）
    p.quad(rcL, pt(ei, ej + ed, z), pt(ei + ew, ej + ed, z), pt(ridR, ridJ, zr), pt(ridL, ridJ, zr))
    // 瓦垄
    var t = 0.16f
    while (t < 1f) {
        val ax = sx(ei, ej + ed) + (sx(ridL, ridJ) - sx(ei, ej + ed)) * t
        val ay = sy(ei, ej + ed, z) + (sy(ridL, ridJ, zr) - sy(ei, ej + ed, z)) * t
        val bx = sx(ei + ew, ej + ed) + (sx(ridR, ridJ) - sx(ei + ew, ej + ed)) * t
        val by = sy(ei + ew, ej + ed, z) + (sy(ridR, ridJ, zr) - sy(ei + ew, ej + ed, z)) * t
        p.line(ax, ay, bx, by, rc)
        t += 0.17f
    }
    // 屋脊
    p.line(sx(ridL, ridJ), sy(ridL, ridJ, zr), sx(ridR, ridJ), sy(ridR, ridJ, zr), rcD)
    // 檐口 1px
    p.line(sx(ei, ej + ed), sy(ei, ej + ed, z), sx(ei + ew, ej + ed), sy(ei + ew, ej + ed, z), INK)
    p.line(sx(ei + ew, ej), sy(ei + ew, ej, z), sx(ei + ew, ej + ed), sy(ei + ew, ej + ed, z), INK)
}

/** 树干 + 三层锥形树冠，全部由 1px 面和硬边阴影构成 */
/** 屏幕空间实心圆：像素画里的树冠是球，投影就是圆，比锥台像树 */
private fun disc(p: P64, cx: Float, cy: Float, r: Float, color: Int) {
    val r2 = r * r
    var y = -r
    while (y <= r) {
        val w = kotlin.math.sqrt((r2 - y * y).coerceAtLeast(0f))
        if (w >= 0.5f) {
            p.rect(cx - w, cy + y, 2f * w, 1f, color)
        }
        y += 1f
    }
}

internal fun tree(p: P64, i: Float, j: Float, scale: Float, v: Int = 0) {
    // 三套叶子色，避免一片林子一个绿
    val pal = when (v % 3) {
        1 -> intArrayOf(0xFF467F47.toInt(), 0xFF2F5F35.toInt(), 0xFF6EA85A.toInt(), 0xFF3F7338.toInt())
        2 -> intArrayOf(0xFF568F49.toInt(), 0xFF3A6B38.toInt(), 0xFF83B862.toInt(), 0xFF477A3C.toInt())
        else -> intArrayOf(LEAF, LEAF_D, LEAF_L, 0xFF2C5230.toInt())
    }
    val leaf = pal[0]
    val leafD = pal[1]
    val leafL = pal[2]
    val leafLine = pal[3]
    val r = 0.92f * scale          // 树冠半径（米）
    val trunkH = 1.15f * scale
    val cx = sx(i, j)
    val baseY = sy(i, j)
    val cy = baseY - trunkH * PXM64 - r * PXM64 * 0.55f

    shadowOf(p, i - 0.45f, j - 0.45f, 0.9f, 0.9f, 2.2f)

    // 树干：两根竖线，右暗左亮
    val tx = cx
    val topY = baseY - trunkH * PXM64
    p.rect(tx - 4f * scale, topY, 5f * scale, baseY - topY, TRUNK)
    p.rect(tx + 0.5f * scale, topY, 3.5f * scale, baseY - topY, C64.WOOD_D)

    val R = r * PXM64
    // 三个球拼一丛：先铺深色轮廓，再填亮色，剪影才是毛的
    val blobs = arrayOf(
        floatArrayOf(cx, cy, R),
        floatArrayOf(cx - R * 0.62f, cy + R * 0.30f, R * 0.68f),
        floatArrayOf(cx + R * 0.60f, cy + R * 0.34f, R * 0.62f),
    )
    for (b in blobs) disc(p, b[0], b[1], b[2] + 1.5f, leafLine)
    for (b in blobs) disc(p, b[0], b[1], b[2], leafD)
    // 受光面：整体往左上偏一点，再补两块高光
    for (b in blobs) disc(p, b[0] - R * 0.10f, b[1] - R * 0.12f, b[2] * 0.86f, leaf)
    for (b in blobs) disc(p, b[0] - R * 0.26f, b[1] - R * 0.30f, b[2] * 0.52f, leafL)
    // 叶面碎点：把整块色块打散
    val seed = (i * 100).toInt() * 31 + (j * 100).toInt()
    for (k in 0 until 46) {
        val a = rnd(seed + k, 7, 1f) * 6.2832f
        val rr = kotlin.math.sqrt(rnd(seed + k, 19, 1f)) * R * 1.02f
        val x = cx + kotlin.math.cos(a) * rr
        val y = cy + kotlin.math.sin(a) * rr * 0.94f
        val col = when (k % 4) {
            0 -> leafL
            1 -> leafD
            else -> leafLine
        }
        p.px(x.toInt().toFloat(), y.toInt().toFloat(), col)
    }
}

/** 广场喷泉：石台 + 水面 + 中间水柱，全部菱形拼，不做圆 */
internal fun fountain(p: P64, i: Float, j: Float) {
    val r = 1.9f
    val z = 0.45f
    shadowOf(p, i - r, j - r, r * 2, r * 2, 0.9f)
    val a = pt(i - r, j, 0f); val b = pt(i, j + r, 0f); val cc = pt(i + r, j, 0f); val d = pt(i, j - r, 0f)
    val at = pt(i - r, j, z); val bt = pt(i, j + r, z); val ct = pt(i + r, j, z); val dt = pt(i, j - r, z)
    // 池壁两个可见面
    p.quad(0xFFA79E8E.toInt(), a, b, bt, at)
    p.quad(0xFF8C8476.toInt(), b, cc, ct, bt)
    // 池壁底部投影，让池子"坐"在地上
    p.line(a.x, a.y, b.x, b.y, 0xFF5F5A50.toInt())
    p.line(b.x, b.y, cc.x, cc.y, 0xFF5F5A50.toInt())
    // 石沿：外深内浅，一圈就有厚度
    p.quad(0xFFBFB5A2.toInt(), at, bt, dt, ct)
    p.quad(0xFFE3DCCA.toInt(), pt(i - r, j, z), pt(i, j + r, z), pt(i, j + r - 0.1f, z), pt(i - r + 0.1f, j, z))
    // 水面
    val r2 = 1.32f
    p.quad(0xFF4E93B4.toInt(), pt(i - r2, j, z), pt(i, j + r2, z), pt(i + r2, j, z), pt(i, j - r2, z))
    p.quad(0xFF6FB4CC.toInt(), pt(i - r2 * 0.72f, j, z), pt(i, j + r2 * 0.72f, z), pt(i + r2 * 0.72f, j, z), pt(i, j - r2 * 0.72f, z))
    p.quad(0xFF9BD6E2.toInt(), pt(i - r2 * 0.36f, j, z), pt(i, j + r2 * 0.36f, z), pt(i + r2 * 0.36f, j, z), pt(i, j - r2 * 0.36f, z))
    // 水面反光：两道短亮线
    val w1 = pt(i - 1.1f, j + 0.35f, z)
    p.line(w1.x, w1.y, w1.x + 10f, w1.y - 5f, 0xFFCFEFF2.toInt())
    // 中间柱
    p.quad(0xFFB9B2A4.toInt(), pt(i + 0.16f, j - 0.16f, z), pt(i + 0.16f, j + 0.16f, z), pt(i + 0.16f, j + 0.16f, 1.15f), pt(i + 0.16f, j - 0.16f, 1.15f))
    p.quad(0xFFA29A8C.toInt(), pt(i - 0.16f, j + 0.16f, z), pt(i + 0.16f, j + 0.16f, z), pt(i + 0.16f, j + 0.16f, 1.15f), pt(i - 0.16f, j + 0.16f, 1.15f))
    // 上盘
    p.quad(0xFFD5CEBE.toInt(), pt(i - 0.55f, j, 1.15f), pt(i, j + 0.55f, 1.15f), pt(i + 0.55f, j, 1.15f), pt(i, j - 0.55f, 1.15f))
    p.quad(0xFFB9B2A4.toInt(), pt(i - 0.55f, j, 1.15f), pt(i, j + 0.55f, 1.15f), pt(i, j + 0.55f, 1.05f), pt(i - 0.55f, j, 1.05f))
    // 水柱：三根 1px 线，不画动画也像在流
    p.line(sx(i, j), sy(i, j, 1.15f), sx(i, j), sy(i, j, 1.62f), 0xFFCFEFF2.toInt())
    p.line(sx(i - 0.5f, j), sy(i - 0.5f, j, 1.15f), sx(i - 0.5f, j), sy(i - 0.5f, j, 1.32f), 0xFFCFEFF2.toInt())
    p.line(sx(i + 0.5f, j), sy(i + 0.5f, j, 1.15f), sx(i + 0.5f, j), sy(i + 0.5f, j, 1.32f), 0xFFCFEFF2.toInt())
    p.px(sx(i, j).toInt().toFloat(), sy(i, j, 1.64f).toInt().toFloat(), 0xFFEAFBFB.toInt())
}

internal fun lamp(p: P64, i: Float, j: Float) {
    val r = 0.09f
    shadowOf(p, i - r, j - r, r * 2, r * 2, 3.2f)
    p.quad(METAL, pt(i + r, j - r, 0f), pt(i + r, j + r, 0f), pt(i + r, j + r, 3.0f), pt(i + r, j - r, 3.0f))
    p.quad(0xFF3A3A44.toInt(), pt(i - r, j + r, 0f), pt(i + r, j + r, 0f), pt(i + r, j + r, 3.0f), pt(i - r, j + r, 3.0f))
    // 灯头
    p.quad(0xFF3A3A44.toInt(), pt(i - 0.22f, j - 0.22f, 2.95f), pt(i + 0.22f, j - 0.22f, 2.95f), pt(i + 0.22f, j + 0.22f, 3.25f), pt(i - 0.22f, j + 0.22f, 3.25f))
    p.quad(C64.GLOW, pt(i - 0.18f, j + 0.22f, 2.98f), pt(i + 0.18f, j + 0.22f, 2.98f), pt(i + 0.18f, j + 0.22f, 3.2f), pt(i - 0.18f, j + 0.22f, 3.2f))
}

internal fun bench(p: P64, i: Float, j: Float) {
    shadowOf(p, i, j, 1.0f, 0.4f, 0.9f)
    p.quad(WOOD, pt(i, j, 0.42f), pt(i + 1.0f, j, 0.42f), pt(i + 1.0f, j + 0.4f, 0.42f), pt(i, j + 0.4f, 0.42f))
    p.quad(WOOD_D, pt(i, j + 0.4f, 0.42f), pt(i + 1.0f, j + 0.4f, 0.42f), pt(i + 1.0f, j + 0.4f, 0f), pt(i, j + 0.4f, 0f))
    p.quad(WOOD_D, pt(i, j, 0.42f), pt(i + 1.0f, j, 0.42f), pt(i + 1.0f, j + 0.08f, 0.85f), pt(i, j + 0.08f, 0.85f))
    p.line(sx(i, j + 0.4f), sy(i, j + 0.4f, 0.42f), sx(i + 1.0f, j + 0.4f), sy(i + 1.0f, j + 0.4f, 0.42f), INK)
    for (x in listOf(i + 0.12f, i + 0.78f)) {
        p.quad(0xFF4E4234.toInt(), pt(x, j + 0.1f, 0f), pt(x + 0.1f, j + 0.1f, 0f), pt(x + 0.1f, j + 0.1f, 0.42f), pt(x, j + 0.1f, 0.42f))
        p.quad(0xFF3E3428.toInt(), pt(x + 0.1f, j + 0.1f, 0f), pt(x + 0.1f, j + 0.38f, 0f), pt(x + 0.1f, j + 0.38f, 0.42f), pt(x + 0.1f, j + 0.1f, 0.42f))
    }
}

internal fun flowerbed(p: P64, i: Float, j: Float, w: Float, d: Float) {
    val z = 0.30f          // 花箱高度
    shadowOf(p, i, j, w, d, 0.7f)
    // 箱体的两个可见面：正面（j+d）暗一点，左侧（i）亮一点
    p.quad(0xFF7A5B3C.toInt(), pt(i, j + d, z), pt(i + w, j + d, z), pt(i + w, j + d, 0f), pt(i, j + d, 0f))
    p.quad(0xFF956F49.toInt(), pt(i, j, z), pt(i, j + d, z), pt(i, j + d, 0f), pt(i, j, 0f))
    // 顶面：外圈木沿 + 内圈土
    p.quad(0xFF9A744C.toInt(), pt(i, j, z), pt(i + w, j, z), pt(i + w, j + d, z), pt(i, j + d, z))
    val m = 0.10f
    p.quad(0xFF4A3A28.toInt(), pt(i + m, j + m, z), pt(i + w - m, j + m, z), pt(i + w - m, j + d - m, z), pt(i + m, j + d - m, z))
    // 木沿高光
    val e0 = pt(i, j, z)
    val e1 = pt(i + w, j, z)
    p.line(e0.x, e0.y, e1.x, e1.y, 0xFFB98F62.toInt())
    // 花：两行错开的小簇，每簇 2×2 像素，下面带一截绿茎
    val seed = (i * 100).toInt() * 17 + (j * 100).toInt()
    val cols = intArrayOf(0xFFE06A6A.toInt(), 0xFFF2D06B.toInt(), 0xFFE9E4F2.toInt(), 0xFFE58AB8.toInt())
    for (k in 0 until 12) {
        val u = 0.16f + rnd(seed + k, 3, 1f) * (w - 0.32f)
        val v = 0.18f + rnd(seed + k, 11, 1f) * (d - 0.36f)
        val s0 = pt(i + u, j + v, z)
        val x = s0.x.toInt().toFloat()
        val y = s0.y.toInt().toFloat()
        p.px(x, y + 1f, 0xFF3F6A34.toInt())
        p.px(x, y + 2f, 0xFF3F6A34.toInt())
        p.rect(x - 1f, y - 1f, 2f, 2f, cols[k % 4])
        if (k % 3 == 0) p.px(x + 1f, y + 1f, 0xFF4C7C3C.toInt())
    }
}

// ---------- 烘焙 ----------

/**
 * 一个物件只画一次，存成自己的小位图。
 * 每帧只做"按深度 blit"，不再重跑上千次 drawRect —— 这是 64px/米 能跑到 60 帧的关键。
 */
internal class Sprite(val bmp: android.graphics.Bitmap, val x: Float, val y: Float)

internal fun bake(
    i: Float, j: Float, w: Float, d: Float, h: Float,
    draw: (P64) -> Unit
): Sprite {
    val left = sx(i, j + d)      // i-j 最小：画面最左
    val right = sx(i + w, j)     // i-j 最大：画面最右
    val top = sy(i, j, h)        // i+j 最小再抬 h：画面最高
    val bottom = sy(i + w, j + d)
    val bw = (right - left).toInt() + 4
    val bh = (bottom - top).toInt() + 4
    val bmp = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.translate(-left + 2f, -top + 2f)
    draw(P64(c))
    return Sprite(bmp, left - 2f, top - 2f)
}

/** 地面也是死的：整个街区烘一张，之后每帧一次 blit */
internal fun bakeGround(
    ti0: Int = -8, ti1: Int = MAP_TI + 8,
    tj0: Int = -8, tj1: Int = MAP_TJ + 8
): Sprite {
    val left = sx(ti0 * 2f, tj1 * 2f) - 2f
    val right = sx(ti1 * 2f, tj0 * 2f) + 2f
    val top = sy(ti0 * 2f, tj0 * 2f)
    val bottom = sy(ti1 * 2f, tj1 * 2f) + 2f
    val bw = (right - left).toInt() + 2
    val bh = (bottom - top).toInt() + 2
    val bmp = android.graphics.Bitmap.createBitmap(bw, bh, android.graphics.Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    c.translate(-left, -top)
    drawGround(P64(c), ti0, ti1, tj0, tj1)
    return Sprite(bmp, left, top)
}

// ---------- 贴图楼的屋顶 ----------

/**
 * 素材里那批 132 宽的楼顶是个凹口（照着"屋顶平台"设计的），单看是一栋，
 * 一排并过去就像没封顶。这里在凹口高度补一块平屋面，再把两道近边压一条 1px 线，
 * 让它读成"有女儿墙的平顶"，而不是一个空盒子。
 *
 * z 是屋面高度，由贴图反推：图的顶行就是上表面的远角，所以 z = (图高 - 图宽/2) / 每米像素。
 */
internal fun roofCap(p: P64, i0: Float, j0: Float, w: Float, z: Float) {
    val i1 = i0 + w
    val j1 = j0 + w
    val t = z + 0.01f
    // 屋面
    p.quad(0xFFE7E0D1.toInt(), pt(i0, j0, t), pt(i1, j0, t), pt(i1, j1, t), pt(i0, j1, t))
    // 两道近边的檐口，压深一档把女儿墙读出来
    p.line(sx(i0, j1), sy(i0, j1, t), sx(i1, j1), sy(i1, j1, t), 0xFFCBC2B0.toInt())
    p.line(sx(i1, j0), sy(i1, j0, t), sx(i1, j1), sy(i1, j1, t), 0xFFB4AA97.toInt())
    // 远角补一小段亮边，免得顶面糊成一整块
    p.line(sx(i0, j1), sy(i0, j1, t), sx(i0, j0), sy(i0, j0, t), 0xFFD5CCBA.toInt())
    p.line(sx(i0, j0), sy(i0, j0, t), sx(i1, j0), sy(i1, j0, t), 0xFFD5CCBA.toInt())
}
