package dev.lily.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CardGiftcard
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.wallet.MoneyMessage
import dev.lily.app.wallet.MoneyStore

/**
 * 聊天的送礼 / 转账弹层与全页，以及收下 / 打开 / 退回 / 详情。
 * 钱只做界面不落盘，动作统一走 [MoneyStore]，消息以 [TimelineRow.Money] 并进聊天流。
 */

/** 聊天「+」→ 礼物：四列礼物品，底部余额与去商场。 */
@Composable
internal fun GiftPickSheet(
    conversationId: String,
    peerName: String,
    onDismiss: () -> Unit,
    onGoMall: () -> Unit,
    anchorId: Long? = null,
) {
    val state by MoneyStore.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    var selected by remember { mutableStateOf(state.products.firstOrNull()?.id) }
    LilySheet(onDismiss = onDismiss, title = "送礼物") {
        LilyButton(
            onClick = {
                selected?.let { MoneyStore.sendGift(conversationId, it, anchorId) }
                onDismiss()
            },
            enabled = selected != null,
            text = "送出",
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Space.lg))
        Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
            state.products.chunked(4).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    row.forEach { product ->
                        GiftCell(
                            product = product,
                            selected = selected == product.id,
                            onClick = { selected = product.id },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        Spacer(Modifier.height(Space.xl))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "金币 ${formatCoin(state.balance)}",
                color = palette.gold,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
            Spacer(Modifier.weight(1f))
            LilySecondaryButton(onClick = onGoMall, text = "去商场")
        }
    }
}

@Composable
private fun GiftCell(
    product: MoneyStore.Product,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLilyPalette.current
    Column(
        modifier
            .clip(RoundedCornerShape(Radius.sm))
            .background(if (selected) palette.surface2 else palette.surface)
            .border(
                SizeTokens.hairline,
                if (selected) palette.gold else palette.line,
                RoundedCornerShape(Radius.sm),
            )
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Radius.sm))
                .background(palette.surface3),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.CardGiftcard,
                contentDescription = null,
                tint = palette.gold,
                modifier = Modifier.size(22.dp),
            )
            if (selected) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(palette.gold),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Check,
                        contentDescription = null,
                        tint = palette.bg,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(Space.xs))
        Text(
            product.name,
            color = palette.ink,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "${formatCoin(product.price)} 金币",
            color = palette.gold,
            fontSize = TypeScale.label.size,
            lineHeight = TypeScale.label.line,
            maxLines = 1,
        )
    }
}

/** 聊天「+」→ 转账：收款人 + 金额 + 备注 + 付款方式，转出走二次确认。 */
@Composable
internal fun TransferScreen(
    graph: AppGraph,
    conversationId: String,
    peerName: String,
    onBack: () -> Unit,
    anchorId: Long? = null,
) {
    val state by MoneyStore.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    var amountText by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val amount = amountText.toIntOrNull() ?: 0
    val balance = state.balance
    val canSend = amount in 1..balance

    LilySubpage(title = "转账", onBack = onBack) {
        LilySection {
            LilyCard {
                Row(
                    Modifier.fillMaxWidth().padding(Space.xl),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.lg),
                ) {
                    PortraitAvatar(graph, SizeTokens.avatarRow, store = graph.portrait)
                    Column {
                        Text(
                            peerName,
                            color = palette.ink,
                            fontSize = TypeScale.body.size,
                            lineHeight = TypeScale.body.line,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            "金币 ${formatCoin(balance)}",
                            color = palette.ink3,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                        )
                    }
                }
            }
        }
        LilySection {
            Text(
                "转账金额",
                color = palette.ink3,
                fontSize = TypeScale.label.size,
                lineHeight = TypeScale.label.line,
            )
            Row(
                Modifier.fillMaxWidth().padding(top = Space.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = amountText,
                    onValueChange = { v -> if (v.length <= 6 && v.all { it.isDigit() }) amountText = v },
                    textStyle = TextStyle(
                        color = palette.ink,
                        fontSize = 34.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    cursorBrush = SolidColor(palette.accent),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        Box {
                            if (amountText.isEmpty()) {
                                Text(
                                    "0",
                                    color = palette.ink3,
                                    fontSize = 34.sp,
                                    lineHeight = 40.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            inner()
                        }
                    },
                )
                Text(
                    "金币",
                    color = palette.ink2,
                    fontSize = TypeScale.caption.size,
                    lineHeight = TypeScale.caption.line,
                )
                Spacer(Modifier.width(Space.sm))
                LilyGhostButton(onClick = { amountText = balance.toString() }, text = "全部")
            }
            Spacer(Modifier.height(Space.sm))
            HorizontalDivider(color = palette.line)
        }
        LilySection {
            LilyTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注（选填）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        LilySection {
            LilyList {
                LilyRow("付款方式", value = "金币余额", showChevron = false)
            }
        }
        LilySection {
            LilyButton(onClick = { confirm = true }, enabled = canSend, text = "转出")
            Spacer(Modifier.height(Space.sm))
            Text(
                "转出后不能收回。",
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
    if (confirm) {
        TransferConfirmSheet(
            peerName = peerName,
            amount = amount,
            onDismiss = { confirm = false },
            onConfirm = {
                confirm = false
                MoneyStore.sendTransfer(conversationId, amount, note.ifBlank { null }, anchorId)
                onBack()
            },
        )
    }
}

@Composable
private fun TransferConfirmSheet(
    peerName: String,
    amount: Int,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySheet(onDismiss = onDismiss, title = "转给 $peerName") {
        GoldText(text = formatCoin(amount), fontSize = 28.sp, lineHeight = 34.sp)
        Spacer(Modifier.height(Space.sm))
        Text(
            "转出后不能收回。",
            color = palette.ink2,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
        )
        Spacer(Modifier.height(Space.xl))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            LilySecondaryButton(onClick = onDismiss, text = "取消", modifier = Modifier.weight(1f))
            LilyDangerButton(onClick = onConfirm, text = "转出", modifier = Modifier.weight(1f))
        }
    }
}

/** 点聊天里的支票：在签名线上从左拖到右签收，没签之前可退回。 */
@Composable
internal fun TransferReceiveSheet(
    conversationId: String,
    message: MoneyMessage,
    peerName: String,
    onDismiss: () -> Unit,
    onRefund: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySheet(onDismiss = onDismiss, title = "$peerName 转给你") {
        LuxCheck(
            amount = message.amount,
            payee = "你",
            note = message.note,
            onSigned = {
                MoneyStore.acceptTransfer(conversationId, message.id)
                onDismiss()
            },
        )
        Spacer(Modifier.height(Space.lg))
        Text(
            "在签名线上从左拖到右，签收这张支票",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Space.lg))
        LilyList {
            LilyRow("备注", value = message.note ?: "—", showChevron = false)
            LilyRow("时间", value = moneyTime(message.at), showChevron = false)
        }
        Spacer(Modifier.height(Space.sm))
        LilyDangerTextButton(
            onClick = onRefund,
            text = "退回",
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

/** 点聊天里的礼盒：按住丝带往外拖拉开蝴蝶结，打开后入账，可回礼。 */
@Composable
internal fun GiftReceiveSheet(
    conversationId: String,
    message: MoneyMessage,
    peerName: String,
    onDismiss: () -> Unit,
    onReply: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySheet(onDismiss = onDismiss, title = "$peerName 送你的礼物") {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            LuxGiftBox(
                onOpened = {
                    MoneyStore.openGift(conversationId, message.id)
                    onDismiss()
                },
            )
        }
        Spacer(Modifier.height(Space.lg))
        Text(
            "按住右边的丝带往外拖，拉开蝴蝶结",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(Space.lg))
        LilyList {
            LilyRow("礼物", value = message.name, showChevron = false)
            LilyRow("价格", value = "${formatCoin(message.amount)} 金币", showChevron = false)
            LilyRow("时间", value = moneyTime(message.at), showChevron = false)
        }
        Spacer(Modifier.height(Space.sm))
        LilyTextButton(
            onClick = onReply,
            text = "回礼",
            modifier = Modifier.align(Alignment.CenterHorizontally),
        )
    }
}

/** 退回确认：说清金额去哪、会怎样，确认键用危险色。 */
@Composable
internal fun TransferRefundSheet(
    conversationId: String,
    message: MoneyMessage,
    peerName: String,
    onDismiss: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySheet(onDismiss = onDismiss, title = "退回这笔转账") {
        Text(
            "${formatCoin(message.amount)} 金币会退回给 $peerName。",
            color = palette.ink,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
        )
        Spacer(Modifier.height(Space.sm))
        Text(
            "退回后不能恢复。",
            color = palette.ink3,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
        )
        Spacer(Modifier.height(Space.xl))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            LilySecondaryButton(onClick = onDismiss, text = "取消", modifier = Modifier.weight(1f))
            LilyDangerButton(
                onClick = {
                    MoneyStore.refundTransfer(conversationId, message.id)
                    onDismiss()
                },
                text = "退回",
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 已送出 / 已收下 / 已退回的钱消息详情，只读。 */
@Composable
internal fun MoneyInfoSheet(
    message: MoneyMessage,
    peerName: String,
    onDismiss: () -> Unit,
) {
    val isGift = message.kind == MoneyMessage.Kind.GIFT
    val title = when {
        message.mine -> if (isGift) "送出的礼物" else "转出的金币"
        isGift -> "$peerName 送你的礼物"
        else -> "$peerName 转给你"
    }
    LilySheet(onDismiss = onDismiss, title = title) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            ChatMoneyMessage(message = message, peerName = peerName, onClick = {})
        }
        if (message.note != null && message.kind == MoneyMessage.Kind.TRANSFER) {
            Spacer(Modifier.height(Space.lg))
            LilyList {
                LilyRow("备注", value = message.note, showChevron = false)
            }
        }
        if (!message.mine) {
            Spacer(Modifier.height(Space.lg))
            LilyList {
                LilyRow("时间", value = moneyTime(message.at), showChevron = false)
            }
        }
    }
}
