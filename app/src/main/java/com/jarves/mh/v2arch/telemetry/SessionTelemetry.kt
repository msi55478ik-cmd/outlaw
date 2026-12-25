package com.jarves.mh.v2arch.telemetry

/**
 * Item 2: per-session inference telemetry — tokens in / out, tok/s, duration and the context-window gauge.
 * Fed by the coordinator's typed events (see [com.jarves.mh.v2arch.coordinator.TelemetryHub]); pure and clock-injected.
 *
 * Guest 2026-10-26 (« le compteur … ne compte pas vraiment »): the gauge shows only numbers an engine reported. The %
 * is the engine's own context report over a documented window ([ContextWindows]); the rate is reported output tokens
 * over a finished stream. Streamed text never makes either: without a report they are null and the pill hides them.
 */
data class TelemetrySnapshot(
    val sessionId: String,
    val model: String = "",
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    /** Reported output tokens per second of the last finished model stream; null until one was measured. */
    val tokensPerSecond: Double? = null,
    val durationMillis: Long = 0,
    /** The model's context window in tokens; null when no documented window is known (then no %). */
    val contextWindow: Long? = null,
    /**
     * The context size drawn: the engine's own last report, or (agy, a new session id per turn) the previous run's report
     * carried in as a seed until this run reports; null when neither.
     */
    val contextTokens: Long? = null,
    /** A context size the engine reported in THIS run (never a carried seed); the only value the next run may carry on. */
    val reportedContextTokens: Long? = null,
    /** True when [inputTokens]/[outputTokens] were estimated from the streamed text (the engine reported none). */
    val estimated: Boolean = true,
    val running: Boolean = false,
    /**
     * B4.4 gap #5: what this session's turns cost, in micro-dollars, as the engine (Claude Code's `total_cost_usd`) or
     * the price table (Gemini CLI per model) gave it; null when no turn reported a cost, or one turn had no known price
     * (a partial sum would read lower than the truth): the gauge then shows tokens only.
     */
    val costMicros: Long? = null,
) {
    /**
     * Share of the window the reported context uses, 0..1, or null: no report, no known window, or a report larger than
     * the window (then it is not a context size — never drawn as a clamped 100 %).
     */
    val contextFraction: Float?
        get() {
            val used = contextTokens ?: return null
            val window = contextWindow?.takeIf { it > 0 } ?: return null
            if (used < 0 || used > window) return null
            return (used.toDouble() / window).toFloat()
        }

    /** Whole percentage (floor) for display, or null when [contextFraction] is. */
    val contextPercent: Int? get() = contextFraction?.let { (it * 100).toInt() }
}

/** What the chat pill draws: only real numbers; [visible] is false when there is none (the pill is not drawn). */
data class TelemetryPill(val percent: Int?, val belowOne: Boolean, val fraction: Float?, val tokensPerSecond: Double?) {
    val visible: Boolean get() = percent != null || tokensPerSecond != null

    companion object {
        fun of(snapshot: TelemetrySnapshot?): TelemetryPill {
            val fraction = snapshot?.contextFraction
            val percent = snapshot?.contextPercent
            return TelemetryPill(
                percent = percent,
                belowOne = fraction != null && fraction > 0f && percent == 0,
                fraction = fraction,
                tokensPerSecond = snapshot?.tokensPerSecond?.takeIf { it > 0.0 && it.isFinite() },
            )
        }
    }
}

class SessionTelemetry(
    val sessionId: String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var startedAt = -1L
    private var endedAt = -1L
    /** First streamed word of the model step in flight (reset when the step's usage arrives), or -1. */
    private var stepFirstTokenAt = -1L
    /** Characters streamed in the running turn. */
    private var turnChars = 0L
    /** Output tokens the engine reported for the running turn, or null. */
    private var turnReported: Long? = null
    /** Output of the finished turns of this session. */
    private var pastOutput = 0L
    private var input = 0L
    private var everReported = false
    private var lastRate: Double? = null
    private var context: Long? = null
    /** The context size the engine reported in the running (or last) run itself; never set from a seed. */
    private var reportedContext: Long? = null
    private var model = ""
    private var window: Long? = null
    private var reportedWindow: Long? = null
    /** B4.4 gap #5: the session's cost so far; [costUnknown] once one reported turn had no price. */
    private var cost = 0L
    private var costReported = false
    private var costUnknown = false

    /**
     * A turn starts on [model]. [contextSeed] is the previous run's own context report for this chat (agy runs a new
     * session id per turn), drawn until the engine reports again; it is not a report of this run, so a run that ends
     * without one passes nothing on ([TelemetrySnapshot.reportedContextTokens] stays null).
     */
    fun start(model: String, contextSeed: Long? = null) {
        startedAt = clock(); endedAt = -1; stepFirstTokenAt = -1; turnChars = 0; turnReported = null; reportedContext = null
        this.model = model
        window = ContextWindows.forModel(model)
        if (contextSeed != null && contextSeed > 0) context = contextSeed
    }

    /** Streamed text (answer or reasoning): marks the step's first word (for the rate); never counts as a report. */
    fun onText(chars: Int) {
        if (chars <= 0) return
        val now = clock()
        if (startedAt < 0 || endedAt >= 0) { startedAt = now; endedAt = -1; turnChars = 0; turnReported = null; stepFirstTokenAt = -1; reportedContext = null }
        if (stepFirstTokenAt < 0) stepFirstTokenAt = now
        turnChars += chars
    }

    /**
     * The engine's own counts for one finished model step: [inputTokens] is that step's whole prompt (the context so
     * far), [outputTokens] its answer; a turn of several steps adds their outputs. The step's rate is its reported
     * output over the time from its first streamed word to this report (the end of its stream).
     */
    fun onUsage(inputTokens: Long, outputTokens: Long) {
        val now = clock()
        if (startedAt < 0 || endedAt >= 0) { startedAt = now; endedAt = -1; turnChars = 0; turnReported = null; stepFirstTokenAt = -1; reportedContext = null }
        input = inputTokens
        context = (inputTokens + outputTokens).takeIf { it > 0 }
        reportedContext = context
        turnReported = (turnReported ?: 0L) + outputTokens
        everReported = true
        val ms = if (stepFirstTokenAt >= 0) now - stepFirstTokenAt else -1
        if (ms >= MIN_RATE_WINDOW_MS && outputTokens >= MIN_RATE_TOKENS) lastRate = outputTokens * 1000.0 / ms
        stepFirstTokenAt = -1
    }

    /** A context size the engine reported without per-step counts (agy's result usage). */
    fun onContextReport(tokens: Long) {
        if (tokens > 0) { context = tokens; reportedContext = tokens }
    }

    /**
     * v22-gem (merged into beta 3's honest pill): the engine's own context report with its own window (Gemini CLI's ACP
     * usage_update: [used] tokens of its last call over [window]). An incoherent report (no window, negative, larger
     * than the window) changes nothing; a coherent one is the % until the next report.
     */
    fun reportContext(used: Long, window: Long) {
        if (used <= 0 || window <= 0 || used > window) return
        reportedWindow = window
        onContextReport(used)
    }

    /**
     * B4.4 gap #5: a turn's closing report (Claude Code's `result`, Gemini CLI's `session/prompt` answer). Its output is
     * the turn's whole output (it replaces the per-step sum, never adds to it); its input is drawn only when no step
     * reported one, since a step's prompt is the live context and the turn's total is not.
     */
    fun onTurnCost(turn: EngineUsage.TurnCost) {
        if (startedAt < 0 || endedAt >= 0) { startedAt = clock(); endedAt = -1; turnChars = 0; turnReported = null; stepFirstTokenAt = -1; reportedContext = null }
        if (turnReported == null) input = turn.inputTokens
        turnReported = turn.outputTokens.coerceAtLeast(0)
        everReported = true
        if (turn.costMicros == null) costUnknown = true else { cost += turn.costMicros; costReported = true }
    }

    /** This turn's reported usage, or null when the engine reported none. */
    fun reportedTurn(): Pair<Long, Long>? = turnReported?.let { input to it }

    fun end() {
        if (startedAt < 0 || endedAt >= 0) return
        pastOutput += turnOutput()
        turnChars = 0
        turnReported = null
        stepFirstTokenAt = -1
        endedAt = clock()
    }

    private fun turnOutput(): Long = turnReported ?: estimateTokens(turnChars)

    fun snapshot(): TelemetrySnapshot {
        val running = startedAt >= 0 && endedAt < 0
        val now = if (running) clock() else endedAt
        return TelemetrySnapshot(
            sessionId = sessionId,
            model = model,
            inputTokens = input,
            outputTokens = pastOutput + if (running) turnOutput() else 0,
            tokensPerSecond = lastRate,
            durationMillis = if (startedAt >= 0) (now - startedAt).coerceAtLeast(0) else 0,
            contextWindow = reportedWindow ?: window,
            contextTokens = context,
            reportedContextTokens = reportedContext,
            estimated = !everReported,
            running = running,
            costMicros = if (costReported && !costUnknown) cost else null,
        )
    }

    companion object {
        /** A step whose stream lasted less than this gets no rate (one burst would read as thousands of tok/s). */
        const val MIN_RATE_WINDOW_MS = 250L

        /** …and fewer tokens than this make no rate either (30 tokens over 0.26 s would read 115 tok/s). */
        const val MIN_RATE_TOKENS = 16L

        /** ≈ 4 characters per token: only for the review card's turn total when the engine reports nothing; never on the pill. */
        fun estimateTokens(chars: Long): Long = (chars + 3) / 4
    }
}

/**
 * Where the next agy turn's % may start (agy runs a new session id per turn): only agy's own last report, for the same
 * chat, and only when the run resumes that same agy conversation — Retry / Edit / « Résumer et continuer » start a new
 * one, so no seed. The value is the previous run's OWN report ([TelemetrySnapshot.reportedContextTokens]): a run that
 * ended without one (agentic result, stop, failure, no usage) carries nothing on, so a seed never chains. In memory only:
 * after the app restarts the % waits for agy's next report. Another engine's counts never land here (agy runs only).
 */
class AgyContextSeeds {
    private val lastRun = HashMap<String, String>()

    /** Records [sessionId] as [chatKey]'s latest agy run and returns the previous run's report, or null. */
    @Synchronized
    fun seedFor(chatKey: String, sessionId: String, resumesConversation: Boolean, contextOf: (String) -> Long?): Long? {
        val previous = lastRun.put(chatKey, sessionId)
        if (!resumesConversation || previous == null || previous == sessionId) return null
        return contextOf(previous)?.takeIf { it > 0 }
    }
}

/**
 * Documented context windows by model family (tokens), or null when unknown — then the pill shows no %.
 * Sources: Google « Gemini models » (input token limit 1,048,576 for the 2.5 / 3 Pro and Flash models); Anthropic
 * « Models overview » (200K standard window); OpenAI model pages (gpt-5 400K, gpt-4.1 1,047,576, gpt-oss 131,072);
 * Moonshot Kimi K2 262,144; DeepSeek 128K; Qwen 131,072; xAI Grok 4 256K. agy ids may carry an effort suffix
 * (`gemini-3.6-flash-high`), which the family match ignores.
 */
object ContextWindows {
    fun forModel(model: String): Long? {
        val m = model.lowercase()
        return when {
            m.isBlank() -> null
            "gemini" in m -> 1_048_576L
            "claude" in m || "sonnet" in m || "opus" in m || "haiku" in m -> 200_000L
            "gpt-oss" in m -> 131_072L
            "gpt-5" in m || "gpt5" in m -> 400_000L
            "gpt-4.1" in m -> 1_047_576L
            "kimi" in m -> 262_144L
            "deepseek" in m -> 128_000L
            "qwen" in m -> 131_072L
            "grok" in m -> 256_000L
            else -> null
        }
    }
}
