package com.jarves.mh.outlaw.agents

import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.StopReason

/**
 * 0.2.7 item 2 (Guest, Nov 9: « pourquoi il ne répond pas avec des emoji, par exemple 👀 quand… »). The agent's lifecycle
 * reaction on the person's message, ported from Buzz (block/buzz @2bbaa06, Apache-2.0):
 * crates/buzz-acp/src/pool.rs L5054 « Two-phase lifecycle visible to users: 👀 seen — event was queued and an agent will
 * handle it; 💬 working — agent is actively prompting », crates/buzz-acp/src/lib.rs L842 (👀 added at queue-push time,
 * before any model call) and queue.rs reaction_target_id (the reaction sits on the visible original message).
 * Buzz clears both at the end; Guest asked for the end state to stay, so it becomes ✅ done, ❌ failed, ✋ waiting for
 * the person's go-ahead. Derived from the thread itself (no store), so it survives the app being killed and restored.
 * An emoji the agent chose itself (```outlaw-react```, [AgentReactions]) is content and wins over ✅.
 * These are agent status / content reactions, not interface strings: [ALL] is the explicit allow-list.
 */
object AgentStatusReactions {
    const val SEEN = "👀"
    const val WORKING = "💬"
    const val DONE = "✅"
    const val FAILED = "❌"
    const val WAITING = "✋"
    val ALL = setOf(SEEN, WORKING, DONE, FAILED, WAITING)

    /** The ends that are not a failure: the person stopped it, or the line dropped and the turn resumed by itself. */
    private val notFailures = setOf(StopReason.USER)

    fun failed(reply: ChatMessage): Boolean {
        val last = reply.workItems.lastOrNull() ?: return false
        return last.kind == ActivityKind.STOPPED && last.stopReason != null && last.stopReason !in notFailures &&
            last.stopReason !in com.jarves.mh.session.AgyDropRecovery.DROP_STOPS
    }

    /**
     * Person's message id → its lifecycle reaction. [running]: a turn is in progress for the last person message;
     * [working]: it already produced something (a step, a word); [waiting]: it waits for the person's approval.
     */
    fun of(messages: List<ChatMessage>, running: Boolean, working: Boolean = false, waiting: Boolean = false): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var pending: String? = null
        for (m in messages) {
            if (m.fromUser) { if (!m.auto) pending = m.id; continue }
            if (m.welcome) continue
            val target = pending ?: continue
            out[target] = when {
                failed(m) -> FAILED
                // The loop stopped after 3 failures and asks the person (LoopGuards.FailStreak): it waits for them.
                (m.text.startsWith(com.jarves.mh.outlaw.agent.LoopGuards.ASK_PREFIX) || m.text.startsWith(com.jarves.mh.outlaw.agent.LoopGuards.LEGACY_ASK_PREFIX)) && m.text.trimEnd().endsWith("?") -> WAITING
                else -> DONE
            }
            pending = null
        }
        val lastPerson = messages.lastOrNull { it.fromUser && !it.auto }?.id
        // The turn in progress belongs to the person's last message (its reply may already be streaming in).
        if (running && lastPerson != null) out[lastPerson] = when {
            waiting -> WAITING
            working -> WORKING
            else -> SEEN
        }
        return out
    }

    /** The reaction shown on a person's bubble: the agent's own emoji (content) first, else its lifecycle state. */
    fun shown(content: String?, status: String?): String? = when {
        status != null && status != DONE -> status
        content != null -> content
        else -> status
    }
}
