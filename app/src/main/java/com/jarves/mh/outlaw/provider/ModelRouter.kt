package com.jarves.mh.outlaw.provider

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** The person's thinking choice in the picker (scope 33); AUTO = the profile's table per task. */
enum class ThinkingOverride(val setting: ThinkingSetting?) {
    AUTO(null),
    OFF(ThinkingSetting.OFF),
    LOW(ThinkingSetting("low", 2_048)),
    MEDIUM(ThinkingSetting("medium", 8_192)),
    HIGH(ThinkingSetting("high", 16_384)),
}

/** Routing options: the failover chain, « Pilote de quota » (cheap first, strong for plan/debug/critic: HA 48 advisor). */
data class RouterOptions(
    /** Ordered: the person's chosen model first, then other configured keys (Gemini first by default). */
    val chain: List<ProviderConfig>,
    val quotaPilot: Boolean = false,
    val cheap: ProviderConfig? = null,
    val strong: ProviderConfig? = null,
    val thinking: ThinkingOverride = ThinkingOverride.AUTO,
    /** Retryable failures in a row on one provider before moving to the next (§7.3 rule 7). */
    val failoverAfterRetryable: Int = 3,
)

/** What the router did that the person should see as one line (« nouvel essai dans 4 s », « bascule vers DeepSeek »). */
sealed interface RouterNote {
    data class Retrying(val config: ProviderConfig, val attempt: Int, val delayMs: Long, val error: ProviderError) : RouterNote
    data class FailingOver(val from: ProviderConfig, val to: ProviderConfig, val error: ProviderError) : RouterNote
}

/**
 * Routing, failover and thinking control (scope 33, MASTER_SPEC 1.9, HA 48). For each step the router picks the
 * config (advisor routing when « Pilote de quota » is on), shapes the neutral request with that model's profile, and
 * streams it. Before ANY content of an attempt reached the caller, retryable failures (4G drop, 429, 5xx) are retried
 * with [RetryPolicy] backoff (Retry-After wins) — invisible and safe, nothing was shown or run. AUTH / QUOTA /
 * MODEL_UNAVAILABLE, or [RouterOptions.failoverAfterRetryable] retryable failures in a row, move to the next config in
 * the chain with the SAME neutral transcript re-shaped for that model's dialect. A failure after content was already
 * streamed is returned as-is: the loop retries that step visibly (« nouvel essai »), and a tool already run is never re-run.
 */
class ModelRouter(
    private val profiles: ModelProfiles,
    private val providerFor: (ProviderConfig) -> ModelProvider,
    private val options: RouterOptions,
    private val policy: RetryPolicy = RetryPolicy(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    init {
        require(options.chain.isNotEmpty()) { "aucun modèle configuré" }
    }

    /** The config for a step: strong for PLAN/DEBUG/CRITIC (or after a failed verify) when the pilot is on, cheap otherwise. */
    fun pick(task: TaskKind, escalate: Boolean = false): ProviderConfig {
        val first = options.chain.first()
        if (!options.quotaPilot) return first
        val strongTask = escalate || task == TaskKind.PLAN || task == TaskKind.DEBUG || task == TaskKind.CRITIC
        return if (strongTask) options.strong ?: first else options.cheap ?: first
    }

    /** Shapes [request] for [config]'s profile, then applies the person's thinking override. */
    fun shape(config: ProviderConfig, request: ModelRequest, task: TaskKind, projectContext: String, cacheKey: String?, schema: String? = null): ModelRequest {
        val profile = profiles.profileFor(config)
        val shaped = profile.shape(request.copy(model = config.model), task, projectContext, cacheKey, schema)
        val over = options.thinking.setting ?: return shaped
        return shaped.copy(effort = over.effort, shape = shaped.shape.copy(thinking = over))
    }

    fun stream(
        request: ModelRequest,
        task: TaskKind,
        projectContext: String,
        cacheKey: String?,
        schema: String? = null,
        escalate: Boolean = false,
        onNote: (RouterNote) -> Unit = {},
    ): Flow<ModelEvent> = flow {
        val first = pick(task, escalate)
        val chain = (listOf(first) + options.chain).distinct()
        var lastError: ProviderError? = null
        /** The chain's end errors, per config (RV-H2 SHOULD: the final error is the most useful one, not merely the last). */
        val endErrors = ArrayList<ProviderError>()
        var attempts = 0
        for ((index, config) in chain.withIndex()) {
            val provider = providerFor(config)
            val shaped = shape(config, request, task, projectContext, cacheKey, schema)
            var retryableInRow = 0
            var moveOn = false
            while (!moveOn) {
                attempts++
                var forwarded = false
                var failed: ProviderError? = null
                // Usage and provider state are held until the attempt shows content or finishes, so a silent retry
                // never leaves a dead attempt's opaque blocks in the step (contract v2 ProviderState).
                val held = ArrayList<ModelEvent>()
                provider.stream(shaped).collect { e ->
                    when (e) {
                        is ModelEvent.Failed -> failed = e.error
                        is ModelEvent.Usage, is ModelEvent.ProviderState -> {
                            if (forwarded) emit(e) else held.add(e)
                        }
                        else -> {
                            held.forEach { emit(it) }
                            held.clear()
                            if (e !is ModelEvent.Finished) forwarded = true
                            emit(e)
                        }
                    }
                }
                val err = failed ?: return@flow // Finished was emitted
                lastError = err
                if (forwarded || err.kind == ProviderErrorKind.BAD_REQUEST || err.kind == ProviderErrorKind.CANCELLED || err.kind == ProviderErrorKind.CONTEXT_TOO_LONG || err.kind == ProviderErrorKind.BUDGET) {
                    // CONTEXT_TOO_LONG: the loop compacts (H5) and retries once; another provider would not help.
                    emit(ModelEvent.Failed(err))
                    return@flow
                }
                if (err.retryable && !policy.parks(err)) {
                    retryableInRow++
                    // Out of attempts still gives the next provider one try: failover is not a retry.
                    if (retryableInRow < options.failoverAfterRetryable && attempts < policy.maxAttempts) {
                        val wait = policy.delayFor(retryableInRow - 1, err.retryAfterMs)
                        onNote(RouterNote.Retrying(config, attempts, wait, err))
                        sleep(wait)
                        continue
                    }
                }
                moveOn = true
                endErrors += err
                chain.getOrNull(index + 1)?.let { onNote(RouterNote.FailingOver(config, it, err)) }
            }
        }
        emit(ModelEvent.Failed(finalError(endErrors) ?: lastError ?: ProviderError(ProviderErrorKind.SERVER, "aucun fournisseur n’a répondu")))
    }

    /**
     * Which chain error ends the step: a park-worthy one first (the person's QUOTA parks the run instead of failing it on
     * a spare key's AUTH), then a retryable one (the loop may try again later), else the last.
     */
    internal fun finalError(errors: List<ProviderError>): ProviderError? =
        errors.firstOrNull { policy.parks(it) } ?: errors.lastOrNull { it.retryable } ?: errors.lastOrNull()
}
