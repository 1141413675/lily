package dev.lily.app.relationship

import dev.lily.api.MemoryStore
import dev.lily.api.Note
import dev.lily.app.storage.Persistence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId

/**
 * Reads and writes [Relationship] through the existing [MemoryStore] (`relationship/profile.md`).
 * Every change is persisted immediately; a write failure keeps the in-memory value and is reported
 * to [Persistence] (with retry), never thrown into a chat turn.
 */
class RelationshipStore(
    private val memory: MemoryStore,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    private val _state = MutableStateFlow(Relationship(since = nowDate()))
    val state: StateFlow<Relationship> = _state.asStateFlow()

    private val lock = Mutex()
    private var loaded = false

    suspend fun load(): Relationship = lock.withLock { loadLocked() }

    /** 记忆被彻底清空后同步丢掉内存里的关系；下一次读取会按空记忆重新建一份。 */
    suspend fun reset() = lock.withLock {
        loaded = false
        _state.value = Relationship(since = nowDate())
    }

    /** Persists [transform]'s result; the memory write is best effort. */
    suspend fun update(transform: (Relationship) -> Relationship): Relationship = lock.withLock {
        val next = transform(if (loaded) _state.value else loadLocked())
            .let { if (it.since.isBlank()) it.copy(since = nowDate()) else it }
        _state.value = next
        persist(RelationshipFormat.toNote(next))
        next
    }

    /** 写关系档案；失败报到全局提示，内存值保留，用户可重试。 */
    private suspend fun persist(note: Note) {
        val key = "memory:${note.permalink}"
        try {
            memory.write(note)
            Persistence.resolved(key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Persistence.failed(key, "记忆保存", e, retry = { retryWrite(note) })
        }
    }

    private fun retryWrite(note: Note) {
        val key = "memory:${note.permalink}"
        scope.launch {
            try {
                memory.write(note)
                Persistence.resolved(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Persistence.failed(key, "记忆保存", e, retry = { retryWrite(note) })
            }
        }
    }

    /** Called from the session's utterance hook for every user message; never blocks the turn. */
    fun record(role: String, text: String) {
        if (role != "user" || text.isBlank()) return
        scope.launch {
            runCatching {
                update { current ->
                    val now = clock()
                    // 普通聊天也更新心情：先按自然缓和后的心情判，再叠这一句。
                    val reading = MoodRules.classify(
                        text,
                        MoodRules.effective(current.mood, current.moodAt, now),
                        now,
                    )
                    current.copy(
                        previousContactAt = current.lastContactAt,
                        interactions = current.interactions + 1,
                        lastContactAt = now,
                        mood = reading?.first ?: current.mood,
                        moodBasis = reading?.second ?: current.moodBasis,
                        moodAt = if (reading != null) now else current.moodAt,
                    )
                }
            }
        }
    }

    suspend fun setAddress(address: String) = update { it.copy(address = address.trim().ifEmpty { Relationship.DEFAULT_ADDRESS }) }

    suspend fun addMoment(text: String) {
        val value = text.trim()
        if (value.isEmpty()) return
        update { if (value in it.sharedMoments) it else it.copy(sharedMoments = it.sharedMoments + value) }
    }

    suspend fun removeMoment(text: String) = update { it.copy(sharedMoments = it.sharedMoments - text) }

    suspend fun addTopic(text: String) {
        val value = text.trim()
        if (value.isEmpty()) return
        update {
            it.copy(openTopics = it.openTopics + OpenTopic(value, nowDate()))
        }
    }

    suspend fun removeTopic(topic: OpenTopic) = update { it.copy(openTopics = it.openTopics - topic) }

    /**
     * 回音自己在聊天里挖到的一段共同经历。
     *
     * 跟 [addMoment] 的区别只有两条：判重按"说的还是那天那件事"（不要求字面一样），
     * 并且有上限——档案是给人回头的，不是流水账。
     */
    suspend fun rememberMoment(text: String) {
        val value = BondRules.clean(text) ?: return
        update { current ->
            if (current.sharedMoments.any { BondRules.same(it, value) }) current
            else current.copy(sharedMoments = BondRules.keep(current.sharedMoments + value, BondRules.MAX_MOMENTS))
        }
    }

    /**
     * 他自己说"以后再说"的一件事。
     *
     * 判重只看还没问过的：同一件事他再提一次，等于又悬起来一次，该重新记。
     */
    suspend fun rememberTopic(text: String) {
        val value = BondRules.clean(text) ?: return
        update { current ->
            val live = current.openTopics.any { it.followedOn == null && BondRules.same(it.text, value) }
            if (live) current
            else current.copy(openTopics = BondRules.keepTopics(current.openTopics + OpenTopic(value, nowDate())))
        }
    }

    suspend fun addHabit(name: String) {
        val value = name.trim()
        if (value.isEmpty()) return
        update {
            if (it.habits.any { habit -> habit.name == value }) it
            else it.copy(habits = it.habits + Habit(value, addedOn = nowDate()))
        }
    }

    suspend fun checkIn(name: String) = update { relationship ->
        relationship.copy(habits = relationship.habits.map { if (it.name == name) it.copy(lastDoneOn = nowDate()) else it })
    }

    suspend fun removeHabit(name: String) = update { it.copy(habits = it.habits.filterNot { habit -> habit.name == name }) }

    /** Raises one stage when the counters allow it; otherwise keeps the value. */
    suspend fun upgrade() = update { relationship ->
        val today = Dates.of(clock(), zone)
        val next = relationship.tier + 1
        if (RelationshipTiers.canUpgradeTo(relationship.tier, next, relationship.interactions, relationship.daysKnown(today))) {
            relationship.copy(tier = next)
        } else {
            relationship
        }
    }

    /** Always allowed: the user can step back one stage. */
    suspend fun rollback() = update { it.copy(tier = (it.tier - 1).coerceAtLeast(0)) }

    /** Mood is inferred at call time and reused for a while, so it does not change every turn. */
    suspend fun setMood(mood: String, basis: String, at: Long) =
        update { it.copy(mood = mood, moodBasis = basis, moodAt = at) }

    /** Late-night missed call: one opening after [at] (next morning), handled by the proactive engine. */
    suspend fun scheduleGreeting(at: Long) = update { it.copy(pendingGreetingAt = at) }

    /** 这次决定不去提昨晚没接到的电话：把待办清掉，不留一个永远挂着的问候。 */
    suspend fun clearGreeting() = update { it.copy(pendingGreetingAt = 0) }

    /** 生日/纪念日选择沉默也算处理过：同一天不再反复考虑。 */
    suspend fun markOccasion(date: String) = update { it.copy(lastOccasionOn = date) }

    /** Records one proactive opening and marks the followed-up topic / nudged habit. */
    suspend fun markProactive(
        now: Long,
        topic: OpenTopic?,
        habit: Habit?,
        clearGreeting: Boolean = false,
        occasionOn: String = "",
    ) = update { relationship ->
        val today = Dates.text(now, zone)
        relationship.copy(
            lastProactiveAt = now,
            proactiveDate = today,
            proactiveCount = if (relationship.proactiveDate == today) relationship.proactiveCount + 1 else 1,
            pendingGreetingAt = if (clearGreeting) 0 else relationship.pendingGreetingAt,
            lastOccasionOn = occasionOn.ifEmpty { relationship.lastOccasionOn },
            openTopics = if (topic == null) relationship.openTopics else relationship.openTopics.map {
                if (it.text == topic.text && it.notedOn == topic.notedOn) it.copy(followedOn = today) else it
            },
            habits = if (habit == null) relationship.habits else relationship.habits.map {
                if (it.name == habit.name) it.copy(lastNudgedOn = today) else it
            },
        )
    }

    private suspend fun loadLocked(): Relationship {
        if (loaded) return _state.value
        val note = runCatching { memory.read(Relationship.PERMALINK) }.getOrNull()
        val relationship = if (note == null) {
            Relationship(since = nowDate()).also { initial ->
                persist(RelationshipFormat.toNote(initial))
            }
        } else {
            RelationshipFormat.fromNote(note).let { if (it.since.isBlank()) it.copy(since = nowDate()) else it }
        }
        _state.value = relationship
        loaded = true
        return relationship
    }

    private fun nowDate(): String = Dates.text(clock(), zone)
}
