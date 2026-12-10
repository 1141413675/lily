package dev.lily.app.ui

import dev.lily.app.session.ChatItem
import dev.lily.app.wallet.MoneyMessage

/** Fold only adjacent diagnostic entries. Questions, failures and replies always remain visible. */
internal sealed class TimelineRow {
    abstract val id: Any
    data class Message(val item: ChatItem) : TimelineRow() { override val id = item.id }
    data class Process(val entries: List<ChatItem.Progress>) : TimelineRow() { override val id = entries.first().id }
    /** 转账 / 礼物：与普通气泡分开渲染，钱不落盘、不走 [dev.lily.app.session.AgentSession]。 */
    data class Money(val message: MoneyMessage) : TimelineRow() { override val id = message.id }
}

internal fun chatTimeline(items: List<ChatItem>, money: List<MoneyMessage> = emptyList()): List<TimelineRow> = buildList {
    val pending = mutableListOf<ChatItem.Progress>()
    fun flush() {
        if (pending.isNotEmpty()) { add(TimelineRow.Process(pending.toList())); pending.clear() }
    }
    // 钱消息带着「发送那一刻聊天流里最后一条消息」的锚点，插回它之后的位置，
    // 否则新消息一进来，转账和礼物就会一直沉在屏幕最下面。
    val placed = mutableSetOf<String>()
    fun addMoney(list: List<MoneyMessage>) {
        list.sortedBy { it.at }.forEach { placed += it.id; add(TimelineRow.Money(it)) }
    }
    val anchored = money.filter { it.anchorId != null }.groupBy { it.anchorId }
    // 没有锚点的（演示数据或锚点已失效）统一兜底，最后再补进末尾。
    val orphaned = money.filter { it.anchorId == null }
    items.forEach { item ->
        // 通话只显示一条事件，不把逐句通话内容带进普通聊天。
        if (item is ChatItem.Progress) pending += item else { flush(); add(TimelineRow.Message(item)) }
        addMoney(anchored[item.id].orEmpty())
    }
    flush()
    addMoney(orphaned)
    addMoney(money.filter { it.id !in placed })
}

/**
 * 角色这一轮开口了没有：只看「我最后一条消息之后」有没有角色的话。
 *
 * 用来决定「正在输入」还显不显示。角色的回复一落进列表就让位——
 * 语音回复时那条气泡自己会显示「正在准备声音」的三个点，
 * 两套点同时出现会让人以为有两件事在发生。
 */
internal fun awaitingReply(rows: List<TimelineRow>): Boolean {
    val lastMine = rows.indexOfLast { it is TimelineRow.Message && senderKey(it.item) == 0 }
    if (lastMine < 0) return false
    // 只要她已经占了一行（包括空音频的语音合成占位），底部「正在输入」就必须消失，
    // 否则会同时出现两个三点气泡。
    return rows.drop(lastMine + 1).none { row ->
        row is TimelineRow.Message &&
            (senderKey(row.item) == 1 || row.item is ChatItem.Question)
    }
}
