package dev.lily.app.towniso

import android.graphics.Canvas

/**
 * 一条 40×46 米的长街，全部由 box / roof / tile 三个规则拼出来。
 *
 *   j 1..6    远排房子（店面朝街）
 *   j 6..8    人行道
 *   j 8..14   马路（6 米）
 *   j 14..16  人行道
 *   j 16..20  近排矮房
 *   j 16..23  广场（喷泉、长椅、小摊）
 *   j 23..46  后院与公园
 */

internal data class House(
    val i: Float, val j: Float, val w: Float, val d: Float, val z: Float,
    val cool: Boolean, val teal: Boolean, val shop: Boolean
)

internal val houses: List<House> = listOf(
    House(2f, 1f, 6f, 5f, 3.2f, cool = false, teal = false, shop = true),
    House(10f, 1.2f, 5f, 4.8f, 2.8f, cool = true, teal = true, shop = false),
    House(17f, 1f, 6.5f, 5f, 3.6f, cool = false, teal = false, shop = true),
    House(25f, 1.2f, 5f, 4.8f, 2.9f, cool = true, teal = true, shop = false),
    House(32f, 1f, 5.5f, 5f, 3.2f, cool = false, teal = false, shop = false),
    House(1f, 16f, 5f, 4f, 2.2f, cool = true, teal = true, shop = false),
    House(7f, 16f, 4.5f, 4f, 2.0f, cool = false, teal = false, shop = false),
    House(26f, 16f, 5f, 4f, 2.2f, cool = true, teal = false, shop = false),
    House(32f, 16f, 5f, 4f, 2.0f, cool = false, teal = true, shop = false)
)

private val lampSpots: List<Pair<Float, Float>> = listOf(
    0f, 6f, 12f, 18f, 24f, 30f, 36f
).map { it to 6.8f } + listOf(3f, 9f, 15f, 21f, 27f, 33f).map { it to 15.2f }

internal const val POND_I = 21.5f
internal const val POND_J = 31f
internal const val POND_W = 6f
internal const val POND_D = 5f

/** 树要离池塘岸 2 米开外，不然枝叶糊住水面 */
private fun onPond(i: Float, j: Float): Boolean =
    i > POND_I - 3.2f && i < POND_I + POND_W + 1.2f &&
        j > POND_J - 2.6f && j < POND_J + POND_D + 1.4f

private fun onParkPath(i: Float, j: Float): Boolean =
    (i > 15.2f && i < 18.9f && j > 21.5f && j < 31.6f) ||
        (i > 15.2f && i < 23f && j > 29.1f && j < 31.6f)

private val treeSpots: List<Pair<Float, Float>> = buildList {
    add(8.5f to 6.9f); add(28f to 15.2f); add(15f to 15.2f)
    var k = 0
    while (k < 30) {
        val n = noise(k * 31 + 7)
        val ti = 1f + (n % 370) / 10f
        val tj = 24f + ((n / 370) % 210) / 10f
        if (!onPond(ti, tj) && !onParkPath(ti, tj)) add(ti to tj)
        k++
    }
}

private fun noise(x: Int): Int {
    var h = x * 374761393
    h = (h xor (h shr 13)) * 1274126177
    return h xor (h shr 16)
}

private const val PLAZA_I = 19f
private const val PLAZA_J = 20f
private const val STALL_I = 9.5f
private const val STALL_J = 18.5f

/** 角色条目：排序键 + 屏幕锚点（见切要用）+ 真正的绘制 */
internal class Actor(
    val key: Float,
    val x: Float,
    val y: Float,
    val draw: (Canvas, Boolean) -> Unit      // 第二个参数：是否被遮住（画的时候压暗）
)

internal fun drawTown(
    pen: Pen,
    hour: Int,
    showGrid: Boolean,
    actors: List<Actor> = emptyList(),
    sky: Sky = Sky.CLEAR,
    /** 她已经回家睡了：家里那扇窗要比别人亮一档 */
    homeLit: Boolean = false,
) {
    // 远景：三层平色带 + 一条远树线，靠换色分层，不用渐变
    pen.clear(0xFFC9D6C4.toInt())
    pen.rect(0xFFB3C9A8.toInt(), -400f, -400f, CW + 800f, 470f)
    pen.rect(0xFF9FBB94.toInt(), -400f, -400f, CW + 800f, 420f)
    var tx = -20f
    while (tx < CW + 40f) {
        val h = 6f + (noise((tx * 3).toInt()) % 7)
        pen.poly(0xFF8FAE86.toInt(), floatArrayOf(tx, 74f, tx + 5f, 74f - h, tx + 10f, 74f))
        tx += 7f
    }
    ground(pen)
    if (showGrid) pen.grid()

    // 太阳在左上：每栋房子往右下拖一条长影子，长度 = 高度 × 0.55
    val sun = when (hour) {
        in 6..8 -> 0.5f
        in 9..15 -> 0.55f
        in 16..18 -> 0.85f
        else -> 0.35f
    }
    houses.sortedBy { it.i + it.j }.forEach { h -> houseShadow(pen, h, sun) }

    val items = ArrayList<Triple<Float, Float, (Pen) -> Unit>>()
    val occluded = HashSet<Int>()   // 被房子挡住的角色，最后再补画一次，让轮廓清楚
    houses.forEach { h ->
        val key = h.i + h.w * 0.5f + h.j + h.d * 0.5f
        val sil = houseSilhouette(h)
        items.add(Triple(key, sx(h.i, h.j), { p ->
            // 见切：角色在这栋房子后面、又落在它的投影里，就把房子切成 50% 网点
            p.ghost = false
            actors.forEachIndexed { idx, a ->
                if (a.key < key && (inside(sil, a.x, a.y - 34f) || inside(sil, a.x, a.y - 8f))) {
                    p.ghost = true
                    occluded.add(idx)
                }
            }
            house(p, h)
            p.ghost = false
        }))
    }
    treeSpots.forEach { (ti, tj) -> items.add(Triple(ti + tj, sx(ti, tj), { p -> tree(p, ti, tj) })) }
    lampSpots.forEach { (li, lj) -> items.add(Triple(li + lj + 0.2f, sx(li, lj), { p -> lamp(p, li, lj) })) }
    items.add(Triple(PLAZA_I + PLAZA_J, sx(PLAZA_I, PLAZA_J), { p -> fountain(p, PLAZA_I, PLAZA_J) }))
    items.add(Triple(PLAZA_I + 2f + PLAZA_J + 1f, sx(PLAZA_I + 2f, PLAZA_J + 1f), { p -> bench(p, PLAZA_I + 2f, PLAZA_J + 1f) }))
    items.add(Triple(PLAZA_I - 2f + PLAZA_J + 1.5f, sx(PLAZA_I - 2f, PLAZA_J + 1.5f), { p -> bench(p, PLAZA_I - 2f, PLAZA_J + 1.5f) }))
    items.add(Triple(STALL_I + STALL_J, sx(STALL_I, STALL_J), { p -> stall(p, STALL_I, STALL_J) }))
    items.add(Triple(22f + 30.2f, sx(22f, 30.2f), { p -> bench(p, 22f, 30.2f) }))
    items.add(Triple(27.2f + 34f, sx(27.2f, 34f), { p -> bench(p, 27.2f, 34f) }))
    items.add(Triple(16.4f + 30.4f, sx(16.4f, 30.4f), { p -> lamp(p, 16.4f, 30.4f) }))

    // 角色按自己的 (i+j) 插进同一个排序队列，才不会站到房顶上
    actors.forEach { a -> items.add(Triple(a.key, a.x, { p -> a.draw(p.c, false) })) }
    items.sortBy { it.first }
    items.forEach { it.third(pen) }
    // 见切后角色被网点压着看不清，再补一遍：人在网点房子前面，轮廓是实的
    actors.forEachIndexed { idx, a -> if (idx in occluded) a.draw(pen.c, true) }

    light(pen, hour)
    if (homeLit) {
        // 她睡下了，屋里还留着灯——只亮家里那两扇窗，别家照常
        val h = houses.firstOrNull { it.i == 1f && it.j == 16f }
        if (h != null) {
            val z0 = h.z * 0.42f + 0.5f
            // 门口台阶上留一小摊暖光，从街上看得见她回来了
            pen.addDiamond(sx(3.5f, 20.9f), sy(3.5f, 20.9f, 0.15f), 30f, 0x33FFC87A)
            pen.addDiamond(sx(3.5f, 20.9f), sy(3.5f, 20.9f, 0.15f), 14f, 0x55FFD79A)
            for (x0 in listOf(2.2f, 4.0f)) {
                pen.addDiamond(sx(x0, h.j + h.d), sy(x0, h.j + h.d, z0), 18f, 0xFFFFD79A.toInt())
                pen.addDiamond(sx(x0, h.j + h.d), sy(x0, h.j + h.d, z0), 7f, 0xFFFFE9C0.toInt())
            }
        }
    }
    weather(pen, sky, hour)
}

/**
 * 天光与雨。
 *
 * 阴天只压一层极淡的灰，雨天再压一层，并且落雨：雨点按帧号错位往下走，
 * 位置由 (k, 相位) 算出来，不用随机数——否则每帧都在抖，像素会脏。
 */
private fun weather(pen: Pen, sky: Sky, hour: Int) {
    when (sky) {
        Sky.CLEAR -> Unit
        Sky.CLOUDY -> pen.multiply(0xFFC3C8CE.toInt())
        Sky.RAIN -> pen.multiply(0xFF8D96A4.toInt())
    }
    if (sky != Sky.RAIN) return
    val phase = ((System.nanoTime() / 60_000_000L) % 40L).toInt()   // 16 帧一循环
    var k = 0
    while (k < 260) {
        val seed = k * 2654435761L
        // 雨要盖住可视角：相机最多能横移 ±500，所以 World 里铺 -700..700 这一条
        val x0 = -700f + ((seed ushr 7) and 0xFFF).toFloat() / 4096f * 1400f
        val y0 = ((seed ushr 17) and 0x3FF).toFloat() / 1024f * CH.toFloat()
        var y = (y0 + phase * 13f) % CH.toFloat()
        // 斜着落：右下方向，跟影子的方向一致
        val x = x0 + y * 0.18f
        var tail = 0
        while (tail < 3) {
            val yy = y - tail.toFloat()
            if (yy in 0f..CH.toFloat()) pen.dot(0xFFC9D4E2.toInt(), x - tail.toFloat() * 0.18f, yy)
            tail++
        }
        k++
    }
}

// ---------------------------------------------------------------- 见切

/**
 * 房子在屏幕上的轮廓：底面菱形向上拔到屋脊高度，取凸多边形六点。
 * 见切只需要"角色有没有被这栋房子盖住"，用这个轮廓判点比矩形准。
 */
private fun houseSilhouette(h: House): FloatArray {
    val m = 0.3f
    val i0 = h.i - m; val j0 = h.j - m
    val i1 = h.i + h.w + m; val j1 = h.j + h.d + m
    val zt = h.z + 1.65f
    return floatArrayOf(
        sx(i0, j0), sy(i0, j0, zt),
        sx(i1, j0), sy(i1, j0, zt),
        sx(i1, j0), sy(i1, j0, 0f),
        sx(i1, j1), sy(i1, j1, 0f),
        sx(i0, j1), sy(i0, j1, 0f),
        sx(i0, j1), sy(i0, j1, zt)
    )
}

/** 射线法判点是否在多边形内 */
private fun inside(pts: FloatArray, x: Float, y: Float): Boolean {
    var hit = false
    var k = 0
    val n = pts.size / 2
    var m = n - 1
    while (k < n) {
        val xk = pts[k * 2]; val yk = pts[k * 2 + 1]
        val xm = pts[m * 2]; val ym = pts[m * 2 + 1]
        if ((yk > y) != (ym > y) && x < (xm - xk) * (y - yk) / (ym - yk) + xk) hit = !hit
        m = k
        k++
    }
    return hit
}

// ---------------------------------------------------------------- 地面

private fun ground(pen: Pen) {
    // 草地底：往外多铺 16 米，镜头挪到边上也不会露出画布底色
    pen.tile(0f, 0f, MAP_I + 18f, MAP_J + 18f, K.GRASS, 0f)
    pen.tile(-20f, 6f, 20f, MAP_J + 12f, K.GRASS, 0f)
    var i = 0
    while (i < MAP_I + 18) {
        var j = 0
        while (j < MAP_J + 18) {
            val n = noise(i * 131 + j * 17)
            if (n % 9 == 0) {
                pen.tile(i + 0f, j + 0f, 2f, 2f, if (n % 18 == 0) K.GRASS_L else K.GRASS_D)
            }
            j += 2
        }
        i += 2
    }

    // 草叶：1 米格子里零星两三个像素，近处才看得见草
    var gi2 = 0
    while (gi2 < MAP_I.toInt() + 18) {
        var gj2 = 0
        while (gj2 < MAP_J.toInt() + 18) {
            val n = noise(gi2 * 977 + gj2 * 53)
            if (n % 7 == 0) {
                val c = if (n % 14 == 0) K.GRASS_D else K.GRASS_L
                pen.dot(c, sx(gi2 + 0.3f, gj2 + 0.4f), sy(gi2 + 0.3f, gj2 + 0.4f))
                pen.dot(c, sx(gi2 + 0.6f, gj2 + 0.7f), sy(gi2 + 0.6f, gj2 + 0.7f) - 1f)
            }
            gj2++
        }
        gi2++
    }

    // 后院小径（2 米宽）
    pen.tile(0f, 23f, MAP_I, 2f, K.PAVE_D)
    pen.tile(0f, 23.2f, MAP_I, 1.6f, K.PAVE)

    // 人行道
    pen.tile(0f, 6f, MAP_I, 2f, K.PAVE)
    pen.tile(0f, 14f, MAP_I, 2f, K.PAVE)
    var s = 0
    while (s <= MAP_I.toInt()) {
        pen.lineTo(K.PAVE_D, sx(s.toFloat(), 6f), sy(s.toFloat(), 6f), sx(s.toFloat(), 8f), sy(s.toFloat(), 8f))
        pen.lineTo(K.PAVE_D, sx(s.toFloat(), 14f), sy(s.toFloat(), 14f), sx(s.toFloat(), 16f), sy(s.toFloat(), 16f))
        s += 2
    }

    // 马路
    pen.tile(0f, 8f, MAP_I, 6f, K.ROAD)
    pen.tile(0f, 8f, MAP_I, 0.6f, K.ROAD_D)
    pen.tile(0f, 13.4f, MAP_I, 0.6f, K.ROAD_D)

    // 路缘石：2px 台阶（这里就是那条固定台阶规则）
    listOf(8f, 14f).forEach { j ->
        pen.tile(0f, j - 0.12f, MAP_I, 0.12f, K.PAVE_D, 0.10f)
        pen.tile(0f, j - 0.12f, MAP_I, 0.12f, K.PAVE_L, 0.20f)
    }

    // 中线虚线
    var d = 0f
    while (d < MAP_I) {
        pen.tile(d + 0.4f, 10.85f, 1.6f, 0.3f, K.LINE)
        d += 4f
    }

    // 斑马线
    var k = 0
    while (k < 6) {
        pen.tile(14.4f + k * 1.0f, 8.3f, 0.5f, 5.4f, K.LINE)
        k++
    }

    // 井盖
    pen.tile(6f, 11.6f, 1.2f, 1f, K.MANHOLE)
    pen.tile(6.1f, 11.7f, 1f, 0.8f, K.ROAD_D)

    // 公园步道：从广场南边下去，再折向东走到池塘
    pen.tile(15.4f, 21.5f, 2.6f, 10.4f, K.PAVE_D)
    pen.tile(15.6f, 21.5f, 2.2f, 10.4f, K.PAVE)
    pen.tile(15.4f, 29.3f, 8.2f, 2.6f, K.PAVE_D)
    pen.tile(15.4f, 29.5f, 8.2f, 2.2f, K.PAVE)

    park(pen)

    // 广场
    pen.tile(14f, 16f, 10f, 7f, K.PAVE_L)
    pen.tile(14f, 16f, 10f, 0.4f, K.PAVE_D)
    pen.tile(14f, 16f, 0.4f, 7f, K.PAVE_D)
    var pi = 14f
    while (pi < 24f) {
        var pj = 16f
        while (pj < 23f) {
            if ((noise((pi * 10).toInt() + (pj * 10).toInt()) % 3) == 0) {
                pen.tile(pi, pj, 1f, 1f, K.PAVE)
            }
            pj += 1f
        }
        pi += 1f
    }
}

// ---------------------------------------------------------------- 房子

private fun houseShadow(pen: Pen, h: House, sun: Float) {
    val hh = (h.z + 1.3f) * sun
    val ox = hh * PXM * 0.46f
    val oy = hh * PXM * 0.24f
    if (ox < 1f) return
    val p0x = sx(h.i, h.j); val p0y = sy(h.i, h.j)
    val p1x = sx(h.i + h.w, h.j); val p1y = sy(h.i + h.w, h.j)
    val p2x = sx(h.i + h.w, h.j + h.d); val p2y = sy(h.i + h.w, h.j + h.d)
    val p3x = sx(h.i, h.j + h.d); val p3y = sy(h.i, h.j + h.d)
    pen.shadowPoly(
        floatArrayOf(
            p0x, p0y,
            p1x, p1y,
            p1x + ox, p1y + oy,
            p2x + ox, p2y + oy,
            p3x + ox, p3y + oy,
            p3x, p3y
        )
    )
}

private fun house(pen: Pen, h: House) {
    val wallTop = if (h.cool) K.WALL_B else K.WALL
    val wallJ = if (h.cool) K.WALL_BJ else K.WALL_J
    val wallI = if (h.cool) K.WALL_BI else K.WALL_I

    // 1 定尺寸：住宅 6×5 米、墙高 3 米左右（数据在 houses 里）
    // 2 网格框基底：先落一块地台
    pen.tile(h.i - 0.15f, h.j - 0.15f, h.w + 0.3f, h.d + 0.3f, K.PAVE_D)
    // 3 立高度
    pen.box(h.i, h.j, h.w, h.d, 0f, h.z, wallTop, wallJ, wallI)
    // 4 封顶面：檐口 + 四坡屋顶
    pen.box(
        h.i - 0.3f, h.j - 0.3f, h.w + 0.6f, h.d + 0.6f, h.z, h.z + 0.35f,
        if (h.teal) K.ROOF_TJ else K.ROOF_J,
        if (h.teal) K.ROOF_T else K.ROOF,
        if (h.teal) K.ROOF_TI else K.ROOF_I
    )
    pen.roof(
        h.i - 0.3f, h.j - 0.3f, h.w + 0.6f, h.d + 0.6f, h.z + 0.35f, 1.3f,
        if (h.teal) K.ROOF_T else K.ROOF,
        if (h.teal) K.ROOF_TJ else K.ROOF_J,
        if (h.teal) K.ROOF_TI else K.ROOF_I
    )
    // 5 上光影 + 6 加细节
    windows(pen, h, wallJ, wallI)
    door(pen, h)
    if (h.shop) shopFront(pen, h)
}

private fun windows(pen: Pen, h: House, wallJ: Int, wallI: Int) {
    val z0 = h.z * 0.42f
    val z1 = z0 + 1f                       // 窗 1 米见方
    val cols = if (h.w >= 6f) 3 else 2
    var c = 0
    while (c < cols) {
        val x0 = h.i + 0.7f + c * ((h.w - 1.4f) / cols)
        val x1 = x0 + 1f
        // 窗框 + 玻璃 + 高光（三色，不用渐变）
        pen.poly(K.FRAME, floatArrayOf(
            sx(x0 - 0.06f, h.j + h.d), sy(x0 - 0.06f, h.j + h.d, z0 - 0.06f),
            sx(x1 + 0.06f, h.j + h.d), sy(x1 + 0.06f, h.j + h.d, z0 - 0.06f),
            sx(x1 + 0.06f, h.j + h.d), sy(x1 + 0.06f, h.j + h.d, z1 + 0.06f),
            sx(x0 - 0.06f, h.j + h.d), sy(x0 - 0.06f, h.j + h.d, z1 + 0.06f)
        ))
        pen.poly(K.GLASS, floatArrayOf(
            sx(x0, h.j + h.d), sy(x0, h.j + h.d, z0),
            sx(x1, h.j + h.d), sy(x1, h.j + h.d, z0),
            sx(x1, h.j + h.d), sy(x1, h.j + h.d, z1),
            sx(x0, h.j + h.d), sy(x0, h.j + h.d, z1)
        ))
        pen.poly(K.GLASS_L, floatArrayOf(
            sx(x0, h.j + h.d), sy(x0, h.j + h.d, z1 - 0.35f),
            sx(x1, h.j + h.d), sy(x1, h.j + h.d, z1 - 0.35f),
            sx(x1, h.j + h.d), sy(x1, h.j + h.d, z1),
            sx(x0, h.j + h.d), sy(x0, h.j + h.d, z1)
        ))
        pen.lineTo(K.FRAME, sx((x0 + x1) / 2, h.j + h.d), sy((x0 + x1) / 2, h.j + h.d, z0), sx((x0 + x1) / 2, h.j + h.d), sy((x0 + x1) / 2, h.j + h.d, z1))
        // 玻璃反光：一条 1px 斜折线，从左上划到右下，不用渐变
        pen.poly(0xFFE6F4F8.toInt(), floatArrayOf(
            sx(x0 + 0.08f, h.j + h.d), sy(x0 + 0.08f, h.j + h.d, z0 + 0.12f),
            sx(x0 + 0.30f, h.j + h.d), sy(x0 + 0.30f, h.j + h.d, z0 + 0.12f),
            sx(x0 + 0.30f, h.j + h.d), sy(x0 + 0.30f, h.j + h.d, z0 + 0.55f),
            sx(x0 + 0.12f, h.j + h.d), sy(x0 + 0.12f, h.j + h.d, z0 + 0.55f)
        ))
        // 窗台（2px 台阶）
        pen.tile(x0 - 0.1f, h.j + h.d - 0.1f, 1.2f, 0.15f, K.PAVE, z0 - 0.1f)
        c++
    }
    // 侧墙一扇小窗
    pen.poly(K.FRAME, floatArrayOf(
        sx(h.i + h.w, h.j + 1f), sy(h.i + h.w, h.j + 1f, z0),
        sx(h.i + h.w, h.j + 2f), sy(h.i + h.w, h.j + 2f, z0),
        sx(h.i + h.w, h.j + 2f), sy(h.i + h.w, h.j + 2f, z1),
        sx(h.i + h.w, h.j + 1f), sy(h.i + h.w, h.j + 1f, z1)
    ))
    pen.poly(wallI, floatArrayOf(
        sx(h.i + h.w, h.j + 1.06f), sy(h.i + h.w, h.j + 1.06f, z0 + 0.06f),
        sx(h.i + h.w, h.j + 1.94f), sy(h.i + h.w, h.j + 1.94f, z0 + 0.06f),
        sx(h.i + h.w, h.j + 1.94f), sy(h.i + h.w, h.j + 1.94f, z1 - 0.06f),
        sx(h.i + h.w, h.j + 1.06f), sy(h.i + h.w, h.j + 1.06f, z1 - 0.06f)
    ))
}

private fun door(pen: Pen, h: House) {
    val dx0 = h.i + h.w / 2 - 0.55f
    val dx1 = dx0 + 1.1f
    val z1 = 2.1f
    pen.poly(K.FRAME, floatArrayOf(
        sx(dx0 - 0.07f, h.j + h.d), sy(dx0 - 0.07f, h.j + h.d, 0f),
        sx(dx1 + 0.07f, h.j + h.d), sy(dx1 + 0.07f, h.j + h.d, 0f),
        sx(dx1 + 0.07f, h.j + h.d), sy(dx1 + 0.07f, h.j + h.d, z1 + 0.07f),
        sx(dx0 - 0.07f, h.j + h.d), sy(dx0 - 0.07f, h.j + h.d, z1 + 0.07f)
    ))
    pen.poly(K.WOOD, floatArrayOf(
        sx(dx0, h.j + h.d), sy(dx0, h.j + h.d, 0f),
        sx(dx1, h.j + h.d), sy(dx1, h.j + h.d, 0f),
        sx(dx1, h.j + h.d), sy(dx1, h.j + h.d, z1),
        sx(dx0, h.j + h.d), sy(dx0, h.j + h.d, z1)
    ))
    pen.poly(K.WOOD_D, floatArrayOf(
        sx(dx0 + 0.12f, h.j + h.d), sy(dx0 + 0.12f, h.j + h.d, 0.1f),
        sx(dx0 + 0.42f, h.j + h.d), sy(dx0 + 0.42f, h.j + h.d, 0.1f),
        sx(dx0 + 0.42f, h.j + h.d), sy(dx0 + 0.42f, h.j + h.d, z1 - 0.25f),
        sx(dx0 + 0.12f, h.j + h.d), sy(dx0 + 0.12f, h.j + h.d, z1 - 0.25f)
    ))
    pen.poly(K.WOOD_D, floatArrayOf(
        sx(dx1 - 0.42f, h.j + h.d), sy(dx1 - 0.42f, h.j + h.d, 0.1f),
        sx(dx1 - 0.12f, h.j + h.d), sy(dx1 - 0.12f, h.j + h.d, 0.1f),
        sx(dx1 - 0.12f, h.j + h.d), sy(dx1 - 0.12f, h.j + h.d, z1 - 0.25f),
        sx(dx0 + 0.12f + (dx1 - dx0 - 0.54f), h.j + h.d), sy(dx0 + 0.12f + (dx1 - dx0 - 0.54f), h.j + h.d, z1 - 0.25f)
    ))
    pen.rect(K.GLOW, sx(dx1 - 0.25f, h.j + h.d), sy(dx1 - 0.25f, h.j + h.d, 0.95f), 2f, 2f)
    // 门口台阶：固定 2px
    pen.tile(dx0 - 0.3f, h.j + h.d, 1.7f, 0.5f, K.PAVE, 0f)
    pen.tile(dx0 - 0.3f, h.j + h.d, 1.7f, 0.5f, K.PAVE_L, 0.08f)
}

private fun shopFront(pen: Pen, h: House) {
    val z0 = h.z * 0.42f + 1.3f
    val z1 = z0 + 0.75f
    // 招牌
    pen.poly(if (h.teal) K.SIGN_B else K.SIGN_A, floatArrayOf(
        sx(h.i + 0.5f, h.j + h.d), sy(h.i + 0.5f, h.j + h.d, z0),
        sx(h.i + h.w - 0.5f, h.j + h.d), sy(h.i + h.w - 0.5f, h.j + h.d, z0),
        sx(h.i + h.w - 0.5f, h.j + h.d), sy(h.i + h.w - 0.5f, h.j + h.d, z1),
        sx(h.i + 0.5f, h.j + h.d), sy(h.i + 0.5f, h.j + h.d, z1)
    ), true)
    // 招牌上的字：两三个 2px 竖笔，远看就是招牌
    var k = 0
    while (k < 3) {
        val cx = h.i + h.w / 2 + (k - 1) * 0.55f
        pen.rect(K.WALL, sx(cx, h.j + h.d), sy(cx, h.j + h.d, z0 + 0.18f), 3f, 8f)
        k++
    }
    // 条纹遮阳棚
    val aw = h.w - 1f
    val seg = 6
    var s = 0
    while (s < seg) {
        val x0 = h.i + 0.5f + s * (aw / seg)
        val x1 = x0 + aw / seg
        pen.poly(if (s % 2 == 0) K.AWNING_A else K.AWNING_B, floatArrayOf(
            sx(x0, h.j + h.d), sy(x0, h.j + h.d, z1),
            sx(x1, h.j + h.d), sy(x1, h.j + h.d, z1),
            sx(x1, h.j + h.d + 1f), sy(x1, h.j + h.d + 1f, z1 - 0.45f),
            sx(x0, h.j + h.d + 1f), sy(x0, h.j + h.d + 1f, z1 - 0.45f)
        ), true)
        s++
    }
}

// ---------------------------------------------------------------- 道具

/** 公园：池塘、木台、花坛、灌木，全部按 1 米网格落位 */
private fun park(pen: Pen) {
    // 池塘：砂岸 → 浅水 → 深水，水面往下压 1px 才有凹进去的感觉
    pen.tile(POND_I - 1f, POND_J - 1f, POND_W + 2f, POND_D + 2f, K.SAND)
    pen.tile(POND_I - 1f, POND_J - 1f, POND_W + 2f, 0.25f, K.PAVE_D)
    pen.tile(POND_I - 1f, POND_J + POND_D + 0.75f, POND_W + 2f, 0.25f, K.PAVE_D)
    pen.tile(POND_I - 0.4f, POND_J - 0.4f, POND_W + 0.8f, POND_D + 0.8f, K.WATER_D, -0.02f)
    pen.tile(POND_I, POND_J, POND_W, POND_D, K.WATER_L, -0.05f)
    pen.tile(POND_I + 0.7f, POND_J + 0.7f, POND_W - 1.4f, POND_D - 1.4f, K.WATER, -0.05f)
    pen.tile(POND_I + 1.9f, POND_J + 1.7f, POND_W - 3.8f, POND_D - 3.4f, K.WATER_D, -0.05f)

    // 波纹：沿等距对角线排的短线，不用模糊
    var r = 0
    while (r < 5) {
        val rx = POND_I + 0.8f + r * 1.3f
        val ry = POND_J + 1.1f + (r % 3) * 1.4f
        pen.lineTo(K.WATER_L, sx(rx, ry), sy(rx, ry) + 1f, sx(rx + 1.6f, ry), sy(rx + 1.6f, ry) + 1f)
        r++
    }

    // 睡莲叶
    pen.tile(POND_I + 1.4f, POND_J + 3.4f, 0.9f, 0.6f, K.LEAF, -0.03f)
    pen.tile(POND_I + 3.6f, POND_J + 1.6f, 0.7f, 0.5f, K.LEAF_L, -0.03f)
    pen.tile(POND_I + 4.8f, POND_J + 3.9f, 1f, 0.7f, K.LEAF, -0.03f)

    // 东岸木台：四块板缝，接步道
    val di = POND_I + POND_W
    pen.tile(di - 0.2f, POND_J + 2.2f, 2.6f, 2.4f, K.WOOD_D, 0.18f)
    pen.tile(di - 0.2f, POND_J + 2.2f, 2.6f, 2.1f, K.WOOD, 0.24f)
    var pk = 0
    while (pk < 3) {
        pen.lineTo(K.WOOD_D, sx(di - 0.2f, POND_J + 2.4f + pk * 0.7f), sy(di - 0.2f, POND_J + 2.4f + pk * 0.7f) - 5f,
            sx(di + 2.4f, POND_J + 2.4f + pk * 0.7f), sy(di + 2.4f, POND_J + 2.4f + pk * 0.7f) - 5f)
        pk++
    }

    // 花坛：两块，沿步道内侧
    flowerBed(pen, 18.6f, 25.4f, 3.2f, 1.8f)
    flowerBed(pen, 20.4f, 37.2f, 4f, 1.8f)

    // 灌木若干
    bush(pen, 15.2f, 23.2f)
    bush(pen, 14.6f, 28.4f)
    bush(pen, 28.2f, 30.2f)
    bush(pen, 21.2f, 27.8f)
    bush(pen, 18.2f, 36.4f)
}

private fun flowerBed(pen: Pen, i: Float, j: Float, w: Float, d: Float) {
    pen.tile(i, j, w, d, K.PAVE_D)
    pen.tile(i, j, w, 0.2f, K.PAVE)
    pen.tile(i, j + d - 0.2f, w, 0.2f, K.PAVE)
    pen.tile(i + 0.2f, j + 0.25f, w - 0.4f, d - 0.5f, K.WOOD_D, 0.05f)
    pen.tile(i + 0.35f, j + 0.4f, w - 0.7f, d - 0.8f, K.LEAF_D, 0.09f)
    var k = 0
    val n = (w * d * 6).toInt()
    while (k < n) {
        val h = noise((i * 37 + j * 91).toInt() + k * 17)
        val fi = i + 0.2f + (h % 100) / 100f * (w - 0.4f)
        val fj = j + 0.3f + ((h / 100) % 100) / 100f * (d - 0.6f)
        pen.dot(if (h % 3 == 0) K.FLOWER_A else K.FLOWER_B, sx(fi, fj), sy(fi, fj) - 2f)
        pen.dot(K.LEAF_D, sx(fi, fj), sy(fi, fj) + 1f)
        k++
    }
}

private fun bush(pen: Pen, i: Float, j: Float) {
    pen.shadow(i, j, 1.5f, 1.5f, 1.1f)
    pen.tile(i + 0.05f, j + 0.05f, 1.5f, 1.5f, K.LEAF_D, 0.22f)
    pen.tile(i + 0.1f, j + 0.1f, 1.1f, 1.3f, K.LEAF, 0.52f)
    pen.tile(i + 0.2f, j + 0.15f, 0.75f, 0.8f, K.LEAF_L, 0.74f)
}

private fun tree(pen: Pen, i: Float, j: Float) {
    // 树只留脚下一小圈接触影；成片拖长影会碎成一地灰点，不好看
    pen.shadow(i + 0.34f, j + 0.34f, 0.34f, 0.34f, 0.55f)
    pen.box(i + 0.42f, j + 0.42f, 0.16f, 0.16f, 0f, 1.3f, K.WOOD_L, K.WOOD, K.WOOD_D)
    // 树冠：11 层 0.26 米一层，宽度按正弦鼓起来，左侧受光、右侧压暗
    var k = 0
    while (k < 11) {
        val t = k / 10f
        val w = 0.55f + 1.15f * kotlin.math.sin((Math.PI * t).toFloat())
        val z = 1.15f + k * 0.26f
        val body = when {
            t < 0.3f -> K.LEAF_D
            t < 0.68f -> K.LEAF
            else -> K.LEAF_L
        }
        pen.tile(i + 0.5f - w / 2, j + 0.5f - w / 2, w, w, body, z)
        // 右半边压暗，冠才有厚度
        pen.tile(i + 0.5f, j + 0.5f - w / 2, w / 2, w, if (t < 0.35f) K.LEAF_D else K.LEAF, z, )
        // 顶面一点点高光
        if (t > 0.75f) pen.tile(i + 0.5f - w / 4, j + 0.5f - w / 4, w / 2, w / 2, K.LEAF_L, z + 0.02f)
        k++
    }
}

private fun lamp(pen: Pen, i: Float, j: Float) {
    pen.shadow(i, j, 0.4f, 0.4f, 4f)
    pen.box(i + 0.15f, j + 0.15f, 0.15f, 0.15f, 0f, 3.6f, K.METAL, K.METAL, K.METAL_L)
    pen.box(i + 0.05f, j + 0.05f, 0.35f, 0.35f, 3.6f, 3.9f, K.METAL_L, K.METAL, K.METAL)
    pen.rect(K.GLOW, sx(i + 0.2f, j + 0.2f), sy(i + 0.2f, j + 0.2f, 3.6f), 2f, 2f)
}

private fun bench(pen: Pen, i: Float, j: Float) {
    pen.shadow(i, j, 1.6f, 0.5f, 0.6f)
    pen.box(i, j, 1.6f, 0.5f, 0.35f, 0.45f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(i, j + 0.38f, 1.6f, 0.12f, 0.45f, 0.95f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(i + 0.1f, j + 0.1f, 0.12f, 0.12f, 0f, 0.35f, K.METAL, K.METAL, K.METAL_L)
    pen.box(i + 1.38f, j + 0.1f, 0.12f, 0.12f, 0f, 0.35f, K.METAL, K.METAL, K.METAL_L)
}

private fun fountain(pen: Pen, i: Float, j: Float) {
    pen.shadow(i - 2f, j - 2f, 4f, 4f, 0.6f)
    pen.tile(i - 2f, j - 2f, 4f, 4f, K.PAVE_D)
    pen.tile(i - 1.8f, j - 1.8f, 3.6f, 3.6f, K.PAVE, 0.12f)
    pen.tile(i - 1.5f, j - 1.5f, 3f, 3f, K.WATER, 0.2f)
    pen.tile(i - 1.2f, j - 1.2f, 2.4f, 2.4f, K.WATER_L, 0.24f)
    pen.tile(i - 0.6f, j - 0.9f, 1.2f, 0.5f, K.WATER_L, 0.26f)
    pen.box(i - 0.4f, j - 0.4f, 0.8f, 0.8f, 0.2f, 1.4f, K.PAVE, K.PAVE_D, K.PAVE_D)
    pen.tile(i - 0.6f, j - 0.6f, 1.2f, 1.2f, K.PAVE, 1.5f)
    pen.tile(i - 0.45f, j - 0.45f, 0.9f, 0.9f, K.WATER_L, 1.55f)
}

private fun stall(pen: Pen, i: Float, j: Float) {
    pen.shadow(i, j, 3f, 1.4f, 2.2f)
    pen.box(i, j, 3f, 0.9f, 0f, 0.85f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(i + 0.2f, j + 0.1f, 0.5f, 0.5f, 0.85f, 1.15f, 0xFFE0703F.toInt(), 0xFFBC5730.toInt(), 0xFFA34A28.toInt())
    pen.box(i + 0.9f, j + 0.1f, 0.5f, 0.5f, 0.85f, 1.15f, 0xFFE8B23C.toInt(), 0xFFC8932A.toInt(), 0xFFAE7C1E.toInt())
    pen.box(i + 1.6f, j + 0.1f, 0.5f, 0.45f, 0.85f, 1.1f, 0xFF9CC24E.toInt(), 0xFF7EA03A.toInt(), 0xFF6B8A2E.toInt())
    pen.box(i, j + 1.5f, 0.14f, 0.14f, 0f, 2.1f, K.WOOD_D, K.WOOD_D, K.WOOD_D)
    pen.box(i + 2.86f, j + 1.5f, 0.14f, 0.14f, 0f, 2.1f, K.WOOD_D, K.WOOD_D, K.WOOD_D)
    var s = 0
    while (s < 5) {
        val x0 = i + s * 0.6f
        pen.poly(if (s % 2 == 0) K.AWNING_B else K.AWNING_A, floatArrayOf(
            sx(x0, j + 1.5f), sy(x0, j + 1.5f, 2.1f),
            sx(x0 + 0.6f, j + 1.5f), sy(x0 + 0.6f, j + 1.5f, 2.1f),
            sx(x0 + 0.6f, j), sy(x0 + 0.6f, j, 2.35f),
            sx(x0, j), sy(x0, j, 2.35f)
        ), true)
        s++
    }
}

// ---------------------------------------------------------------- 光影

/**
 * 环境光 + 灯池。顺序和引擎里的 lightmap 一样：
 * 先整屏正片叠底压出环境色，再用加色把灯照亮回来。
 * 不用模糊、不用渐变，光池是阶梯菱形，和等距网格同一个朝向。
 */
private fun light(pen: Pen, hour: Int) {
    val ambient = when (hour) {
        in 5..7 -> 0xFFFFE0C4.toInt()     // 清晨偏暖
        in 8..15 -> 0                      // 白天不动
        in 16..18 -> 0xFFCE9A76.toInt()   // 傍晚偏橙
        in 19..21 -> 0xFF74789E.toInt()   // 入夜偏蓝
        else -> 0xFF414B72.toInt()        // 深夜更蓝更暗
    }
    if (ambient != 0) pen.multiply(ambient)

    val night = hour >= 18 || hour <= 6
    if (night) {
        lampSpots.forEach { (li, lj) ->
            pen.addDiamond(sx(li + 0.2f, lj + 0.2f), sy(li + 0.2f, lj + 0.2f), 13f, K.GLOW)
            pen.addDiamond(sx(li + 0.2f, lj + 0.2f), sy(li + 0.2f, lj + 0.2f, 3.7f), 4f, K.GLOW)
        }
        houses.forEach { h ->
            val z0 = h.z * 0.42f
            val cols = if (h.w >= 6f) 3 else 2
            var c = 0
            while (c < cols) {
                val x0 = h.i + 0.7f + c * ((h.w - 1.4f) / cols)
                pen.addDiamond(
                    sx(x0 + 0.5f, h.j + h.d),
                    sy(x0 + 0.5f, h.j + h.d, z0 + 0.5f),
                    7f, K.GLOW
                )
                c++
            }
        }
    }
}

// ---------------------------------------------------------------- 可走图

/**
 * 把场景里所有"不能穿过去"的东西登记进 1 米网格。
 * 房子按占地 + 墙厚算，池塘连砂岸一起算，长椅花坛各占自己那一格。
 */
internal fun buildNav(): NavGrid {
    val nav = NavGrid(MAP_I.toInt(), MAP_J.toInt())
    // 远排房子的门脸那一侧整条封死，人只走人行道
    nav.block(0f, 0f, MAP_I, 6.2f)
    houses.forEach { h ->
        nav.block(h.i, h.j, h.w, h.d)
    }
    nav.block(POND_I - 1f, POND_J - 1f, POND_W + 2f, POND_D + 2f)
    nav.block(PLAZA_I - 1.9f, PLAZA_J - 1.9f, 3.8f, 3.8f)      // 喷泉
    nav.block(STALL_I - 0.2f, STALL_J - 0.2f, 2.4f, 1.6f)      // 小摊
    nav.block(PLAZA_I + 1.9f, PLAZA_J + 0.9f, 1.6f, 0.6f)      // 广场长椅
    nav.block(PLAZA_I - 2.1f, PLAZA_J + 1.4f, 1.6f, 0.6f)
    nav.block(22f, 30.2f, 1.6f, 0.6f)                           // 池塘边两张
    nav.block(27.2f, 34f, 1.6f, 0.6f)
    nav.block(18.6f, 25.4f, 3.2f, 1.8f)                         // 花坛
    nav.block(20.4f, 37.2f, 4f, 1.8f)
    // 树干占一格半米，人和 NPC 都不能穿树
    treeSpots.forEach { (ti, tj) -> nav.block(ti - 0.45f, tj - 0.35f, 0.9f, 0.7f) }
    return nav
}
