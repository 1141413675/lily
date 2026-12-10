package dev.lily.app.town2

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * B 版同机位场景：32px 瓦片 + LPC 64×64 角色 + 统一调色板。
 * 静态一帧，只为和 A 版（16px 手画）对比观感。
 */
@Composable
fun Town2Screen(onExit: () -> Unit) {
    val ctx = LocalContext.current
    val player = remember { load(ctx.assets.open("town/lpc/player_idle.png").readBytes()) }
    val girl = remember { load(ctx.assets.open("town/lpc/girl_idle.png").readBytes()) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF1B1820))) {
        val scale = floor(
            minOf(constraints.maxWidth / T2.W.toFloat(), constraints.maxHeight / T2.H.toFloat())
        ).coerceAtLeast(1f)
        val oxPx = (constraints.maxWidth - T2.W * scale) / 2f
        val oyPx = (constraints.maxHeight - T2.H * scale) / 2f

        Canvas(Modifier.fillMaxSize()) {
            withTransform({
                translate(oxPx, oyPx)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                clipRect(0f, 0f, T2.W.toFloat(), T2.H.toFloat()) {
                drawT2Sky()
                drawT2BackWall()
                drawT2House(0f, 88f, bodyTop = 96f, warm = true)
                drawT2House(200f, 152f, bodyTop = 96f, warm = false)
                drawT2Walk(T2.UPPER_WALK, T2.ROAD_TOP, curbAtBottom = true)
                drawT2Road(T2.ROAD_TOP, T2.ROAD_BOTTOM)
                drawT2Walk(T2.LOWER_WALK, T2.PARK_TOP, curbAtBottom = true)
                drawT2Park(T2.PARK_TOP, T2.H.toFloat())
                drawT2GroundDetail()

                drawT2Lamp(104f, T2.UPPER_WALK + 30f)
                drawT2FlowerBed(44f, 556f, 64f)
                drawT2FlowerBed(244f, 556f, 64f)
                drawT2Lamp(252f, T2.LOWER_WALK + 84f)
                drawT2Tree(44f, 792f, 1f)
                drawT2Tree(312f, 792f, 1f)
                drawT2Tree(28f, 690f, 0.8f)
                drawT2Tree(328f, 690f, 0.8f)
                drawT2Bench(176f, 660f)

                sprite(player, 150f, 566f, row = 2, col = 0)
                sprite(girl, 178f, 704f, row = 2, col = 0)
                }
            }
        }

        // HUD 不跟着缩放
        Row(
            Modifier.align(Alignment.TopEnd).padding(end = 12.dp, top = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Tag("B 版 · 32px + LPC")
            Tag("关闭", onClick = onExit)
        }
    }
}

@Composable
private fun Tag(text: String, onClick: (() -> Unit)? = null) {
    val base = Modifier
        .clip(RoundedCornerShape(20.dp))
        .background(Color(0xE6FFF9EC))
        .let { if (onClick != null) it.clickable { onClick() } else it }
    Box(base) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF4A4034),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

private fun load(bytes: ByteArray): ImageBitmap =
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size).asImageBitmap()

/** LPC 帧：64×64，脚底在 y=62、中线 x=32 */
private fun DrawScope.sprite(img: ImageBitmap, x: Float, y: Float, row: Int, col: Int) {
    drawImage(
        image = img,
        srcOffset = IntOffset(col * 64, row * 64),
        srcSize = IntSize(64, 64),
        dstOffset = IntOffset((x - 32f).roundToInt(), (y - 62f).roundToInt()),
        dstSize = IntSize(64, 64),
        filterQuality = FilterQuality.None
    )
}