package dev.lily.app.ui

import dev.lily.app.session.ChatItem

/** Fold only adjacent diagnostic entries. Questions, failures and replies always remain visible. */
internal sealed class TimelineRow {
    abstract val id: Any
    data class Message(val item: ChatItem) : TimelineRow() { override val id = item.id }
    data class Process(val entries: List<ChatItem.Progress>) : TimelineRow() { override val id = entries.first().id }
}

internal fun chatTimeline(items: List<ChatItem>): List<TimelineRow> = buildList {
    val pending = mutableListOf<ChatItem.Progress>()
    fun flush() {
        if (pending.isNotEmpty()) { add(TimelineRow.Process(pending.toList())); pending.clear() }
    }
    items.forEach { item ->
        // 通话只显示一条事件，不把逐句通话内容带进普通聊天。
        if (item is ChatItem.Progress) pending += item else { flush(); add(TimelineRow.Message(item)) }
    }
    flush()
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
    // 只要回音已经占了一行（包括空音频的语音合成占位），底部「正在输入」就必须消失，
    // 否则会同时出现两个三点气泡。
    return rows.drop(lastMine + 1).none { row ->
        row is TimelineRow.Message &&
            (senderKey(row.item) == 1 || row.item is ChatItem.Question)
    }
}
