package com.jarves.mh.harness

/**
 * Where a message goes when the person taps Send (critique M3): straight to the agent, behind
 * the running task, or into the queue until the network is back. Queued messages leave in order,
 * one at a time, as soon as the agent is free AND the network is reachable. Pure logic.
 */
object SendGate {
    enum class Decision { START_NOW, QUEUE_WHILE_BUSY, QUEUE_UNTIL_ONLINE }

    fun decide(online: Boolean, busy: Boolean): Decision = when {
        busy -> Decision.QUEUE_WHILE_BUSY
        !online -> Decision.QUEUE_UNTIL_ONLINE
        else -> Decision.START_NOW
    }

    /** Whether the head of the queue may start now. */
    fun canDrain(online: Boolean, busy: Boolean, queued: Int): Boolean = online && !busy && queued > 0
}
