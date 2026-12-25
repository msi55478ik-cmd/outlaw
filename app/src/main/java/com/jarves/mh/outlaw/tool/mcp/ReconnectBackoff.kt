package com.jarves.mh.outlaw.tool.mcp

/**
 * v22-mcp R2 (critic 1-S2): a server that does not start is not retried on every tools/list and tools/call. After a failure
 * it waits [baseMs], then twice as long after each further failure, never more than [capMs]; a success, or a change of
 * the server's own config (a new [key]), starts it fresh. [clock] is milliseconds from any fixed origin (injectable so the
 * timing is tested with a fake clock).
 *
 * v22-mcp R3 (critic R2 S-4): a server that started and then died is a failure too. [connected] marks a server live again
 * WITHOUT forgetting its failures: one that keeps dying soon after each start keeps doubling its wait, and only one that
 * stayed up for [stableMs] starts fresh. [succeeded] still forgets at once.
 */
class ReconnectBackoff(
    private val clock: () -> Long,
    val baseMs: Long = 5_000,
    val capMs: Long = 5 * 60_000,
    val stableMs: Long = 60_000,
) {
    private class State(var failures: Int, var nextAt: Long, var reason: String, var upSince: Long? = null)

    private val states = HashMap<String, State>()

    /** True when [key] may be tried now (never failed, or its wait is over). */
    @Synchronized fun due(key: String): Boolean = states[key]?.let { clock() >= it.nextAt } ?: true

    /** Records a failure; returns how long [key] now waits before the next try. */
    @Synchronized fun failed(key: String, reason: String): Long {
        val s = states.getOrPut(key) { State(0, 0, reason) }
        val up = s.upSince
        if (up != null && clock() - up >= stableMs) s.failures = 0
        s.upSince = null
        s.failures++
        s.reason = reason
        val wait = delayFor(s.failures)
        s.nextAt = clock() + wait
        return wait
    }

    @Synchronized fun succeeded(key: String) { states.remove(key) }

    /** [key] is live (called on every listing while it runs): forgotten once it has stayed up [stableMs]. */
    @Synchronized fun connected(key: String) {
        val s = states[key] ?: return
        val now = clock()
        val up = s.upSince ?: now.also { s.upSince = it }
        if (now - up >= stableMs) states.remove(key)
    }

    /** The last failure reason of each key still waiting (for the status shown to the person). */
    @Synchronized fun waiting(): Map<String, String> {
        val now = clock()
        return states.filterValues { now < it.nextAt }.mapValues { it.value.reason }
    }

    /** Forgets keys no longer configured (a removed or edited server). */
    @Synchronized fun retain(keys: Set<String>) { states.keys.retainAll(keys) }

    fun delayFor(failures: Int): Long {
        if (failures <= 0) return 0
        val shift = (failures - 1).coerceAtMost(30)
        val d = baseMs shl shift
        return if (d <= 0 || d > capMs) capMs else d
    }
}
