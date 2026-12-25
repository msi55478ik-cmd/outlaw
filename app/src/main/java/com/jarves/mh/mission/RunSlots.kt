package com.jarves.mh.mission

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Lane N (ADR 0003, DESIGN_DOC §4.6, review B3): ONE run slot, held by the mission whose agent CLI is alive,
 * whether it is Running or Parked (blocked on an approval / andon answer; the hook keeps the CLI alive up to
 * [parkTimeoutMs] = 600 s). While a mission is Parked nothing else starts. Answering, refusing or the timeout
 * resumes the SAME mission in the SAME slot — so there is never a second live CLI.
 *
 * Pure state machine (no Android, no coroutines in its logic, injectable clock), thread-safe, so the UI, the
 * foreground service and a later background runner (lane R) drive the same instance.
 */
class RunSlots(
    private val clock: () -> Long = System::currentTimeMillis,
    val parkTimeoutMs: Long = PARK_TIMEOUT_MS,
) : RunSlotPort {
    sealed interface Slot {
        data object Free : Slot
        data class Held(val missionId: String, val phase: Phase, val since: Long) : Slot
    }

    sealed interface Phase {
        data object Running : Phase
        data class Parked(val askId: String, val parkedAt: Long) : Phase
    }

    /** What happened to a parked ask, for the caller's log / notification. */
    enum class Resume { Answered, Refused, TimedOut }

    private val _slot = MutableStateFlow<Slot>(Slot.Free)
    override val slot: StateFlow<Slot> = _slot.asStateFlow()

    /** Every transition, oldest first, capped (tests, diagnostics). */
    private val history = ArrayDeque<String>()

    override val holder: String? get() = (_slot.value as? Slot.Held)?.missionId
    override val isFree: Boolean get() = _slot.value is Slot.Free

    /** True when [missionId] may start (or continue) a turn now. */
    @Synchronized
    override fun canStart(missionId: String): Boolean = when (val s = _slot.value) {
        Slot.Free -> true
        is Slot.Held -> s.missionId == missionId && s.phase is Phase.Running
    }

    /** Takes the slot for [missionId]; false when another mission holds it (Running OR Parked). Idempotent. */
    @Synchronized
    override fun acquire(missionId: String): Boolean {
        when (val s = _slot.value) {
            Slot.Free -> {
                set(Slot.Held(missionId, Phase.Running, clock()), "acquire $missionId")
                return true
            }
            is Slot.Held -> return s.missionId == missionId
        }
    }

    /** The holder's CLI is now waiting on [askId]. Ignored (false) for a mission that does not hold the slot. */
    @Synchronized
    override fun park(missionId: String, askId: String): Boolean {
        val s = _slot.value as? Slot.Held ?: return false
        if (s.missionId != missionId) return false
        if ((s.phase as? Phase.Parked)?.askId == askId) return true
        set(s.copy(phase = Phase.Parked(askId, clock())), "park $missionId $askId")
        return true
    }

    /**
     * The person answered (or refused) [askId]: the same mission resumes in the same slot. Returns false when
     * [missionId] is not the parked holder — answering never starts anything.
     */
    @Synchronized
    override fun answer(missionId: String, askId: String?, allowed: Boolean): Boolean {
        val s = _slot.value as? Slot.Held ?: return false
        val p = s.phase as? Phase.Parked ?: return false
        if (s.missionId != missionId || (askId != null && p.askId != askId)) return false
        set(s.copy(phase = Phase.Running), "resume $missionId ${if (allowed) Resume.Answered else Resume.Refused}")
        return true
    }

    /**
     * The 600 s rule: a parked ask with no answer is refused by the hook and the CLI goes on (or ends) in the
     * same slot. Call from any clock tick; returns the mission that resumed, or null.
     */
    @Synchronized
    override fun tick(): String? {
        val s = _slot.value as? Slot.Held ?: return null
        val p = s.phase as? Phase.Parked ?: return null
        if (clock() - p.parkedAt < parkTimeoutMs) return null
        set(s.copy(phase = Phase.Running), "resume ${s.missionId} ${Resume.TimedOut}")
        return s.missionId
    }

    /** The holder's CLI exited (finished, failed, stopped). Ignored for anyone else. */
    @Synchronized
    override fun release(missionId: String): Boolean {
        val s = _slot.value as? Slot.Held ?: return false
        if (s.missionId != missionId) return false
        set(Slot.Free, "release $missionId")
        return true
    }

    /** The mission state the slot implies for [missionId], or null when it does not hold the slot. */
    fun stateOf(missionId: String, step: Int = 1, stepCount: Int? = null, verb: String? = null): MissionState? {
        val s = _slot.value as? Slot.Held ?: return null
        if (s.missionId != missionId) return null
        return when (val p = s.phase) {
            Phase.Running -> MissionState.Running(step, stepCount, verb)
            is Phase.Parked -> MissionState.Parked(p.askId)
        }
    }

    @Synchronized
    fun history(): List<String> = history.toList()

    private fun set(next: Slot, note: String) {
        _slot.value = next
        history.addLast(note)
        while (history.size > 64) history.removeFirst()
    }

    companion object {
        /** The approval hook keeps the CLI alive this long, then refuses (hooks/ApprovalProtocol). */
        /** OUTLAW 0.2.2 B2: the hooks' own card wait (30 min, ApprovalProtocol.WAIT_SECONDS). */
        const val PARK_TIMEOUT_MS = com.jarves.mh.hooks.ApprovalProtocol.WAIT_SECONDS * 1000L
    }
}

/**
 * The queue side of the slot (ADR 0009, 0.5 split): FIFO, the runner takes the next entry ONLY when the slot is
 * free. Generic over the entry type so the 0.4 `QueuedFollowUp` (schema unchanged) and a later 0.6 entry share it.
 */
class SlotGatedQueue<T>(private val slots: RunSlotPort, private val missionOf: (T) -> String?) {
    /**
     * The entry to start now, or null: nothing while any mission holds the slot, Running or Parked. An entry of
     * the holder itself also waits (it is a follow-up for after the current turn).
     */
    fun next(queue: List<T>, online: Boolean): T? {
        if (!online || !slots.isFree) return null
        return queue.firstOrNull()
    }

    /** « En file · attend ta réponse à Build »: the parked holder that makes [entry] wait, else null. */
    fun waitingOnAnswer(entry: T): String? {
        val s = slots.slot.value as? RunSlots.Slot.Held ?: return null
        if (s.phase !is RunSlots.Phase.Parked) return null
        return s.missionId.takeIf { it != missionOf(entry) }
    }
}
