package dev.lily.app.room2d

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * 等距房间的一屏布景。
 *
 * 顺序：暗底 → 两面后墙 → 挂饰 → 地板 → 窗光 → 家具（按远近排序）→ 暗角。
 * 光源只有一个：右墙那扇窗。所以顶面最亮、左下侧中等、右下侧最暗。
 */

private val INK = Color(0xFF3A2B33)
private val PAPER = Color(0xFFF3E7D2)
private val BRASS = Color(0xFFC9A227)

internal fun DrawScope.drawIsoRoom() {
    drawBackdrop()
    drawWalls()
    drawWallDecor()
    drawFloor()
    drawWindowLight()
    drawFurniture()
    drawRoomOutline()
    drawVignette()
}

/** 房间外轮廓压一道深线：这是"手绘感"最省力也最有效的一笔 */
private fun DrawScope.drawRoomOutline() {
    val H = WALL_H
    val ink = C.outline.copy(alpha = 0.9f)
    fun line(x0: Float, y0: Float, x1: Float, y1: Float, wd: Float = 2f) {
        drawLine(ink, Offset(x0, y0), Offset(x1, y1), strokeWidth = wd)
    }
    // 两条墙顶
    line(isoX(0f, ROOM_D), isoY(0f, ROOM_D, H), isoX(0f, 0f), isoY(0f, 0f, H))
    line(isoX(0f, 0f), isoY(0f, 0f, H), isoX(ROOM_W, 0f), isoY(ROOM_W, 0f, H))
    // 左墙外沿、右墙外沿
    line(isoX(0f, ROOM_D), isoY(0f, ROOM_D, H), isoX(0f, ROOM_D), isoY(0f, ROOM_D, 0f))
    line(isoX(ROOM_W, 0f), isoY(ROOM_W, 0f, H), isoX(ROOM_W, 0f), isoY(ROOM_W, 0f, 0f))
    // 地板两条前边
    line(isoX(ROOM_W, 0f), isoY(ROOM_W, 0f, 0f), isoX(ROOM_W, ROOM_D), isoY(ROOM_W, ROOM_D, 0f))
    line(isoX(ROOM_W, ROOM_D), isoY(ROOM_W, ROOM_D, 0f), isoX(0f, ROOM_D), isoY(0f, ROOM_D, 0f))
}

private fun DrawScope.drawBackdrop() {
    drawRect(C.bg, Offset.Zero, Size(RW.toFloat(), RH.toFloat()))
    val p = Path()
    p.addOval(Rect(OX - 178f, OY + 36f, OX + 178f, OY + 250f))
    drawPath(p, C.bgGlow.copy(alpha = 0.45f))
}

/** 一面竖墙的矩形区域：沿 (i0..i1) 或 (j0..j1)，高度 h0..h1 */
private fun DrawScope.wallQuad(
    a0: Float, a1: Float, h0: Float, h1: Float, vertical: Boolean, color: Color, outline: Boolean = false
) {
    poly(
        floatArrayOf(
            if (vertical) isoX(a0, 0f) else isoX(0f, a0),
            if (vertical) isoY(a0, 0f, h0) else isoY(0f, a0, h0)
        ),
        floatArrayOf(
            if (vertical) isoX(a1, 0f) else isoX(0f, a1),
            if (vertical) isoY(a1, 0f, h0) else isoY(0f, a1, h0)
        ),
        floatArrayOf(
            if (vertical) isoX(a1, 0f) else isoX(0f, a1),
            if (vertical) isoY(a1, 0f, h1) else isoY(0f, a1, h1)
        ),
        floatArrayOf(
            if (vertical) isoX(a0, 0f) else isoX(0f, a0),
            if (vertical) isoY(a0, 0f, h1) else isoY(0f, a0, h1)
        ),
        color = color, outline = outline
    )
}

private fun DrawScope.drawWalls() {
    val H = WALL_H

    // 左墙（沿 i=0）：背光，整体偏暗
    wallQuad(0f, ROOM_D, 0f, H, vertical = false, color = C.wallDark)
    // 右墙（沿 j=0）：受光
    wallQuad(0f, ROOM_W, 0f, H, vertical = true, color = C.wall)

    // 自上而下的压暗，越靠顶越沉，房间才有"顶"的感觉
    var h = H
    while (h > 0f) {
        val t = h / H
        val a = 0.16f * t * t
        wallQuad(0f, ROOM_D, h - 6f, h, vertical = false, color = Color.Black.copy(alpha = a))
        wallQuad(0f, ROOM_W, h - 6f, h, vertical = true, color = Color.Black.copy(alpha = a * 0.7f))
        h -= 6f
    }

    // 壁纸：稀疏的小菱形，别太密
    var j = 0.25f
    while (j < ROOM_D) {
        var hh = 34f
        while (hh < H - 20f) {
            val cx = isoX(0f, j)
            val cy = isoY(0f, j, hh)
            poly(
                floatArrayOf(cx, cy - 2f), floatArrayOf(cx + 2f, cy),
                floatArrayOf(cx, cy + 2f), floatArrayOf(cx - 2f, cy),
                color = C.wallLit.copy(alpha = 0.13f)
            )
            hh += 34f
        }
        j += 0.5f
    }
    var i = 0.3f
    while (i < ROOM_W) {
        var hh = 40f
        while (hh < H - 20f) {
            val cx = isoX(i, 0f)
            val cy = isoY(i, 0f, hh)
            poly(
                floatArrayOf(cx, cy - 2f), floatArrayOf(cx + 2f, cy),
                floatArrayOf(cx, cy + 2f), floatArrayOf(cx - 2f, cy),
                color = C.wallLit.copy(alpha = 0.18f)
            )
            hh += 34f
        }
        i += 0.5f
    }

    // 墙裙：木色护墙板 + 上沿一道亮线
    val t = 26f
    wallQuad(0f, ROOM_D, 0f, t, vertical = false, color = C.trimDark)
    wallQuad(0f, ROOM_W, 0f, t, vertical = true, color = C.trim)
    wallQuad(0f, ROOM_D, t - 2f, t, vertical = false, color = C.trim.copy(alpha = 0.5f))
    wallQuad(0f, ROOM_W, t - 2f, t, vertical = true, color = C.trimDark.copy(alpha = 0.55f))

    // 护墙板的竖缝
    var sj = 0.6f
    while (sj < ROOM_D) {
        val x = isoX(0f, sj)
        poly(
            floatArrayOf(x, isoY(0f, sj, 0f)), floatArrayOf(x + 1f, isoY(0f, sj, 0f) + 1f),
            floatArrayOf(x, isoY(0f, sj, t)), floatArrayOf(x + 1f, isoY(0f, sj, t) + 1f),
            color = Color.Black.copy(alpha = 0.18f)
        )
        sj += 0.8f
    }

    // 墙顶木边（房间的"切口"，压出厚度）
    wallQuad(0f, ROOM_D, H - 7f, H, vertical = false, color = C.trimDark)
    wallQuad(0f, ROOM_W, H - 7f, H, vertical = true, color = C.trim)
    wallQuad(0f, ROOM_D, H - 7f, H - 5f, vertical = false, color = C.trim)
    wallQuad(0f, ROOM_W, H - 7f, H - 5f, vertical = true, color = C.trimDark)

    // 两个墙角压一道暗，让两面墙分开
    val cx = isoX(0f, 0f)
    val cyTop = isoY(0f, 0f, H)
    val cyBot = isoY(0f, 0f, 0f)
    drawLine(Color.Black.copy(alpha = 0.16f), Offset(cx - 1f, cyTop), Offset(cx - 1f, cyBot), strokeWidth = 3f)
    drawLine(Color.White.copy(alpha = 0.10f), Offset(cx + 2f, cyTop), Offset(cx + 2f, cyBot), strokeWidth = 1f)
}

/** 右墙的窗、左墙的挂画、右墙的小搁板与挂钟 */
private fun DrawScope.drawWallDecor() {
    // ---- 窗 ----
    val i0 = 5.1f
    val i1 = 7.7f
    val h0 = 58f
    val h1 = 116f

    // 窗洞外的一圈墙裙式外框
    wallQuad(i0 - 0.16f, i1 + 0.16f, h0 - 8f, h1 + 8f, vertical = true, color = C.trim, outline = true)
    // 玻璃
    wallQuad(i0, i1, h0, h1, vertical = true, color = Color(0xFFA9CBD9))
    // 上方天空更亮
    wallQuad(i0, i1, h0 + 34f, h1, vertical = true, color = Color(0xFFD6E9EC))
    // 远处的屋顶剪影，窗外不至于纯色
    val r1 = isoX(i0 + 0.5f, 0f)
    val r2 = isoX(i1 - 0.4f, 0f)
    poly(
        floatArrayOf(r1, isoY(i0 + 0.5f, 0f, h0 + 18f)),
        floatArrayOf(r2, isoY(i1 - 0.4f, 0f, h0 + 14f)),
        floatArrayOf(r2, isoY(i1 - 0.4f, 0f, h0)),
        floatArrayOf(r1, isoY(i0 + 0.5f, 0f, h0)),
        color = Color(0xFF9FB6A6)
    )
    // 玻璃反光
    poly(
        floatArrayOf(isoX(i0 + 0.35f, 0f), isoY(i0 + 0.35f, 0f, h1 - 4f)),
        floatArrayOf(isoX(i0 + 0.6f, 0f), isoY(i0 + 0.6f, 0f, h1 - 4f)),
        floatArrayOf(isoX(i0 + 0.6f, 0f), isoY(i0 + 0.6f, 0f, h0 + 10f)),
        floatArrayOf(isoX(i0 + 0.35f, 0f), isoY(i0 + 0.35f, 0f, h0 + 10f)),
        color = Color.White.copy(alpha = 0.22f)
    )
    // 中挺 + 横档
    wallQuad(6.34f, 6.46f, h0, h1, vertical = true, color = C.trim)
    wallQuad(i0, i1, h0 + 28f, h0 + 32f, vertical = true, color = C.trim)
    // 窗台
    wallQuad(i0 - 0.3f, i1 + 0.3f, h0 - 12f, h0 - 6f, vertical = true, color = C.trimDark)
    // 窗帘：挂在两侧，带褶
    listOf(i1 - 0.85f to i1 - 0.02f, i0 + 0.02f to i0 + 0.7f).forEach { (c0, c1) ->
        wallQuad(c0, c1, h0 - 20f, h1 + 12f, vertical = true, color = C.cloth, outline = true)
        wallQuad((c0 + c1) / 2 - 0.06f, (c0 + c1) / 2 + 0.06f, h0 - 20f, h1 + 12f, vertical = true, color = C.clothDark)
        wallQuad(c0 + 0.1f, c0 + 0.16f, h0 - 18f, h1 + 10f, vertical = true, color = C.clothLit.copy(alpha = 0.7f))
    }
    // 窗帘杆
    wallQuad(i0 - 0.2f, i1 + 0.2f, h1 + 14f, h1 + 18f, vertical = true, color = C.trimDark)

    // ---- 左墙三幅挂画 ----
    val arts = listOf(
        Triple(0.75f, 1.35f, Color(0xFFD8C79E)) to Color(0xFFB07C4E),
        Triple(1.85f, 2.45f, Color(0xFF9FB6A6)) to Color(0xFF6B8E7A),
        Triple(2.95f, 3.55f, Color(0xFFC9A0A8)) to Color(0xFF96596A)
    )
    arts.forEachIndexed { idx, (spec, motif) ->
        val (j0, j1, paper) = spec
        val bottom = 66f + idx * 6f
        val top = bottom + 34f
        // 投影
        wallQuad(j0 + 0.1f, j1 + 0.1f, bottom - 5f, top - 5f, vertical = false, color = Color.Black.copy(alpha = 0.12f))
        wallQuad(j0, j1, bottom, top, vertical = false, color = C.trim, outline = true)
        wallQuad(j0 + 0.06f, j1 - 0.06f, bottom + 4f, top - 4f, vertical = false, color = paper)
        // 画里的图形：山、圆、竖条
        val mx = (isoX(0f, (j0 + j1) / 2))
        val my = isoY(0f, (j0 + j1) / 2, (bottom + top) / 2)
        when (idx) {
            0 -> {
                poly(
                    floatArrayOf(mx - 7f, my + 6f), floatArrayOf(mx, my - 7f),
                    floatArrayOf(mx + 7f, my + 6f),
                    color = motif.copy(alpha = 0.85f)
                )
                dot(mx + 5f, my - 7f, 4f, Color(0xFFE8C86A))
            }
            1 -> {
                val p = Path()
                p.addOval(Rect(mx - 7f, my - 7f, mx + 7f, my + 7f))
                drawPath(p, motif.copy(alpha = 0.8f))
            }
            else -> {
                dot(mx - 6f, my - 6f, 4f, motif)
                dot(mx, my - 8f, 4f, motif.copy(alpha = 0.7f))
                dot(mx + 6f, my - 2f, 4f, motif.copy(alpha = 0.5f))
            }
        }
    }

    // ---- 左墙：一块小搁板 + 三个罐子 ----
    val sj0 = 4.1f
    val sj1 = 5.5f
    wallQuad(sj0, sj1, 92f, 98f, vertical = false, color = C.trimDark, outline = true)
    listOf(0.15f, 0.5f, 0.85f).forEachIndexed { k, off ->
        val cj = sj0 + (sj1 - sj0) * off
        val x = isoX(0f, cj)
        val y = isoY(0f, cj, 98f)
        val col = listOf(Color(0xFFB4684B), Color(0xFF7C6A9B), Color(0xFF9FB6A6))[k]
        dot(x - 4f, y - 12f, 8f, col)
        dot(x - 4f, y - 16f, 8f, col.copy(alpha = 0.85f))
        dot(x - 3f, y - 13f, 2f, Color.White.copy(alpha = 0.35f))
    }

    // ---- 右墙：小挂钟 ----
    val cxp = isoX(3.4f, 0f)
    val cyp = isoY(3.4f, 0f, 104f)
    val cp = Path()
    cp.addOval(Rect(cxp - 9f, cyp - 9f, cxp + 9f, cyp + 9f))
    drawPath(cp, C.trimDark)
    val cp2 = Path()
    cp2.addOval(Rect(cxp - 7f, cyp - 7f, cxp + 7f, cyp + 7f))
    drawPath(cp2, PAPER)
    drawLine(INK, Offset(cxp, cyp), Offset(cxp, cyp - 5f), strokeWidth = 1.4f)
    drawLine(INK, Offset(cxp, cyp), Offset(cxp + 4f, cyp + 1f), strokeWidth = 1.2f)
}

/** 地板：沿 j 方向的长条木板，错缝 + 木纹 */
private fun DrawScope.drawFloor() {
    val tones = listOf(C.wood, C.woodLit, C.woodDark, C.wood)
    var i = 0
    while (i < ROOM_W.toInt()) {
        val start = if (i % 2 == 0) 0f else -1.2f
        var j = start
        var seg = 0
        while (j < ROOM_D) {
            val j0 = if (j < 0f) 0f else j
            val j1 = (j + 2.4f).coerceAtMost(ROOM_D)
            if (j1 > j0) {
                isoRect(i.toFloat(), j0, 1f, j1 - j0, 0f, tones[(noise2(i, seg) % 4)])
                // 木纹：两条细线
                var g = 0
                while (g < 2) {
                    val gi = i + 0.28f + g * 0.4f
                    if (noise2(i * 7 + g, seg) % 3 != 0) {
                        val p = Path()
                        p.moveTo(isoX(gi, j0), isoY(gi, j0))
                        p.lineTo(isoX(gi, j1), isoY(gi, j1))
                        drawPath(p, C.woodDeep.copy(alpha = 0.18f), style = Stroke(width = 1f))
                    }
                    g++
                }
                // 板端接缝
                val e = Path()
                e.moveTo(isoX(i.toFloat(), j1), isoY(i.toFloat(), j1))
                e.lineTo(isoX(i + 1f, j1), isoY(i + 1f, j1))
                drawPath(e, C.woodDeep.copy(alpha = 0.55f), style = Stroke(width = 1f))
            }
            j += 2.4f
            seg++
        }
        i++
    }

    // 纵向板缝
    i = 0
    while (i <= ROOM_W.toInt()) {
        val p = Path()
        p.moveTo(isoX(i.toFloat(), 0f), isoY(i.toFloat(), 0f))
        p.lineTo(isoX(i.toFloat(), ROOM_D), isoY(i.toFloat(), ROOM_D))
        drawPath(p, C.woodDeep.copy(alpha = 0.5f), style = Stroke(width = 1f))
        i++
    }

    // 靠墙一圈更暗（环境光遮蔽）
    val shade = Path()
    shade.moveTo(isoX(0f, 0f), isoY(0f, 0f))
    shade.lineTo(isoX(0f, ROOM_D), isoY(0f, ROOM_D))
    shade.lineTo(isoX(ROOM_W, ROOM_D), isoY(ROOM_W, ROOM_D))
    shade.lineTo(isoX(ROOM_W, 0f), isoY(ROOM_W, 0f))
    shade.close()
    drawPath(shade, Color.Black.copy(alpha = 0.06f))
    for (k in 0 until 10) {
        val f = k / 10f
        val p1 = Path()
        p1.moveTo(isoX(0f, ROOM_D * (1 - f)), isoY(0f, ROOM_D * (1 - f)))
        p1.lineTo(isoX(ROOM_W, ROOM_D * (1 - f)), isoY(ROOM_W, ROOM_D * (1 - f)))
        drawPath(p1, Color.Black.copy(alpha = 0.035f * (1 - f)), style = Stroke(width = 7f))
    }

    // 地板外沿的最底边压暗
    val e = Path()
    e.moveTo(isoX(0f, ROOM_D), isoY(0f, ROOM_D))
    e.lineTo(isoX(ROOM_W, ROOM_D), isoY(ROOM_W, ROOM_D))
    e.lineTo(isoX(ROOM_W, 0f), isoY(ROOM_W, 0f))
    drawPath(e, C.woodDeep.copy(alpha = 0.45f), style = Stroke(width = 2f))
}

/** 窗光落在地板上：两层，外层散、内层实 */
private fun DrawScope.drawWindowLight() {
    poly(
        floatArrayOf(isoX(4.4f, 0.1f), isoY(4.4f, 0.1f, 0f)),
        floatArrayOf(isoX(8.4f, 0.1f), isoY(8.4f, 0.1f, 0f)),
        floatArrayOf(isoX(7.6f, 3.6f), isoY(7.6f, 3.6f, 0f)),
        floatArrayOf(isoX(3.6f, 3.6f), isoY(3.6f, 3.6f, 0f)),
        color = C.glow.copy(alpha = 0.09f)
    )
    poly(
        floatArrayOf(isoX(5.0f, 0.25f), isoY(5.0f, 0.25f, 0f)),
        floatArrayOf(isoX(7.9f, 0.25f), isoY(7.9f, 0.25f, 0f)),
        floatArrayOf(isoX(7.3f, 2.7f), isoY(7.3f, 2.7f, 0f)),
        floatArrayOf(isoX(4.6f, 2.7f), isoY(4.6f, 2.7f, 0f)),
        color = C.glow.copy(alpha = 0.07f)
    )
    // 窗棂的影子
    val bar = Path()
    bar.moveTo(isoX(6.36f, 0.3f), isoY(6.36f, 0.3f, 0f))
    bar.lineTo(isoX(6.5f, 0.3f), isoY(6.5f, 0.3f, 0f))
    bar.lineTo(isoX(6.05f, 2.7f), isoY(6.05f, 2.7f, 0f))
    bar.lineTo(isoX(5.9f, 2.7f), isoY(5.9f, 2.7f, 0f))
    bar.close()
    drawPath(bar, Color.Black.copy(alpha = 0.05f))
}

/** 家具：按 (i+j) 深度排序，远的先画 */
private fun DrawScope.drawFurniture() {
    val items = ArrayList<Pair<Float, DrawScope.() -> Unit>>()
    fun add(key: Float, block: DrawScope.() -> Unit) { items.add(key to block) }

    add(0.1f) { drawRug(3.1f, 3.35f, 3.2f, 2.1f) }
    add(0.3f) { drawCushion(4.15f, 4.25f) }
    add(0.5f) { drawCushion(5.2f, 4.55f) }
    add(0.6f) { drawSlippers(2.35f, 5.55f) }

    add(0.6f + 2.5f + 2.9f) { drawBed(0.35f, 2.9f, 2.4f, 3.1f) }
    add(2.95f + 3.1f) { drawNightstand(2.95f, 3.1f) }

    add(0.2f + 1.35f + 0.95f) { drawWardrobe(0.2f, 0.35f, 1.35f, 0.95f) }
    add(0.2f + 2.2f + 0.95f) { drawShelfUnit(0.2f, 2.2f, 0.55f, 0.95f) }

    add(5.55f + 2.35f + 1.15f) { drawDesk(5.55f, 0.55f, 2.35f, 1.15f) }
    add(6.3f + 1.95f + 0.85f) { drawChair(6.3f, 1.95f) }

    add(8.15f + 4.7f + 0.6f) { drawPlant(8.15f, 4.7f) }
    add(1.9f + 6.2f + 0.6f) { drawBookStack(1.9f, 6.2f) }

    items.sortBy { it.first }
    items.forEach { it.second(this) }
}

private fun DrawScope.drawRug(i: Float, j: Float, w: Float, d: Float) {
    // 流苏
    var f = 0f
    while (f < w) {
        dot(isoX(i + f, j) - 1f, isoY(i + f, j) - 1f, 2f, C.rugDark.copy(alpha = 0.75f))
        dot(isoX(i + f, j + d) - 1f, isoY(i + f, j + d) - 1f, 2f, C.rugDark.copy(alpha = 0.75f))
        f += 0.22f
    }
    isoRect(i, j, w, d, 0f, C.rugDark)
    isoRect(i + 0.1f, j + 0.1f, w - 0.2f, d - 0.2f, 0f, C.rug)
    isoRect(i + 0.28f, j + 0.26f, w - 0.56f, d - 0.52f, 0f, C.rugLit)
    isoRect(i + 0.38f, j + 0.34f, w - 0.76f, d - 0.68f, 0f, C.rug)
    // 中间的小花纹
    var a = 0.6f
    while (a < w - 0.5f) {
        var b = 0.6f
        while (b < d - 0.5f) {
            if ((noise2((a * 10).toInt(), (b * 10).toInt()) % 3) == 0) {
                dot(isoX(i + a, j + b) - 1.5f, isoY(i + a, j + b) - 1.5f, 3f, C.rugLit.copy(alpha = 0.7f))
            }
            b += 0.42f
        }
        a += 0.42f
    }
}

private fun DrawScope.drawCushion(i: Float, j: Float) {
    isoShadow(i, j, 0.6f, 0.6f)
    isoBox(i, j, 0.62f, 0.62f, 10f, Color(0xFFD98A6A), Color(0xFFB86B4E), Color(0xFF9C563E))
    isoRect(i + 0.1f, j + 0.1f, 0.42f, 0.42f, 10f, Color(0xFFE8A183))
    // 中间的扣子
    dot(isoX(i + 0.3f, j + 0.3f) - 1f, isoY(i + 0.3f, j + 0.3f, 10f) - 1f, 3f, Color(0xFF8E4B36))
}

private fun DrawScope.drawSlippers(i: Float, j: Float) {
    listOf(0f to 0f, 0.55f to 0.18f).forEach { (di, dj) ->
        isoRect(i + di, j + dj, 0.36f, 0.28f, 0f, Color(0xFF9C7BA8))
        isoRect(i + di + 0.02f, j + dj + 0.02f, 0.32f, 0.24f, 0f, Color(0xFFB395BE))
        dot(isoX(i + di + 0.1f, j + dj + 0.08f), isoY(i + di + 0.1f, j + dj + 0.08f) - 1f, 3f, Color(0xFFE8DCEF))
    }
}

private fun DrawScope.drawBed(i: Float, j: Float, w: Float, d: Float) {
    isoShadow(i, j, w, d)
    // 四条腿
    listOf(0f to 0f, w - 0.16f to 0f, 0f to d - 0.16f, w - 0.16f to d - 0.16f).forEach { (di, dj) ->
        isoBoxZ(i + di, j + dj, 0.16f, 0.16f, 0f, 15f, C.woodDark, C.woodDeep, C.woodDeep)
    }
    // 床架
    isoBoxZ(i, j, w, d, 15f, 21f, C.wood, C.woodDark, C.woodDeep)
    // 床垫
    isoBoxZ(i + 0.05f, j + 0.05f, w - 0.1f, d - 0.1f, 21f, 28f, C.linen, C.linenShade, C.linenShade)
    // 被子：从床中盖到床尾
    val duvetJ = j + d * 0.34f
    val duvetD = d - (duvetJ - j) - 0.08f
    isoBoxZ(i + 0.07f, duvetJ, w - 0.14f, duvetD, 28f, 32f, C.clothLit, C.cloth, C.clothDark)
    // 被子翻边
    isoBoxZ(i + 0.07f, duvetJ, w - 0.14f, 0.16f, 32f, 34f, C.clothLit, C.cloth, C.clothDark)
    // 被子上的小格
    var a = 0.32f
    while (a < w - 0.2f) {
        var b = duvetJ + 0.3f
        while (b < j + d - 0.2f) {
            dot(isoX(i + a, j + b) - 1f, isoY(i + a, j + b, 32f) - 1f, 2f, C.clothLit.copy(alpha = 0.5f))
            b += 0.42f
        }
        a += 0.42f
    }
    // 两只枕头
    listOf(0.15f, w * 0.54f).forEach { off ->
        isoBoxZ(i + off, j + 0.12f, w * 0.32f, 0.48f, 28f, 35f, C.linen, C.linenShade, C.linenShade)
        isoBoxZ(i + off + 0.03f, j + 0.15f, w * 0.32f - 0.06f, 0.42f, 35f, 37f, Color(0xFFFFFDF6), C.linen, C.linenShade)
    }
    // 床头板
    isoBoxZ(i + 0.08f, j - 0.1f, w - 0.16f, 0.16f, 15f, 40f, C.woodLit, C.wood, C.woodDark)
    isoRect(i + 0.16f, j - 0.08f, w - 0.32f, 0.12f, 40f, C.woodLit.copy(alpha = 0.7f))
}

private fun DrawScope.drawNightstand(i: Float, j: Float) {
    isoShadow(i, j, 0.75f, 0.75f)
    isoBoxZ(i, j, 0.75f, 0.75f, 0f, 30f, C.woodLit, C.wood, C.woodDark)
    // 抽屉面
    poly(
        floatArrayOf(isoX(i + 0.1f, j + 0.75f), isoY(i + 0.1f, j + 0.75f, 8f)),
        floatArrayOf(isoX(i + 0.65f, j + 0.75f), isoY(i + 0.65f, j + 0.75f, 8f)),
        floatArrayOf(isoX(i + 0.65f, j + 0.75f), isoY(i + 0.65f, j + 0.75f, 24f)),
        floatArrayOf(isoX(i + 0.1f, j + 0.75f), isoY(i + 0.1f, j + 0.75f, 24f)),
        color = C.woodDeep.copy(alpha = 0.4f)
    )
    dot(isoX(i + 0.38f, j + 0.75f) - 2f, isoY(i + 0.38f, j + 0.75f, 16f), 4f, BRASS)
    // 台灯：底座 30→34，灯杆 34→52，灯罩 52→64
    isoBoxZ(i + 0.2f, j + 0.2f, 0.34f, 0.34f, 30f, 34f, C.metalLit, C.metal, C.metal)
    isoBoxZ(i + 0.34f, j + 0.34f, 0.07f, 0.07f, 34f, 52f, C.metalLit, C.metal, C.metal)
    isoBoxZ(i + 0.06f, j + 0.06f, 0.62f, 0.62f, 52f, 64f, C.glow, Color(0xFFE8D08A), C.woodLit)
    val p = Path()
    p.addOval(
        Rect(
            isoX(i + 0.37f, j + 0.37f) - 34f, isoY(i + 0.37f, j + 0.37f, 30f) - 10f,
            isoX(i + 0.37f, j + 0.37f) + 34f, isoY(i + 0.37f, j + 0.37f, 30f) + 52f
        )
    )
    drawPath(p, C.glow.copy(alpha = 0.10f))
}

private fun DrawScope.drawWardrobe(i: Float, j: Float, w: Float, d: Float) {
    isoShadow(i, j, w, d)
    isoBoxZ(i, j, w, d, 0f, 74f, C.wood, C.woodDark, C.woodDeep)
    // 顶部线脚
    isoBoxZ(i - 0.06f, j - 0.06f, w + 0.12f, d + 0.12f, 74f, 80f, C.woodLit, C.wood, C.woodDark)
    // 两扇门
    val face = j + d
    listOf(0.06f to w / 2 - 0.04f, w / 2 + 0.02f to w - 0.06f).forEach { (a0, a1) ->
        poly(
            floatArrayOf(isoX(i + a0, face), isoY(i + a0, face, 5f)),
            floatArrayOf(isoX(i + a1, face), isoY(i + a1, face, 5f)),
            floatArrayOf(isoX(i + a1, face), isoY(i + a1, face, 70f)),
            floatArrayOf(isoX(i + a0, face), isoY(i + a0, face, 70f)),
            color = Color.Transparent, outline = true
        )
    }
    dot(isoX(i + w / 2 - 0.16f, face) - 1f, isoY(i + w / 2 - 0.16f, face, 38f), 3f, BRASS)
    dot(isoX(i + w / 2 + 0.13f, face) - 1f, isoY(i + w / 2 + 0.13f, face, 38f), 3f, BRASS)
    // 侧面高光
    poly(
        floatArrayOf(isoX(i + w, j + 0.1f), isoY(i + w, j + 0.1f, 8f)),
        floatArrayOf(isoX(i + w, j + 0.1f), isoY(i + w, j + 0.1f, 70f)),
        floatArrayOf(isoX(i + w, j + 0.18f), isoY(i + w, j + 0.18f, 70f)),
        floatArrayOf(isoX(i + w, j + 0.18f), isoY(i + w, j + 0.18f, 8f)),
        color = Color.White.copy(alpha = 0.08f)
    )
    // 柜顶一只小箱子
    isoBoxZ(i + 0.3f, j + 0.3f, 0.5f, 0.4f, 80f, 88f, Color(0xFF9C7BA8), Color(0xFF7C5A87), Color(0xFF654771))
    isoRect(i + 0.36f, j + 0.36f, 0.38f, 0.06f, 88f, Color(0xFFB395BE))
}

/** 靠左墙的小书架：三层，塞满书 */
private fun DrawScope.drawShelfUnit(i: Float, j: Float, w: Float, d: Float) {
    isoShadow(i, j, w, d)
    isoBoxZ(i, j, w, d, 0f, 62f, C.woodDark, C.woodDeep, Color(0xFF4E3320))
    val face = j + d
    val bookCols = listOf(
        Color(0xFFB9576B), Color(0xFF6B8E7A), Color(0xFFC9A227),
        Color(0xFF7C6A9B), Color(0xFFB07C4E), Color(0xFF4B6A8E)
    )
    listOf(10f, 30f, 50f).forEachIndexed { row, h ->
        var a = 0.05f
        var k = 0
        while (a < w - 0.1f) {
            val bw = 0.06f + (noise2(row, k) % 3) * 0.02f
            val bh = 9f + (noise2(k, row) % 4) * 1.2f
            poly(
                floatArrayOf(isoX(i + a, face), isoY(i + a, face, h)),
                floatArrayOf(isoX(i + a + bw, face), isoY(i + a + bw, face, h)),
                floatArrayOf(isoX(i + a + bw, face), isoY(i + a + bw, face, h + bh)),
                floatArrayOf(isoX(i + a, face), isoY(i + a, face, h + bh)),
                color = bookCols[(row * 3 + k) % bookCols.size]
            )
            a += bw + 0.03f
            k++
        }
        // 隔板
        poly(
            floatArrayOf(isoX(i, face), isoY(i, face, h - 2f)),
            floatArrayOf(isoX(i + w, face), isoY(i + w, face, h - 2f)),
            floatArrayOf(isoX(i + w, face), isoY(i + w, face, h)),
            floatArrayOf(isoX(i, face), isoY(i, face, h)),
            color = C.woodDeep
        )
    }
    // 书架侧面的竖隔板，让它像个架子
    poly(
        floatArrayOf(isoX(i + w, j + 0.02f), isoY(i + w, j + 0.02f, 0f)),
        floatArrayOf(isoX(i + w, j + 0.02f), isoY(i + w, j + 0.02f, 62f)),
        floatArrayOf(isoX(i + w, j + 0.1f), isoY(i + w, j + 0.1f, 62f)),
        floatArrayOf(isoX(i + w, j + 0.1f), isoY(i + w, j + 0.1f, 0f)),
        color = Color.White.copy(alpha = 0.06f)
    )
}

private fun DrawScope.drawDesk(i: Float, j: Float, w: Float, d: Float) {
    isoShadow(i, j, w, d)
    listOf(0f to 0f, w - 0.14f to 0f, 0f to d - 0.14f, w - 0.14f to d - 0.14f).forEach { (di, dj) ->
        isoBoxZ(i + di, j + dj, 0.14f, 0.14f, 0f, 28f, C.woodDark, C.woodDeep, C.woodDeep)
    }
    // 台面 28→32
    isoBoxZ(i, j, w, d, 28f, 32f, C.woodLit, C.wood, C.woodDark)
    // 抽屉（正面）
    poly(
        floatArrayOf(isoX(i + 0.12f, j + d), isoY(i + 0.12f, j + d, 14f)),
        floatArrayOf(isoX(i + w - 0.12f, j + d), isoY(i + w - 0.12f, j + d, 14f)),
        floatArrayOf(isoX(i + w - 0.12f, j + d), isoY(i + w - 0.12f, j + d, 27f)),
        floatArrayOf(isoX(i + 0.12f, j + d), isoY(i + 0.12f, j + d, 27f)),
        color = C.woodDeep.copy(alpha = 0.35f)
    )
    dot(isoX(i + w / 2, j + d) - 3f, isoY(i + w / 2, j + d, 20f), 6f, BRASS)
    // 桌上：三摞书（都在 32 之上）
    isoBoxZ(i + 0.18f, j + 0.2f, 0.6f, 0.44f, 32f, 35f, Color(0xFFB9576B), Color(0xFF8E3E50), Color(0xFF7A3444))
    isoBoxZ(i + 0.2f, j + 0.22f, 0.56f, 0.4f, 35f, 38f, Color(0xFF6B8E7A), Color(0xFF52705F), Color(0xFF445C4E))
    isoBoxZ(i + 0.22f, j + 0.24f, 0.5f, 0.36f, 38f, 41f, PAPER, C.linenShade, C.linenShade)
    // 杯子
    isoBoxZ(i + 1.15f, j + 0.3f, 0.22f, 0.22f, 32f, 37f, Color(0xFF9FB6A6), Color(0xFF7E9A8B), Color(0xFF6B8577))
    // 台灯：底座 32→35，杆 35→52，罩 52→62
    isoBoxZ(i + 1.78f, j + 0.42f, 0.26f, 0.26f, 32f, 35f, C.metalLit, C.metal, C.metal)
    isoBoxZ(i + 1.88f, j + 0.52f, 0.06f, 0.06f, 35f, 52f, C.metalLit, C.metal, C.metal)
    isoBoxZ(i + 1.66f, j + 0.3f, 0.5f, 0.5f, 52f, 62f, C.glow, Color(0xFFE8D08A), C.woodLit)
}

private fun DrawScope.drawChair(i: Float, j: Float) {
    val s = 0.95f
    isoShadow(i, j, s, s)
    listOf(0.06f to 0.06f, s - 0.2f to 0.06f, 0.06f to s - 0.2f, s - 0.2f to s - 0.2f).forEach { (di, dj) ->
        isoBoxZ(i + di, j + dj, 0.14f, 0.14f, 0f, 16f, C.woodDark, C.woodDeep, C.woodDeep)
    }
    // 坐垫 16→22
    isoBoxZ(i, j, s, s, 16f, 22f, C.clothLit, C.cloth, C.clothDark)
    // 靠背
    isoBoxZ(i + 0.02f, j + s - 0.16f, s - 0.04f, 0.14f, 22f, 44f, C.woodLit, C.wood, C.woodDark)
    isoBoxZ(i + 0.12f, j + s - 0.24f, s - 0.24f, 0.1f, 26f, 40f, C.clothLit, C.cloth, C.clothDark)
}

private fun DrawScope.drawPlant(i: Float, j: Float) {
    isoShadow(i, j, 0.55f, 0.55f)
    isoBoxZ(i, j, 0.55f, 0.55f, 0f, 22f, C.pot, C.potDark, Color(0xFF73402D))
    isoRect(i + 0.06f, j + 0.06f, 0.43f, 0.43f, 22f, Color(0xFF4C5B3A))
    val cx = i + 0.275f
    val cj = j + 0.275f
    // 三层叶片，越上越小
    isoRect(cx - 0.44f, cj - 0.44f, 0.88f, 0.88f, 28f, C.leafDark)
    isoRect(cx - 0.36f, cj - 0.36f, 0.72f, 0.72f, 36f, C.leaf)
    isoRect(cx - 0.24f, cj - 0.24f, 0.48f, 0.48f, 44f, C.leafLit)
    dot(isoX(cx, cj) - 3f, isoY(cx, cj, 50f), 6f, C.leafLit)
    // 两片伸出来的叶
    isoRect(cx - 0.55f, cj - 0.1f, 0.3f, 0.22f, 34f, C.leaf)
    isoRect(cx + 0.24f, cj + 0.06f, 0.28f, 0.2f, 38f, C.leafLit)
}

private fun DrawScope.drawBookStack(i: Float, j: Float) {
    isoShadow(i, j, 0.7f, 0.55f)
    isoBoxZ(i, j, 0.7f, 0.5f, 0f, 8f, Color(0xFF6B8E7A), Color(0xFF52705F), Color(0xFF445C4E))
    isoBoxZ(i + 0.04f, j + 0.03f, 0.64f, 0.46f, 8f, 14f, Color(0xFFB9576B), Color(0xFF8E3E50), Color(0xFF7A3444))
    isoBoxZ(i + 0.08f, j + 0.05f, 0.56f, 0.42f, 14f, 19f, PAPER, C.linenShade, C.linenShade)
    isoBoxZ(i + 0.12f, j + 0.07f, 0.48f, 0.38f, 19f, 24f, Color(0xFF7C6A9B), Color(0xFF655583), Color(0xFF574776))
}

/** 四周压暗，压出"悬浮盒子"的焦点 */
private fun DrawScope.drawVignette() {
    val steps = 26
    var k = 0
    while (k < steps) {
        val a = 0.05f * (1f - k / steps.toFloat())
        drawRect(
            Color.Black.copy(alpha = a * 0.6f),
            Offset(k * 2f, k * 2f),
            Size(RW - k * 4f, RH - k * 4f),
            style = Stroke(width = 2f)
        )
        k++
    }
}
