package com.jarves.mh.outlaw.agent

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.context.Checkpointer
import com.jarves.mh.outlaw.context.ContextBudget
import com.jarves.mh.outlaw.context.ContextManager
import com.jarves.mh.outlaw.core.EngineEvent
import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ModelProfiles
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.outlaw.provider.RequestShape
import com.jarves.mh.outlaw.provider.RetryPolicy
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.tool.ApprovalAsk
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.ApprovalModeSource
import com.jarves.mh.outlaw.tool.GateResult
import com.jarves.mh.outlaw.tool.RefusalReason
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolGate
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.ToolPolicy
import com.jarves.mh.outlaw.tool.ToolRegistry
import com.jarves.mh.outlaw.tool.accessFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import com.jarves.mh.outlaw.tool.OutputClip
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Goal mode (HARNESS_ALL 37): the run keeps going until a checkable condition is proven, within a bound. H1 owns the
 * hook in the loop; H4 implements the checker (GoalMode.kt: runs the condition's command, reads the evidence).
 */
data class GoalSpec(
    /** The condition in the person's words or as a command, e.g. « les tests passent » / `./gradlew test`. */
    val condition: String,
    /** How many times the loop may be sent back to work after a failed check. */
    val maxRounds: Int = 5,
)

sealed interface GoalVerdict {
    data class Met(val evidence: String) : GoalVerdict
    data class NotMet(val evidence: String) : GoalVerdict
}

fun interface GoalCheck {
    suspend fun check(context: ToolContext, goal: GoalSpec): GoalVerdict
}

/** The loop's tunables beyond the contract's [com.jarves.mh.outlaw.core.LoopLimits]. */
data class LoopOptions(
    /** Model-native profiles (H2). Null = provider-neutral request with [SystemPrompt.OUTLAW_BASE]. */
    val profiles: ModelProfiles? = null,
    /** Steering + soft stop per run (the bridge / RunHost owns it). */
    val controls: RunControls? = null,
    /** The emergency stop for every native run. */
    val andon: Andon? = null,
    val budget: ContextBudget = ContextBudget(windowTokens = 128_000),
    val goalFor: (RunInput) -> GoalSpec? = { null },
    val goalCheck: GoalCheck? = null,
    /** The person's « Réflexion » override for a run, by run id (scope 33). */
    val taskOverride: (String) -> TaskKind? = { null },
    /** Fix rounds after a failed « Vérifié » check before the run ends UNVERIFIED. */
    val maxFixRounds: Int = 2,
    /** Automatic « continue » turns when an answer stops on MAX_TOKENS without a tool call. */
    val maxContinuations: Int = 2,
    /** The same tool call (name + arguments) this many times = a loop: the model is nudged to change approach. */
    val repeatWarnAt: Int = 3,
    /** ... and this many times = the run stops (deterministic, no LLM judge: no extra 4G round trip). */
    val repeatStopAt: Int = 5,
    /** At the step limit, one last call WITHOUT tools asks the model for « fait / pas fait / suite » instead of a hard cut. */
    val landOnStepLimit: Boolean = true,
    /** Read-only calls run together at most this many at once (4 GB phone). */
    val maxParallel: Int = 4,
    /** An empty answer (no text, no call) is asked again this many times (a 4G cut mid-body often looks like that). */
    val emptyAnswerRetries: Int = 1,
    /** Backoff sleep (tests replace it to keep virtual time). */
    val sleep: suspend (Long) -> Unit = { delay(it) },
    /**
     * « Vaccins » (H5): every failed tool call (not a refusal) is reported here with the tool name and its error text;
     * a non-null answer is the rule just learned, shown as a note. Production: Vaccins.recordFailure (2 identical errors = 1 rule).
     */
    val onToolError: (suspend (context: ToolContext, toolName: String, error: String) -> String?)? = null,
)

/**
 * Outlaw's native agent loop (NATIVE_HARNESS.md §4, lane H1):
 *   context → model step (streamed, retried on flaky 4G) → tool calls, each cleared by [ToolGate] (the ONLY clearance)
 *   → observe (clipped output back to the model) → steering at the boundary → repeat; when the model stops calling tools:
 *   goal check (if any) → « Vérifié » gate (if something was written) → a bounded fix round on failure → end.
 *
 * Never throws for model, tool, approval or context failures. A refusal (deny, error, timeout, Plan mode) is an isError
 * reply "refused: …; the action did not happen", and the loop continues. Cancelling the coroutine ends the run CANCELLED;
 * every tool call left without an answer gets one, so the transcript stays valid for resume on every provider.
 * Written for Outlaw (no code copied). Mechanisms follow HARNESS_INTERNALS.md: Codex's follow-up rule (continue while
 * tool calls or steering are pending), OpenCode's step-limit landing, Gemini CLI/Cline-style deterministic loop detection
 * (nudge at 3 identical calls, stop at 5), contiguous read-only batches run in parallel (Gemini CLI scheduler, capped at 4),
 * Cline's retry of an empty answer, and synthetic replies for calls interrupted by a cancel.
 */
class OutlawAgentLoop(
    private val provider: ModelProvider,
    private val tools: ToolRegistry,
    private val gate: ToolGate,
    private val modes: ApprovalModeSource,
    private val contextManager: ContextManager,
    private val checkpointer: Checkpointer? = null,
    private val verifiedGate: VerifiedGate? = null,
    private val retry: RetryPolicy = RetryPolicy(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val options: LoopOptions = LoopOptions(),
) : AgentLoop {

    override suspend fun run(input: RunInput, emit: suspend (EngineEvent) -> Unit): RunResult =
        OneRun(input, emit).execute()

    private inner class OneRun(private val input: RunInput, private val rawEmit: suspend (EngineEvent) -> Unit) {
        private val id = input.runId
        private val ctx = input.context
        private val limits = input.limits
        private val emitLock = Mutex()
        private val transcript = mutableListOf<ModelMessage>()
        private val control: RunControl? = options.controls?.open(id)
        private val goal: GoalSpec? = options.goalFor(input)
        private var profile: ModelProfile? = null
        private var steps = 0
        @Volatile private var wrote = false
        private var fixRounds = 0
        private var goalRounds = 0
        private var continuations = 0
        /** 0.2.5 item 7: nudges sent at a turn end (LoopGuards.MAX_NUDGES) and malformed calls in a row. */
        private var guardNudges = 0
        private val strikes = LoopGuards.Strikes()
        @Volatile private var strikeEnd: String? = null
        /** 0.2.7: the same tool failed 3 times in a row → the run ends on this question to the person. */
        private val failStreak = LoopGuards.FailStreak()
        @Volatile private var askEnd: String? = null
        private var afterFailedCheck = false
        private var firstKind: TaskKind? = null
        private val approvalWaitMs = java.util.concurrent.atomic.AtomicLong(0L)
        /** Steering taken from the queue/inbox but not yet given to the model (so a peek never loses words). */
        private val heldSteering = mutableListOf<String>()
        private val startedAt = clock()
        private val repeats = java.util.concurrent.ConcurrentHashMap<String, Int>()
        /** beta3 3c: the same failing edit / build error 3 times → a note forcing a re-read and a change of approach. */
        private val doom = DoomLoopDetector()
        private var usage = UsageTotals()
        private var endError: ProviderErrorKind? = null
        private var contextRetryDone = false
        private var forceCompact = false
        /** The task kind picked for the current step; a retry rebuild reuses it (RV-H1b SHOULD 3: same cache prefix). */
        private var stepKind: TaskKind? = null
        /** Set once the run has ended: the result is never built (nor RunEnded emitted) twice. */
        private var result: RunResult? = null

        private suspend fun out(event: EngineEvent) = emitLock.withLock { rawEmit(event) }

        suspend fun execute(): RunResult {
            try {
                out(EngineEvent.RunStarted(id))
                profile = try { options.profiles?.profileFor(input.provider) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    out(EngineEvent.Note(id, "Profil du modèle indisponible", e.message.orEmpty()))
                    null
                }
                transcript += input.history
                promptIndex = transcript.size
                transcript += ModelMessage.User(firstPrompt(), input.imagePaths)
                val (end, detail) = loop()
                return finish(end, detail)
            } catch (e: CancellationException) {
                result?.let { return it }
                return withContext(NonCancellable) {
                    answerOrphanCalls("cancelled: the run was stopped; the action did not happen or was cut short")
                    finish(RunEnd.CANCELLED, stopDetail("Mission arrêtée"))
                }
            } catch (e: Exception) {
                result?.let { return it }
                answerOrphanCalls("error: the engine stopped; the action did not happen")
                return finish(RunEnd.FAILED, "ENGINE: " + ErrorText.scrub(e.message ?: e::class.java.simpleName))
            } finally {
                options.controls?.close(id)
            }
        }

        private fun firstPrompt(): String {
            val g = goal ?: return input.prompt
            return input.prompt + "\n\n[Objectif] " + g.condition +
                "\nContinue until this condition is proven by a tool result in this run; Outlaw checks it when you stop."
        }

        /**
         * Every exit of the run goes through here (normal end, limits, provider failure, park, loop stop, engine error,
         * cancel, soft stop, andon), always NonCancellable: first the final look at the steering ([finalLook]), then the result.
         */
        private suspend fun finish(end: RunEnd, detail: String): RunResult {
            result?.let { return it }
            return withContext(NonCancellable) {
                finalLook(end)
                val error = if (end == RunEnd.FAILED || end == RunEnd.PARKED) endError else null
                val r = RunResult(end = end, transcript = transcript.toList(), steps = steps, detail = detail, error = error, usage = usage)
                result = r
                out(EngineEvent.RunEnded(id, end, detail, error))
                r
            }
        }

        /**
         * The final look (RV-H1b MUST): an accepted steer is never dropped, whatever ends the run. The control is closed and
         * drained in one atomic step ([RunControl.closeAndDrain]), so a later steer() is refused (false: the composer sends
         * it as a new message). What was accepted but never given to the model (queue, contract inbox, held words) is:
         * - PARKED: appended to the transcript as the person's words, so the resume reads them;
         * - any other end: handed back as unread ([UNREAD_STEERING_TITLE], emitted before RunEnded) so the bridge offers
         *   it again in the composer instead of losing it.
         */
        private suspend fun finalLook(end: RunEnd) {
            val queued = control?.closeAndDrain().orEmpty()
            val fromInbox = try { input.steering?.invoke().orEmpty() } catch (e: Exception) { emptyList() }
            val left = heldSteering.toList() + queued + fromInbox.map { it.trim() }.filter { it.isNotEmpty() }
            heldSteering.clear()
            if (left.isEmpty()) return
            if (end == RunEnd.PARKED) {
                transcript += ModelMessage.User(SteeringText.forModel(left))
                // Full words (RV-H1c SHOULD 2): the bridge hands them back as unread while nothing resumes a parked run.
                out(EngineEvent.Note(id, STEERING_KEPT_TITLE, left.joinToString("\n")))
            } else {
                out(EngineEvent.Note(id, UNREAD_STEERING_TITLE, left.joinToString("\n")))
            }
        }

        private fun stopDetail(fallback: String): String {
            val andon = options.andon
            return if (andon != null && andon.isPulled) andon.why.ifBlank { "Arrêt d’urgence" } else fallback
        }

        private fun mustStop(): Boolean = control?.stopRequested == true || options.andon?.isPulled == true

        private fun elapsedMs(): Long = clock() - startedAt - approvalWaitMs.get()

        private fun timeUp(): Boolean = elapsedMs() > limits.maxRunMillis

        /** The main loop; returns how the run ends. */
        private suspend fun loop(): Pair<RunEnd, String> {
            while (true) {
                if (mustStop()) return RunEnd.CANCELLED to stopDetail("Mission arrêtée")
                if (timeUp()) return RunEnd.TIME_LIMIT to "Durée maximale atteinte (${limits.maxRunMillis / 60_000} min)"
                applySteering()
                if (steps >= limits.maxSteps) return RunEnd.STEP_LIMIT to land()
                steps++
                out(EngineEvent.StepStarted(id, steps))

                val request = buildRequest()
                val answer = when (val r = callModel(request) { buildRequest(rebuild = true) }) {
                    is StreamResult.Failed -> {
                        // A stop asked during a failing stream or its backoff is a stop, not a network failure (SHOULD 5).
                        if (mustStop()) return RunEnd.CANCELLED to stopDetail("Mission arrêtée")
                        if (r.error.kind == ProviderErrorKind.CONTEXT_TOO_LONG && !contextRetryDone) {
                            // Not a backoff retry: compact harder (half the budget) and try this step once more.
                            contextRetryDone = true
                            forceCompact = true
                            out(EngineEvent.Note(id, "Contexte trop long", "Résumé de l’historique puis nouvel essai"))
                            steps-- // the same step, tried again: it must not count toward the step limit
                            continue
                        }
                        return endForProviderError(r.error)
                    }
                    is StreamResult.Ok -> r
                }
                transcript += ModelMessage.Assistant(answer.text, answer.calls, answer.opaque)
                when (answer.finish) {
                    FinishReason.REFUSAL -> out(EngineEvent.Note(id, "Le modèle a refusé", "Réponse refusée par le modèle"))
                    FinishReason.CONTENT_FILTER -> out(EngineEvent.Note(id, "Filtre de contenu", "Le fournisseur a coupé la réponse"))
                    else -> Unit
                }

                if (answer.calls.isNotEmpty()) {
                    val partial = if (answer.finish == FinishReason.MAX_TOKENS) answer.openCalls else emptySet()
                    val stopped = runCalls(answer.calls, partial)
                    if (stopped) return RunEnd.CANCELLED to stopDetail("Mission arrêtée")
                    repeatedCallLimit()?.let { return RunEnd.FAILED to it }
                    strikeEnd?.let { return RunEnd.FAILED to it }
                    askEnd?.let { q ->
                        out(EngineEvent.Note(id, ASK_TITLE, "3 échecs de suite : je demande"))
                        out(EngineEvent.Text(id, q))
                        transcript += ModelMessage.Assistant(q)
                        return RunEnd.DONE to q
                    }
                    continue
                }
                if (answer.finish == FinishReason.PAUSE && continuations < options.maxContinuations) {
                    // The provider paused a long turn: send the conversation back as is and it resumes.
                    continuations++
                    continue
                }
                if (answer.finish == FinishReason.MAX_TOKENS && continuations < options.maxContinuations) {
                    continuations++
                    transcript += ModelMessage.User("Continue exactly where you stopped.")
                    out(EngineEvent.Note(id, "Réponse coupée", "Suite demandée au modèle"))
                    continue
                }
                // Words typed while the model was answering (queue or contract inbox): a new turn instead of ending.
                if (collectSteering()) continue
                // 0.2.5 item 7 (Buzz reply guard + OpenMausBot): never end on silence or on « je vais le faire » with no tool.
                LoopGuards.nudge(answer.text, guardNudges)?.let { nudge ->
                    guardNudges++
                    transcript += ModelMessage.User(nudge)
                    out(EngineEvent.Note(id, GUARD_TITLE, if (nudge == LoopGuards.SILENT_NUDGE) "Fin sans réponse : relance" else "Action annoncée sans outil : relance"))
                    continue
                }
                when (val next = afterTurnEnd()) {
                    is Next.Continue -> {
                        transcript += ModelMessage.User(next.message)
                        continue
                    }
                    is Next.End -> {
                        // Words typed during the goal check / « Vérifié » gate (minutes on a phone) are never dropped: the run
                        // goes on with them. The control is closed atomically with the last look, so a later steer() is
                        // refused (false) instead of being accepted into a queue nobody reads.
                        // « Le travail reprend » only when the loop really takes another step: past the time limit (the
                        // « Vérifié » gate is the slow step) or after a stop, the words go to the final look instead.
                        if (!mustStop() && !timeUp() && lateSteering()) {
                            out(EngineEvent.Note(id, "Message reçu pendant la vérification", "Le travail reprend avec ton message"))
                            continue
                        }
                        return next.end to next.detail
                    }
                }
            }
        }

        /** The step-limit landing: one tool-less call for a « done / not done / next » summary; failures are ignored. */
        private suspend fun land(): String {
            val base = "Limite de ${limits.maxSteps} étapes atteinte"
            if (!options.landOnStepLimit) return base
            val landing = ModelMessage.User(
                "[Outlaw] The step limit is reached. Do not call tools. In a few lines: what is done, what is not done, and the next step.",
            )
            transcript += landing
            steps++
            out(EngineEvent.StepStarted(id, steps))
            // The tool specs stay in the request: Anthropic rejects a request whose transcript holds tool_use/tool_result
            // blocks without tool definitions. The prompt forbids calls; any call made anyway is answered, never run.
            return when (val r = callModel(buildRequest()) { buildRequest(rebuild = true) }) {
                is StreamResult.Ok -> {
                    transcript += ModelMessage.Assistant(r.text, r.calls, r.opaque)
                    r.calls.forEach { c ->
                        transcript += ModelMessage.ToolReply(c.id, c.name, "skipped: the step limit is reached; the action did not happen", isError = true)
                    }
                    base
                }
                is StreamResult.Failed -> {
                    // By identity, not by index: buildRequest() may have compacted and replaced the transcript (SHOULD 4).
                    val at = transcript.indexOfLast { it === landing }
                    if (at >= 0) while (transcript.size > at) transcript.removeAt(transcript.lastIndex)
                    base
                }
            }
        }

        /** Moves everything queued (RunControl) or in the contract inbox ([RunInput.steering]) into [heldSteering]. */
        private suspend fun collectSteering(): Boolean {
            val fromInbox = try { input.steering?.invoke().orEmpty() } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            heldSteering += control?.drain().orEmpty() + fromInbox.map { it.trim() }.filter { it.isNotEmpty() }
            return heldSteering.isNotEmpty()
        }

        /** Before ending: true when steering is waiting; otherwise the control is closed so later steers are refused. */
        private suspend fun lateSteering(): Boolean {
            if (collectSteering()) return true
            val c = control ?: return false
            return !c.closeIfIdle()
        }

        private suspend fun applySteering() {
            collectSteering()
            if (heldSteering.isEmpty()) return
            val msgs = heldSteering.toList()
            heldSteering.clear()
            transcript += ModelMessage.User(SteeringText.forModel(msgs))
            out(EngineEvent.Note(id, "Message pris en compte", msgs.joinToString(" · ").take(160)))
        }

        /** [rebuild]: a retry of the same step (after a cut) keeps the step's task kind, so the cache prefix is unchanged. */
        private suspend fun buildRequest(rebuild: Boolean = false): ModelRequest {
            val prepared = try {
                val b = options.budget
                contextManager.prepare(ctx, transcript.toList(), if (forceCompact) ContextBudget(b.windowTokens / 2, b.reserveTokens) else b)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                out(EngineEvent.Note(id, "Contexte non préparé", e.message.orEmpty()))
                null
            }
            forceCompact = false
            val messages = prepared?.messages ?: transcript.toList()
            if (prepared != null && prepared.compacted) {
                transcript.clear()
                transcript += prepared.messages
                out(EngineEvent.Note(id, "Contexte résumé", "≈ ${prepared.estimatedTokens} tokens"))
            }
            val mode = currentMode()
            val reuse = stepKind
            val kind = if (rebuild && reuse != null) reuse else TaskKindPicker.pick(
                TaskKindPicker.StepFacts(
                    step = steps, prompt = input.prompt, role = input.role, mode = mode, firstKind = firstKind,
                    afterFailedCheck = afterFailedCheck, wroteSomething = wrote, override = options.taskOverride(id),
                ),
            )
            stepKind = kind
            if (firstKind == null) firstKind = kind
            afterFailedCheck = false
            val projectPart = SystemPrompt.projectPart(ctx, input.startMode, input.role, prepared?.system.orEmpty())
            val p = profile
            val specs = exposedTools().map { it.spec.copy(name = p?.wireName(it.spec) ?: it.spec.name) }
            val base = ModelRequest(model = input.provider.model, system = "", messages = messages, tools = specs)
            val shaped = if (p != null) {
                p.shape(base, kind, projectPart, cacheKey = "outlaw:${ctx.projectId}:${p.id}")
            } else {
                val thinking = TaskKindPicker.defaultThinking(kind)
                base.copy(
                    system = SystemPrompt.full(null, projectPart),
                    effort = thinking.effort,
                    shape = RequestShape(thinking = thinking, cacheablePrefixMessages = (messages.size - 1).coerceAtLeast(0)),
                )
            }
            return sessionFrozen(shaped, projectPart)
        }

        /** beta3 4: set once per run, so the session's dynamic state is tail-injected into this turn's message only once. */
        private var tailDone = false
        /** Where this run's own prompt (the person's new message) sits in [transcript]. */
        private var promptIndex = -1

        /**
         * beta3 (chantier 4): the session's system prompt, frozen byte-identical from its first request ([SessionPrefix]);
         * what changed since, plus STATUS.md / outlaw-run states, rides at the END of this turn's user message instead.
         * Without a session key (sub-agents, the bench, tests) the request is unchanged.
         */
        private fun sessionFrozen(request: ModelRequest, projectPart: String): ModelRequest {
            val key = input.sessionKey ?: return request
            val (system, changed) = SessionPrefix.freeze(key, request.system, projectPart)
            var messages = request.messages
            if (!tailDone) {
                tailDone = true
                val block = SessionPrefix.tailBlock(changed, runCatching { SessionPrefix.status(key, ctx) }.getOrNull())
                val old = transcript.getOrNull(promptIndex) as? ModelMessage.User
                if (block != null && old != null) {
                    val tailed = ModelMessage.User(old.text + block, old.imagePaths)
                    transcript[promptIndex] = tailed
                    messages = messages.map { if (it === old) tailed else it }
                }
            }
            return request.copy(system = system, messages = messages)
        }

        private fun exposedTools(): List<Tool> {
            val all = tools.specs.mapNotNull { tools[it.name] }
            return if (input.role.readOnly) all.filter { it.spec.access == ToolAccess.READ } else all
        }

        private fun currentMode(): ProjectApprovalMode {
            val live = try { modes.modeFor(ctx.projectId) } catch (e: Exception) { ProjectApprovalMode.PLAN }
            return ToolPolicy.stricter(input.startMode, live)
        }

        // ---------------------------------------------------------------- model step

        /**
         * One model step with its retries. The chat never receives the same words twice (RV-H1 MUST 1): text already
         * streamed by a cut attempt is kept in the transcript as an Assistant message followed by a « continue » turn, and
         * the retry is rebuilt with [rebuild] so the model goes on from there instead of starting over; thinking already
         * shown is not shown again by a retry of the same step.
         */
        private suspend fun callModel(request: ModelRequest, rebuild: suspend () -> ModelRequest): StreamResult {
            var req = request
            var attempt = 0
            var empties = 0
            var thinkingShown = false
            while (true) {
                val r = streamOnce(req, showThinking = !thinkingShown)
                if (r.thinkingShown) thinkingShown = true
                if (r is StreamResult.Ok && r.text.isBlank() && r.calls.isEmpty() && empties < options.emptyAnswerRetries && !mustStop()) {
                    empties++
                    out(EngineEvent.Note(id, "Réponse vide", "Nouvel essai"))
                    continue
                }
                if (r !is StreamResult.Failed) return r
                val kept = keepPartial(r)
                if (retry.parks(r.error)) return r
                if (r.error.retryable && attempt + 1 < retry.maxAttempts && !mustStop()) {
                    val wait = retry.delayFor(attempt, r.error.retryAfterMs)
                    attempt++
                    val resume = if (kept) " · reprise là où le texte s’est arrêté" else ""
                    out(EngineEvent.Note(id, "Réseau perdu · nouvel essai", "Essai ${attempt + 1}/${retry.maxAttempts} dans ${wait / 1000} s (${r.error.kind})$resume"))
                    options.sleep(wait)
                    if (mustStop()) return r   // stopped during the backoff: no further attempt (the loop ends CANCELLED)
                    if (kept) req = rebuild()
                    continue
                }
                return r
            }
        }

        /** Text the person already saw from a cut attempt becomes part of the conversation (never streamed twice). */
        private fun keepPartial(r: StreamResult.Failed): Boolean {
            if (r.partialText.isBlank()) return false
            transcript += ModelMessage.Assistant(r.partialText)
            transcript += ModelMessage.User(CONTINUE_AFTER_CUT)
            return true
        }

        private suspend fun streamOnce(request: ModelRequest, showThinking: Boolean): StreamResult {
            val text = StringBuilder()
            var thinking = false
            val order = mutableListOf<String>()
            val names = HashMap<String, String>()
            val args = HashMap<String, StringBuilder>()
            var end: StreamResult? = null
            var unnamed = 0
            var lastId = ""
            val ended = HashSet<String>()
            val opaque = mutableListOf<OpaqueBlock>()
            val signatures = HashMap<String, String>()
            try {
                provider.stream(request).collect { ev ->
                    if (end != null) return@collect
                    when (ev) {
                        is ModelEvent.TextDelta -> if (ev.text.isNotEmpty()) {
                            text.append(ev.text)
                            out(EngineEvent.Text(id, ev.text))
                        }
                        is ModelEvent.ThinkingDelta -> if (ev.text.isNotEmpty() && showThinking) {
                            thinking = true
                            out(EngineEvent.Thinking(id, ev.text))
                        }
                        is ModelEvent.ToolCallStart -> {
                            val callId = ev.id.ifBlank { "call_${steps}_${++unnamed}" }
                            lastId = callId
                            if (callId !in names) order += callId
                            names[callId] = ev.name
                            args.getOrPut(callId) { StringBuilder() }
                        }
                        is ModelEvent.ToolCallArgs -> {
                            val callId = ev.id.ifBlank { lastId }
                            if (callId !in names) { order += callId; names[callId] = "" }
                            args.getOrPut(callId) { StringBuilder() }.append(ev.fragment)
                        }
                        is ModelEvent.ToolCallEnd -> ended += ev.id.ifBlank { lastId }
                        // Opaque provider state (signed thinking, encrypted reasoning, thought signatures): kept byte for byte
                        // and sent back by the codec on the next request; callId set = that call's signature.
                        is ModelEvent.ProviderState -> {
                            val cid = ev.callId
                            if (cid == null) opaque += ev.block else signatures[cid] = ev.block.payload
                        }
                        is ModelEvent.Usage -> {
                            usage += UsageTotals.of(ev)
                            out(EngineEvent.UsageReport(id, ev.inputTokens, ev.outputTokens, ev.cachedInputTokens, ev.cacheWriteTokens, ev.reasoningTokens))
                        }
                        is ModelEvent.Finished -> {
                            val calls = order.map { c ->
                                ToolCall(c, names[c].orEmpty(), args[c]?.toString().orEmpty().ifBlank { "{}" }, signatures[c])
                            }
                            end = StreamResult.Ok(text.toString(), calls, ev.reason, opaque.toList(), order.filter { it !in ended }.toSet(), thinking)
                        }
                        is ModelEvent.Failed -> end = StreamResult.Failed(ev.error, text.toString(), thinking)
                    }
                }
            } catch (e: CancellationException) {
                // Only the run's own cancellation stops the run; an inner timeout of a codec (TimeoutCancellationException)
                // is a network failure like any other.
                if (!currentCoroutineContext().isActive) throw e
                return StreamResult.Failed(ProviderError(ProviderErrorKind.NETWORK, ErrorText.scrub(e.message ?: "timeout")), text.toString(), thinking)
            } catch (e: Exception) {
                return StreamResult.Failed(ProviderError(ProviderErrorKind.NETWORK, ErrorText.scrub(e.message ?: e::class.java.simpleName)), text.toString(), thinking)
            }
            return end ?: StreamResult.Failed(ProviderError(ProviderErrorKind.NETWORK, "the answer stopped before its end"), text.toString(), thinking)
        }

        private fun endForProviderError(error: ProviderError): Pair<RunEnd, String> {
            if (error.kind == ProviderErrorKind.CANCELLED) return RunEnd.CANCELLED to stopDetail("Mission arrêtée")
            endError = error.kind
            // RV-H8b MUST 2: a budget park keeps the guard's own words (« Budget atteint · continuer ? (jetons : …) »), so the
            // notifier and the chat offer « Continuer », never a provider « QUOTA ».
            if (error.kind == ProviderErrorKind.BUDGET) return RunEnd.PARKED to error.message
            if (retry.parks(error)) {
                val wait = error.retryAfterMs?.let { " (le fournisseur demande ${it / 60_000} min)" }.orEmpty()
                return RunEnd.PARKED to "En pause : ${error.kind.name}$wait — reprise plus tard, rien n’est perdu"
            }
            return RunEnd.FAILED to "${error.kind.name}: ${error.message}"
        }

        // ---------------------------------------------------------------- tool calls

        /**
         * Runs one answer's calls in order and appends each reply to the transcript as soon as it exists (call order kept),
         * so a cancel in the middle only leaves the calls that truly did not finish to be answered. Returns true when
         * the run was stopped at a boundary.
         */
        private suspend fun runCalls(calls: List<ToolCall>, partial: Set<String> = emptySet()): Boolean {
            val accepted = calls.take(limits.maxToolCallsPerStep)
            val parallel = profile?.parallelToolCalls == true
            var i = 0
            var stopped = false
            while (i < accepted.size) {
                if (mustStop()) { stopped = true; break }
                val call = accepted[i]
                if (call.id in partial) {
                    // MAX_TOKENS cut this call before its end: its arguments may be truncated, so it never runs.
                    out(EngineEvent.ToolFinished(id, call, "Appel coupé (réponse trop longue)", failed = true))
                    transcript += ModelMessage.ToolReply(call.id, call.name,
                        "error: your answer was cut (max output tokens) before this call was complete; the action did not happen. Send it again, smaller.", isError = true)
                    i++
                    continue
                }
                val tool = resolve(call)
                if (parallel && tool != null && tool.accessFor(call) == ToolAccess.READ) {
                    // A run of consecutive read-only calls: no card can be needed, so they run together.
                    var j = i
                    while (j < accepted.size && accepted[j].id !in partial && resolve(accepted[j])?.accessFor(accepted[j]) == ToolAccess.READ) j++
                    val batch = accepted.subList(i, j)
                    val slots = Semaphore(options.maxParallel.coerceAtLeast(1))
                    // beta3 2a: each call answers for itself — a call that throws (gate, checkpoint, tool) is an error reply
                    // for THAT call only; its siblings in the batch finish and the run goes on.
                    val results = coroutineScope { batch.map { c -> async { slots.withPermit { isolated(c) } } }.awaitAll() }
                    transcript += results
                    i = j
                } else {
                    transcript += isolated(call, tool)
                    i++
                }
            }
            val skippedNote = "skipped: too many calls in one step (max ${limits.maxToolCallsPerStep}); the action did not happen"
            val stopNote = "skipped: the run was stopped before this call; the action did not happen"
            calls.drop(i).forEachIndexed { k, c ->
                val text = if (i + k >= accepted.size) skippedNote else stopNote
                transcript += ModelMessage.ToolReply(c.id, c.name, text, isError = true)
            }
            return stopped || mustStop()
        }

        /**
         * beta3 2a (Guest 2026-10-24 15:54 PDT): [handle] for one call, isolated — a deny or an approval timeout is already a
         * per-call `refused:` reply; anything else thrown on the way (the gate, the checkpoint) becomes an error reply for
         * this call only. The run's own cancellation still stops the run.
         */
        private suspend fun isolated(call: ToolCall, tool: Tool? = resolve(call)): ModelMessage.ToolReply = try {
            handle(call, tool)
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) throw e
            out(EngineEvent.ToolFinished(id, call, "Échec : délai dépassé", failed = true))
            ModelMessage.ToolReply(call.id, call.name, "error: this call timed out before it ran or finished; the other calls are not affected", isError = true)
        } catch (e: Exception) {
            val why = ErrorText.scrub(e.message ?: e::class.java.simpleName)
            out(EngineEvent.ToolFinished(id, call, "Échec : $why", failed = true))
            ModelMessage.ToolReply(call.id, call.name, "error: $why; this call did not happen, the other calls are not affected", isError = true)
        }

        private fun resolve(call: ToolCall): Tool? {
            val p = profile
            val neutral = tools.specs.firstOrNull { s -> (p?.wireName(s) ?: s.name) == call.name }?.name ?: call.name
            val tool = tools[neutral] ?: return null
            if (input.role.readOnly && tool.accessFor(call) != ToolAccess.READ) return null
            return tool
        }

        private suspend fun handle(call: ToolCall, tool: Tool?): ModelMessage.ToolReply {
            if (tool == null) {
                out(EngineEvent.ToolFinished(id, call, "Outil inconnu : ${call.name}", failed = true))
                // 0.2.5 item 7 (Hermes): the tools that exist, nearest first; the third bad call in a row ends the run.
                strikes.bad("outil inconnu ${call.name}")?.let { strikeEnd = it }
                val names = tools.specs.map { s -> profile?.wireName(s) ?: s.name }
                return ModelMessage.ToolReply(call.id, call.name, LoopGuards.unknownTool(call.name, names), isError = true)
            }
            LoopGuards.badArguments(call.argumentsJson)?.let { why ->
                out(EngineEvent.ToolFinished(id, call, "Appel mal formé", failed = true))
                strikes.bad(why)?.let { strikeEnd = it }
                return ModelMessage.ToolReply(call.id, call.name, "error: $why; the action did not happen. Send the call again with a JSON object.", isError = true)
            }
            strikes.good()
            // Per-call access (RV-H1c SHOULD 1 / RV-H3c): `str_replace_editor` view is READ (no card, allowed in Plan, no
            // checkpoint, does not mark the run as written); a shell `curl` is NETWORK. A per-call READ never covers a write:
            // every other command of the same tool keeps its own (write) access.
            val access = tool.accessFor(call)
            var askedAt = -1L
            val verdict = gate.clear(
                mode = currentMode(),
                access = access,
                buildAsk = { ApprovalAsk(id, ctx.projectSlug, call, tool.preview(call, ctx)) },
                onAsking = { ask ->
                    out(EngineEvent.AwaitingApproval(id, call, ask.preview.summary))
                    askedAt = clock()
                },
                // 0.2.5 item 10a: the gate's scope sees the call (outside the project's folder / hosts → asked).
                call = call,
            )
            if (askedAt >= 0) approvalWaitMs.addAndGet((clock() - askedAt).coerceAtLeast(0))
            when (verdict) {
                is GateResult.Blocked -> {
                    val reason = refusalText(verdict.reason, verdict.detail)
                    out(EngineEvent.Refused(id, call, reason))
                    return ModelMessage.ToolReply(call.id, call.name, "refused: ${verdict.reason.name}; the action did not happen" +
                        (if (verdict.reason == RefusalReason.PLAN_MODE) " (Plan mode is read-only)" else "") +
                        (if (verdict.detail.isNotBlank()) " — ${verdict.detail}" else ""), isError = true)
                }
                is GateResult.Cleared -> if (verdict.asked) out(EngineEvent.Approved(id, call))
            }
            // 2.2 « Godot dans Outlaw » + « Blender sur ce téléphone » (beta-3 merge): a tool Auto ran without a card says so
            // on its card (one neutral line): Godot tools via AutoLine, Blender scripts via BlenderPhone.AUTO_LINE_TOOLS.
            val autoRan = !verdict.asked && (access == ToolAccess.EXEC || access == ToolAccess.WRITE) &&
                (tool is com.jarves.mh.outlaw.tool.AutoLine || tool.spec.name in com.jarves.mh.outlaw.tool.builtin.BlenderPhone.AUTO_LINE_TOOLS)
            if (access != ToolAccess.READ && access != ToolAccess.NETWORK) checkpoint(call)
            out(EngineEvent.ToolStarted(id, call, detailOf(call)))
            val rawOutcome = try {
                // The loop has cleared this call with its own access: an in-tool re-ask (EscalationGate) would be a second card.
                // personSaidYes: a card was shown for this very call and the person tapped yes (never a list or a level).
                val personSaidYes = verdict.asked && verdict.source?.byPerson == true
                val viaNotification = verdict.source == com.jarves.mh.hooks.AllowSource.UNLOCKED_NOTIFICATION
                withContext(ClearedPerCall(call, personSaidYes, viaNotification)) { tool.run(call, ctx) }
            } catch (e: CancellationException) {
                // Only the run's own cancellation stops the run; a tool's inner timeout is a tool error (SHOULD 1).
                if (!currentCoroutineContext().isActive) throw e
                val why = ErrorText.scrub(e.message ?: "timeout")
                ToolOutcome(content = "error: the tool timed out ($why)", summary = "Échec : délai dépassé", isError = true)
            } catch (e: Exception) {
                // Web/MCP tools can echo a URL with its key: scrubbed before the model and the chat see it (SHOULD 2).
                val why = ErrorText.scrub(e.message ?: e::class.java.simpleName)
                ToolOutcome(content = "error: $why", summary = "Échec : ${ErrorText.scrub(e.message.orEmpty())}".trim(), isError = true)
            }
            // RV-MCPX MUST-2 (MCPX-A4-c): the ONE vault masking point of a tool outcome, right after tool.run — the live
            // ToolFinished summary, the vaccin learner and the model reply below only ever see masked text.
            val maskedSummary = com.jarves.mh.outlaw.vault.VaultMask.maskKnown(rawOutcome.summary)
            val outcome = rawOutcome.copy(
                content = com.jarves.mh.outlaw.vault.VaultMask.maskKnown(rawOutcome.content),
                summary = if (autoRan && !rawOutcome.isError) maskedSummary + " · " + ((tool as? com.jarves.mh.outlaw.tool.AutoLine)?.autoLine() ?: com.jarves.mh.outlaw.tool.builtin.BlenderTexts.current.autoDone) else maskedSummary,
            )
            out(EngineEvent.ToolFinished(id, call, outcome.summary, outcome.isError))
            if (outcome.changedPaths.isNotEmpty()) out(EngineEvent.FilesChanged(id, outcome.changedPaths))
            if (!outcome.isError && (access == ToolAccess.WRITE || access == ToolAccess.DESTRUCTIVE || outcome.changedPaths.isNotEmpty())) wrote = true
            if (outcome.isError) options.onToolError?.let { learn ->
                val rule = try {
                    // Scrubbed like the model/chat copy (RV-H1b SHOULD 4): no key or query string reaches a vaccin.
                    learn(ctx, call.name, ErrorText.scrub(outcome.content))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null // a vaccin that cannot be written never changes the run
                }
                if (rule != null) out(EngineEvent.Note(id, VACCIN_TITLE, rule))
            }
            // beta3 3b: first 80 lines + first 30 error lines + last 120 lines, instead of a hard cut (masked once above, MCPX-A4-c).
            var content = OutputClip.smartClip(outcome.content, limits.maxToolOutputChars)
            // 0.2.0 O4: a page's, a mail's or a server's words are enveloped as outside text, never the person's request.
            content = com.jarves.mh.outlaw.tool.Provenance.envelope(call.name, content, outcome.isError)
            // 0.2.5 item 7 (Hermes): a failed call carries the « find the cause first » reminder.
            if (outcome.isError) content += LoopGuards.REFLECTION
            failStreak.record(call.name, outcome.isError, outcome.content, call.argumentsJson)?.let { if (askEnd == null) askEnd = it }
            synchronized(doom) { doom.record(call.name, call.argumentsJson, access, outcome.isError, outcome.content) }?.let { note ->
                content += note
                out(EngineEvent.Note(id, DOOM_LOOP_TITLE, "Je change d’approche"))  // 0.2.7 polish: no tool name in the trace
            }
            val sig = call.name + "\u0000" + call.argumentsJson
            val seen = repeats.merge(sig, 1) { a, b -> a + b } ?: 1
            if (seen >= options.repeatWarnAt) {
                content += "\n[Outlaw] This exact call was made $seen times in this run. Change approach instead of repeating it."
                out(EngineEvent.Note(id, "Boucle détectée", "Je change d’approche"))  // 0.2.7 polish: no tool name, no counter
            }
            return ModelMessage.ToolReply(call.id, call.name, content, outcome.isError, outcome.imagePaths)
        }

        private fun repeatedCallLimit(): String? {
            val worst = repeats.maxByOrNull { it.value } ?: return null
            return if (worst.value >= options.repeatStopAt) {
                "LOOP: le même appel (${worst.key.substringBefore('\u0000')}) a été répété ${worst.value} fois"
            } else {
                null
            }
        }

        private suspend fun checkpoint(call: ToolCall) {
            val cp = checkpointer ?: return
            try {
                cp.snapshot(ctx, "Avant ${call.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                out(EngineEvent.Note(id, "Point de sauvegarde impossible", e.message.orEmpty()))
            }
        }

        private fun detailOf(call: ToolCall): String {
            val a = call.argumentsJson.replace(Regex("\\s+"), " ")
            return if (a.length <= 160) a else a.take(157) + "…"
        }

        private fun refusalText(reason: RefusalReason, detail: String): String {
            val base = when (reason) {
                // OUTLAW 0.2.2 B2 (Top 20 n°8): the model hears it must not retry before the person writes again.
                RefusalReason.DENIED -> "Refusé par la personne. Ne réessaie pas cette action, ni une variante, avant son prochain message"
                RefusalReason.TIMEOUT -> "Pas de réponse : refusé"
                RefusalReason.ERROR -> "Erreur de validation : refusé"
                RefusalReason.PLAN_MODE -> "Mode Plan : lecture seule"
                RefusalReason.CANCELLED -> "Annulé"
                RefusalReason.UNKNOWN_TOOL -> "Outil inconnu"
            }
            return if (detail.isBlank()) base else "$base · $detail"
        }

        /** Gives every unanswered tool call of the last assistant message an answer, so the transcript stays valid. */
        fun answerOrphanCalls(text: String) {
            val lastAssistant = transcript.indexOfLast { it is ModelMessage.Assistant }
            if (lastAssistant < 0) return
            val a = transcript[lastAssistant] as ModelMessage.Assistant
            val answered = transcript.drop(lastAssistant + 1).filterIsInstance<ModelMessage.ToolReply>().map { it.callId }.toSet()
            a.toolCalls.filter { it.id !in answered }.forEach { c ->
                transcript += ModelMessage.ToolReply(c.id, c.name, text, isError = true)
            }
        }

        // ---------------------------------------------------------------- end of a turn

        private suspend fun afterTurnEnd(): Next {
            val g = goal
            val check = options.goalCheck
            var goalEvidence = ""
            if (g != null && check != null) {
                val verdict = try { check.check(ctx, g) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    GoalVerdict.NotMet("the goal check itself failed: ${e.message.orEmpty()}")
                }
                when (verdict) {
                    is GoalVerdict.Met -> {
                        goalEvidence = verdict.evidence
                        out(EngineEvent.Note(id, "Objectif atteint", verdict.evidence.take(200)))
                    }
                    is GoalVerdict.NotMet -> {
                        if (goalRounds >= g.maxRounds) {
                            return Next.End(RunEnd.UNVERIFIED, "Objectif non prouvé après ${g.maxRounds} relances : ${verdict.evidence.take(200)}")
                        }
                        goalRounds++
                        afterFailedCheck = true
                        out(EngineEvent.Note(id, "Objectif pas encore atteint", "Relance $goalRounds/${g.maxRounds}"))
                        return Next.Continue(
                            "[Outlaw] The goal is not proven yet: ${g.condition}\nCheck result:\n" +
                                clip(verdict.evidence, limits.maxToolOutputChars / 2) + "\nKeep working until it passes.",
                        )
                    }
                }
            }
            if (!wrote) {
                return Next.End(if (goalEvidence.isNotEmpty()) RunEnd.VERIFIED else RunEnd.DONE, goalEvidence.take(200))
            }
            val vg = verifiedGate ?: return Next.End(RunEnd.UNVERIFIED, "Non vérifié : aucune vérification disponible")
            out(EngineEvent.Note(id, "Vérification", "Lancement des contrôles du projet"))
            val verdict = try { vg.verify(ctx) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                return Next.End(RunEnd.UNVERIFIED, "Non vérifié : la vérification a échoué (${e.message.orEmpty()})")
            }
            return when (verdict) {
                is VerifyVerdict.Passed -> {
                    out(EngineEvent.Note(id, "Vérifié", "${verdict.command} : ${verdict.summary}".take(200)))
                    Next.End(RunEnd.VERIFIED, "${verdict.command} : ${verdict.summary}")
                }
                is VerifyVerdict.Failed -> {
                    if (fixRounds >= options.maxFixRounds) {
                        Next.End(RunEnd.UNVERIFIED, "Non vérifié : ${verdict.command} échoue encore après ${options.maxFixRounds} corrections")
                    } else {
                        fixRounds++
                        afterFailedCheck = true
                        out(EngineEvent.Note(id, "Vérification échouée", "${verdict.command} · correction $fixRounds/${options.maxFixRounds}"))
                        Next.Continue(
                            "[Outlaw] The check `${verdict.command}` failed after your changes. Output:\n" +
                                clip(verdict.output, limits.maxToolOutputChars / 2) + "\nFix the cause, then stop when it should pass.",
                        )
                    }
                }
                VerifyVerdict.NoCheck -> Next.End(RunEnd.UNVERIFIED, "Non vérifié : aucune commande de test connue pour ce projet")
                VerifyVerdict.Overridden -> Next.End(RunEnd.UNVERIFIED, "Terminé sans vérification (ton choix)")
            }
        }
    }

    private sealed interface StreamResult {
        /** True when this attempt put thinking on screen. */
        val thinkingShown: Boolean

        data class Ok(
            val text: String,
            val calls: List<ToolCall>,
            val finish: FinishReason,
            val opaque: List<OpaqueBlock> = emptyList(),
            /** Calls that started but never got their end event (cut mid-arguments). */
            val openCalls: Set<String> = emptySet(),
            override val thinkingShown: Boolean = false,
        ) : StreamResult
        data class Failed(
            val error: ProviderError,
            /** The text this attempt already streamed to the chat before it failed. */
            val partialText: String = "",
            override val thinkingShown: Boolean = false,
        ) : StreamResult
    }

    private sealed interface Next {
        data class Continue(val message: String) : Next
        data class End(val end: RunEnd, val detail: String) : Next
    }

    companion object {
        /** The Note title carrying steering accepted but never read, handed back so the composer offers it again. */
        const val UNREAD_STEERING_TITLE = "Message non lu"

        /** The Note title when steering is kept in a parked run's transcript for the resume. */
        const val STEERING_KEPT_TITLE = "Message gardé pour la reprise"

        /** beta3 3c: the Note title when the same failing edit / build error came back 3 times. */
        const val DOOM_LOOP_TITLE = "Même échec répété"

        /** 0.2.5 item 7: the Note title when a turn end was sent back (silence, or an action announced without a tool). */
        const val GUARD_TITLE = "Relance"
        /** 0.2.7: the run stopped after 3 failures of one tool and asks the person. */
        const val ASK_TITLE = "Je te demande"

        /** The Note title when a repeated tool error became a « vaccin » rule (H5, `.outlaw/vaccins.md`). */
        const val VACCIN_TITLE = "Vaccin appris"

        /** The turn added after text cut by a network failure, so the retry continues instead of repeating it. */
        const val CONTINUE_AFTER_CUT =
            "[Outlaw] The connection dropped in the middle of your answer. Continue exactly where the text above stops, without repeating any of it."

        /** Head + tail of a long output, with how much was cut in the middle (4G and context budget). */
        fun clip(text: String, max: Int): String {
            if (max <= 0 || text.length <= max) return text
            val marker = "\n[… ${text.length - max} chars cut]\n"
            val keep = (max - marker.length).coerceAtLeast(0)
            val head = keep * 2 / 3
            val tail = keep - head
            return text.take(head) + marker + text.takeLast(tail)
        }
    }
}

/**
 * Raw exception text can carry a request URL with its query or a credential echoed by a proxy; it is scrubbed before it
 * reaches the chat or a RunResult (H2's WireCodec scrubs the provider's own error bodies the same way).
 */
object ErrorText {
    private val urlQuery = Regex("""(https?://[^\s?#]+)[?#]\S*""")
    private val keyed = Regex("""(?i)\b(api[_-]?key|x-api-key|key|token|access_token|secret|password|authorization)\s*([=:])\s*("?)[^\s"&,;]+""")
    private val bearer = Regex("""(?i)\bbearer\s+[A-Za-z0-9._~+/=-]+""")
    private val skKey = Regex("""\b(sk|rk|pk)-[A-Za-z0-9_-]{8,}""")
    private val googleKey = Regex("""\bAIza[0-9A-Za-z_-]{20,}""")

    fun scrub(text: String): String = text
        .replace(urlQuery) { it.groupValues[1] + "?…" }
        .replace(bearer, "Bearer …")
        .replace(keyed) { it.groupValues[1] + it.groupValues[2] + it.groupValues[3] + "…" }
        .replace(skKey) { it.groupValues[1] + "-…" }
        .replace(googleKey, "AIza…")
        .take(500)
}
