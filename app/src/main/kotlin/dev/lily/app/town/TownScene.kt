package dev.lily.app.town

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * 小镇布景。32px 瓦片，竖向分五段：
 * 石墙+房子 0..320 / 上人行道 320..384 / 马路 384..480 / 下人行道 480..544 / 公园 544..800
 */

private fun DrawScope.px(x: Float, y: Float, w: Float, h: Float, c: Color) {
    drawRect(c, Offset(x, y), Size(w, h))
}

internal fun DrawScope.drawTownScene() {
    drawSky()
    drawBackWall()
    drawHouse(0f, 104f, 48f, warm = true)
    drawHouse(216f, 136f, 56f, warm = false)
    drawWalk(UPPER_WALK, ROAD_TOP, curbAtBottom = false)
    drawRoad(ROAD_TOP, ROAD_BOTTOM)
    drawWalk(LOWER_WALK, PARK_TOP, curbAtBottom = true)
    drawPark(PARK_TOP, WORLD_H.toFloat())
    drawStreetDetail()

    drawLamp(96f, UPPER_WALK + 30f)
    drawLamp(280f, LOWER_WALK + 28f)
    drawFlowerBed(36f, 528f, 64f)
    drawFlowerBed(232f, 528f, 64f)
    drawTree(40f, 648f, 1f)
    drawTree(312f, 648f, 1f)
    drawParkPath()
    drawBench(176f, BENCH_Y)
    drawStall(40f, 716f)
    drawBush(148f, 588f, 1f)
    drawBush(214f, 592f, 0.85f)
    drawBush(96f, 604f, 0.7f)
    drawTree(56f, 792f, 0.86f)
    drawTree(300f, 792f, 0.86f)
}

private fun DrawScope.drawSky() {
    px(0f, 0f, WORLD_W.toFloat(), 96f, Color(0xFFA9CBD9))
    px(0f, 96f, WORLD_W.toFloat(), 48f, Color(0xFFC9DFE2))
}

/** 后面的石墙 + 中间那条巷子的拱门与木门 */
private fun DrawScope.drawBackWall() {
    val w = WORLD_W.toFloat()
    val h = WALL_BOTTOM
    px(0f, 0f, w, h, Palette.stone)

    for (i in 0 until 48) {
        px(0f, i.toFloat(), w, 1f, Color.Black.copy(alpha = (1f - i / 48f) * 0.18f))
    }

    val bh = 16
    var row = 0
    var y = 0f
    while (y < h) {
        val offset = if (row % 2 == 0) 0 else 32
        px(0f, y + bh - 1, w, 1f, Palette.mortar)
        var bx = -offset.toFloat()
        while (bx < w) {
            px(bx + 31, y, 1f, (bh - 1).toFloat(), Palette.mortar)
            val r = noise2((bx / 32).toInt(), row)
            if (r % 5 == 0) px(bx, y, 32f, (bh - 1).toFloat(), Palette.stoneDark)
            if (r % 7 == 0) px(bx, y, 32f, (bh - 1).toFloat(), Palette.stoneLit)
            bx += 32
        }
        y += bh
        row++
    }

    // 巷道：石拱 + 双开木门
    val ax = 128f
    val aw = 72f
    val aTop = 168f
    px(ax, aTop, aw, h - aTop, Palette.archIn)
    px(ax - 12, aTop - 12, aw + 24, 12f, Palette.stoneLit)
    px(ax - 12, aTop - 12, aw + 24, 3f, Palette.stone)
    px(ax - 12, aTop, 12f, h - aTop, Palette.stoneLit)
    px(ax + aw, aTop, 12f, h - aTop, Palette.stoneLit)
    px(ax + 12, aTop, 2f, h - aTop, Palette.mortar)
    px(ax + aw - 14, aTop, 2f, h - aTop, Palette.mortar)
    px(ax, aTop, aw, 30f, Color(0xFF2B262C))
    px(ax + 7, aTop + 7, aw - 14, 23f, Color(0xFF332D33))
    px(ax + aw / 2 - 12, aTop - 10, 24f, 10f, Palette.stoneLit)

    val gy = 206f
    val gh = h - gy
    px(ax - 2, gy - 8, aw + 4, 8f, Palette.woodDark)
    px(ax, gy, aw, gh, Palette.wood)
    var gx = ax + 8
    while (gx < ax + aw - 6) {
        px(gx, gy + 4, 2f, gh - 8, Palette.woodDark)
        px(gx + 2, gy + 4, 1f, gh - 8, Palette.woodLit)
        gx += 12
    }
    px(ax, gy + 20, aw, 4f, Palette.woodDark)
    px(ax, gy + gh - 30, aw, 4f, Palette.woodDark)
    px(ax + aw / 2 - 2, gy, 4f, gh, Palette.woodDark)
    px(ax, h - 5, aw, 5f, Color(0xFF2B262C))

    // 门洞上方的两扇小窗（石墙只剩这一段露在外头）
    listOf(134f, 172f).forEach { wx ->
        px(wx - 2f, 62f, 30f, 40f, Palette.frame)
        px(wx, 65f, 26f, 34f, Palette.glassDark)
        px(wx, 65f, 26f, 15f, Palette.glass)
        px(wx + 11f, 65f, 4f, 34f, Palette.frame)
        px(wx - 4f, 100f, 34f, 3f, Palette.stoneLit)
    }
    // 门边一盏壁灯
    px(ax - 18f, 196f, 6f, 10f, Palette.metal)
    px(ax - 22f, 204f, 14f, 12f, Palette.metal)
    px(ax - 20f, 206f, 10f, 8f, Palette.glow)

    // 墙上爬藤
    listOf(24 to 8, 48 to 20, 232 to 12, 268 to 26, 296 to 10).forEach { (ix, iy) ->
        px(ix.toFloat(), iy.toFloat(), 16f, 6f, Palette.leafDark)
        px(ix + 3f, iy + 6f, 10f, 5f, Palette.leaf)
        px(ix + 6f, iy + 11f, 6f, 4f, Palette.leafLit)
    }
}

/** 一栋房子：屋顶、墙、窗、门、台阶 */
private fun DrawScope.drawHouse(x: Float, w: Float, bodyTop: Float, warm: Boolean) {
    val wall = if (warm) Palette.wallWarm else Palette.wallCool
    val shade = if (warm) Palette.wallWarmShade else Palette.wallCoolShade
    val bottom = WALL_BOTTOM

    px(x, bodyTop, w, bottom - bodyTop, wall)
    px(x + w - 10, bodyTop, 10f, bottom - bodyTop, shade)
    px(x, bodyTop, w, 8f, shade)

    val roofH = 56f
    px(x - 8, 0f, w + 16, roofH, Palette.roof)
    var rx = x - 8
    while (rx < x + w + 8) {
        px(rx, 0f, 2f, roofH, Palette.roofDark)
        px(rx + 2, 0f, 2f, roofH, Palette.roofLit)
        rx += 8
    }
    px(x - 10, roofH - 6, w + 20, 6f, Palette.roofDark)
    px(x - 10, roofH, w + 20, 4f, Color(0xFF5E3A2E))

    val wy = bodyTop + 34f
    drawWindow(x + 22, wy, warm)
    if (w >= 110f) drawWindow(x + w - 66, wy, warm)

    val dx = x + w / 2 - 20
    val dy = bottom - 84
    px(dx - 4, dy - 4, 48f, 88f, Palette.woodDark)
    px(dx, dy, 40f, 84f, Palette.wood)
    px(dx + 4, dy + 6, 32f, 30f, Palette.woodDark)
    px(dx + 4, dy + 44, 32f, 30f, Palette.woodDark)
    px(dx + 30, dy + 44, 4f, 4f, Color(0xFFE8C86A))
    px(dx - 8, bottom - 4, 56f, 4f, Palette.paveDark)
}

private fun DrawScope.drawWindow(x: Float, y: Float, warm: Boolean) {
    px(x - 4, y - 4, 48f, 52f, Palette.frame)
    px(x, y, 40f, 44f, Palette.glass)
    px(x, y, 40f, 22f, Palette.glassDark)
    px(x + 18, y, 4f, 44f, Palette.frame)
    px(x, y + 20, 40f, 4f, Palette.frame)
    px(x + 4, y + 4, 8f, 12f, Color.White.copy(alpha = 0.35f))
    px(x + 26, y + 28, 6f, 10f, Color.White.copy(alpha = 0.22f))
    px(x - 8, y + 44, 56f, 5f, Palette.paveDark)
    px(x - 8, y + 44, 56f, 2f, Palette.pave)
    if (warm) px(x + 2, y + 26, 14f, 14f, Palette.glow.copy(alpha = 0.25f))
}

/** 人行道：石板 + 路缘 */
private fun DrawScope.drawWalk(top: Float, bottom: Float, curbAtBottom: Boolean) {
    px(0f, top, WORLD_W.toFloat(), bottom - top, Palette.pave)
    var y = top
    var row = 0
    while (y < bottom) {
        px(0f, y, WORLD_W.toFloat(), 1f, Palette.paveDark)
        var x = if (row % 2 == 0) 0f else 32f
        while (x < WORLD_W) {
            px(x, y + 1, 1f, 15f, Palette.paveDark)
            if (noise2(x.toInt(), row) % 4 == 0) px(x + 1, y + 1, 31f, 15f, Palette.paveAlt)
            // 缝里的一点草和碎屑，让地面不至于太干净
            val n = noise2(x.toInt() / 7, row * 3)
            if (n % 13 == 0) {
                px(x + 6f, y + 9f, 2f, 3f, Palette.grassDark.copy(alpha = 0.75f))
                px(x + 9f, y + 11f, 2f, 2f, Palette.grassDark.copy(alpha = 0.6f))
            } else if (n % 17 == 0) {
                px(x + 20f, y + 6f, 3f, 2f, Palette.paveDark)
            }
            x += 64
        }
        y += 16
        row++
    }
    if (curbAtBottom) {
        px(0f, bottom - 6, WORLD_W.toFloat(), 4f, Palette.paveDark)
        px(0f, bottom - 2, WORLD_W.toFloat(), 2f, Palette.mortar)
    }
}

/** 马路：沥青底 + 补丁 + 中心虚线，两条排水沟收边 */
private fun DrawScope.drawRoad(top: Float, bottom: Float) {
    val w = WORLD_W.toFloat()
    val h = (bottom - top).toInt()
    px(0f, top, w, bottom - top, Palette.roadBase)

    var i = 0
    while (i < 60) {
        val rx = (noise2(i, 3) % WORLD_W).toFloat()
        val ry = (top + noise2(i, 5) % h).toFloat()
        val c = if (noise2(i, 9) % 2 == 0) Palette.roadDark else Palette.roadLit
        px(rx, ry, 40f, 12f, c.copy(alpha = 0.45f))
        i++
    }
    i = 0
    while (i < 260) {
        val rx = (noise2(i, 11) % WORLD_W).toFloat()
        val ry = (top + noise2(i, 17) % h).toFloat()
        px(rx, ry, 2f, 2f, Palette.roadGap.copy(alpha = 0.35f))
        i++
    }

    val midY = (top + bottom) / 2f - 3f
    var lx = 16f
    while (lx < w - 16) {
        px(lx, midY, 40f, 6f, Color(0xFFE7E1CC).copy(alpha = 0.75f))
        lx += 72f
    }

    px(0f, top, w, 4f, Palette.roadGap)
    px(0f, bottom - 4, w, 4f, Palette.roadGap)
}

/** 草地：底色 + 明暗斑 + 草簇 */
private fun DrawScope.drawPark(top: Float, bottom: Float) {
    val w = WORLD_W.toFloat()
    val h = (bottom - top).toInt()
    px(0f, top, w, bottom - top, Palette.grass)

    for (i in 0 until 20) {
        px(0f, top + i, w, 1f, Color.Black.copy(alpha = 0.10f * (1f - i / 20f)))
    }
    var i = 0
    while (i < 90) {
        val gx = (noise2(i, 7) % WORLD_W).toFloat()
        val gy = (top + 24 + noise2(i, 13) % (h - 30)).toFloat()
        val c = if (noise2(i, 21) % 2 == 0) Palette.grassDark else Palette.grassLit
        px(gx, gy, 28f, 10f, c.copy(alpha = 0.35f))
        i++
    }
    i = 0
    while (i < 220) {
        val gx = (noise2(i, 31) % WORLD_W).toFloat()
        val gy = (top + 20 + noise2(i, 37) % (h - 24)).toFloat()
        px(gx, gy, 2f, 4f, Palette.grassDark)
        px(gx + 3, gy + 2, 2f, 3f, Palette.grassDark)
        if (i % 11 == 0) px(gx + 1, gy + 1, 2f, 2f, Color(0xFFF2E6A0))
        i++
    }
}

/** 长椅：木条 + 铁架 */
internal fun DrawScope.drawBench(cx: Float, y: Float) {
    val w = 104f
    val left = cx - w / 2
    px(left + 6, y + 22, w - 12, 8f, Color.Black.copy(alpha = 0.14f))
    px(left + 4, y - 26, w - 8, 5f, Palette.woodLit)
    px(left + 4, y - 20, w - 8, 5f, Palette.wood)
    px(left + 4, y - 14, w - 8, 5f, Palette.woodDark)
    px(left, y, w, 6f, Palette.woodLit)
    px(left, y + 6, w, 6f, Palette.wood)
    px(left, y + 12, w, 5f, Palette.woodDark)
    listOf(left + 6, left + w - 14).forEach { lx ->
        px(lx, y - 26, 6f, 44f, Palette.metal)
        px(lx, y - 26, 2f, 44f, Palette.metalLit)
    }
    px(left - 2, y - 28, 8f, 5f, Palette.metal)
    px(left + w - 6, y - 28, 8f, 5f, Palette.metal)
}

private fun DrawScope.leafBlob(cx: Float, cy: Float, halfW: Float, halfH: Float, c: Color) {
    val step = 4f
    var i = 0
    while (i * step < halfH * 2) {
        val t = (i * step + step / 2) / (halfH * 2)
        val wd = (halfW * 2 * kotlin.math.sin(Math.PI * t)).toFloat()
        val q = (wd / 4f).toInt() * 4f
        px(cx - q / 2, cy - halfH + i * step, q, step, c)
        i++
    }
}

internal fun DrawScope.drawTree(cx: Float, baseY: Float, scale: Float = 1f) {
    val s = scale
    px(cx - 20 * s, baseY - 2 * s, 40 * s, 6 * s, Color.Black.copy(alpha = 0.13f))
    px(cx - 4 * s, baseY - 34 * s, 8 * s, 34 * s, Palette.trunk)
    px(cx - 4 * s, baseY - 34 * s, 3 * s, 34 * s, Palette.trunkLit)
    leafBlob(cx, baseY - 56 * s, 24 * s, 20 * s, Palette.leafDark)
    leafBlob(cx - 2 * s, baseY - 58 * s, 21 * s, 18 * s, Palette.leaf)
    leafBlob(cx - 6 * s, baseY - 62 * s, 13 * s, 11 * s, Palette.leafLit)
    px(cx - 10 * s, baseY - 70 * s, 6 * s, 4 * s, Palette.leafLit)
}

internal fun DrawScope.drawLamp(x: Float, baseY: Float) {
    px(x - 2, baseY - 78, 4f, 78f, Palette.metal)
    px(x - 2, baseY - 78, 1f, 78f, Palette.metalLit)
    px(x - 4, baseY - 4, 8f, 4f, Palette.metal)
    px(x - 8, baseY - 96, 16f, 18f, Palette.metal)
    px(x - 6, baseY - 94, 12f, 14f, Palette.glow)
    px(x - 6, baseY - 94, 12f, 5f, Color(0xFFFFF6D0))
    px(x - 18, baseY - 6, 36f, 12f, Palette.glow.copy(alpha = 0.10f))
    px(x - 12, baseY - 4, 24f, 8f, Palette.glow.copy(alpha = 0.12f))
}

internal fun DrawScope.drawFlowerBed(x: Float, y: Float, w: Float) {
    px(x, y, w, 4f, Palette.woodLit)
    px(x, y + 4, w, 10f, Palette.woodDark)
    px(x + 4, y - 6, w - 8, 8f, Color(0xFF4C5B3A))
    val colors = listOf(Color(0xFFE86A78), Color(0xFFF2C14E), Color(0xFFEDE3C8), Color(0xFFC97FD0))
    var i = 0
    while (i < 6) {
        val fx = x + 6 + (i * 13) % (w - 12).toInt()
        px(fx, y - 10f + (i % 3) * 2f, 3f, 4f, colors[i % colors.size])
        px(fx + 1, y - 8 + (i % 3) * 2f, 2f, 2f, Palette.grassDark)
        i++
    }
}

/** 街边小摊：条纹凉棚 + 台面 + 果筐，用来压住公园左下角的空 */
private fun DrawScope.drawStall(x: Float, baseY: Float) {
    val w = 96f
    px(x, baseY - 4, w, 6f, Color.Black.copy(alpha = 0.13f))
    px(x + 4, baseY - 62, 3f, 62f, Palette.woodDark)
    px(x + w - 7, baseY - 62, 3f, 62f, Palette.woodDark)

    var sx = x
    var k = 0
    while (sx < x + w) {
        val c = if (k % 2 == 0) Color(0xFFD9564F) else Color(0xFFF3EAD6)
        px(sx, baseY - 74, 12f, 14f, c)
        px(sx, baseY - 74, 12f, 3f, Color.White.copy(alpha = 0.25f))
        sx += 12
        k++
    }
    px(x - 4, baseY - 78, w + 8, 5f, Palette.woodDark)

    px(x + 6, baseY - 30, w - 12, 8f, Palette.woodLit)
    px(x + 6, baseY - 22, w - 12, 6f, Palette.wood)
    px(x + 10, baseY - 16, 3f, 16f, Palette.woodDark)
    px(x + w - 13, baseY - 16, 3f, 16f, Palette.woodDark)

    px(x + 14, baseY - 40, 20f, 10f, Palette.woodDark)
    px(x + 15, baseY - 44, 18f, 5f, Color(0xFFE0703F))
    px(x + 40, baseY - 40, 20f, 10f, Palette.woodDark)
    px(x + 41, baseY - 44, 18f, 5f, Color(0xFFE8B23C))
    px(x + 66, baseY - 38, 14f, 8f, Palette.woodDark)
    px(x + 67, baseY - 42, 12f, 5f, Color(0xFF9CC24E))
}

/** 公园里一条踩出来的土路，从长椅通到画面下沿 */
private fun DrawScope.drawParkPath() {
    val c = Color(0xFFC4A882)
    val c2 = Color(0xFFB79873)
    var y = 560f
    while (y < WORLD_H) {
        val halfW = 26f + (y - 560f) * 0.05f
        px(176f - halfW, y, halfW * 2, 8f, c.copy(alpha = 0.9f))
        // 路沿的碎土
        px(176f - halfW - 3f, y + 3f, 4f, 3f, c2.copy(alpha = 0.7f))
        px(176f + halfW - 1f, y + 4f, 4f, 3f, c2.copy(alpha = 0.7f))
        if (noise2((y / 8).toInt(), 3) % 3 == 0) {
            px(176f - halfW + 6f, y + 2f, 6f, 2f, c2.copy(alpha = 0.55f))
        }
        y += 8f
    }
}

/** 灌木：两三层小叶团 */
private fun DrawScope.drawBush(cx: Float, baseY: Float, s: Float) {
    px(cx - 16 * s, baseY - 2 * s, 32 * s, 5 * s, Color.Black.copy(alpha = 0.12f))
    leafBlob(cx, baseY - 12 * s, 16 * s, 11 * s, Palette.leafDark)
    leafBlob(cx - 3 * s, baseY - 15 * s, 12 * s, 9 * s, Palette.leaf)
    leafBlob(cx - 6 * s, baseY - 18 * s, 7 * s, 6 * s, Palette.leafLit)
}

/** 墙根落影 + 路面井盖 */
private fun DrawScope.drawStreetDetail() {
    for (i in 0 until 18) {
        px(0f, UPPER_WALK + i, WORLD_W.toFloat(), 1f, Color.Black.copy(alpha = 0.18f * (1f - i / 18f)))
    }
    for (i in 0 until 12) {
        px(0f, LOWER_WALK + i, WORLD_W.toFloat(), 1f, Color.Black.copy(alpha = 0.12f * (1f - i / 12f)))
    }
    val mx = 248f
    val my = 424f
    px(mx, my, 32f, 8f, Palette.roadGap)
    px(mx + 2, my + 2, 28f, 6f, Color(0xFF7C7668))
    px(mx + 6, my + 4, 20f, 2f, Color(0xFF99927F))
}

/** 按时段盖一层色温：傍晚偏橙、夜里偏蓝 */
internal fun DrawScope.drawTimeTint(hour: Int) {
    val color = when (hour) {
        in 5..7 -> Color(0xFFFFD9A8)
        in 8..15 -> return
        in 16..18 -> Color(0xFFFFB877)
        in 19..21 -> Color(0xFF6E7BA8)
        else -> Color(0xFF2C3358)
    }
    val alpha = when (hour) {
        in 5..7 -> 0.16f
        in 16..18 -> 0.18f
        in 19..21 -> 0.22f
        else -> 0.38f
    }
    px(0f, 0f, WORLD_W.toFloat(), WORLD_H.toFloat(), color.copy(alpha = alpha))
}
