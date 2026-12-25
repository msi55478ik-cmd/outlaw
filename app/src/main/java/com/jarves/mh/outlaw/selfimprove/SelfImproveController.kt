package com.jarves.mh.outlaw.selfimprove

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * What the « Auto-amélioration » settings section shows and does (no Android: a StateFlow the Compose section reads).
 * The OFF switch, the waiting proposals (« Tester maintenant » runs the bench, then the broker card asks « Valider »),
 * the version history with one-tap « Annuler » / « Revenir à cette version ».
 */
class SelfImproveController(
    private val store: HarnessStore,
    private val queue: ProposalQueue,
    private val improver: SelfImprover,
    private val scope: CoroutineScope,
    /** The outcome as the person reads it (production: the app's strings in the person's language; W1 i18n). */
    private val describe: (SelfImprover.Outcome) -> String = Companion::describe,
    /** Critic F4 S4: the card's line when a tap finds a test already running, or its proposal no longer waiting. */
    private val busyLine: () -> String = { "un test tourne déjà" },
    private val goneLine: () -> String = { "cette proposition n’attend plus" },
) {
    data class UiState(
        val off: Boolean = false,
        val current: Int = 0,
        val history: List<HarnessStore.Version> = emptyList(),
        val pending: List<Proposal> = emptyList(),
        val busy: Boolean = false,
        val lastResults: List<String> = emptyList(),
        /** F4 (audit B #19): per waiting proposal id, a real line diff of each file against the live harness. */
        val diffs: Map<String, List<FileDiff>> = emptyMap(),
    )

    /** One file of a proposal: [lines] is a unified diff body (« + », « − », « @@ », context « ␠ »), [removed] a deletion. */
    data class FileDiff(val path: String, val lines: List<String>, val removed: Boolean)

    // v24: every change is an atomic update — a reload on the IO thread can no longer drop a tap's line written
    // meanwhile (the race StudioOneCardTest.aTapThatCannotRunSaysWhy hit under load).
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val running = Mutex()

    init { refresh() }

    // RV-H4 SHOULD 9: every store / queue access is file I/O, so it runs on Dispatchers.IO, never on the caller's
    // thread (a Compose click is the main thread). The returned Job / Deferred lets a caller (or a test) wait.

    fun refresh(): Job = scope.launch(Dispatchers.IO) { reload() }

    private fun reload() {
        val pending = queue.list()
        val off = store.off
        val current = store.current
        val history = store.history().take(20)
        val diffs = pending.associate { p -> p.id to diffsOf(p) }
        _state.update { it.copy(off = off, current = current, history = history, pending = pending, diffs = diffs) }
    }

    private fun diffsOf(p: Proposal): List<FileDiff> = p.files.map { (rel, content) ->
        val before = runCatching { HarnessSurface.resolve(store.live, rel)?.takeIf { it.isFile }?.readText() }.getOrNull().orEmpty()
        if (content == null) FileDiff(rel, emptyList(), removed = true)
        else FileDiff(rel, compact(com.jarves.mh.outlaw.hermes.TextDiff.unified(rel, before, content).lines().drop(2).filter { it.isNotEmpty() }), removed = false)
    }

    /** Only the changed lines and [CONTEXT] lines around them; a gap is one « … » line. */
    internal fun compact(lines: List<String>): List<String> {
        val changed = lines.indices.filter { lines[it].startsWith("+") || lines[it].startsWith("-") }.toSet()
        if (changed.isEmpty()) return emptyList()
        val keep = changed.flatMap { (it - CONTEXT)..(it + CONTEXT) }.filter { it in lines.indices }.toSortedSet()
        val out = ArrayList<String>()
        var last = -1
        for (i in keep) {
            if (last >= 0 && i > last + 1 || last < 0 && i > 0) out += GAP
            out += lines[i]
            last = i
        }
        if (last < lines.lastIndex) out += GAP
        return out
    }

    fun setOff(off: Boolean): Job = scope.launch(Dispatchers.IO) { store.off = off; reload() }

    fun undoLast(): Deferred<Boolean> = scope.async(Dispatchers.IO) { store.undoLast().also { reload() } }

    fun rollback(version: Int): Deferred<Boolean> = scope.async(Dispatchers.IO) { store.rollback(version).also { reload() } }

    fun discard(id: String): Job = scope.launch(Dispatchers.IO) { queue.remove(id); reload() }

    /** « Tester maintenant »: scores every waiting proposal on the bench; each kept one asked the person first. */
    fun testNow(): Job = scope.launch {
        if (!running.tryLock()) { _state.update { it.copy(lastResults = listOf(busyLine())) }; return@launch }
        try {
            _state.update { it.copy(busy = true) }
            val results = improver.processQueue(queue).map { (p, o) -> "${p.summary.take(60)} : ${this@SelfImproveController.describe(o)}" }
            _state.update { it.copy(lastResults = results) }
        } finally {
            running.unlock()
            _state.update { it.copy(busy = false) }
            withContext(NonCancellable + Dispatchers.IO) { reload() }
        }
    }

    /** F4 (audit B #18): « Tester & appliquer » on one card: scores that proposal only. */
    fun test(id: String): Job = scope.launch {
        if (!running.tryLock()) { _state.update { it.copy(lastResults = listOf(busyLine())) }; return@launch }
        try {
            _state.update { it.copy(busy = true) }
            val r = improver.processOne(queue, id)
            // Critic F4 S4: every tap leaves a line on the card (a result, or why nothing ran).
            _state.update { it.copy(lastResults = listOf(r?.let { (p, o) -> "${p.summary.take(60)} : ${this@SelfImproveController.describe(o)}" } ?: goneLine())) }
        } finally {
            running.unlock()
            _state.update { it.copy(busy = false) }
            withContext(NonCancellable + Dispatchers.IO) { reload() }
        }
    }

    companion object {
        private const val CONTEXT = 2
        const val GAP = "…"

        fun describe(o: SelfImprover.Outcome): String = when (o) {
            SelfImprover.Outcome.Off -> "auto-amélioration coupée"
            is SelfImprover.Outcome.Refused -> "refusée (${o.why})"
            is SelfImprover.Outcome.BenchTampered -> "rejetée : ${o.why}"
            is SelfImprover.Outcome.NotBetter -> "pas meilleure (banc ${pct(o.heldOutBefore)} → ${pct(o.heldOutAfter)}, entraînement ${pct(o.heldInBefore)} → ${pct(o.heldInAfter)})"
            is SelfImprover.Outcome.Declined -> "meilleure mais pas validée par toi"
            is SelfImprover.Outcome.Kept -> "gardée : version ${o.version.n}"
            is SelfImprover.Outcome.Stale -> o.why
        }

        private fun pct(d: Double) = "${Math.round(d * 100)} %"
    }
}
