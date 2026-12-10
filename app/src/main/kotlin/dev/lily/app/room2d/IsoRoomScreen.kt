package dev.lily.app.room2d

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.floor
import kotlin.math.min

/** 等距房间：上半屏是家，下半屏是聊天——和 App 里最终的形态一致。 */
@Composable
fun IsoRoomScreen(onExit: () -> Unit) {
    val ctx = LocalContext.current
    val girl = remember {
        BitmapFactory.decodeStream(ctx.assets.open("town/lpc/girl_idle.png")).asImageBitmap()
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(C.bg)) {
        val wPx = constraints.maxWidth.toFloat()
        val hPx = constraints.maxHeight.toFloat()
        val scale = floor(min(wPx / RW, hPx * 0.60f / RH)).coerceAtLeast(1f)
        val oxPx = (wPx - RW * scale) / 2f
        val oyPx = hPx * 0.035f

        Canvas(Modifier.fillMaxSize()) {
            withTransform({
                translate(oxPx, oyPx)
                scale(scale, scale, pivot = Offset.Zero)
            }) {
                drawIsoRoom()
                drawImage(
                    image = girl,
                    srcOffset = IntOffset(0, 2 * 64),
                    srcSize = IntSize(64, 64),
                    dstOffset = IntOffset(
                        (isoX(4.4f, 5.2f) - 32f).toInt(),
                        (isoY(4.4f, 5.2f) - 62f).toInt()
                    ),
                    dstSize = IntSize(64, 64),
                    filterQuality = FilterQuality.None
                )
            }
        }

        // 下半屏：聊天
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 14.dp, vertical = 18.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color(0xF2FFFCF4))
                .padding(14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("林朵", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF4A4034))
                Text("  ·  在家", fontSize = 12.sp, color = Color(0xFF8C8172))
            }
            Box(Modifier.height(10.dp))
            Bubble("你回来啦。我刚把被子叠好，窗户也开了条缝。", mine = false)
            Box(Modifier.height(8.dp))
            Bubble("外面风大吗？", mine = true)
            Box(Modifier.height(8.dp))
            Bubble("不大，就是有点凉。你要是坐窗边，记得披件衣服。", mine = false)
            Box(Modifier.height(14.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFFF1EADA))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("说点什么…", fontSize = 13.sp, color = Color(0xFF9A8F7E))
            }
        }

        Row(
            Modifier.align(Alignment.TopStart).padding(start = 12.dp, top = 30.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Tag("等距房间 · 第二版")
            Tag("关闭", onClick = onExit)
        }
    }
}

@Composable
private fun Bubble(text: String, mine: Boolean) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Box(
            Modifier
                .width(250.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(if (mine) Color(0xFFDCE8D6) else Color(0xFFF3EDE0))
                .padding(horizontal = 12.dp, vertical = 9.dp)
        ) {
            Text(text, fontSize = 13.sp, color = Color(0xFF3E372E), lineHeight = 19.sp)
        }
    }
}

@Composable
private fun Tag(text: String, onClick: (() -> Unit)? = null) {
    val m = Modifier
        .clip(RoundedCornerShape(20.dp))
        .background(Color(0xE6FFF9EC))
        .let { if (onClick != null) it.clickable { onClick() } else it }
    Box(m) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = Color(0xFF4A4034),
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}
