package dev.lily.app

import java.util.concurrent.atomic.AtomicInteger

/** 主动开口、钩子看门狗、做梦与墙钟闹钟的重排；从 AppGraph 主文件拆出。 */
/**
 * 让每个开主动的角色各自看一次情境。
 *
 * [onDone] 在所有人都看完之后调用：闹钟要在那之后重排，
 * 否则重排时读到的还是「检查之前」的处境与频率。
 */
internal fun AppGraph.checkProactiveAgents(onDone: () -> Unit = {}) {
    // 被拉黑的人都先摘出去：回音的主动消息不该在拉黑之后还发进来。
    val engines = agentDirectory.profiles.value
        .filter { it.deletedAt == null && !it.blocked && it.relation.proactive }
        .mapNotNull { profile -> conversation(profile.id)?.proactive }
    if (engines.isEmpty()) {
        onDone()
        return
    }
    val remaining = AtomicInteger(engines.size)
    engines.forEach { engine ->
        engine.check(dev.lily.app.relationship.ProactiveSource.ALARM) {
            if (remaining.decrementAndGet() == 0) onDone()
        }
    }
}

/**
 * 看门狗的一趟：只问到期该问的事。
 *
 * 跟主动开口分开：回音答应了要问，就不能等到下一轮主动开口那么久。
 *
 * 闹钟在这趟做完之后才重排：这一趟可能把钩子问掉了，也可能把它挪到了
 * 更晚——重排时看到的是「问完之后的账」，不是「正要问的账」。
 */
internal fun AppGraph.checkHooks() {
    val engines = agentDirectory.profiles.value
        .filter { it.deletedAt == null && !it.blocked }
        .mapNotNull { profile -> conversation(profile.id)?.proactive }
    if (engines.isEmpty()) {
        runCatching { hookScheduler.schedule() }
        return
    }
    // 每个角色做完各自的那一趟就重排一次闹钟：重排时读到的是「问完之后的账」。
    // schedule() 本身是幂等的（先取消再定），多个角色都排也不打架。
    engines.forEach { engine ->
        engine.checkHooks { runCatching { hookScheduler.schedule() } }
    }
}

/**
 * 最近一条钩子什么时候到期；没有挂着的钩子就是 null。
 *
 * 到期的时间可能已经过去了（刚打开 App、或上一趟没问成）。这时不能定在「现在」：
 * 闹钟会立刻响、立刻又定在「现在」，一直空转。所以过期的一律按
 * [HookStore.RETRY_DELAY_MS] 之后算——想马上试的那一次由 [rearmSchedules] 直接叫，
 * 不靠闹钟。
 *
 * 主动开关关着的角色不算：回音不开口，答应了的事也先不问。
 */
internal fun AppGraph.nextHookDueAt(): Long? {
    val now = System.currentTimeMillis()
    val due = agentDirectory.profiles.value
        .filter { it.deletedAt == null && !it.blocked && it.relation.proactive }
        .flatMap { profile -> hookStoreFor(profile.id).pending().map { it.effectiveDueAt() } }
    val earliest = due.minOrNull() ?: return null
    return if (earliest > now) earliest else now + dev.lily.app.relationship.HookStore.RETRY_DELAY_MS
}

/** 有没有已经到期、还没问的钩子。 */
private fun AppGraph.hasOverdueHook(): Boolean {
    val now = System.currentTimeMillis()
    return agentDirectory.profiles.value
        .filter { it.deletedAt == null && !it.blocked }
        .any { hookStoreFor(it.id).due(now).isNotEmpty() }
}

internal fun AppGraph.runDueDreams() {
    agentDirectory.profiles.value
        .filter { it.deletedAt == null && !it.blocked }
        .forEach { profile -> conversation(profile.id)?.dream?.runIfDue() }
}

/** 系统改时区 / 改时间后，按新的本地时间重排墙钟闹钟（23:30 做梦、主动检查、钩子看门狗）。 */
fun AppGraph.rearmSchedules() {
    agentDirectory.profiles.value.forEach { profile ->
        runCatching { conversation(profile.id)?.recoverProactiveTrace() }
        runCatching { conversation(profile.id)?.dream?.schedule() }
    }
    runCatching { proactiveScheduler.schedule() }
    runCatching { hookScheduler.schedule() }
    // 打开 App 时已经有到期没问的钩子（上回被杀在半路、或刚过点）：现在就试一次。
    // 闹钟那边对过期的一律推后，不然会空转；这第一下得由这里直接叫。
    if (hasOverdueHook()) checkHooks()
}
