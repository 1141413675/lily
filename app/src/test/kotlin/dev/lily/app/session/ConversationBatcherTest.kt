package dev.lily.app.session

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationBatcherTest {
    private val batchers = mutableListOf<ConversationBatcher>()

    private fun batcher(batch: ConversationBatcher): ConversationBatcher =
        batch.also { batchers += it }

    @After
    fun stopBatchers() = batchers.forEach { it.stop() }

    @Test
    fun messagesDuringDebounceJoinOneBatch() = runTest {
        val flushed = mutableListOf<List<Long>>()
        val batcher = batcher(ConversationBatcher(
            scope = this,
            onFlush = { flushed += it.rowIds },
        ))
        batcher.enqueue(1)
        advanceTimeBy(800)
        batcher.enqueue(2)
        advanceTimeBy(800)
        batcher.enqueue(3)
        advanceTimeBy(1_499)
        assertEquals(emptyList(), flushed)
        advanceTimeBy(2)
        advanceUntilIdle()
        assertEquals(listOf(listOf(1L, 2L, 3L)), flushed)
    }

    @Test
    fun nextBatchWaitsUntilCurrentFlushFinishes() = runTest {
        val flushed = mutableListOf<List<Long>>()
        var release: (() -> Unit)? = null
        val batcher = batcher(ConversationBatcher(
            scope = this,
            debounceMs = 100,
            onFlush = { batch ->
                flushed += batch.rowIds
                if (batch.rowIds == listOf(1L)) {
                    suspendCancellableCoroutine<Unit> { cont ->
                        release = { cont.resumeWith(Result.success(Unit)) }
                    }
                }
            },
        ))
        batcher.enqueue(1)
        advanceTimeBy(150)
        advanceUntilIdle()
        assertEquals(listOf(listOf(1L)), flushed)
        batcher.enqueue(2)
        advanceTimeBy(500)
        assertEquals(listOf(listOf(1L)), flushed)
        release?.invoke()
        advanceTimeBy(150)
        advanceUntilIdle()
        assertEquals(listOf(listOf(1L), listOf(2L)), flushed)
    }

    @Test
    fun waitsForAsrButDoesNotBlockForever() = runTest {
        val flushed = mutableListOf<List<Long>>()
        var ready = false
        val batcher = batcher(ConversationBatcher(
            scope = this,
            debounceMs = 100,
            readyTimeoutMs = 1_000,
            pollMs = 20,
            onFlush = { flushed += it.rowIds },
        ))
        batcher.enqueue(1) { ready }
        advanceTimeBy(500)
        runCurrent()
        assertTrue(flushed.isEmpty())
        advanceTimeBy(1_100)
        runCurrent()
        assertEquals(listOf(listOf(1L)), flushed)
    }

    @Test
    fun drainPendingReturnsOnlyWaitingRows() = runTest {
        val batcher = batcher(ConversationBatcher(this, onFlush = {}, debounceMs = 10_000))
        batcher.enqueue(1)
        batcher.enqueue(2)
        assertEquals(listOf(1L, 2L), batcher.drainPending())
        assertTrue(batcher.drainPending().isEmpty())
    }
}
