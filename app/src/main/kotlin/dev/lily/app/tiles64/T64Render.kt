package dev.lily.app.tiles64

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import dev.lily.app.town.Facing
import dev.lily.app.town.LpcSheet
import dev.lily.app.towniso.NavGrid

/**
 * 64px/米 小镇的绘制层：纯 Canvas 代码，不依赖 Compose。
 *
 * 这样同一份画面既能给 App 用（Compose 的 nativeCanvas），
 * 也能在 JVM 里直接渲成 1080×2400 的 PNG 看效果，不用开模拟器。
 */

internal const val ACTOR64 = 128f

/** 画面放大倍数：1 = 一屏正好看到 11.25 米宽，越大越"贴脸" */
internal const val ZOOM = 1.5f

/** 一屏看到多少世界像素宽（64px/米 × 11.25 米 = 720） */
internal const val VIEW_W = 1080f / ZOOM

/** 沿街临街面用贴图楼还是手绘房：默认手绘（贴图楼那批是带底座的陈列件，比例偏玩具） */
internal var useArtRow = false

/** 沿街那排贴图楼：红墙 / 木色 / 拱窗 / 绿檐，颜色错开，别一眼看成复制粘贴 */
private val ART_ROW = listOf("b_001", "b_014", "b_021", "b_035")

internal class Prop(val depth: Float, val spr: Sprite)

/** 静态场景：烘焙一次，之后每帧只贴图 */
internal class T64World {
    val ground: Sprite = bakeGround()
    val props: List<Prop> = buildProps().sortedBy { it.depth }
    val nav: NavGrid = buildNav64()
}

/** 把整帧画到一块 1080×2400 的画布上；w0/h0 是实际画布尺寸，z 是世界→屏幕倍率 */
internal fun drawTownFrame(
    c: Canvas,
    w0: Float,
    h0: Float,
    world: T64World,
    camI: Float,
    camJ: Float,
    z: Float,
    tick: Int,
    pi: Float,
    pj: Float,
    moving: Boolean,
    facing: Facing,
    gi: Float,
    gj: Float,
    playerIdle: LpcSheet,
    playerWalk: LpcSheet,
    girlIdle: LpcSheet,
    girlWalk: LpcSheet,
    paint: Paint,
    rect: Rect,
    pen: P64,
) {
    val tx = w0 / 2f - sx(camI, camJ) * z
    val ty = h0 * 0.55f - sy(camI, camJ) * z
    c.save()
    c.drawColor(0xFF8FBF5E.toInt())
    c.translate(tx, ty)
    c.scale(z, z)

    // 地面：一整片草 + 街区（超出屏幕的部分由 Skia 自己裁）
    val gx = world.ground.x * z + tx
    val gy = world.ground.y * z + ty
    if (gx < w0 && gy < h0 &&
        gx + world.ground.bmp.width * z > 0 && gy + world.ground.bmp.height * z > 0
    ) {
        c.drawBitmap(world.ground.bmp, world.ground.x, world.ground.y, paint)
    }

    // 角色按 i+j 参与排序：比角色远的先画，比角色近的后画
    val aDepth = gi + gj + 0.5f
    val bDepth = pi + pj + 0.5f

    var idx = 0
    fun flushUntil(depth: Float) {
        while (idx < world.props.size && world.props[idx].depth < depth) {
            val p = world.props[idx]
            val px = p.spr.x * z + tx
            val py = p.spr.y * z + ty
            if (px < w0 && py < h0 &&
                px + p.spr.bmp.width * z > 0 && py + p.spr.bmp.height * z > 0
            ) {
                c.drawBitmap(p.spr.bmp, p.spr.x, p.spr.y, paint)
            }
            idx++
        }
    }

    if (aDepth <= bDepth) {
        flushUntil(aDepth)
        actor64(c, paint, rect, pen, girlIdle, girlWalk, gi, gj, tick, false, Facing.DOWN)
        flushUntil(bDepth)
        actor64(c, paint, rect, pen, playerIdle, playerWalk, pi, pj, tick, moving, facing)
    } else {
        flushUntil(bDepth)
        actor64(c, paint, rect, pen, playerIdle, playerWalk, pi, pj, tick, moving, facing)
        flushUntil(aDepth)
        actor64(c, paint, rect, pen, girlIdle, girlWalk, gi, gj, tick, false, Facing.DOWN)
    }
    flushUntil(Float.MAX_VALUE)
    c.restore()
}

internal fun faceOfT(dx: Float, dy: Float): Facing = when {
    dy < -0.3f -> Facing.UP
    dy > 0.3f -> Facing.DOWN
    dx < 0f -> Facing.LEFT
    else -> Facing.RIGHT
}

private fun actor64(
    c: Canvas, paint: Paint, rect: Rect, pen: P64,
    idle: LpcSheet, walk: LpcSheet,
    i: Float, j: Float, tick: Int, moving: Boolean, facing: Facing
) {
    val x = sx(i, j)
    val y = sy(i, j)
    // 落地影
    pen.bind(c)
    pen.quad(0x33000000, pt(i - 0.32f, j), pt(i, j + 0.32f), pt(i + 0.32f, j), pt(i, j - 0.32f))

    val sheet = if (moving) walk else idle
    val col = if (moving) (tick / 5) % sheet.cols else (tick / 30) % sheet.cols
    val row = when (facing) {
        Facing.UP -> 0
        Facing.LEFT -> 1
        Facing.DOWN -> 2
        Facing.RIGHT -> 3
    }
    rect.set(col * 64, row * 64, col * 64 + 64, row * 64 + 64)
    val top = (y - ACTOR64 * 0.94f).toInt()
    c.drawBitmap(
        sheet.image.asAndroidBitmap(),
        rect,
        Rect((x - ACTOR64 / 2f).toInt(), top, (x + ACTOR64 / 2f).toInt(), top + ACTOR64.toInt()),
        paint
    )
}

/** 整条街 + 广场 + 四周林带，全部烘成小图，按深度排好 */
internal fun buildProps(): List<Prop> {
    val list = ArrayList<Prop>()
    fun add(depth: Float, i: Float, j: Float, w: Float, d: Float, h: Float, draw: (P64) -> Unit) {
        list += Prop(depth, bake(i, j, w, d, h, draw))
    }

    /** 贴图物件：不烘焙，直接把图放到锚点上 —— 图的底顶点就是这个点的地面 */
    fun addArt(name: String, si: Float, sj: Float) {
        val bmp = IsoArt.bmp(name) ?: return
        val x = kotlin.math.round(sx(si, sj) - bmp.width / 2f)
        val y = kotlin.math.round(sy(si, sj) - bmp.height)
        list += Prop(si + sj, Sprite(bmp, x, y))
    }

    if (useArtRow) {
        // 沿街一排：iso2x 贴图楼。底座 4 米见方，南角压在地皮南角上，四栋连成一条临街面
        for ((n, name) in ART_ROW.withIndex()) addArt(name, 4f * (n + 1), 4f)
    } else {
        add(0.3f + 3.9f, 0.3f, 0.6f, 3.5f, 3.4f, 4.3f) { house(it, 0.3f, 0.6f, 3.5f, 3.4f, 2.8f, shop = true) }
        add(4.7f + 4.1f, 4.7f, 0.9f, 3.4f, 3.2f, 4.0f) { house(it, 4.7f, 0.9f, 3.4f, 3.2f, 2.5f) }
        add(9.1f + 4.0f, 9.1f, 0.6f, 3.5f, 3.4f, 4.6f) { house(it, 9.1f, 0.6f, 3.5f, 3.4f, 3.0f, teal = true) }
        add(13.4f + 4.1f, 13.4f, 0.9f, 3.2f, 3.2f, 4.2f) { house(it, 13.4f, 0.9f, 3.2f, 3.2f, 2.6f, shop = true) }
    }

    // 路灯
    for (x in listOf(1.4f, 5.6f, 9.9f, 14.2f)) add(x + 5.2f, x - 0.3f, 4.9f, 0.6f, 0.6f, 3.4f) { lamp(it, x, 5.2f) }
    for (x in listOf(4.2f, 11.8f)) add(x + 16.4f, x - 0.3f, 16.1f, 0.6f, 0.6f, 3.4f) { lamp(it, x, 16.4f) }

    // 公园
    add(0.9f + 13.6f, 0.0f, 12.0f, 2.4f, 2.4f, 2.9f) { tree(it, 0.9f, 13.6f, 1f, 1) }
    add(15.2f + 13.2f, 14.1f, 11.6f, 2.4f, 2.4f, 2.9f) { tree(it, 15.2f, 13.2f, 0.95f, 2) }
    // 人行道沿街的花箱，街面才不空
    add(3.2f + 11.0f, 2.9f, 10.6f, 1.4f, 0.8f, 0.6f) { flowerbed(it, 3.2f, 10.9f, 1.2f, 0.6f) }
    add(8.0f + 10.9f, 7.8f, 10.5f, 1.4f, 0.8f, 0.6f) { flowerbed(it, 8.1f, 10.8f, 1.2f, 0.6f) }
    add(12.2f + 11.0f, 12.0f, 10.6f, 1.4f, 0.8f, 0.6f) { flowerbed(it, 12.3f, 10.9f, 1.2f, 0.6f) }
    add(11.4f + 12.4f, 10.9f, 12.3f, 1.2f, 0.6f, 1.2f) { bench(it, 11.0f, 12.4f) }
    add(2.6f + 13.6f, 2.5f, 12.7f, 2.6f, 1.0f, 0.6f) { flowerbed(it, 2.6f, 12.8f, 2.4f, 0.8f) }
    add(9.4f + 13.6f, 9.3f, 12.7f, 1.8f, 1.0f, 0.6f) { flowerbed(it, 9.4f, 12.8f, 1.6f, 0.8f) }

    // 广场
    add(8f + 18f, 6.2f, 16.2f, 3.6f, 3.6f, 1.9f) { fountain(it, 8f, 18f) }
    add(5.4f + 17.0f, 4.9f, 16.9f, 1.2f, 0.6f, 1.2f) { bench(it, 5.0f, 17.0f) }
    add(10.6f + 17.0f, 10.3f, 16.9f, 1.2f, 0.6f, 1.2f) { bench(it, 10.4f, 17.0f) }
    add(4.6f + 20.4f, 4.5f, 19.5f, 2.2f, 1.0f, 0.6f) { flowerbed(it, 4.6f, 19.6f, 2.0f, 0.8f) }
    add(11.4f + 20.4f, 11.3f, 19.5f, 2.2f, 1.0f, 0.6f) { flowerbed(it, 11.4f, 19.6f, 2.0f, 0.8f) }
    // 广场四角各一棵，把广场围起来但不挡喷泉
    for ((x, j) in listOf(1.2f to 15.6f, 14.8f to 15.6f, 1.6f to 21.6f, 14.4f to 21.6f)) {
        add(x + j, x - 1.3f, j - 1.3f, 2.6f, 2.6f, 2.7f) { tree(it, x, j, 0.95f) }
    }

    // 四周林带：把整屏填满，不参与寻路
    val ring = ArrayList<Prop>()
    fun ringTree(i: Float, j: Float, s: Float, v: Int) {
        ring += Prop(i + j, bake(i - 1.5f, j - 1.5f, 3f, 3f, 2.9f * s) { tree(it, i, j, s, v) })
    }
    var vi = 0
    fun ring(i: Float, j: Float, sc: Float) {
        ringTree(i, j, sc, vi)
        vi++
    }
    // 后排：房子背后一道树墙，间距拉开，前低后高
    for (x in listOf(-4.0f, 2.2f, 8.4f, 14.6f, 20.0f)) ring(x, -4.6f, 1.15f)
    for (x in listOf(-1.4f, 4.8f, 11.0f, 17.2f)) ring(x, -9.0f, 1.05f)
    // 前排：广场外侧
    for (x in listOf(-2.6f, 3.4f, 9.6f, 15.6f, 20.4f)) ring(x, 26.2f, 1.15f)
    for (x in listOf(0.6f, 6.8f, 13.0f, 19.2f)) ring(x, 30.4f, 1f)
    // 两翼
    for (j in listOf(2.0f, 7.6f, 13.4f, 18.6f, 23.4f)) {
        ring(-4.2f, j, 1.05f)
        ring(18.2f, j, 1.05f)
    }

    list += ring
    return list
}

/** 可走图：房子、树、长椅、花坛、喷泉、路灯都占格 */
internal fun buildNav64(): NavGrid {
    val nav = NavGrid(16, 22)
    if (useArtRow) {
        // 贴图楼占住整条 j<4 的背街带
        nav.block(0f, 0f, 16f, 4f)
    } else {
        nav.block(0.3f, 0.6f, 3.5f, 3.4f)
        nav.block(4.7f, 0.9f, 3.4f, 3.2f)
        nav.block(9.1f, 0.6f, 3.5f, 3.4f)
        nav.block(13.4f, 0.9f, 3.2f, 3.2f)
    }
    for (x in listOf(1.4f, 5.6f, 9.9f, 14.2f)) nav.block(x - 0.25f, 4.95f, 0.5f, 0.5f)
    nav.block(0.2f, 12.9f, 1.4f, 1.4f)
    nav.block(14.5f, 12.5f, 1.4f, 1.4f)
    nav.block(2.9f, 10.6f, 1.4f, 0.8f)
    nav.block(7.8f, 10.5f, 1.4f, 0.8f)
    nav.block(12.0f, 10.6f, 1.4f, 0.8f)
    nav.block(11.0f, 12.4f, 1.0f, 0.4f)
    nav.block(2.6f, 12.8f, 2.4f, 0.8f)
    nav.block(9.4f, 12.8f, 1.6f, 0.8f)
    nav.block(6.3f, 16.3f, 3.4f, 3.4f)
    nav.block(1.5f, 16.7f, 1.0f, 1.0f)
    nav.block(13.5f, 16.7f, 1.0f, 1.0f)
    nav.block(1.7f, 20.1f, 1.0f, 1.0f)
    nav.block(13.3f, 20.1f, 1.0f, 1.0f)
    nav.block(5.0f, 17.0f, 1.0f, 0.4f)
    nav.block(10.4f, 17.0f, 1.0f, 0.4f)
    return nav
}