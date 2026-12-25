package com.jarves.mh.outlaw.run

/**
 * F5 S7: Antigravity takes its model from one global setting (no per-run flag). A routine's model is applied for its run
 * only: [begin] remembers the person's own choice, [end] (the run let the bridge go) puts it back — unless the person
 * picked another model meanwhile, which is then kept.
 *
 * F5 R3 S-R2-2: the person's choice is also written to [store] at [begin], so a process death mid-routine does not make
 * the routine's model the person's: [restoreAfterRestart] (at the next start, no routine live) puts it back once.
 */
class RoutineModelSwap(
    private val current: () -> String,
    private val apply: (String) -> Unit,
    private val store: Store? = null,
) {
    /** Where the (saved, applied) pair outlives the process. */
    interface Store {
        fun save(saved: String, applied: String)
        fun load(): Pair<String, String>?
        fun clear()
    }

    private var saved: String? = null
    private var applied: String? = null

    @Synchronized fun begin(model: String?) {
        val m = model?.takeIf { it.isNotBlank() } ?: return
        val now = current()
        if (m == now) return
        if (saved == null) saved = now
        applied = m
        saved?.let { s -> runCatching { store?.save(s, m) } }
        apply(m)
    }

    @Synchronized fun end() {
        val s = saved ?: return
        val a = applied
        saved = null
        applied = null
        runCatching { store?.clear() }
        if (current() == a && s != a) apply(s)
    }

    /** F5 R3 S-R2-2: once, at start: a routine's model left by a process death goes back to the person's own. */
    @Synchronized fun restoreAfterRestart() {
        if (saved != null) return
        val (s, a) = runCatching { store?.load() }.getOrNull() ?: return
        runCatching { store?.clear() }
        if (current() == a && s != a) apply(s)
    }
}
