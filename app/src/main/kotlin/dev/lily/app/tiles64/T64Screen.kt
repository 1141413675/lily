package dev.lily.app.tiles64

import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lily.app.town.Facing
import dev.lily.app.town.LpcSheet
import kotlin.math.hypot

/**
 * 64px/米 拼装原型：整屏小镇，不接对话卡。
 *
 * 静态物件只在启动时烘焙一次，每帧只做几十次贴图 + 两个角色的图集取样；
 * 画面代码在 T64Render.kt 里，和 JVM 预览图共用同一份。
 */

private fun loadSheet(bytes: ByteArray, cols: Int): LpcSheet {
    val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()
    return LpcSheet(bmp, cols, 4)
}

/** 相机：跟人走的世界坐标，画和点击都读它 */
private class Cam {
    var i = 6.4f
    var j = 5.0f
}

@Composable
internal fun T64Screen(onExit: () -> Unit = {}, preview: Boolean = false) {
    val ctx = LocalContext.current
    val playerWalk = remember { loadSheet(ctx.assets.open("town/lpc/player_walk.png").readBytes(), 9) }
    val playerIdle = remember { loadSheet(ctx.assets.open("town/lpc/player_idle.png").readBytes(), 2) }
    val girlWalk = remember { loadSheet(ctx.assets.open("town/lpc/girl_walk.png").readBytes(), 9) }
    val girlIdle = remember { loadSheet(ctx.assets.open("town/lpc/girl_idle.png").readBytes(), 2) }

    val paint = remember { Paint().apply { isAntiAlias = false; isFilterBitmap = false } }
    val rect = remember { Rect() }
    val pen = remember { P64() }
    val world = remember {
        IsoArt.install { name ->
            runCatching { BitmapFactory.decodeStream(ctx.assets.open("town/iso2x/$name.png")) }.getOrNull()
        }
        T64World()
    }

    var tick by remember { mutableIntStateOf(if (preview) 24 else 0) }
    var pi by remember { mutableFloatStateOf(6.4f) }
    var pj by remember { mutableFloatStateOf(5.0f) }
    var moving by remember { mutableStateOf(false) }
    var facing by remember { mutableStateOf(Facing.DOWN) }
    var pPath by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var pWp by remember { mutableIntStateOf(0) }
    val cam = remember { Cam() }
    val gi = 8.9f
    val gj = 5.1f

    if (!preview) LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1_000_000_000f).coerceAtMost(0.05f)
                last = now
                tick++
                val step = 3.2f * dt
                if (pWp < pPath.size) {
                    val w = pPath[pWp]
                    val di = w.first - pi
                    val dj = w.second - pj
                    val dist = hypot(di, dj)
                    if (dist <= step || dist < 0.05f) {
                        pi = w.first; pj = w.second; pWp++
                        moving = pWp < pPath.size
                    } else {
                        pi += di / dist * step
                        pj += dj / dist * step
                        moving = true
                        facing = faceOfT(di - dj, di + dj)
                    }
                } else {
                    moving = false
                }
                // 相机跟着人走，带一点滞后，走起来才像"跟着"而不是"黏着"
                cam.i += (pi - cam.i) * 0.18f
                cam.j += (pj - cam.j) * 0.18f
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF8FBF5E)).systemBarsPadding()) {
        ComposeCanvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { tp ->
                        val z = size.width.toFloat() / VIEW_W
                        val tx = size.width / 2f - sx(cam.i, cam.j) * z
                        val ty = size.height * 0.55f - sy(cam.i, cam.j) * z
                        val vx = (tp.x - tx) / z
                        val vy = (tp.y - ty) / z
                        val x = vx - OX
                        val y = vy - OY
                        val di = (x / MH + y / MV) / 2f
                        val dj = (y / MV - x / MH) / 2f
                        val goal = world.nav.nearestFree(
                            di.coerceIn(0.5f, 15.5f),
                            dj.coerceIn(0.5f, 21.5f)
                        )
                        pPath = world.nav.path(pi, pj, goal.first, goal.second)
                        pWp = 0
                    }
                }
        ) {
            drawTownFrame(
                c = drawContext.canvas.nativeCanvas,
                w0 = size.width,
                h0 = size.height,
                world = world,
                camI = cam.i,
                camJ = cam.j,
                z = size.width / VIEW_W,
                tick = tick,
                pi = pi,
                pj = pj,
                moving = moving,
                facing = facing,
                gi = gi,
                gj = gj,
                playerIdle = playerIdle,
                playerWalk = playerWalk,
                girlIdle = girlIdle,
                girlWalk = girlWalk,
                paint = paint,
                rect = rect,
                pen = pen,
            )
        }

        Text(
            "64px/米 · 拼装原型",
            color = Color(0xFFF7F0DF),
            fontSize = 12.sp,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .background(Color(0xCC2B2129), RoundedCornerShape(3.dp))
                .padding(horizontal = 8.dp, vertical = 4.dp)
        )
        Text(
            "退出",
            color = Color(0xFFF7F0DF),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(10.dp)
                .background(Color(0xCC2B2129), RoundedCornerShape(4.dp))
                .padding(horizontal = 14.dp, vertical = 7.dp)
                .pointerInput(Unit) { detectTapGestures { onExit() } }
        )
    }
}