package dev.lily.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lily.app.wallet.MoneyMessage
import java.text.NumberFormat
import java.util.Locale

/** 金额千分位：1,280。 */
internal fun formatCoin(n: Int): String = NumberFormat.getIntegerInstance(Locale.US).format(n)

/** 黑金渐变：亮金 → 金 → 暗金，横向铺开。 */
@Composable
internal fun goldBrush(): Brush {
    val lux = LocalLuxPalette.current
    return Brush.linearGradient(listOf(lux.goldHi, lux.gold, lux.goldLo))
}

/** 金色渐变文字，金额专用。 */
@Composable
internal fun GoldText(
    text: String,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TypeScale.title.size,
    lineHeight: TextUnit = TypeScale.title.line,
    fontWeight: FontWeight = FontWeight.SemiBold,
) {
    Text(
        text = text,
        modifier = modifier,
        style = TextStyle(brush = goldBrush(), fontSize = fontSize, lineHeight = lineHeight, fontWeight = fontWeight),
    )
}

/**
 * 聊天流里的「钱」消息卡片：居中、黑金底、金色金额，和普通气泡区分开。
 * 点击交给上层（收下 / 打开 / 看详情）。
 */
@Composable
internal fun ChatMoneyMessage(
    message: MoneyMessage,
    peerName: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lux = LocalLuxPalette.current
    val isGift = message.kind == MoneyMessage.Kind.GIFT
    val title = if (message.mine) (if (isGift) "礼物" else "转账") else peerName
    Column(
        modifier = modifier
            // 设计稿 .lux 固定 216px 宽，之前用 max 宽导致卡片收缩得只剩一半。
            .width(216.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(lux.bg, lux.bg2)))
            .border(SizeTokens.hairline, lux.line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (isGift) Icons.Outlined.CardGiftcard else Icons.Outlined.SwapHoriz,
                contentDescription = null,
                tint = lux.gold,
                modifier = Modifier.size(IconSize.sm),
            )
            Spacer(Modifier.width(Space.xs))
            Text(title, color = lux.gold, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
        }
        if (isGift) {
            Spacer(Modifier.height(4.dp))
            Text(
                message.name,
                color = lux.ink,
                fontSize = TypeScale.headline.size,
                lineHeight = TypeScale.headline.line,
                fontWeight = FontWeight.Medium,
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            GoldText(
                text = formatCoin(message.amount),
                fontSize = 24.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.width(Space.xs))
            Text("金币", color = lux.ink2, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            message.statusLabel,
            color = lux.ink2,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
        )
    }
}

/**
 * 黑金钱包卡：左上金色芯片 + NFC，左下金色余额，右下「金币 · 永久有效」。
 */
@Composable
internal fun LuxCard(
    balance: Int,
    modifier: Modifier = Modifier,
) {
    val lux = LocalLuxPalette.current
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(lux.bg, lux.bg2)))
            .border(SizeTokens.hairline, lux.line, RoundedCornerShape(14.dp))
            .padding(20.dp),
    ) {
        LuxOrnament(Modifier.matchParentSize())
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 金色芯片触点
                Box(
                    Modifier
                        .size(36.dp, 26.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(Brush.linearGradient(listOf(lux.goldHi, lux.goldLo))),
                )
                Spacer(Modifier.weight(1f))
                Text("NFC", color = lux.ink2, fontSize = 10.sp, letterSpacing = 1.sp)
            }
            Spacer(Modifier.height(32.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                GoldText(text = formatCoin(balance), fontSize = 26.sp, lineHeight = 30.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(Space.sm))
                Text("金币", color = lux.ink, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
            }
            Spacer(Modifier.height(6.dp))
            Text("金币 · 永久有效", color = lux.ink2, fontSize = TypeScale.label.size, lineHeight = TypeScale.label.line)
        }
    }
}

/** 钱包卡的装饰：同心波纹环 + 波纹带 + 径向高光，纯几何、无品牌图形。 */
@Composable
private fun LuxOrnament(modifier: Modifier = Modifier) {
    val lux = LocalLuxPalette.current
    Canvas(modifier) {
        val c = center
        val r = size.minDimension * 0.62f
        // 径向高光：左上角一束淡金。
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(lux.gold.copy(alpha = 0.14f), Color.Transparent),
                center = c,
                radius = r,
            ),
            radius = r,
            center = c,
        )
        // 同心波纹环。
        var ring = r
        while (ring > r * 0.25f) {
            drawCircle(color = lux.line, radius = ring, center = c, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1f))
            ring -= r * 0.18f
        }
        // 波纹带：一条横穿中心的细线。
        drawLine(color = lux.line, start = androidx.compose.ui.geometry.Offset(0f, c.y), end = androidx.compose.ui.geometry.Offset(size.width, c.y), strokeWidth = 1f)
    }
}

/**
 * 转账支票：左到右拖签名线，拖到头即「签收」，露出签名并盖「已收下」章。
 */
@Composable
internal fun LuxCheck(
    amount: Int,
    payee: String,
    note: String?,
    modifier: Modifier = Modifier,
    onSigned: () -> Unit,
) {
    val lux = LocalLuxPalette.current
    var progress by remember { mutableFloatStateOf(0f) }
    var signed by remember { mutableStateOf(false) }
    var fired by remember { mutableStateOf(false) }
    LaunchedEffect(signed) {
        if (signed && !fired) {
            fired = true
            onSigned()
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Brush.linearGradient(listOf(lux.bg, lux.bg2)))
            .border(SizeTokens.hairline, lux.line, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 11.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("收款人", color = lux.ink2, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
            Spacer(Modifier.weight(1f))
            Text(payee, color = lux.ink, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
        }
        Spacer(Modifier.height(Space.lg))
        Row(verticalAlignment = Alignment.Bottom) {
            GoldText(text = formatCoin(amount), fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(Space.xs))
            Text("金币", color = lux.ink2, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
        }
        if (note != null) {
            Spacer(Modifier.height(Space.sm))
            Text(note, color = lux.ink2, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
        }
        Spacer(Modifier.height(Space.lg))
        // 签名线：左到右拖，clip 从左揭开签名。
        Box(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .pointerInput(signed) {
                    if (!signed) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, drag ->
                                change.consume()
                                progress = (progress + drag / size.width).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                signed = progress >= 1f
                                if (!signed) progress = 0f
                            },
                        )
                    }
                },
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(lux.line)
                    .align(Alignment.BottomCenter),
            )
            Text(
                text = "签名",
                color = lux.ink2,
                fontSize = TypeScale.label.size,
                lineHeight = TypeScale.label.line,
                modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 4.dp),
            )
            // 手写签名：从左侧按进度揭开。
            Text(
                text = payee,
                color = lux.ink,
                fontSize = 23.sp,
                lineHeight = 24.sp,
                fontFamily = LilySign,
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 2.dp)
                    .drawWithContent {
                        clipRect(left = 0f, right = size.width * progress) { this@drawWithContent.drawContent() }
                    },
            )
            if (!signed) {
                Text(
                    text = "在签名线上从左拖到右",
                    color = lux.ink2,
                    fontSize = TypeScale.label.size,
                    lineHeight = TypeScale.label.line,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.Center).fillMaxWidth(),
                )
            }
        }
        if (signed) {
            Spacer(Modifier.height(Space.sm))
            Row {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(Radius.pill))
                        .border(SizeTokens.hairline, lux.gold, RoundedCornerShape(Radius.pill))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("已收下", color = lux.gold, fontSize = TypeScale.label.size, lineHeight = TypeScale.label.line)
                }
            }
        }
    }
}

/**
 * 礼盒：按住右边的丝带往外拖，拉开蝴蝶结，露出里面的金币。
 */
@Composable
internal fun LuxGiftBox(
    modifier: Modifier = Modifier,
    onOpened: () -> Unit,
) {
    val lux = LocalLuxPalette.current
    var progress by remember { mutableFloatStateOf(0f) }
    var opened by remember { mutableStateOf(false) }
    var fired by remember { mutableStateOf(false) }
    LaunchedEffect(opened) {
        if (opened && !fired) {
            fired = true
            onOpened()
        }
    }
    val lidLift: Dp = (14 * progress).dp
    Box(
        modifier = modifier
            .size(width = 180.dp, height = 150.dp)
            .pointerInput(opened) {
                if (!opened) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, drag ->
                            change.consume()
                            progress = (progress + drag / size.width).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            opened = progress >= 0.85f
                            if (!opened) progress = 0f
                        },
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // 盒身。
        Box(
            Modifier
                .size(120.dp)
                .clip(RoundedCornerShape(Radius.md))
                .background(lux.bg2)
                .border(SizeTokens.hairline, lux.line, RoundedCornerShape(Radius.md)),
            contentAlignment = Alignment.Center,
        ) {
            // 竖向丝带。
            Box(Modifier.fillMaxHeight().width(22.dp).background(lux.gold.copy(alpha = 0.5f)))
            if (opened) {
                Box(
                    Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(Brush.radialGradient(listOf(lux.goldHi, lux.gold, lux.goldLo))),
                )
            }
        }
        // 盒盖：随进度上抬。
        Box(
            Modifier
                .offset(y = -lidLift)
                .size(120.dp, 34.dp)
                .clip(RoundedCornerShape(topStart = Radius.md, topEnd = Radius.md))
                .background(lux.bg)
                .border(SizeTokens.hairline, lux.line, RoundedCornerShape(topStart = Radius.md, topEnd = Radius.md)),
        ) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(lux.gold),
            )
        }
        // 丝带把手：往右拖。
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = (58 + 34 * progress).dp, y = 18.dp)
                .size(16.dp)
                .clip(CircleShape)
                .background(lux.gold),
        )
        if (!opened) {
            Text(
                "按住丝带往外拉",
                color = lux.ink2,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 2.dp),
            )
        }
    }
}
