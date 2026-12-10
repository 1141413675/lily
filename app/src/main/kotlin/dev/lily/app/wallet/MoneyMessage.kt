package dev.lily.app.wallet

/**
 * 一条「钱」消息：转账或礼物。只做界面不落盘，[MoneyStore] 进程内按会话 id 存着。
 * 会作为 [dev.lily.app.ui.TimelineRow.Money] 合并进聊天时间轴，样式与普通气泡区分开。
 */
data class MoneyMessage(
    val id: String,
    val kind: Kind,
    val mine: Boolean,
    /** 金额：转账是用户输入的整数，礼物是商品价格。 */
    val amount: Int,
    /** 礼物的商品名；转账不带名字，用金额做主体。 */
    val name: String,
    val status: Status,
    /** 转账备注；礼物不带备注。 */
    val note: String?,
    val at: Long,
    /** 发送那一刻聊天流里的最后一条消息 id：聊天页据此把卡片插回原位，而不是永远追加在末尾。 */
    val anchorId: Long? = null,
) {
    enum class Kind { TRANSFER, GIFT }
    enum class Status {
        /** 待对方收下 / 待我收下（收到的转账和礼物初始态）。 */
        PENDING,
        /** 转账已收下。 */
        ACCEPTED,
        /** 转账已退回。 */
        REFUNDED,
        /** 礼物已打开。 */
        OPENED,
        /** 自己发出去的：不可收回，只展示「已送出」。 */
        SENT,
    }

    /** 卡片右上角的状态小字，按收发与种类给可读文案。 */
    val statusLabel: String
        get() = when {
            mine -> "已送出"
            kind == Kind.TRANSFER -> when (status) {
                Status.PENDING -> "待收下"
                Status.ACCEPTED -> "已收下"
                Status.REFUNDED -> "已退回"
                else -> "已送出"
            }
            else -> when (status) {
                Status.PENDING -> "待打开"
                Status.OPENED -> "已打开"
                else -> "已送出"
            }
        }
}
