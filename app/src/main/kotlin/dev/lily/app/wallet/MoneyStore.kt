package dev.lily.app.wallet

import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 钱的进程内状态：余额、签到、收支明细、商品目录、按会话分的转账/礼物消息。
 * 只做界面不落盘——重启后回到初始状态，也不接任何支付。
 */
object MoneyStore {

    data class Ledger(
        val title: String,
        val sub: String,
        val delta: Int,
        val at: Long,
    )

    data class Product(
        val id: String,
        val name: String,
        val price: Int,
        val desc: String,
        val category: String,
    )

    data class State(
        val balance: Int = 1280,
        val streak: Int = 12,
        val lastCheckIn: LocalDate? = null,
        val ledger: List<Ledger> = defaultLedger(),
        val products: List<Product> = defaultProducts(),
        val messages: Map<String, List<MoneyMessage>> = emptyMap(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    fun messagesFor(conversationId: String): List<MoneyMessage> =
        _state.value.messages[conversationId].orEmpty()

    /** 签到：同一天只算一次；隔天断签重来，连续 7 天额外 +20。返回这次是否成功签上。 */
    fun checkIn(): Boolean {
        val now = LocalDate.now()
        val cur = _state.value
        if (cur.lastCheckIn == now) return false
        val streak = if (cur.lastCheckIn == now.minusDays(1)) cur.streak + 1 else 1
        val bonus = if (streak % 7 == 0) 20 else 10
        _state.update { s ->
            s.copy(
                balance = s.balance + bonus,
                streak = streak,
                lastCheckIn = now,
                ledger = listOf(Ledger("每日签到", "连续 $streak 天", bonus, System.currentTimeMillis())) + s.ledger,
            )
        }
        return true
    }

    /** 充值：只内存加余额，不接支付。 */
    fun topUp(amount: Int) {
        _state.update { s ->
            s.copy(
                balance = s.balance + amount,
                ledger = listOf(Ledger("金币充值", "+$amount 金币", amount, System.currentTimeMillis())) + s.ledger,
            )
        }
    }

    /** 送礼物：扣余额，往会话里塞一条我发出的礼物消息。[anchorId] 是发送时聊天流里最后一条消息的 id。 */
    fun sendGift(conversationId: String, productId: String, anchorId: Long? = null) {
        val product = _state.value.products.firstOrNull { it.id == productId } ?: return
        _state.update { s ->
            val msg = MoneyMessage(
                id = UUID.randomUUID().toString(),
                kind = MoneyMessage.Kind.GIFT,
                mine = true,
                amount = product.price,
                name = product.name,
                status = MoneyMessage.Status.SENT,
                note = null,
                at = System.currentTimeMillis(),
                anchorId = anchorId,
            )
            s.copy(
                balance = (s.balance - product.price).coerceAtLeast(0),
                ledger = listOf(Ledger(product.name, "送给小满", -product.price, msg.at)) + s.ledger,
                messages = s.messages + (conversationId to (s.messages[conversationId].orEmpty() + msg)),
            )
        }
    }

    /** 转账：扣余额，往会话里塞一条我发出的转账消息。[anchorId] 是发送时聊天流里最后一条消息的 id。 */
    fun sendTransfer(conversationId: String, amount: Int, note: String?, anchorId: Long? = null) {
        _state.update { s ->
            val msg = MoneyMessage(
                id = UUID.randomUUID().toString(),
                kind = MoneyMessage.Kind.TRANSFER,
                mine = true,
                amount = amount,
                name = "",
                status = MoneyMessage.Status.SENT,
                note = note,
                at = System.currentTimeMillis(),
                anchorId = anchorId,
            )
            s.copy(
                balance = (s.balance - amount).coerceAtLeast(0),
                ledger = listOf(Ledger("转账给小满", note ?: "金币转账", -amount, msg.at)) + s.ledger,
                messages = s.messages + (conversationId to (s.messages[conversationId].orEmpty() + msg)),
            )
        }
    }

    /** 收下收到的转账：余额增加并记一笔。 */
    fun acceptTransfer(conversationId: String, messageId: String) {
        mutateStatus(conversationId, messageId, MoneyMessage.Status.ACCEPTED) { msg ->
            Ledger("收到转账", "来自小满", msg.amount, System.currentTimeMillis())
        }
    }

    /** 退回收到的转账。 */
    fun refundTransfer(conversationId: String, messageId: String) {
        mutateStatus(conversationId, messageId, MoneyMessage.Status.REFUNDED, null)
    }

    /** 打开收到的礼物。 */
    fun openGift(conversationId: String, messageId: String) {
        mutateStatus(conversationId, messageId, MoneyMessage.Status.OPENED, null)
    }

    private fun mutateStatus(
        conversationId: String,
        messageId: String,
        status: MoneyMessage.Status,
        ledger: ((MoneyMessage) -> Ledger)?,
    ) {
        _state.update { s ->
            val list = s.messages[conversationId].orEmpty()
            val target = list.firstOrNull { it.id == messageId } ?: return@update s
            if (target.status == status) return@update s
            val delta = if (status == MoneyMessage.Status.ACCEPTED) target.amount else 0
            val extra = ledger?.invoke(target)
            s.copy(
                balance = s.balance + delta,
                ledger = if (extra != null) listOf(extra) + s.ledger else s.ledger,
                messages = s.messages + (conversationId to list.map { if (it.id == messageId) it.copy(status = status) else it }),
            )
        }
    }

    private fun defaultLedger(): List<Ledger> {
        val now = System.currentTimeMillis()
        return listOf(
            Ledger("一束百合", "送给小满", -60, now - 4_000L),
            Ledger("收到转账", "来自小满", 120, now - 40_000L),
            Ledger("每日签到", "连续 12 天", 10, now - 86_400_000L),
        )
    }

    private fun defaultProducts(): List<Product> = listOf(
        Product("lily", "一束百合", 60, "她最喜欢的花，插在窗台能开好几天。", "花"),
        Product("scarf", "围巾", 120, "软软的羊绒，天冷了给她围上。", "饰品"),
        Product("cocoa", "热可可", 30, "一杯热乎乎的可可，配她熬夜。", "道具"),
        Product("card", "手写卡片", 20, "一张只写给她的卡片。", "道具"),
        Product("lamp", "小夜灯", 200, "暖黄的小夜灯，陪她睡觉不害怕。", "饰品"),
        Product("box", "八音盒", 320, "打开就会响起的旋律。", "饰品"),
        Product("umbrella", "雨伞", 90, "下雨天和她撑同一把伞。", "道具"),
        Product("bookmark", "书签", 15, "夹在她读到一半的那一页。", "道具"),
    )
}
