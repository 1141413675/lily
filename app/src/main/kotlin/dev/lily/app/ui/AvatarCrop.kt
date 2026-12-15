package dev.lily.app.ui
import androidx.compose.ui.res.stringResource
import dev.lily.app.R

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 取景圆直径占屏幕短边的比例，上下留出标题和按钮的位置。 */
private const val FRAME_RATIO = 0.78f

/** 最大放大倍数：再大就是拿像素糊脸，没有意义。 */
private const val MAX_ZOOM = 4f

/** 存的头像边长，与 PortraitStore 的既有口径一致。 */
private const val OUT_SIZE = 512

/**
 * 换头像的裁剪页：拖动改位置、双指缩放，圆形取景框里看到什么就存什么。
 *
 * 之前是选完直接居中裁方，人脸偏一边就被切掉；这里把取景交给用户，
 * 但只给「拖动 + 缩放」两件事，不做旋转、滤镜这些用不到的功能。
 */
@Composable
internal fun AvatarCropDialog(
    uri: Uri,
    onCancel: () -> Unit,
    onConfirm: (Bitmap) -> Unit,
) {
    val context = LocalContext.current
    var bitmap by remember(uri) { mutableStateOf<Bitmap?>(null) }
    var failed by remember(uri) { mutableStateOf(false) }
    var box by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember(uri) { mutableStateOf(1f) }
    var offset by remember(uri) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(uri) {
        val decoded = withContext(Dispatchers.IO) {
            runCatching { decodeForCrop(context, uri, 1600) }.getOrNull()
        }
        if (decoded == null) failed = true else bitmap = decoded
    }

    val density = LocalDensity.current
    // 取景框边长：短边 78%，与手势、导出共用同一个值，看到的就是存下来的。
    val side = remember(box, density) {
        if (box == IntSize.Zero) 0f else minOf(box.width, box.height) * FRAME_RATIO
    }
    val baseScale = remember(bitmap, side) {
        val b = bitmap
        if (b == null || side <= 0f) 1f else maxOf(side / b.width, side / b.height)
    }

    /** 图片始终盖满取景框：位移上限就是多出来的那部分，拖不出空白。 */
    fun clamp(next: Offset, nextZoom: Float): Offset {
        val b = bitmap ?: return next
        val eff = baseScale * nextZoom
        val maxX = ((b.width * eff - side) / 2f).coerceAtLeast(0f)
        val maxY = ((b.height * eff - side) / 2f).coerceAtLeast(0f)
        return Offset(next.x.coerceIn(-maxX, maxX), next.y.coerceIn(-maxY, maxY))
    }

    /** 按屏幕上的变换重放一遍，落在 512×512 的位图上。 */
    fun crop(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(OUT_SIZE, OUT_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(out)
        // 屏幕取景框长度 side 映射到 512：位移与缩放都按同一个比例换算，
        // 不能把「框移到原点」和「整体缩放」分开写，顺序一错位置就整体偏掉。
        val k = OUT_SIZE / side
        val eff = baseScale * zoom
        canvas.translate(OUT_SIZE / 2f + k * offset.x, OUT_SIZE / 2f + k * offset.y)
        canvas.scale(k * eff, k * eff)
        canvas.translate(-source.width / 2f, -source.height / 2f)
        canvas.drawBitmap(source, 0f, 0f, android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
        return out
    }

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val current = bitmap
            when {
                failed -> {
                    Column(
                        Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(stringResource(R.string.ui_auto_a21c848dfa), color = Color.White, fontSize = 15.sp)
                        Spacer(Modifier.height(12.dp))
                        TextButton(onClick = onCancel) { Text(stringResource(R.string.ui_auto_e656beb0bd), color = Color.White) }
                    }
                }

                current == null -> {
                    CircularProgressIndicator(
                        color = Color.White,
                        modifier = Modifier.align(Alignment.Center),
                    )
                }

                else -> {
                    Canvas(
                        Modifier.fillMaxSize()
                            .onSizeChanged { box = it }
                            .pointerInput(current, side, baseScale) {
                                detectTransformGestures { _, pan, zoomChange, _ ->
                                    val nextZoom = (zoom * zoomChange).coerceIn(1f, MAX_ZOOM)
                                    zoom = nextZoom
                                    offset = clamp(offset + pan, nextZoom)
                                }
                            },
                    ) {
                        val image = current.asImageBitmap()
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val eff = baseScale * zoom
                        withTransform({
                            translate(center.x + offset.x, center.y + offset.y)
                            scale(eff, eff, pivot = Offset.Zero)
                            translate(-current.width / 2f, -current.height / 2f)
                        }) {
                            drawImage(image)
                        }
                        // 框外压暗：不裁掉，让人还看得见原图边缘，知道自己在动哪一块。
                        val mask = Path().apply {
                            addRect(Rect(Offset.Zero, size))
                            addOval(Rect(center - Offset(side / 2f, side / 2f), Size(side, side)))
                            fillType = PathFillType.EvenOdd
                        }
                        drawPath(mask, Color.Black.copy(alpha = 0.62f))
                        drawCircle(
                            color = Color.White.copy(alpha = 0.9f),
                            radius = side / 2f,
                            center = center,
                            style = Stroke(width = 1.5.dp.toPx()),
                        )
                    }
                }
            }

            // 顶栏与底栏都是纯黑：压在图上会读不清，半透明又会让图透上来显脏。
            Box(
                Modifier.align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .statusBarsPadding()
                    .padding(top = 10.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "调整头像",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            Column(
                Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(Color.Black)
                    .navigationBarsPadding()
                    .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 36.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    "拖动挪位置，双指缩放",
                    color = Color.White.copy(alpha = 0.66f),
                    fontSize = 13.sp,
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = onCancel,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                    ) { Text(stringResource(R.string.ui_auto_4d0b4688c7)) }
                    Button(
                        onClick = { bitmap?.let { onConfirm(crop(it)) } },
                        enabled = bitmap != null && side > 0f,
                    ) { Text(stringResource(R.string.ui_auto_a8d6e57a0d)) }
                }
            }
        }
    }
}

/**
 * 读原图给裁剪页用：只按长边缩到 maxSide，不预裁，
 * 并强制 software 位图——hardware bitmap 不能直接交给 Compose 绘制。
 */
internal fun decodeForCrop(context: Context, uri: Uri, maxSide: Int): Bitmap {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.isMutableRequired = false
        val width = info.size.width
        val height = info.size.height
        val longest = maxOf(width, height)
        if (longest > maxSide) {
            val k = maxSide.toFloat() / longest
            decoder.setTargetSize(
                (width * k).toInt().coerceAtLeast(1),
                (height * k).toInt().coerceAtLeast(1),
            )
        }
    }
}
