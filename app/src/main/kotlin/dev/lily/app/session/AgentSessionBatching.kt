package dev.lily.app.session

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

/** 输入批次：等待语音/图片就绪、串行提交、忙闲状态。 */
internal fun AgentSession.enqueueInput(rowIds: List<Long>, ready: () -> Boolean = { true }): String? {
    if (rowIds.isEmpty()) return null
    return synchronized(batchLock) {
        val current = batcher ?: ConversationBatcher(scope = scope, onFlush = { batch -> flushBatch(batch) })
            .also { batcher = it }
        pendingRows += rowIds
        updateBusy()
        var key: String? = null
        rowIds.forEach { key = current.enqueue(it, ready) }
        key
    }
}

internal suspend fun AgentSession.flushBatch(batch: ConversationBatcher.Batch) {
    var rowIds = batch.rowIds
    var becameActive = false
    var claimed = false
    try {
        // 外部手机任务、通话回合可能正占着运行门。批次已经脱离 debounce，
        // 不能在这里直接丢掉：等它结束后重新取行、重新组装，再进入同一个回合。
        while (true) {
            val rows = thread.batchRows(batch.key).ifEmpty {
                thread.items.value.filter { it.id in rowIds }
            }
            rowIds = rows.map { it.id }.ifEmpty { rowIds }
            val prompt = buildBatchPrompt(rows)
            val firstRowId = rows.minOfOrNull { it.id } ?: rowIds.first()
            if (prompt.isBlank()) return
            if (!becameActive) {
                beginBatch(rowIds)
                becameActive = true
            }
            val owner = claim()
            if (owner != null) {
                claimed = true
                turnBatchId = batch.key
                synchronized(batchLock) {
                    dispatchedBatches += batch.key
                    while (dispatchedBatches.size > 20) dispatchedBatches.remove(dispatchedBatches.first())
                }
                val finalPrompt = withPendingImageNotes(batch.key, prompt)
                try {
                    startTurnAndAwait(firstRowId, owner) {
                        agent()?.handleTurn(batch.key, finalPrompt, listener, stopSignal)
                            ?: throw IllegalStateException(texts.notConfigured)
                    }
                } finally {
                    finishBatch(rowIds)
                    becameActive = false
                }
                return
            }
            // 没抢到门：继续算作 active，等待期间不会被当成空闲或重复执行。
            delay(50)
        }
    } catch (e: CancellationException) {
        // stop() 会取消等待运行门的调度协程；还没进入模型的输入必须保留重试入口。
        if (!claimed) thread.markBatchFailed(batch.key)
        throw e
    } finally {
        if (becameActive) finishBatch(rowIds)
    }
}

internal fun AgentSession.beginBatch(rowIds: List<Long>) = synchronized(batchLock) {
    pendingRows.removeAll(rowIds.toSet())
    activeBatches++
    updateBusy()
}

internal fun AgentSession.finishBatch(rowIds: List<Long>) = synchronized(batchLock) {
    pendingRows.removeAll(rowIds.toSet())
    activeBatches = (activeBatches - 1).coerceAtLeast(0)
    updateBusy()
}

internal fun AgentSession.updateBusy() {
    val waiting = synchronized(batchLock) { pendingRows.isNotEmpty() || activeBatches > 0 }
    val answering = running.get()
    _answering.value = answering
    _inputPending.value = waiting
    _busy.value = waiting || answering
}

internal fun AgentSession.setTurnId(rowId: Long, turnId: String) {
    val item = thread.items.value.firstOrNull { it.id == rowId } ?: return
    val updated = when (item) {
        is ChatItem.User -> item.copy(turnId = turnId)
        is ChatItem.UserVoice -> item.copy(turnId = turnId)
        is ChatItem.UserSticker -> item.copy(turnId = turnId)
        is ChatItem.UserImage -> item.copy(turnId = turnId)
        else -> null
    }
    if (updated != null) thread.replace(rowId, updated)
}
