package dev.lily.app.town2

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import kotlin.math.abs

/**
 * B 版规格：32px 瓦片、统一调色板、统一光从左上来。
 * 只用来和 A 版（16px 手画）做同机位对比。
 */
object T2 {
    const val TILE = 32
    const val COLS = 11
    const val ROWS = 25
    const val W = TILE * COLS      // 352
    const val H = TILE * ROWS      // 800

    const val WALL_BOTTOM = 288f
    const val UPPER_WALK = 288f
    const val ROAD_TOP = 352f
    const val ROAD_BOTTOM = 512f
    const val LOWER_WALK = 512f
    const val PARK_TOP = 608f

    // ---- 调色板：全场景共用，只允许这些色 ----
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

    val roadA = Color(0xFF94907F)
    val roadB = Color(0xFF88846F)
    val roadC = Color(0xFFA09B88)
    val roadGap = Color(0xFF6B6759)

    val grass = Color(0xFF7FAE5C)
    val grassDark = Color(0xFF689549)
    val grassLit = Color(0xFF95C070)

    val metal = Color(0xFF4B4E58)
    val metalLit = Color(0xFF6B6F7C)

    val leafDark = Color(0xFF3E6B3C)
    val leaf = Color(0xFF4F8449)
    val leafLit = Color(0xFF6BA05B)

    val glow = Color(0xFFFFE9A8)
}

private fun DrawScope.px(x: Float, y: Float, w: Float, h: Float, c: Color) {
    drawRect(c, Offset(x, y), Size(w, h))
}

private fun hash(x: Int, y: Int): Int {
    var h = x * 374761393 + y * 668265263
    h = (h xor (h shr 13)) * 1274126177
    return abs(h xor (h shr 16))
}

fun DrawScope.drawT2Sky() {
    // 上浅下暖的天空，只在屋顶缝里露一点
    px(0f, 0f, T2.W.toFloat(), 96f, Color(0xFFA9CBD9))
    px(0f, 96f, T2.W.toFloat(), 48f, Color(0xFFC9DFE2))
}

/** 后面的石墙 + 拱门巷道 */
fun DrawScope.drawT2BackWall() {
    val x0 = 0f
    val y0 = 0f
    val w = T2.W.toFloat()
    val h = T2.WALL_BOTTOM
    px(x0, y0, w, h, T2.stone)

    // 顶部压暗，做出纵深
    for (i in 0 until 48) {
        val a = (1f - i / 48f) * 0.35f
        px(x0, y0 + i, w, 1f, Color.Black.copy(alpha = a * 0.5f))
    }

    // 错缝砖
    val bh = 16
    var row = 0
    var y = y0
    while (y < h) {
        val offset = if (row % 2 == 0) 0 else 32
        px(x0, y + bh - 1, w, 1f, T2.mortar)
        var bx = x0 - offset
        while (bx < w) {
            px(bx + 31, y, 1f, (bh - 1).toFloat(), T2.mortar)
            val r = hash((bx / 32).toInt(), row)
            if (r % 5 == 0) px(bx, y, 32f, (bh - 1).toFloat(), T2.stoneDark)
            else if (r % 7 == 0) px(bx, y, 32f, (bh - 1).toFloat(), T2.stoneLit.copy(alpha = 0.5f))
            bx += 32
        }
        y += bh
        row++
    }

    // 巷道：石拱 + 木门，门后有纵深
    val ax = 128f
    val aw = 96f
    val aTop = 120f
    px(ax, aTop, aw, h - aTop, T2.archIn)
    // 石拱圈
    px(ax - 12, aTop - 12, aw + 24, 12f, T2.stoneLit)
    px(ax - 12, aTop, 12f, h - aTop, T2.stoneLit)
    px(ax + aw, aTop, 12f, h - aTop, T2.stoneLit)
    px(ax - 12, aTop - 12, aw + 24, 3f, T2.stone)
    for (i in 0 until 3) {
        px(ax - 12 + i * 36, aTop - 12, 2f, 12f, T2.mortar)
        px(ax - 12 + i * 36, aTop, 2f, h - aTop, T2.mortar)
    }
    // 门洞深处（阶梯拱收口）
    px(ax, aTop, aw, 56f, Color(0xFF2B262C))
    px(ax + 10, aTop + 10, aw - 20, 46f, Color(0xFF332D33))
    px(ax - 4, aTop - 4, aw + 8, 6f, T2.stone)
    // 拱顶石
    px(ax + aw / 2 - 14, aTop - 10, 28f, 10f, T2.stoneLit)

    // 木门（双开）
    val gy = 176f
    val gh = h - gy
    px(ax - 2, gy - 8, aw + 4, 8f, T2.woodDark)
    px(ax, gy, aw, gh, T2.wood)
    var gx = ax + 8
    while (gx < ax + aw - 6) {
        px(gx, gy + 4, 2f, gh - 8, T2.woodDark)
        px(gx + 2, gy + 4, 1f, gh - 8, T2.woodLit.copy(alpha = 0.5f))
        gx += 12
    }
    px(ax, gy + 24, aw, 5f, T2.woodDark)
    px(ax, gy + gh - 34, aw, 5f, T2.woodDark)
    px(ax + aw / 2 - 2, gy, 4f, gh, T2.woodDark)
    // 门底缝隙
    px(ax, h - 6, aw, 6f, Color(0xFF2B262C))

    // 墙上爬藤
    val ivy = listOf(20 to 8, 44 to 18, 236 to 12, 262 to 24, 286 to 10)
    ivy.forEach { (ix, iy) ->
        px(ix.toFloat(), iy.toFloat(), 16f, 6f, T2.leafDark)
        px(ix.toFloat() + 3, iy.toFloat() + 6, 10f, 5f, T2.leaf)
        px(ix.toFloat() + 6, iy.toFloat() + 11, 6f, 4f, T2.leafLit)
    }
}

/** 一栋房子：屋檐、墙、窗、门、台阶 */
fun DrawScope.drawT2House(x: Float, w: Float, bodyTop: Float, warm: Boolean) {
    val wall = if (warm) T2.wallWarm else T2.wallCool
    val shade = if (warm) T2.wallWarmShade else T2.wallCoolShade
    val bottom = T2.WALL_BOTTOM

    // 墙体
    px(x, bodyTop, w, bottom - bodyTop, wall)
    // 右侧受光弱
    px(x + w - 10, bodyTop, 10f, bottom - bodyTop, shade)
    // 檐下阴影
    px(x, bodyTop, w, 8f, shade.copy(alpha = 0.85f))

    // 屋顶（两侧各出挑 8）
    val roofH = 56f
    px(x - 8, 0f, w + 16, roofH, T2.roof)
    // 瓦垄
    var rx = x - 8
    while (rx < x + w + 8) {
        px(rx, 0f, 2f, roofH, T2.roofDark)
        px(rx + 2, 0f, 2f, roofH, T2.roofLit.copy(alpha = 0.35f))
        rx += 8
    }
    // 檐口
    px(x - 10, roofH - 6, w + 20, 6f, T2.roofDark)
    px(x - 10, roofH, w + 20, 4f, Color(0xFF5E3A2E))

    // 窗：两扇
    val wy = bodyTop + 40f
    window(x + 24, wy, warm)
    window(x + w - 72, wy, warm)

    // 门
    val dx = x + w / 2 - 20
    val dy = bottom - 88
    px(dx - 4, dy - 4, 48f, 92f, T2.woodDark)
    px(dx, dy, 40f, 88f, T2.wood)
    px(dx + 4, dy + 6, 32f, 32f, T2.woodDark.copy(alpha = 0.35f))
    px(dx + 4, dy + 46, 32f, 32f, T2.woodDark.copy(alpha = 0.35f))
    px(dx + 30, dy + 46, 4f, 4f, Color(0xFFE8C86A))
    // 台阶
    px(dx - 8, bottom - 4, 56f, 4f, T2.paveDark)
}

private fun DrawScope.window(x: Float, y: Float, warm: Boolean) {
    px(x - 4, y - 4, 48f, 52f, T2.frame)
    px(x, y, 40f, 44f, T2.glass)
    px(x, y, 40f, 22f, T2.glassDark.copy(alpha = 0.55f))
    // 窗棂
    px(x + 18, y, 4f, 44f, T2.frame)
    px(x, y + 20, 40f, 4f, T2.frame)
    // 反光
    px(x + 4, y + 4, 8f, 12f, Color.White.copy(alpha = 0.35f))
    px(x + 26, y + 28, 6f, 10f, Color.White.copy(alpha = 0.22f))
    // 窗台
    px(x - 8, y + 44, 56f, 5f, T2.paveDark)
    px(x - 8, y + 44, 56f, 2f, T2.pave)
    if (warm) {
        // 窗内暖光
        px(x + 2, y + 26, 14f, 14f, T2.glow.copy(alpha = 0.25f))
    }
}

/** 人行道：大块石板 + 路缘 */
fun DrawScope.drawT2Walk(top: Float, bottom: Float, curbAtBottom: Boolean) {
    px(0f, top, T2.W.toFloat(), bottom - top, T2.pave)
    var y = top
    var row = 0
    while (y < bottom) {
        px(0f, y, T2.W.toFloat(), 1f, T2.paveDark.copy(alpha = 0.55f))
        var x = if (row % 2 == 0) 0f else 32f
        while (x < T2.W) {
            px(x, y + 1, 1f, 15f, T2.paveDark.copy(alpha = 0.45f))
            if (hash(x.toInt(), row) % 4 == 0) {
                px(x + 1, y + 1, 31f, 15f, T2.paveAlt)
            }
            x += 64
        }
        y += 16
        row++
    }
    if (curbAtBottom) {
        px(0f, bottom - 6, T2.W.toFloat(), 4f, T2.paveDark)
        px(0f, bottom - 2, T2.W.toFloat(), 2f, T2.mortar)
    }
}

/** 马路：沥青底 + 噪声补丁 + 中心虚线 */
fun DrawScope.drawT2Road(top: Float, bottom: Float) {
    px(0f, top, T2.W.toFloat(), bottom - top, Color(0xFF8E8A80))
    // 大块深浅补丁
    var i = 0
    while (i < 60) {
        val rx = (hash(i, 3) % T2.W).toFloat()
        val ry = (top + hash(i, 5) % (bottom - top).toInt()).toFloat()
        val c = if (hash(i, 9) % 2 == 0) Color(0xFF84807A) else Color(0xFF98938A)
        px(rx, ry, 40f, 12f, c.copy(alpha = 0.45f))
        i++
    }
    // 细颗粒
    i = 0
    while (i < 260) {
        val rx = (hash(i, 11) % T2.W).toFloat()
        val ry = (top + hash(i, 17) % (bottom - top).toInt()).toFloat()
        px(rx, ry, 2f, 2f, Color(0xFF7E7A72).copy(alpha = 0.35f))
        i++
    }
    // 中心虚线
    val midY = (top + bottom) / 2f - 3f
    var lx = 16f
    while (lx < T2.W - 16) {
        px(lx, midY, 40f, 6f, Color(0xFFE7E1CC).copy(alpha = 0.75f))
        lx += 72f
    }
    // 两侧排水沟
    px(0f, top, T2.W.toFloat(), 4f, Color(0xFF6F6B62))
    px(0f, bottom - 4, T2.W.toFloat(), 4f, Color(0xFF6F6B62))
}

/** 草地：底色 + 深浅斑 + 草簇 */
fun DrawScope.drawT2Park(top: Float, bottom: Float) {
    px(0f, top, T2.W.toFloat(), bottom - top, T2.grass)
    // 靠近人行道的落影
    for (i in 0 until 20) {
        px(0f, top + i, T2.W.toFloat(), 1f, Color.Black.copy(alpha = 0.10f * (1f - i / 20f)))
    }
    // 大块明暗
    var i = 0
    while (i < 90) {
        val gx = hash(i, 7) % T2.W
        val gy = (top + 24 + hash(i, 13) % (bottom - top - 30).toInt()).toFloat()
        val c = if (hash(i, 21) % 2 == 0) T2.grassDark else T2.grassLit
        px(gx.toFloat(), gy, 28f, 10f, c.copy(alpha = 0.35f))
        i++
    }
    // 草簇
    i = 0
    while (i < 220) {
        val gx = (hash(i, 31) % T2.W).toFloat()
        val gy = (top + 20 + hash(i, 37) % (bottom - top - 24).toInt()).toFloat()
        px(gx, gy, 2f, 4f, T2.grassDark)
        px(gx + 3, gy + 2, 2f, 3f, T2.grassDark)
        if (i % 11 == 0) px(gx + 1, gy + 1, 2f, 2f, Color(0xFFF2E6A0))
        i++
    }
}

/** 长椅：木条 + 铁架 */
fun DrawScope.drawT2Bench(cx: Float, y: Float) {
    val w = 104f
    val left = cx - w / 2
    // 影子
    px(left + 6, y + 22, w - 12, 8f, Color.Black.copy(alpha = 0.14f))
    // 靠背
    px(left + 4, y - 26, w - 8, 5f, T2.woodLit)
    px(left + 4, y - 20, w - 8, 5f, T2.wood)
    px(left + 4, y - 14, w - 8, 5f, T2.woodDark)
    // 坐板
    px(left, y, w, 6f, T2.woodLit)
    px(left, y + 6, w, 6f, T2.wood)
    px(left, y + 12, w, 5f, T2.woodDark)
    // 铁腿
    listOf(left + 6, left + w - 14).forEach { lx ->
        px(lx, y - 26, 6f, 44f, T2.metal)
        px(lx, y - 26, 2f, 44f, T2.metalLit)
    }
    // 扶手
    px(left - 2, y - 28, 8f, 5f, T2.metal)
    px(left + w - 6, y - 28, 8f, 5f, T2.metal)
}

/** 树：阶梯圆树冠 + 树干 */
private fun DrawScope.leafBlob(cx: Float, cy: Float, halfW: Float, halfH: Float, c: Color) {
    var i = 0
    val step = 4f
    while (i * step < halfH * 2) {
        val t = (i * step + step / 2) / (halfH * 2)
        val w = (halfW * 2 * kotlin.math.sin(Math.PI * t)).toFloat()
        val q = (w / 4f).toInt() * 4f
        px(cx - q / 2, cy - halfH + i * step, q, step, c)
        i++
    }
}

fun DrawScope.drawT2Tree(cx: Float, baseY: Float, scale: Float = 1f) {
    val s = scale
    px(cx - 20 * s, baseY - 2 * s, 40 * s, 6 * s, Color.Black.copy(alpha = 0.13f))
    px(cx - 4 * s, baseY - 34 * s, 8 * s, 34 * s, Color(0xFF6B4A34))
    px(cx - 4 * s, baseY - 34 * s, 3 * s, 34 * s, Color(0xFF7E5940))
    leafBlob(cx, baseY - 56 * s, 24 * s, 20 * s, T2.leafDark)
    leafBlob(cx - 2 * s, baseY - 58 * s, 21 * s, 18 * s, T2.leaf)
    leafBlob(cx - 6 * s, baseY - 62 * s, 13 * s, 11 * s, T2.leafLit)
    px(cx - 10 * s, baseY - 70 * s, 6 * s, 4 * s, T2.leafLit)
}

/** 路灯：光晕落在地上 */
fun DrawScope.drawT2Lamp(x: Float, baseY: Float) {
    px(x - 2, baseY - 78, 4f, 78f, T2.metal)
    px(x - 2, baseY - 78, 1f, 78f, T2.metalLit)
    px(x - 4, baseY - 4, 8f, 4f, T2.metal)
    // 灯头
    px(x - 8, baseY - 96, 16f, 18f, T2.metal)
    px(x - 6, baseY - 94, 12f, 14f, T2.glow)
    px(x - 6, baseY - 94, 12f, 5f, Color(0xFFFFF6D0))
    // 光晕
    px(x - 18, baseY - 6, 36f, 12f, T2.glow.copy(alpha = 0.10f))
    px(x - 12, baseY - 4, 24f, 8f, T2.glow.copy(alpha = 0.12f))
}

/** 花坛 */
fun DrawScope.drawT2FlowerBed(x: Float, y: Float, w: Float) {
    px(x, y, w, 4f, T2.woodLit)
    px(x, y + 4, w, 10f, T2.woodDark)
    px(x + 4, y - 6, w - 8, 8f, Color(0xFF4C5B3A))
    val colors = listOf(Color(0xFFE86A78), Color(0xFFF2C14E), Color(0xFFEDE3C8), Color(0xFFC97FD0))
    var i = 0
    while (i < 6) {
        val fx = x + 6 + (i * 13) % (w - 12).toInt()
        px(fx, y - 10f + (i % 3) * 2f, 3f, 4f, colors[i % colors.size])
        px(fx + 1, y - 8 + (i % 3) * 2f, 2f, 2f, T2.grassDark)
        i++
    }
}

/** 墙根落影 + 路面小物件，压住大块空地的单调 */
fun DrawScope.drawT2GroundDetail() {
    for (i in 0 until 18) {
        px(0f, T2.UPPER_WALK + i, T2.W.toFloat(), 1f, Color.Black.copy(alpha = 0.20f * (1f - i / 18f)))
    }
    for (i in 0 until 12) {
        px(0f, T2.LOWER_WALK + i, T2.W.toFloat(), 1f, Color.Black.copy(alpha = 0.12f * (1f - i / 12f)))
    }
    // 井盖
    val mx = 248f
    val my = 452f
    px(mx, my, 32f, 8f, T2.roadGap)
    px(mx + 2, my + 2, 28f, 6f, Color(0xFF7C7668))
    px(mx + 6, my + 4, 20f, 2f, Color(0xFF99927F))
}
