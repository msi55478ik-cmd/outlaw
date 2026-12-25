package com.jarves.mh.atelier

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * beta3 (Guest 2026-10-24 15:54 PDT, chantier 5): files an agent proposes in `.outlaw-harness/harness/` (rules/, skills/,
 * tools/…) while self-improvement is OFF are kept PENDING — never deleted — and the chat shows « Activer
 * l'auto-amélioration & tester sur le banc ». Activating turns self-improvement on, queues them as ONE proposal and runs
 * the existing bench; nothing is kept without the bench and the person's card, as before.
 */
class StudioPendingStore(private val clock: () -> Long = System::currentTimeMillis) {
    data class Pending(val summary: String, val files: Map<String, String?>, val atMillis: Long) {
        /** How many files the agent proposed (a deletion counts too). */
        val count: Int get() = files.size
    }

    private val _state = MutableStateFlow<Pending?>(null)
    val state: StateFlow<Pending?> = _state.asStateFlow()
    private val _hidden = MutableStateFlow(false)
    /** « Plus tard » hides the card until the agent proposes again; the files stay pending. */
    val hidden: StateFlow<Boolean> = _hidden.asStateFlow()

    /** Keeps [files] (relative to harness/; null = a deletion), merged over what was already pending. */
    @Synchronized
    fun keep(summary: String, files: Map<String, String?>): Pending {
        val merged = LinkedHashMap(_state.value?.files.orEmpty()).apply { putAll(files) }
        val p = Pending(summary.ifBlank { _state.value?.summary.orEmpty() }.take(200), merged, clock())
        _state.value = p
        _hidden.value = false
        return p
    }

    /** What the folder must show: the active harness with the pending files on top (a pending deletion hides the file). */
    fun overlay(active: Map<String, String>): Map<String, String> {
        val p = _state.value ?: return active
        val out = LinkedHashMap(active)
        p.files.forEach { (rel, text) -> if (text == null) out.remove(rel) else out[rel] = text }
        return out
    }

    fun hide() { _hidden.value = true }

    /** Takes the pending set (activation); null when none. */
    @Synchronized
    fun take(): Pending? = _state.value.also { _state.value = null; _hidden.value = false }
}

/** The app's one pending store, and the activation the wiring registers (self-improvement on + bench). */
object StudioPending {
    val store = StudioPendingStore()

    /** Set by the engine wiring: turns self-improvement on, queues the pending files, runs the bench; returns its words. */
    @Volatile
    var activate: (suspend () -> String)? = null
}
