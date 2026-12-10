package dev.lily.app.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * 连续消息的批次调度器：每条消息立即入队，停顿 [debounceMs] 后进入执行队列；
 * 队列由同一个协程串行消费，所以 AI 回复期间到达的新消息只会成为下一批。
 *
 * 这里只负责批次、ready 等待与串行节奏，不知道 Agent、UI 或数据库。
 * [Input.ready] 用于语音转写、图片识别等异步输入；超过 [readyTimeoutMs] 后不再等待，
 * 由上层把尚未识别的部分按缺失处理，避免一条慢识别永久堵住整批。
 *
 * 计时完全使用协程 delay，不读系统墙钟：后台协程与虚拟时间测试看到的是同一套节奏。
 */
internal class ConversationBatcher(
    private val scope: CoroutineScope,
    private val onFlush: suspend (Batch) -> Unit,
    private val debounceMs: Long = 1_500L,
    private val readyTimeoutMs: Long = 15_000L,
    private val pollMs: Long = 50L,
) {
    data class Input(val rowId: Long, val ready: () -> Boolean)
    data class Batch(val key: String, val inputs: List<Input>) {
        val rowIds: List<Long> get() = inputs.map { it.rowId }
    }

    private class OpenBatch(val firstRowId: Long) {
        val inputs = mutableListOf<Input>()
        val key: String get() = "b:$firstRowId"
    }

    private val lock = Any()
    private val queue = ArrayDeque<Batch>()
    private var open: OpenBatch? = null
    private var timer: Job? = null
    private var timerEpoch = 0L
    private var pump: Job? = null
    private var stopped = false

    /** 加入当前开放批次；返回该批次稳定的 turn key。 */
    fun enqueue(rowId: Long, ready: () -> Boolean = { true }): String {
        val batch: OpenBatch
        synchronized(lock) {
            stopped = false
            batch = open ?: OpenBatch(rowId).also { open = it }
            batch.inputs += Input(rowId, ready)
            timer?.cancel()
            timer = null
            timerEpoch++
        }
        // 不在持有锁时 launch，避免 Unconfined 调度立刻重入 enqueue。
        val epoch = synchronized(lock) { timerEpoch }
        val job = scope.launch {
            delay(debounceMs)
            awaitReady(batch, epoch)
        }
        synchronized(lock) {
            if (open === batch && timerEpoch == epoch) timer = job
        }
        return batch.key
    }

    fun stop() {
        synchronized(lock) {
            stopped = true
            timer?.cancel()
            timer = null
            pump?.cancel()
            pump = null
        }
    }

    /** 取出尚未开始执行的行（包括已离开 debounce、在执行队列里等待的批次）。 */
    fun drainPending(): List<Long> = synchronized(lock) {
        timer?.cancel()
        timer = null
        val waiting = buildList {
            open?.inputs?.forEach { add(it.rowId) }
            queue.forEach { batch -> batch.inputs.forEach { add(it.rowId) } }
        }
        open = null
        queue.clear()
        waiting
    }

    private suspend fun awaitReady(batch: OpenBatch, epoch: Long) {
        var waited = 0L
        while (coroutineContext[Job]?.isActive == true) {
            val currentEpoch = synchronized(lock) { timerEpoch }
            if (currentEpoch != epoch || open !== batch) return
            val ready = batch.inputs.all { runCatching { it.ready() }.getOrDefault(true) }
            if (ready || waited >= readyTimeoutMs) {
                detachAndSchedule(batch, epoch)
                return
            }
            delay(pollMs)
            waited += pollMs
        }
    }

    private fun detachAndSchedule(batch: OpenBatch, epoch: Long) {
        val detached: Batch
        synchronized(lock) {
            if (stopped || open !== batch || timerEpoch != epoch) return
            open = null
            timer = null
            detached = Batch(batch.key, batch.inputs.toList())
            queue += detached
        }
        ensurePump()
    }

    private fun ensurePump() {
        synchronized(lock) {
            if (stopped || pump?.isActive == true) return
            pump = scope.launch {
                while (isActive && !stopped) {
                    val next = synchronized(lock) { queue.removeFirstOrNull() }
                    if (next == null) {
                        synchronized(lock) { pump = null }
                        return@launch
                    }
                    onFlush(next)
                }
            }
        }
    }
}
