package com.jarves.mh.outlaw.devtools

import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolContext

/**
 * What a tool's approval card showed for one call, kept from [record] (the tool's preview) to [take] (its run) — RV-H7b
 * MUST 1. Call ids are NOT unique: OpenAiChatCodec mints `call_1` again for every id-less response, the loop mints
 * `call_<step>_<n>` per loop, and h4's sub-agents run child loops over the parent's own tool instances. And a tool
 * cannot see a card being refused, timing out or cancelled, so such an entry is never taken by a run. Therefore:
 * - the key is the run + the call id + the exact arguments, so a later call with another action, url or selector never
 *   finds an older entry, even under a reused id;
 * - when the same key is recorded again, the two values are [merge]d to the NARROWER one (never widened: a re-preview
 *   after the page moved cannot raise a level, and a stale wider entry cannot outrank the card just shown);
 * - an entry older than [ttlMs] (the longest a card can wait for a tap, plus the preview's own bound) is dead;
 * - at most [max] entries are kept (oldest dropped first).
 * A missing entry means "no card was shown": the caller falls back to the narrowest level a no-card call can have.
 */
class CallLedger<V : Any>(
    private val merge: (old: V, new: V) -> V,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val max: Int = 128,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry<V>(val value: V, val at: Long)

    private val entries = object : LinkedHashMap<String, Entry<V>>(32, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry<V>>?): Boolean = size > max
    }

    /** Records what the card shows for [call] and returns the value to show (the merged, narrower one). */
    fun record(context: ToolContext, call: ToolCall, value: V): V = synchronized(entries) {
        val now = clock()
        prune(now)
        val key = keyOf(context, call)
        val old = entries.remove(key)?.value
        val kept = if (old == null) value else merge(old, value)
        entries[key] = Entry(kept, now)
        kept
    }

    /** The value the card showed for [call], consumed (one run per card); null when no live card was recorded. */
    fun take(context: ToolContext, call: ToolCall): V? = synchronized(entries) {
        val now = clock()
        prune(now)
        entries.remove(keyOf(context, call))?.value
    }

    val size: Int get() = synchronized(entries) { entries.size }

    private fun prune(now: Long) {
        val it = entries.values.iterator()
        while (it.hasNext()) if (now - it.next().at > ttlMs) it.remove()
    }

    companion object {
        /** The longest a card can wait for a tap (ApprovalProtocol.WAIT_SECONDS) + ToolGate's preview bound + a margin. */
        val DEFAULT_TTL_MS: Long = ApprovalProtocol.WAIT_SECONDS * 1000L + ToolGate.DEFAULT_PREVIEW_TIMEOUT_MS + 30_000L

        fun keyOf(context: ToolContext, call: ToolCall): String = context.runId + "\u0000" + call.id + "\u0000" + call.argumentsJson
    }
}
