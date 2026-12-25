package com.jarves.mh.outlaw.agents

/*
 * Portions ported from Paperclip (https://github.com/paperclipai/paperclip), server/src/services/issue-execution-policy.ts
 * (DEFAULT_MAX_REVIEW_ROUNDS = 3; « Human decisions reset the round counter: the cap exists to stop unattended
 * agent↔agent ping-pong, not to limit human review »; rounds exhausted → hand the stage to the responsible human instead
 * of bouncing back) and the wake-queue rule that an agent never wakes itself. Copyright (c) 2025 Paperclip AI. Licensed
 * under the MIT License. Rewritten in Kotlin for Outlaw; see THIRD_PARTY_NOTICES.
 */

/**
 * 0.2.6 item 1 (Guest 7 nov. 14:48, « 1 » : les agents qui se parlent). Who an agent's message may wake: the person's
 * messages always wake; an agent's wakes another agent only while « Les agents peuvent s’écrire entre eux » is on, never
 * itself, and never past [maxRounds] back-and-forths between the same two agents since the person last spoke (Paperclip's
 * review-round cap). When a pair runs out, it is handed to the person ([escalations]) instead of bouncing again. The hop
 * budget of a room ([BuzzRoom.Config.agentChainBudget]) still bounds the whole chain. Pure; one per room or ticket.
 */
class AgentRelay(
    val maxRounds: Int = DEFAULT_MAX_ROUNDS,
    /** The « Les agents peuvent s’écrire entre eux » switch, read at each hop. */
    private val talk: () -> Boolean = { true },
) {
    enum class Verdict { WAKE, SELF, TALK_OFF, PING_PONG }

    private val rounds = HashMap<Set<String>, Int>()
    private val lastHop = HashMap<Set<String>, Pair<String, String>>()
    private val handed = LinkedHashSet<Set<String>>()

    /** The person spoke: every pair starts again (Paperclip: a human decision resets the round counter). */
    @Synchronized
    fun onPerson() {
        rounds.clear(); lastHop.clear(); handed.clear(); fresh.clear()
    }

    /** Whether [from]'s message may wake [to] (null [from] = the person). Read-only: [hop] records a wake. */
    @Synchronized
    fun check(from: String?, to: String): Verdict {
        if (from == null) return Verdict.WAKE
        if (from == to) return Verdict.SELF
        if (!talk()) return Verdict.TALK_OFF
        val pair = setOf(from, to)
        // Handed to the person: the pair stays quiet until the person speaks (Paperclip keeps the stage with the human).
        if (pair in handed) return Verdict.PING_PONG
        if (isReturn(pair, from, to) && (rounds[pair] ?: 0) + 1 >= maxRounds) return Verdict.PING_PONG
        return Verdict.WAKE
    }

    /** [from] woke [to]: a hop back along the pair's last one is one more round. */
    @Synchronized
    fun hop(from: String?, to: String) {
        if (from == null || from == to) return
        val pair = setOf(from, to)
        if (isReturn(pair, from, to)) rounds[pair] = (rounds[pair] ?: 0) + 1
        lastHop[pair] = from to to
    }

    /** Checks then records: true when [from]'s message wakes [to]; a pair that runs out is handed to the person once. */
    @Synchronized
    fun relay(from: String?, to: String): Boolean = when (check(from, to)) {
        Verdict.WAKE -> { hop(from, to); true }
        Verdict.PING_PONG -> { val p = setOf(from!!, to); if (handed.add(p)) fresh += p; false }
        else -> false
    }

    private val fresh = ArrayList<Set<String>>()

    /** The pairs that ran out of rounds since the last call (each once): the person decides what comes next. */
    @Synchronized
    fun escalations(): List<Set<String>> = fresh.toList().also { fresh.clear() }

    fun roundsOf(a: String, b: String): Int = synchronized(this) { rounds[setOf(a, b)] ?: 0 }

    private fun isReturn(pair: Set<String>, from: String, to: String) = lastHop[pair] == (to to from)

    companion object {
        /** Paperclip `DEFAULT_MAX_REVIEW_ROUNDS`. */
        const val DEFAULT_MAX_ROUNDS = 3
    }
}
