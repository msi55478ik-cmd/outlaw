package com.jarves.mh.outlaw.agent

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Steering and stopping a native run while it works (NATIVE_HARNESS.md §4, HARNESS_ALL 38, scope 22 andon). Lane H1.
 *
 * - [RunControl.steer]: the person types while the agent works; the words are queued and the loop appends them as a
 *   User turn at the NEXT tool boundary (after every reply of the current step, so the transcript stays valid for every
 *   provider), without stopping the run.
 * - [RunControl.requestStop]: a soft stop; the current tool finishes, then the run ends CANCELLED at the boundary.
 * - [Andon]: the emergency stop for every native run at once. The loop checks it at each boundary, and the bridge /
 *   RunHost also cancels the coroutines so a running shell (PRoot child) is killed immediately.
 *
 * Pure Kotlin, thread-safe: steer() is called from the UI thread while the loop drains on Dispatchers.Default.
 */
class RunControl(val runId: String) {
    private val queue = ConcurrentLinkedQueue<String>()
    private val stop = AtomicBoolean(false)
    private val _pending = MutableStateFlow(0)

    /** How many steering messages wait for the next boundary (the composer shows « sera lu à la prochaine étape »). */
    val pending: StateFlow<Int> = _pending.asStateFlow()

    private val lock = Any()
    private var closed = false

    /**
     * Queues [text] for the next tool boundary. Blank text is ignored. Returns true when queued, false when blank or when
     * the run has already taken its last look ([closeIfIdle]): the composer then sends the words as a new message.
     */
    fun steer(text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        synchronized(lock) {
            if (closed) return false
            queue.add(clean)
            _pending.value = queue.size
        }
        return true
    }

    /**
     * The run's last look before it ends: closes the control and returns true when nothing is queued; returns false
     * (control left open) when a message is waiting, so the run goes on with it. Atomic with [steer]: no word typed
     * during the end-of-run checks can be accepted and then dropped.
     */
    fun closeIfIdle(): Boolean = synchronized(lock) {
        if (queue.isNotEmpty()) false else { closed = true; true }
    }

    val isClosed: Boolean get() = synchronized(lock) { closed }

    /**
     * The run's final look at ANY exit (RV-H1b MUST): closes the control and returns everything still queued, in one step
     * under the same lock as [steer]. A word is therefore either returned here (the run hands it to the resume or back to
     * the person as unread) or refused by [steer] (false: the composer sends it as a new message), never accepted and lost.
     */
    fun closeAndDrain(): List<String> = synchronized(lock) {
        closed = true
        val out = mutableListOf<String>()
        while (true) out += queue.poll() ?: break
        _pending.value = 0
        out
    }

    /** Everything queued so far, oldest first; the queue is empty afterwards. */
    fun drain(): List<String> = synchronized(lock) {
        val out = mutableListOf<String>()
        while (true) out += queue.poll() ?: break
        _pending.value = queue.size
        out
    }

    /**
     * Soft stop. The run takes no further step after it, so from now on a steer is refused (the composer sends it as a
     * new message); words queued before the stop are handed back by the final look ([closeAndDrain]).
     */
    fun requestStop() {
        synchronized(lock) { closed = true }
        stop.set(true)
    }

    val stopRequested: Boolean get() = stop.get()
}

/** The steering text as the model sees it: clearly the person's words, given mid-run. */
object SteeringText {
    fun forModel(messages: List<String>): String = buildString {
        append("[Message de la personne pendant que tu travailles — prends-le en compte maintenant, sans recommencer ce qui est fait]")
        messages.forEach { append("\n").append(it) }
    }
}

/**
 * The andon cord: one switch that stops every native run. [pull] is idempotent; [reset] re-arms it for new runs
 * (the UI calls it when the person starts a new mission after an emergency stop).
 */
class Andon {
    private val _pulled = MutableStateFlow(false)
    val pulled: StateFlow<Boolean> = _pulled.asStateFlow()
    @Volatile private var reason: String = ""

    fun pull(why: String = "Arrêt d’urgence") {
        reason = why
        _pulled.value = true
    }

    fun reset() {
        _pulled.value = false
        reason = ""
    }

    val isPulled: Boolean get() = _pulled.value
    val why: String get() = reason
}

/** The controls of every live run, by run id (held by the bridge / RunHost). */
class RunControls {
    private val byRun = ConcurrentHashMap<String, RunControl>()

    fun open(runId: String): RunControl = byRun.getOrPut(runId) { RunControl(runId) }
    operator fun get(runId: String): RunControl? = byRun[runId]
    fun close(runId: String) { byRun.remove(runId) }
    fun all(): List<RunControl> = byRun.values.toList()
}
