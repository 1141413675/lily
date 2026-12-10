package dev.lily.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CardGiftcard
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.lily.app.AppGraph
import dev.lily.app.persona.AgentDirectory
import dev.lily.app.wallet.MoneyStore
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 金币模块的页面栈。 */
internal enum class MoneyPage { CHECKIN, WALLET, TOPUP, MALL, MALL_ITEM }

private val hmFmt = DateTimeFormatter.ofPattern("HH:mm")
private val mdFmt = DateTimeFormatter.ofPattern("M 月 d 日")

/** 时间显示：今天/昨天带时刻，更早只给月日。 */
internal fun moneyTime(at: Long): String {
    val zone = ZoneId.systemDefault()
    val dt = Instant.ofEpochMilli(at).atZone(zone)
    val date = dt.toLocalDate()
    val today = LocalDate.now()
    return when (date) {
        today -> "今天 " + dt.format(hmFmt)
        today.minusDays(1) -> "昨天 " + dt.format(hmFmt)
        else -> dt.format(mdFmt)
    }
}

/**
 * 金币模块的自包含入口：签到 / 钱包 / 充值 / 商场 / 商品。
 * 从「我的 → 金币」进入，内部用一个小页面栈兜住二级页的往返。
 */
@Composable
internal fun MoneyHub(
    graph: AppGraph,
    start: MoneyPage,
    onClose: () -> Unit,
) {
    val peerName = graph.agentName(AgentDirectory.PRIMARY_ID).ifBlank { "小满" }
    var stack by remember { mutableStateOf(listOf(start)) }
    var item by remember { mutableStateOf<MoneyStore.Product?>(null) }
    val current = stack.last()
    val back: () -> Unit = {
        if (stack.size > 1) stack = stack.dropLast(1) else onClose()
    }
    BackHandler(onBack = back)
    when (current) {
        MoneyPage.CHECKIN -> CheckInScreen(onBack = back)
        MoneyPage.WALLET -> WalletScreen(
            onBack = back,
            onTopUp = { stack = stack + MoneyPage.TOPUP },
            onMall = { stack = stack + MoneyPage.MALL },
        )
        MoneyPage.TOPUP -> TopUpScreen(onBack = back)
        MoneyPage.MALL -> MallScreen(
            peerName = peerName,
            onBack = back,
            onItem = { item = it; stack = stack + MoneyPage.MALL_ITEM },
        )
        MoneyPage.MALL_ITEM -> item?.let { MallItemScreen(it, peerName, onBack = back) }
    }
}

private enum class DayState { ON, TODAY, PLAIN }

@Composable
private fun CheckInScreen(onBack: () -> Unit) {
    val state by MoneyStore.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    val today = LocalDate.now()
    val done = state.lastCheckIn == today
    val weekOn = state.streak % 7
    val labels = listOf("一", "二", "三", "四", "五", "六", "日")

    LilySubpage(title = "签到", onBack = onBack) {
        LilySection {
            LilyCard {
                Column(Modifier.fillMaxWidth().padding(Space.xl)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            "${state.streak}",
                            color = palette.gold,
                            fontSize = TypeScale.display.size,
                            lineHeight = TypeScale.display.line,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "天连续签到",
                            color = palette.ink2,
                            fontSize = TypeScale.caption.size,
                            lineHeight = TypeScale.caption.line,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                    Spacer(Modifier.height(Space.lg))
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        labels.forEachIndexed { i, label ->
                            val day = when {
                                i < weekOn -> DayState.ON
                                i == weekOn && !done -> DayState.TODAY
                                else -> DayState.PLAIN
                            }
                            DayCell(label, day, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(Space.lg))
                    LilyButton(
                        onClick = { MoneyStore.checkIn() },
                        enabled = !done,
                        text = if (done) "今日已签到" else "今日签到",
                    )
                    Spacer(Modifier.height(Space.sm))
                    Text(
                        "每天 +10 金币 · 连续 7 天再 +20",
                        color = palette.ink3,
                        fontSize = TypeScale.caption.size,
                        lineHeight = TypeScale.caption.line,
                    )
                }
            }
        }
        LilySection("规则") {
            LilyList {
                LilyRow("每天 0 点刷新", showChevron = false)
                LilyRow("连续 7 天额外 +20", showChevron = false)
                LilyRow("断签从第 1 天重新计", showChevron = false)
            }
        }
    }
}

@Composable
private fun DayCell(label: String, state: DayState, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    val lux = LocalLuxPalette.current
    val bg = when (state) {
        DayState.ON -> lux.bg
        DayState.TODAY -> Color.Transparent
        DayState.PLAIN -> palette.surface2
    }
    val border = when (state) {
        DayState.ON -> lux.gold
        DayState.TODAY -> lux.gold
        DayState.PLAIN -> palette.line
    }
    val fg = when (state) {
        DayState.ON -> lux.gold
        DayState.TODAY -> lux.gold
        DayState.PLAIN -> palette.ink3
    }
    Box(
        modifier
            .aspectRatio(1f)
            .clip(CircleShape)
            .background(bg)
            .border(SizeTokens.hairline, border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = TypeScale.caption.size, lineHeight = TypeScale.caption.line)
    }
}

@Composable
private fun WalletScreen(
    onBack: () -> Unit,
    onTopUp: () -> Unit,
    onMall: () -> Unit,
) {
    val state by MoneyStore.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    LilySubpage(title = "钱包", onBack = onBack) {
        LilySection {
            LuxCard(state.balance)
            Spacer(Modifier.height(Space.lg))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                LilyButton(onClick = onTopUp, text = "充值", modifier = Modifier.weight(1f))
                LilySecondaryButton(onClick = onMall, text = "商场", modifier = Modifier.weight(1f))
            }
        }
        LilySection("明细") {
            LilyList {
                state.ledger.forEach { entry ->
                    LilyRow(
                        title = entry.title,
                        subtitle = moneyTime(entry.at),
                        showChevron = false,
                        trailing = {
                            Text(
                                if (entry.delta >= 0) "+${formatCoin(entry.delta)}" else formatCoin(entry.delta),
                                color = if (entry.delta >= 0) palette.gold else palette.ink2,
                                fontSize = TypeScale.body.size,
                                lineHeight = TypeScale.body.line,
                                fontWeight = FontWeight.Medium,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun TopUpScreen(onBack: () -> Unit) {
    val palette = LocalLilyPalette.current
    var selected by remember { mutableStateOf(68) }
    val tiers = listOf(6, 30, 68, 128, 328, 648)

    LilySubpage(title = "充值", onBack = onBack) {
        LilySection {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                tiers.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        row.forEach { amount ->
                            AmountCell(amount, selected == amount, onClick = { selected = amount }, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
        LilySection {
            LilyList {
                LilyRow("支付方式", value = "金币", showChevron = false)
            }
        }
        LilySection {
            LilyButton(
                onClick = {
                    MoneyStore.topUp(selected)
                    onBack()
                },
                text = "充值 ${formatCoin(selected)} 金币",
            )
            Spacer(Modifier.height(Space.sm))
            Text(
                "充值成功后金币立即到账。",
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun AmountCell(amount: Int, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    val lux = LocalLuxPalette.current
    Box(
        modifier
            .height(SizeTokens.rowDouble)
            .clip(RoundedCornerShape(Radius.md))
            .background(if (selected) lux.bg else palette.surface2)
            .border(SizeTokens.hairline, if (selected) lux.gold else palette.line, RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "${formatCoin(amount)} 金币",
            color = if (selected) lux.gold else palette.ink,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun MallScreen(
    peerName: String,
    onBack: () -> Unit,
    onItem: (MoneyStore.Product) -> Unit,
) {
    val state by MoneyStore.state.collectAsStateWithLifecycle()
    val palette = LocalLilyPalette.current
    var category by remember { mutableStateOf("全部") }
    val categories = listOf("全部", "花", "饰品", "道具")
    val products = if (category == "全部") state.products else state.products.filter { it.category == category }

    LilySubpage(
        title = "商场",
        onBack = onBack,
        action = {
            Text(
                "${formatCoin(state.balance)} 金币",
                color = palette.gold,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
            )
        },
    ) {
        LilySection {
            Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                categories.forEach { cat ->
                    LilyChip(selected = category == cat, onClick = { category = cat }, label = cat)
                }
            }
        }
        LilySection {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                products.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        row.forEach { product ->
                            ProductTile(product, onClick = { onItem(product) }, modifier = Modifier.weight(1f))
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun ProductTile(product: MoneyStore.Product, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val palette = LocalLilyPalette.current
    Column(
        modifier
            .clip(RoundedCornerShape(Radius.md))
            .background(palette.surface)
            .border(SizeTokens.hairline, palette.line, RoundedCornerShape(Radius.md))
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(Radius.sm))
                .background(palette.surface2),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.CardGiftcard,
                contentDescription = null,
                tint = palette.gold,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.height(Space.sm))
        Text(
            product.name,
            color = palette.ink,
            fontSize = TypeScale.body.size,
            lineHeight = TypeScale.body.line,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            "${formatCoin(product.price)} 金币",
            color = palette.gold,
            fontSize = TypeScale.caption.size,
            lineHeight = TypeScale.caption.line,
        )
    }
}

@Composable
private fun MallItemScreen(
    product: MoneyStore.Product,
    peerName: String,
    onBack: () -> Unit,
) {
    val palette = LocalLilyPalette.current
    LilySubpage(title = product.name, onBack = onBack) {
        LilySection {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(Radius.md))
                    .background(palette.surface2),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.CardGiftcard,
                    contentDescription = null,
                    tint = palette.gold,
                    modifier = Modifier.size(56.dp),
                )
            }
            Spacer(Modifier.height(Space.xl))
            Text(
                product.name,
                color = palette.ink,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(Space.xs))
            Text(
                "${formatCoin(product.price)} 金币",
                color = palette.gold,
                fontSize = TypeScale.headline.size,
                lineHeight = TypeScale.headline.line,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(Space.sm))
            Text(
                product.desc,
                color = palette.ink2,
                fontSize = TypeScale.body.size,
                lineHeight = TypeScale.body.line,
            )
            Spacer(Modifier.height(Space.xl))
            LilyButton(
                onClick = {
                    MoneyStore.sendGift(AgentDirectory.PRIMARY_ID, product.id)
                    onBack()
                },
                text = "送给$peerName",
            )
            Spacer(Modifier.height(Space.sm))
            Text(
                "送出后不能收回。",
                color = palette.ink3,
                fontSize = TypeScale.caption.size,
                lineHeight = TypeScale.caption.line,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
