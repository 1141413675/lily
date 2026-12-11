package dev.lily.app.towniso

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lily.app.town.Facing
import dev.lily.app.town.LpcSheet
import kotlin.math.hypot

/**
 * 能推门进去的三间屋子。
 *
 * doorI/doorJ 是门在镇上的位置（跟 IsoTownScene 里 door() 画的是同一处），
 * standI/standJ 是门外站人的位置——门脸那排是封死的，人只能站在人行道上。
 */
internal enum class PlaceKind { BAKERY, GROCERY, HOME }

internal data class Place(
    val name: String,
    val kind: PlaceKind,
    val doorI: Float,
    val doorJ: Float,
    val standI: Float,
    val standJ: Float,
    val note: String,
    val herLine: String,
)

internal val PLACES = listOf(
    Place(
        name = "面包店", kind = PlaceKind.BAKERY,
        doorI = 5.0f, doorJ = 6.0f, standI = 5.0f, standJ = 6.9f,
        note = "炉子还热着，柜台上一层薄薄的粉。",
        herLine = "给你留了一个刚出炉的。"
    ),
    Place(
        name = "杂货铺", kind = PlaceKind.GROCERY,
        doorI = 20.25f, doorJ = 6.0f, standI = 20.25f, standJ = 6.9f,
        note = "货架从地板堆到房梁，找东西得问老板。",
        herLine = "这排架子上的东西我上次都看过一遍。"
    ),
    Place(
        name = "家", kind = PlaceKind.HOME,
        doorI = 3.5f, doorJ = 20.0f, standI = 3.5f, standJ = 20.9f,
        note = "屋子里比外面暖，窗外是广场的树。",
        herLine = "回来了就把外套挂门口。"
    ),
)

// 房间尺寸：8×6 米，墙高 2.8 米。三间屋共用一个壳，家具按 kind 换。
private const val RI = 8f
private const val RJ = 6f
private const val WH = 2.8f
private const val ZOOM = 1.9f

private val BLANKET = 0xFFB4665C.toInt()
private val RUG = 0xFFC98F6E.toInt()
private val BREAD = 0xFFE0B472.toInt()
private val CREAM = 0xFFF6EEDA.toInt()
private val WARM = 0x26FFC46B

/** 门框在墙上的开口，玩家从这里进出 */
private const val DOOR_I0 = 3.2f
private const val DOOR_I1 = 4.8f

/** 一面竖墙：把地面两点的连线往上拔 */
private fun wallQuad(
    pen: Pen, i0: Float, j0: Float, i1: Float, j1: Float,
    z0: Float, z1: Float, color: Int
) {
    pen.poly(
        color, floatArrayOf(
            sx(i0, j0), sy(i0, j0, z0),
            sx(i1, j1), sy(i1, j1, z0),
            sx(i1, j1), sy(i1, j1, z1),
            sx(i0, j0), sy(i0, j0, z1)
        )
    )
}

/** 墙顶那道亮边，给房间一个厚度 */
private fun wallCap(pen: Pen, i0: Float, j0: Float, i1: Float, j1: Float, z: Float, color: Int) {
    wallQuad(pen, i0, j0, i1, j1, z, z + 0.07f, color)
}

internal fun drawInterior(
    pen: Pen,
    place: Place,
    hour: Int,
    actors: List<Actor> = emptyList()
) {
    // 房间外面什么都不该有，压成墨色，视线自然收进屋里
    pen.clear(K.INK)

    // 地板：一条条木板，缝用深一号的棕
    pen.tile(0f, 0f, RI, RJ, 0xFFC99263.toInt(), 0f)
    var jj = 0f
    while (jj < RJ) {
        pen.tile(0f, jj, RI, 0.05f, 0xFFAD7A4E.toInt(), 0.001f)
        jj += 0.55f
    }

    // 右墙（沿 i，j≈0.4 平面）：门洞两边各一片，靠墙那道踢脚一起带上
    wallQuad(pen, 0.4f, 0.4f, DOOR_I0, 0.4f, 0f, WH, K.WALL_J)
    wallQuad(pen, DOOR_I1, 0.4f, RI, 0.4f, 0f, WH, K.WALL_J)
    // 左墙（沿 j，i≈0.4 平面）
    wallQuad(pen, 0.4f, 0.4f, 0.4f, RJ, 0f, WH, K.WALL_I)

    // 墙顶亮边：左墙在后，先画它的顶，右墙的顶压在上面
    wallCap(pen, 0.4f, 0.4f, 0.4f, RJ, WH, K.WALL)
    wallCap(pen, 0.4f, 0.4f, DOOR_I0, 0.4f, WH, K.WALL)
    wallCap(pen, DOOR_I1, 0.4f, RI, 0.4f, WH, K.WALL)

    // 踢脚：墙根一条深色，房间才落地
    wallQuad(pen, 0.4f, 0.4f, DOOR_I0, 0.4f, 0f, 0.12f, 0xFF8F6544.toInt())
    wallQuad(pen, DOOR_I1, 0.4f, RI, 0.4f, 0f, 0.12f, 0xFF8F6544.toInt())
    wallQuad(pen, 0.4f, 0.4f, 0.4f, RJ, 0f, 0.12f, 0xFF8F6544.toInt())

    // 门：门框 + 关着的木门 + 门上小窗，看起来就是个能推的出口
    wallQuad(pen, DOOR_I0 - 0.1f, 0.4f, DOOR_I1 + 0.1f, 0.4f, 0f, 2.2f, K.FRAME)
    wallQuad(pen, DOOR_I0, 0.4f, DOOR_I1, 0.4f, 0f, 2.1f, K.WOOD)
    wallQuad(pen, DOOR_I0 + 0.18f, 0.4f, DOOR_I1 - 0.18f, 0.4f, 0.85f, 1.85f, K.WOOD_D)
    wallQuad(pen, DOOR_I0 + 0.28f, 0.4f, DOOR_I1 - 0.28f, 0.4f, 0.95f, 1.75f, 0xFFBFD3D8.toInt())
    pen.rect(K.GLOW, sx(DOOR_I1 - 0.34f, 0.4f), sy(DOOR_I1 - 0.34f, 0.4f, 0.6f), 3f, 2f)
    pen.tile(DOOR_I0 + 0.05f, 0.4f, 1.7f, 0.9f, 0xFFBFA98C.toInt(), 0.003f)

    when (place.kind) {
        PlaceKind.BAKERY -> bakery(pen)
        PlaceKind.GROCERY -> grocery(pen)
        PlaceKind.HOME -> home(pen)
    }

    // 人最后画，房间小、家具都不高，站着不会被挡
    actors.forEach { a -> a.draw(pen.c, false) }

    // 白天一道斜阳从门缝铺到屋里，晚上只有柜台上那盏
    if (hour in 7..17) {
        pen.poly(
            WARM, floatArrayOf(
                sx(DOOR_I0, 0.6f), sy(DOOR_I0, 0.6f, 0f),
                sx(DOOR_I1, 0.6f), sy(DOOR_I1, 0.6f, 0f),
                sx(DOOR_I1 + 2.2f, 3.2f), sy(DOOR_I1 + 2.2f, 3.2f, 0f),
                sx(DOOR_I0 + 2.2f, 3.2f), sy(DOOR_I0 + 2.2f, 3.2f, 0f)
            )
        )
    }
}

private fun bakery(pen: Pen) {
    // 窗开在右墙里侧，货架挂在左墙
    pane(pen, 1.2f, 2.7f, 1.35f)
    shelf(pen, 1.3f, 1.55f, 2.0f)
    shelf(pen, 1.3f, 2.0f, 2.0f)
    // 柜台 + 玻璃柜
    pen.box(4.6f, 2.3f, 2.6f, 0.9f, 0f, 1.05f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(4.7f, 2.35f, 2.4f, 0.8f, 1.05f, 1.5f, K.GLASS_L, K.GLASS, K.GLASS)
    // 柜顶托盘和面包
    pen.tile(4.95f, 2.45f, 0.85f, 0.5f, K.SAND, 1.52f)
    pen.box(5.05f, 2.5f, 0.26f, 0.26f, 1.52f, 1.66f, BREAD, BREAD, 0xFFC9974F.toInt())
    pen.box(5.42f, 2.55f, 0.22f, 0.22f, 1.52f, 1.63f, BREAD, BREAD, 0xFFC9974F.toInt())
    pen.tile(6.1f, 2.45f, 0.75f, 0.5f, K.SAND, 1.52f)
    pen.box(6.25f, 2.52f, 0.28f, 0.28f, 1.52f, 1.68f, BREAD, BREAD, 0xFFC9974F.toInt())
    // 烤炉靠左墙
    pen.box(0.5f, 3.6f, 1.2f, 1.4f, 0f, 1.35f, K.ROOF_J, K.ROOF, K.ROOF_I)
    pen.rect(K.GLOW, sx(0.85f, 5.0f) - 3f, sy(0.85f, 5.0f, 0.55f) - 5f, 7f, 6f)
    // 面粉袋
    pen.box(6.9f, 4.7f, 0.65f, 0.65f, 0f, 0.6f, CREAM, 0xFFE4D8BE.toInt(), 0xFFCDBE9F.toInt())
}

private fun grocery(pen: Pen) {
    pane(pen, 5.1f, 6.7f, 1.3f)
    // 左墙三排货架
    shelf(pen, 1.2f, 1.1f, 2.0f)
    shelf(pen, 1.2f, 1.55f, 2.0f)
    shelf(pen, 1.2f, 2.0f, 2.0f)
    val goods = listOf(
        0xFFD98C6A.toInt(), 0xFF8C9E6A.toInt(), 0xFFD9BE72.toInt(), 0xFF9A7C9E.toInt()
    )
    goods.forEachIndexed { idx, col ->
        pen.box(0.5f, 1.35f + idx * 0.5f, 0.22f, 0.22f, 1.2f, 1.4f, col, col, col)
        pen.box(0.5f, 1.35f + idx * 0.5f, 0.22f, 0.22f, 1.65f, 1.85f, col, col, col)
    }
    // 地上的木箱和麻袋
    pen.box(4.9f, 1.8f, 1.2f, 1.0f, 0f, 0.75f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(6.6f, 3.4f, 0.85f, 0.85f, 0f, 0.85f, K.SAND, 0xFFC4AF80.toInt(), 0xFFA99567.toInt())
    // 柜台
    pen.box(4.7f, 4.6f, 2.0f, 0.8f, 0f, 1.0f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.tile(4.75f, 4.65f, 1.9f, 0.7f, K.METAL_L, 1.0f)
}

private fun home(pen: Pen) {
    pane(pen, 4.9f, 6.5f, 1.4f)
    // 地毯
    pen.tile(2.9f, 2.4f, 2.6f, 2.0f, RUG, 0.004f)
    pen.tile(3.1f, 2.6f, 2.2f, 1.6f, 0xFFD8A580.toInt(), 0.005f)
    // 床：床架 + 被子 + 枕头
    pen.box(0.6f, 1.0f, 2.0f, 1.5f, 0f, 0.45f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(0.65f, 1.05f, 1.9f, 1.4f, 0.45f, 0.6f, BLANKET, 0xFF9C5A52.toInt(), 0xFF8A4B44.toInt())
    pen.box(0.75f, 1.1f, 0.6f, 1.3f, 0.6f, 0.75f, CREAM, 0xFFE4D8BE.toInt(), 0xFFCDBE9F.toInt())
    // 桌子 + 两把凳子
    pen.box(4.4f, 3.0f, 1.5f, 1.1f, 0.7f, 0.82f, K.WOOD_L, K.WOOD, K.WOOD_D)
    pen.box(4.55f, 3.15f, 0.16f, 0.16f, 0f, 0.7f, K.WOOD_D, K.WOOD, K.WOOD_D)
    pen.box(5.55f, 3.7f, 0.16f, 0.16f, 0f, 0.7f, K.WOOD_D, K.WOOD, K.WOOD_D)
    pen.box(4.0f, 4.4f, 0.5f, 0.5f, 0f, 0.45f, K.WOOD, K.WOOD_D, K.WOOD_D)
    pen.box(5.9f, 4.4f, 0.5f, 0.5f, 0f, 0.45f, K.WOOD, K.WOOD_D, K.WOOD_D)
    // 墙角一盏灯
    pen.box(6.6f, 1.3f, 0.45f, 0.45f, 0f, 0.9f, K.METAL_L, K.METAL, K.METAL)
    pen.glowDiamond(sx(6.82f, 1.52f), sy(6.82f, 1.52f, 1.02f), 7f, K.GLOW, solid = true)
    // 门口衣帽钩
    pen.box(2.9f, 0.42f, 0.34f, 0.12f, 1.5f, 1.8f, 0xFF7C6A8A.toInt(), 0xFF6B5A78.toInt(), 0xFF5C4C68.toInt())
}

/** 右墙上的窗：plane j=0.4，横向按 i 排 */
private fun pane(pen: Pen, i0: Float, i1: Float, z0: Float) {
    val z1 = z0 + 0.85f
    wallQuad(pen, i0 - 0.08f, 0.4f, i1 + 0.08f, 0.4f, z0 - 0.08f, z1 + 0.08f, K.FRAME)
    wallQuad(pen, i0, 0.4f, i1, 0.4f, z0, z1, K.GLASS_L)
    val mid = (i0 + i1) / 2f
    pen.lineTo(K.FRAME, sx(mid, 0.4f), sy(mid, 0.4f, z0), sx(mid, 0.4f), sy(mid, 0.4f, z1))
    pen.lineTo(K.FRAME, sx(i0, 0.4f), sy(i0, 0.4f, z0 + 0.42f), sx(i1, 0.4f), sy(i1, 0.4f, z0 + 0.42f))
}

/** 左墙上的隔板：plane i=0.4，横向按 j 排 */
private fun shelf(pen: Pen, j0: Float, z: Float, len: Float) {
    // 板面 + 底下的厚度，才不像一根悬空的木条
    pen.tile(0.4f, j0, 0.36f, len, K.WOOD_L, z)
    wallQuad(pen, 0.4f, j0, 0.76f, j0, z - 0.08f, z, K.WOOD_D)
    wallQuad(pen, 0.4f, j0 + len, 0.76f, j0 + len, z - 0.08f, z, K.WOOD_D)
    // 两端的三角托架
    wallQuad(pen, 0.4f, j0 + 0.1f, 0.72f, j0 + 0.1f, z - 0.32f, z - 0.08f, K.WOOD)
    wallQuad(pen, 0.4f, j0 + len - 0.1f, 0.72f, j0 + len - 0.1f, z - 0.32f, z - 0.08f, K.WOOD)
}

/** 屋里的可走格：墙、柜台、货架、床桌都不能穿 */
internal fun interiorNav(place: Place): NavGrid {
    val nav = NavGrid(RI.toInt(), RJ.toInt())
    nav.block(0f, 0f, RI, 0.45f)          // 远墙（门洞也按墙算，进出靠走出门口触发）
    nav.block(0f, 0f, 0.45f, RJ)          // 侧墙
    when (place.kind) {
        PlaceKind.BAKERY -> {
            nav.block(4.5f, 2.1f, 2.8f, 0.9f)
            nav.block(0.55f, 3.5f, 1.5f, 1.4f)
            nav.block(6.9f, 4.6f, 0.7f, 0.7f)
        }
        PlaceKind.GROCERY -> {
            nav.block(1.0f, 1.0f, 2.1f, 2.3f)
            nav.block(5.0f, 2.0f, 1.3f, 1.0f)
            nav.block(6.6f, 3.6f, 0.9f, 0.9f)
            nav.block(4.9f, 4.7f, 2.0f, 0.8f)
        }
        PlaceKind.HOME -> {
            nav.block(0.7f, 1.0f, 2.2f, 1.5f)
            nav.block(4.4f, 2.9f, 1.5f, 1.1f)
            nav.block(4.0f, 4.3f, 0.5f, 0.5f)
            nav.block(5.8f, 4.3f, 0.5f, 0.5f)
            nav.block(6.7f, 1.4f, 0.5f, 0.5f)
        }
    }
    return nav
}

/**
 * 室内画布：整间屋子一次画完，人只在屋里走。
 * 出门只有一个动作——走到门口那块地毯上，或者点左下角的「出门」。
 */
/** 口袋里的东西按名字记：面包|面包|盐和电池 */
private fun bagList(s: String): List<String> = s.split("|").filter { it.isNotBlank() }

private fun bagAdd(s: String, item: String): String = (bagList(s) + item).joinToString("|")

private fun bagTake(s: String): Pair<String?, String> {
    val l = bagList(s)
    if (l.isEmpty()) return null to s
    return l.first() to l.drop(1).joinToString("|")
}

/** 口袋里有什么，按件数显示 */
internal fun bagText(s: String): String {
    val l = bagList(s)
    if (l.isEmpty()) return "空的"
    return l.groupingBy { it }.eachCount().entries.joinToString(" · ") { (k, n) -> "$k×$n" }
}

private fun giveLine(item: String): String = when {
    item.contains("面包") -> "那我就不客气了，正好有点饿。"
    item.contains("盐") -> "盐我收着，晚上给你煮面。"
    else -> "你留着用吧，我这儿不缺。"
}

@Composable
internal fun IsoInteriorScreen(
    place: Place,
    hour: Int,
    playerIdle: LpcSheet,
    playerWalk: LpcSheet,
    girlIdle: LpcSheet,
    companion: Boolean,
    companionName: String = "她",
    money: Int = 0,
    onSpend: (Int) -> Unit = {},
    bag: String = "",
    onBag: (String) -> Unit = {},
    onExit: () -> Unit,
    onSleep: () -> Unit = {},
) {
    val frame = remember { Bitmap.createBitmap(CW, CH, Bitmap.Config.ARGB_8888) }
    val canvas = remember { Canvas(frame) }
    val paint = remember { Paint().apply { isAntiAlias = false; isFilterBitmap = false } }
    val rect = remember { Rect() }
    val nav = remember { interiorNav(place) }

    var pi by remember { mutableFloatStateOf(4.0f) }
    var pj by remember { mutableFloatStateOf(2.0f) }
    var path by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var wp by remember { mutableIntStateOf(0) }
    var moving by remember { mutableStateOf(false) }
    var facing by remember { mutableStateOf(Facing.DOWN) }
    var tick by remember { mutableIntStateOf(0) }
    var leaving by remember { mutableStateOf(false) }
    // 点家具先走过去，走到才动手
    var pending by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<String?>(null) }
    var short by remember { mutableStateOf(false) }
    var given by remember { mutableStateOf<String?>(null) }

    /** 柜台/货架上的东西要花钱：付得起就扣钱，付不起就明说 */
    fun take(cost: Int, item: String, got: String, tooMuch: String) {
        if (money >= cost) {
            onSpend(cost)
            onBag(bagAdd(bag, item))
            short = false
            result = "$got（-$cost 元，钱包还剩 ${money - cost} 元）"
        } else {
            short = true
            result = tooMuch
        }
    }

    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                last = now
                tick++
                if (wp < path.size) {
                    val (wx, wy) = path[wp]
                    val di = wx - pi
                    val dj = wy - pj
                    val dist = hypot(di, dj)
                    val step = 2.4f * dt
                    if (dist <= step || dist < 0.04f) {
                        pi = wx; pj = wy; wp++
                        if (wp >= path.size) {
                            moving = false
                            // 走到门口就出门，不用再点按钮
                            if (leaving) onExit()
                            when (pending) {
                                "bed" -> { pending = ""; onSleep() }
                                "counter" -> {
                                    pending = ""
                                    take(
                                        8,
                                        "面包",
                                        "你拿了一份刚出炉的面包，纸袋还烫手。",
                                        "你摸了摸口袋，只有 $money 元，差 8 元的面包钱。"
                                    )
                                }
                                "shelf" -> {
                                    pending = ""
                                    take(
                                        15,
                                        "盐和电池",
                                        "你在货架上拿了一包盐和一节电池。",
                                        "盐和电池加起来 15 元，你身上只有 $money 元。"
                                    )
                                }
                            }
                        }
                    } else {
                        pi += di / dist * step
                        pj += dj / dist * step
                        moving = true
                        facing = faceOf(di - dj, di + dj)
                    }
                } else {
                    moving = false
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        ComposeCanvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { pt ->
                        val w = size.width.toFloat()
                        val h = size.height.toFloat()
                        val vx = pt.x / w * CW
                        val vy = pt.y / h * CH
                        // 反算回世界坐标：先撤掉缩放和平移
                        val ix = (vx - CW / 2f) / ZOOM + sx(RI / 2f, RJ / 2f)
                        val iy = (vy - CH / 2f) / ZOOM + sy(RI / 2f, RJ / 2f, 1.2f)
                        val di = (ix / MH + (iy - OY) / MV) / 2f
                        val dj = ((iy - OY) / MV - ix / MH) / 2f
                        // 点门口那一带 = 出门
                        if (dj < 1.05f && di in DOOR_I0 - 0.6f..DOOR_I1 + 0.6f) {
                            leaving = true
                            val spot = nav.nearestFree(4.0f, 1.35f)
                            path = nav.path(pi, pj, spot.first, spot.second)
                            wp = 0
                            return@detectTapGestures
                        }
                        // 家具热区：按画面位置判，不按地板坐标——
                        // 柜台、床都有一米多高，点到的往往是它们的"顶面"，反算成地板点会跑偏。
                        fun onScreen(i: Float, j: Float, z: Float, r: Float): Boolean {
                            val qx = (sx(i, j) - sx(RI / 2f, RJ / 2f)) * ZOOM + CW / 2f
                            val qy = (sy(i, j, z) - sy(RI / 2f, RJ / 2f, 1.2f)) * ZOOM + CH / 2f
                            return hypot(vx - qx, vy - qy) < r
                        }
                        val spot = when (place.kind) {
                            PlaceKind.HOME -> if (onScreen(1.6f, 1.75f, 0.7f, 58f)) "bed" else ""
                            PlaceKind.BAKERY -> if (onScreen(5.9f, 2.75f, 1.5f, 60f)) "counter" else ""
                            PlaceKind.GROCERY -> if (onScreen(0.9f, 1.9f, 1.9f, 56f)) "shelf" else ""
                        }
                        if (spot.isNotEmpty()) {
                            val stand = when (spot) {
                                "bed" -> nav.nearestFree(3.05f, 1.9f)
                                "counter" -> nav.nearestFree(5.9f, 3.5f)
                                else -> nav.nearestFree(1.9f, 2.1f)
                            }
                            leaving = false
                            pending = spot
                            result = null
                            path = nav.path(pi, pj, stand.first, stand.second)
                            wp = 0
                            return@detectTapGestures
                        }
                        val goal = nav.nearestFree(
                            di.coerceIn(0.6f, RI - 0.4f),
                            dj.coerceIn(0.6f, RJ - 0.4f)
                        )
                        leaving = false
                        path = nav.path(pi, pj, goal.first, goal.second)
                        wp = 0
                    }
                }
        ) {
            canvas.save()
            canvas.translate(CW / 2f, CH / 2f)
            canvas.scale(ZOOM, ZOOM)
            canvas.translate(-sx(RI / 2f, RJ / 2f), -sy(RI / 2f, RJ / 2f, 1.2f))
            val pen = Pen(canvas)
            drawInterior(
                pen, place, hour,
                buildList {
                    add(Actor(pi + pj + 0.5f, sx(pi, pj), sy(pi, pj)) { c, dim ->
                        actor(c, paint, rect, playerIdle, playerWalk, pi, pj, tick, moving, facing, dim)
                    })
                    if (companion) {
                        add(Actor(5.0f + 3.6f, sx(5.0f, 3.6f), sy(5.0f, 3.6f)) { c, dim ->
                            actor(c, paint, rect, girlIdle, girlIdle, 5.0f, 3.6f, tick, false, Facing.DOWN, dim)
                        })
                    }
                }
            )
            canvas.restore()

            drawImage(
                image = frame.asImageBitmap(),
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(CW, CH),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                filterQuality = FilterQuality.None
            )
        }

        // 屋子底部：一句旁白 + 出门 / 她说了什么
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color(0xE6171720))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            Text(
                "${place.name} · 钱包 $money 元 · ${place.note}",
                color = Color(0xFFCFC6B6),
                fontSize = 12.sp
            )
            Text(
                "口袋：${bagText(bag)}",
                color = Color(0xFF9C93A6),
                fontSize = 12.sp
            )
            Text(
                when (place.kind) {
                    PlaceKind.HOME -> "点床或者下面的按钮，都能睡一觉。"
                    PlaceKind.BAKERY -> "点柜台，或者按下面那颗按钮。"
                    PlaceKind.GROCERY -> "点左边货架，或者按下面那颗按钮。"
                },
                color = Color(0xFF8C8496),
                fontSize = 12.sp
            )
            result?.let { done ->
                Text(done, color = Color(0xFFE9C977), fontSize = 13.sp)
            }
            if (companion) {
                val night = place.kind == PlaceKind.HOME && (hour >= 23 || hour <= 5)
                val line = if (given != null) {
                    given!!
                } else if (night && result == null) {
                    "你回来啦，灯我一直给你留着。"
                } else if (short) {
                    "钱不够就先别买了，家里还有面，我给你下。"
                } else if (result != null) {
                    when (place.kind) {
                        PlaceKind.BAKERY -> "趁热吃，凉了就硬了。"
                        PlaceKind.GROCERY -> "这两样家里正好用完了。"
                        else -> place.herLine
                    }
                } else place.herLine
                Text(
                    "$companionName：$line",
                    color = Color(0xFFE8E0D2),
                    fontSize = 13.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    when (place.kind) {
                        PlaceKind.HOME -> "睡一觉"
                        PlaceKind.BAKERY -> "拿一份面包"
                        PlaceKind.GROCERY -> "拿点东西"
                    },
                    color = Color(0xFF211E28),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .background(Color(0xFFCFE0C0), RoundedCornerShape(6.dp))
                        .clickable {
                            val spot = when (place.kind) {
                                PlaceKind.HOME -> "bed"
                                PlaceKind.BAKERY -> "counter"
                                PlaceKind.GROCERY -> "shelf"
                            }
                            val stand = when (spot) {
                                "bed" -> nav.nearestFree(3.05f, 1.9f)
                                "counter" -> nav.nearestFree(5.9f, 3.5f)
                                else -> nav.nearestFree(1.9f, 2.1f)
                            }
                            leaving = false
                            pending = spot
                            result = null
                            path = nav.path(pi, pj, stand.first, stand.second)
                            wp = 0
                        }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                )
                if (bagList(bag).isNotEmpty()) {
                    Text(
                        "给她一件",
                        color = Color(0xFF211E28),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .background(Color(0xFFE2D2B6), RoundedCornerShape(6.dp))
                            .clickable {
                                val (item, rest) = bagTake(bag)
                                if (item != null) {
                                    onBag(rest)
                                    given = giveLine(item)
                                    result = "你把${item}递给她。"
                                    short = false
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
                Text(
                    "出门",
                    color = Color(0xFF211E28),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .background(Color(0xFFE9C977), RoundedCornerShape(6.dp))
                        .clickable { onExit() }
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                )
                Text(
                    "走到门口也会自动出去",
                    color = Color(0xFF8C8496),
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
        }
    }
}