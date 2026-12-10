package dev.lily.app.town

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.LocalTime
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 小镇的第一屏：一条街、你、她。
 *
 * 交互只有三件：点地面走过去、点她说话、在长椅前一起坐。
 * 她按本地时钟在镇上过日子，你不管她也在动——这一屏要验证的就是这件事。
 */

private fun scaleFor(width: Float, height: Float): Float {
    val fit = min(width / WORLD_W, height / WORLD_H)
    return floor(fit).coerceAtLeast(1f)
}

private fun timeLabel(hour: Int): String = when (hour) {
    in 5..8 -> "清晨"
    in 9..11 -> "上午"
    in 12..13 -> "正午"
    in 14..17 -> "下午"
    in 18..22 -> "傍晚"
    else -> "深夜"
}

@Composable
internal fun TownScreen(onExit: () -> Unit = {}) {
    val world = remember { TownWorld() }
    val ctx = LocalContext.current
    val playerWalk = remember { loadSheet(ctx.assets.open("town/lpc/player_walk.png").readBytes(), 9) }
    val playerIdle = remember { loadSheet(ctx.assets.open("town/lpc/player_idle.png").readBytes(), 2) }
    val playerSit = remember { loadSheet(ctx.assets.open("town/lpc/player_sit.png").readBytes(), 3) }
    val girlWalk = remember { loadSheet(ctx.assets.open("town/lpc/girl_walk.png").readBytes(), 9) }
    val girlIdle = remember { loadSheet(ctx.assets.open("town/lpc/girl_idle.png").readBytes(), 2) }
    val girlSit = remember { loadSheet(ctx.assets.open("town/lpc/girl_sit.png").readBytes(), 3) }
    var tick by remember { mutableIntStateOf(0) }
    var bubble by remember { mutableStateOf<String?>(null) }
    var lineIndex by remember { mutableIntStateOf(0) }
    var hour by remember { mutableIntStateOf(LocalTime.now().hour) }
    var clock by remember { mutableStateOf(LocalTime.now()) }
    var following by remember { mutableStateOf(false) }
    var sitting by remember { mutableStateOf(false) }
    var hintVisible by remember { mutableStateOf(true) }

    // 主循环：拿到帧时间推进世界，推进完改 tick，画面自然重绘。
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            val now = withFrameNanos { it }
            if (last != 0L) {
                val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                world.update(dt)
            }
            world.talkHold = bubble != null
            last = now
            if (world.isSitting() != sitting) sitting = world.isSitting()
            if (world.consumeTalkReady()) {
                bubble = townLine(sitting = world.isSitting(), index = lineIndex)
                lineIndex++
                hintVisible = false
            }
            tick++
        }
    }

    // 每半分钟对一次钟，免得一直读系统时间。
    LaunchedEffect(Unit) {
        while (true) {
            val now = LocalTime.now()
            clock = now
            hour = now.hour
            world.setHour(now.hour)
            delay(30_000)
        }
    }

    LaunchedEffect(bubble) {
        if (bubble != null) {
            delay(7000)
            bubble = null
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF1B1820))) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val scale = scaleFor(widthPx, heightPx)
        val ox = (widthPx - WORLD_W * scale) / 2f
        val oy = (heightPx - WORLD_H * scale) / 2f

        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { p ->
                        val wx = (p.x - ox) / scale
                        val wy = (p.y - oy) / scale
                        if (wx !in 0f..WORLD_W.toFloat() || wy !in 0f..WORLD_H.toFloat()) return@detectTapGestures
                        hintVisible = false
                        when {
                            bubble != null -> bubble = null
                            world.tapGirl(wx, wy) -> {
                                following = false
                                world.following = false
                                world.requestTalk()
                            }
                            world.tapBench(wx, wy) && world.nearBench() -> {
                                world.sitTogether()
                                sitting = true
                                bubble = townLine(sitting = true, index = lineIndex)
                                lineIndex++
                            }
                            else -> {
                                following = false
                                world.following = false
                                world.standUp()
                                sitting = false
                                world.requestWalk(wx, wy)
                            }
                        }
                    }
                },
        ) {
            @Suppress("UNUSED_VARIABLE")
            val frame = tick
            withTransform({
                translate(ox, oy)
                scale(scale, scale, Offset.Zero)
            }) {
                drawTownScene()
                val actors = listOf(world.player, world.girl).sortedBy { it.y }
                actors.forEach { actor ->
                    val isPlayer = actor === world.player
                    drawActor(
                        actor = actor,
                        tick = tick,
                        walk = if (isPlayer) playerWalk else girlWalk,
                        idle = if (isPlayer) playerIdle else girlIdle,
                        sit = if (isPlayer) playerSit else girlSit
                    )
                }
                drawTimeTint(hour)
            }
        }

        // 她头顶的气泡：跟着她的世界坐标走，不做成屏幕固定浮层。
        bubble?.let { text ->
            val bubbleWidth = 200.dp
            val bubbleWidthPx = with(density) { bubbleWidth.toPx() }
            val marginPx = with(density) { 12.dp.toPx() }
            val girlScreenX = ox + world.girl.x * scale
            val girlScreenY = oy + (world.girl.y - 62f) * scale
            val leftPx = (girlScreenX - bubbleWidthPx / 2f)
                .coerceIn(marginPx, (widthPx - bubbleWidthPx - marginPx).coerceAtLeast(marginPx))
            val topPx = (girlScreenY - with(density) { 68.dp.toPx() })
                .coerceAtLeast(with(density) { 84.dp.toPx() })
            Box(
                Modifier
                    .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                    .widthIn(max = bubbleWidth)
                    .background(Color(0xFFFFF9EC), RoundedCornerShape(10.dp))
                    .border(1.dp, Color(0xFF2A2230), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(text, color = Color(0xFF2A2230), fontSize = 13.sp, lineHeight = 18.sp)
            }
        }

        Row(
            Modifier
                .align(Alignment.TopStart)
                .systemBarsPadding()
                .padding(start = 12.dp, end = 12.dp, top = 24.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Pill(text = "小镇 · ${timeLabel(hour)} ${"%02d:%02d".format(clock.hour, clock.minute)}")
            Pill(text = "关闭", onClick = onExit)
        }

        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .systemBarsPadding()
                .fillMaxWidth()
                .padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 22.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hintVisible) {
                Text(
                    text = "点地面走过去，点她说话",
                    color = Color(0xCCFFFFFF),
                    fontSize = 12.sp,
                    modifier = Modifier
                        .background(Color(0x66000000), RoundedCornerShape(8.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton(
                    label = if (following) "取消跟随" else "跟随她",
                    primary = following,
                    onClick = {
                        following = !following
                        world.following = following
                        hintVisible = false
                    },
                )
                ActionButton(
                    label = "和她说话",
                    onClick = {
                        world.requestTalk()
                        hintVisible = false
                    },
                )
                if (sitting) {
                    ActionButton(
                        label = "站起来",
                        onClick = {
                            world.standUp()
                            sitting = false
                        },
                    )
                } else if (world.nearBench()) {
                    ActionButton(
                        label = "一起坐",
                        primary = true,
                        onClick = {
                            world.sitTogether()
                            sitting = true
                            bubble = townLine(sitting = true, index = lineIndex)
                            lineIndex++
                        },
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawActor(
    actor: Actor,
    tick: Int,
    walk: LpcSheet,
    idle: LpcSheet,
    sit: LpcSheet
) {
    // 影子：跟着脚底，两行就够
    drawRect(Color(0x33000000), Offset(actor.x - 9f, actor.y - 3f), Size(18f, 4f))

    val (sheet, col) = when {
        actor.sitting -> sit to (tick / 14) % sit.cols
        actor.moving -> walk to (actor.walkPhase.toInt() % walk.cols)
        else -> idle to (tick / 40) % idle.cols
    }
    drawLpc(sheet, actor.x, actor.y, col, actor.facing)
}

@Composable
private fun Pill(text: String, onClick: (() -> Unit)? = null) {
    val base = Modifier
        .background(Color(0xF2FFF9EC), RoundedCornerShape(50))
        .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
        .padding(horizontal = 12.dp, vertical = 7.dp)
    Text(
        text = text,
        color = Color(0xFF2A2230),
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = base,
    )
}

@Composable
private fun ActionButton(label: String, primary: Boolean = false, onClick: () -> Unit) {
    Text(
        text = label,
        color = if (primary) Color(0xFF2A2230) else Color(0xFFF4EBDC),
        fontSize = 13.sp,
        modifier = Modifier
            .background(
                if (primary) Color(0xF2F2CF6B) else Color(0xCC2A2230),
                RoundedCornerShape(10.dp),
            )
            .border(1.dp, Color(0x552A2230), RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}
/** 从 assets 读一张 LPC 图集：64×64 一帧，固定四行（上/左/下/右）。 */
private fun loadSheet(bytes: ByteArray, cols: Int): LpcSheet {
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
    return LpcSheet(bmp, cols, 4)
}
