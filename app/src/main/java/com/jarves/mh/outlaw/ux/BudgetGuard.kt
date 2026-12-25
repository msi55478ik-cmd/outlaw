package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ProviderError
import com.jarves.mh.outlaw.core.ProviderErrorKind
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.CostTable
import com.jarves.mh.outlaw.provider.ModelProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** Scope 32 / MASTER_SPEC 1.9-1.10 — the person's caps for one session (null = no cap on that axis). */
data class BudgetCaps(val maxTokens: Long? = null, val maxCostMicros: Long? = null, val maxMegabytes: Double? = null) {
    val none: Boolean get() = maxTokens == null && maxCostMicros == null && maxMegabytes == null

    companion object {
        /** RV-H8 MUST 1 — the cap dialog's fields: thousands of tokens, dollars, megabytes; blank / 0 / unreadable = no cap. */
        fun parse(tokensK: String, dollars: String, megabytes: String): BudgetCaps {
            // RV-H8b SHOULD 7: plain numbers only (no « 1e9 », no « Infinity »): digits, one separator, spaces.
            fun num(s: String) = s.trim().takeIf { Regex("[0-9]+([.,][0-9]*)?|[.,][0-9]+").matches(it.replace(Regex("[\\s\u00a0\u202f]"), "")) }
                ?.replace(',', '.')?.replace(Regex("[\\s\u00a0\u202f]"), "")?.toDoubleOrNull()?.takeIf { it > 0 && it.isFinite() }
            return BudgetCaps(
                maxTokens = num(tokensK)?.let { (it * 1000).toLong() }?.takeIf { it > 0 },
                maxCostMicros = num(dollars)?.let { (it * 1_000_000).toLong() }?.takeIf { it > 0 },
                maxMegabytes = num(megabytes),
            )
        }
    }
}

/**
 * RV-H8 MUST 1 — the person's caps, per project, kept on the phone (one line per project: id, tokens, cost µ$, Mo).
 * [BudgetGuard] reads them through `caps = store::get`, so a cap set in the chat applies to the very next model call.
 */
class BudgetCapStore(
    private val file: java.io.File,
    private val io: java.util.concurrent.ExecutorService = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "outlaw-budget-caps").apply { isDaemon = true } },
) {
    private val _caps = MutableStateFlow(load())
    val caps: StateFlow<Map<String, BudgetCaps>> = _caps

    fun get(projectId: String): BudgetCaps = _caps.value[projectId] ?: BudgetCaps()

    private val _writeError = MutableStateFlow<String?>(null)

    /** PB1-10: the last write failure (null once a write succeeds), for the cap dialog to show; never swallowed. */
    val writeError: StateFlow<String?> = _writeError

    /**
     * PB1-10 (RV-H8b 7): the cap applies at once (the guard reads [caps]); the file is written on [io], never on the
     * caller's (main) thread, in call order.
     */
    fun set(projectId: String, caps: BudgetCaps) {
        _caps.update { if (caps.none) it - projectId else it + (projectId to caps) }
        io.execute { persist() }
    }

    /** Waits for the writes queued so far (tests, shutdown). */
    fun flush() { io.submit {}.get() }

    @Synchronized private fun persist() {
        val snapshot = _caps.value
        val result = runCatching {
            file.parentFile?.mkdirs()
            val tmp = java.io.File(file.path + ".tmp")
            tmp.writeText(snapshot.entries.joinToString("") { (k, c) -> "$k\t${c.maxTokens ?: ""}\t${c.maxCostMicros ?: ""}\t${c.maxMegabytes ?: ""}\n" })
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }
        _writeError.value = result.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
    }

    private fun load(): Map<String, BudgetCaps> = runCatching {
        if (!file.isFile) return@runCatching emptyMap()
        file.readLines().mapNotNull { l ->
            val f = l.split('\t')
            if (f.size < 4 || f[0].isBlank()) null
            else f[0] to BudgetCaps(f[1].toLongOrNull(), f[2].toLongOrNull(), f[3].toDoubleOrNull())
        }.filter { !it.second.none }.toMap()
    }.getOrDefault(emptyMap())
}

/** The « Compteur » of one session: what the wire carried and what it cost. */
data class BudgetMeter(
    val usage: UsageTotals = UsageTotals(),
    val bytes: Long = 0,
    val costMicros: Long = 0,
    val cacheSavingMicros: Long = 0,
    /** Multiplier of the caps the person allowed with « continuer » (1 = the caps as set). */
    val allowance: Int = 1,
    val parked: Boolean = false,
) {
    val tokens: Long get() = usage.inputTokens + usage.outputTokens
    val megabytes: Double get() = bytes / 1_048_576.0

    /** « 12,3 k jetons · 0,4 Mo · 0,03 $ » — the meter line the chat shows. */
    fun line(t: EngineTexts = EngineTexts.current): String {
        // PB1-3: the words and number format of the phone's locale (strings_pb1.xml), French by default.
        val k = if (tokens >= 1000) t.fmt(t.tokensK, tokens / 1000.0) else "$tokens"
        val base = t.fmt(t.meter, k, megabytes, costMicros / 1_000_000.0)
        return if (usage.cachedInputTokens > 0) base + " · " + t.fmt(t.meterCache, usage.cachedInputTokens) else base
    }
}

/**
 * Counts every model call of a session and PARKS the run at the cap: the next call answers a QUOTA failure carrying
 * [PARK_TEXT], which the loop turns into RunEnd.PARKED (never a silent continue). Only [continueOnce] — the person's
 * « continuer » tap — lets the session go on, by one more cap's worth; nothing raises a cap on its own.
 */
class BudgetGuard(
    private val caps: (sessionKey: String) -> BudgetCaps,
    private val costs: CostTable = CostTable(),
    /** 0.2.5 ROOT STEER 1: each agent's own daily budget, checked before each call of its runs; null = none. */
    val agents: AgentDailyBudget? = null,
) {
    /** The agent whose daily budget parked a session: the session's « Continuer » gives that agent one more day's worth. */
    private val parkedAgent = java.util.concurrent.ConcurrentHashMap<String, String>()

    private val _meters = MutableStateFlow<Map<String, BudgetMeter>>(emptyMap())
    val meters: StateFlow<Map<String, BudgetMeter>> = _meters

    fun meter(sessionKey: String): BudgetMeter = _meters.value[sessionKey] ?: BudgetMeter()

    /** Why the session is over its cap now, or null. */
    fun over(sessionKey: String): String? {
        val c = caps(sessionKey)
        if (c.none) return null
        val m = meter(sessionKey)
        val n = m.allowance
        return when {
            c.maxTokens != null && m.tokens >= c.maxTokens * n -> EngineTexts.current.overTokens
            c.maxCostMicros != null && m.costMicros >= c.maxCostMicros * n -> EngineTexts.current.overCost
            c.maxMegabytes != null && m.megabytes >= c.maxMegabytes * n -> EngineTexts.current.overData
            else -> null
        }
    }

    /** The person's « continuer » on the parked card: one more cap's worth for this session. */
    fun continueOnce(sessionKey: String) {
        val agent = parkedAgent.remove(sessionKey)
        if (agent != null) {
            // Parked by the agent's day, not by the project's cap: the agent gets one more day's worth, the project's
            // own allowance is unchanged.
            agents?.continueToday(agent)
            _meters.update { all -> all + (sessionKey to (all[sessionKey] ?: BudgetMeter()).copy(parked = false)) }
            return
        }
        _meters.update { all ->
            val m = all[sessionKey] ?: BudgetMeter()
            all + (sessionKey to m.copy(allowance = m.allowance + 1, parked = false))
        }
    }

    fun reset(sessionKey: String) = _meters.update { it - sessionKey }

    internal fun record(sessionKey: String, model: String, usage: UsageTotals? = null, bytes: Long = 0, agentId: String? = null) {
        val cost = usage?.let { costs.costMicros(model, it.inputTokens, it.outputTokens, it.cachedInputTokens, it.cacheWriteTokens) } ?: 0
        val saving = usage?.let { costs.cacheSavingMicros(model, it.cachedInputTokens) } ?: 0
        // Counted once, outside the meters' update (which may run its block again under contention).
        if (agentId != null) agents?.record(agentId, usage?.let { it.inputTokens + it.outputTokens } ?: 0, cost, bytes)
        _meters.update { all ->
            val m = all[sessionKey] ?: BudgetMeter()
            all + (sessionKey to m.copy(
                usage = if (usage == null) m.usage else m.usage + usage,
                bytes = m.bytes + bytes,
                costMicros = m.costMicros + cost,
                cacheSavingMicros = m.cacheSavingMicros + saving,
            ))
        }
    }

    private fun park(sessionKey: String) = _meters.update { all -> all + (sessionKey to (all[sessionKey] ?: BudgetMeter()).copy(parked = true)) }

    /** [inner] with the meter and the cap of [sessionKey] (one chat / project session). */
    fun wrap(inner: ModelProvider, sessionKey: String, agentId: String? = null): ModelProvider = object : ModelProvider {
        override val config get() = inner.config
        override fun stream(request: ModelRequest): Flow<ModelEvent> = flow {
            // 0.2.5 ROOT STEER 1: the agent's day first — checked before every call, so a new run of an agent whose day
            // is spent never reaches the provider; the agent waits for the person's « Continuer » (or tomorrow).
            val agentWhy = agentId?.let { a -> agents?.over(a) }
            if (agentId != null && agentWhy != null) {
                parkedAgent[sessionKey] = agentId
                park(sessionKey)
                emit(ModelEvent.Failed(ProviderError(ProviderErrorKind.BUDGET, "${EngineTexts.current.agentPark} ($agentWhy : ${agents!!.line(agentId)})")))
                return@flow
            }
            val reason = over(sessionKey)
            if (reason != null) {
                park(sessionKey)
                emit(ModelEvent.Failed(ProviderError(ProviderErrorKind.BUDGET, "${EngineTexts.current.park} ($reason : ${meter(sessionKey).line()})")))
                return@flow
            }
            record(sessionKey, request.model, bytes = requestBytes(request), agentId = agentId)
            inner.stream(request).collect { e ->
                when (e) {
                    is ModelEvent.Usage -> record(sessionKey, request.model, usage = UsageTotals.of(e), agentId = agentId)
                    is ModelEvent.TextDelta -> record(sessionKey, request.model, bytes = e.text.length.toLong(), agentId = agentId)
                    is ModelEvent.ThinkingDelta -> record(sessionKey, request.model, bytes = e.text.length.toLong(), agentId = agentId)
                    is ModelEvent.ToolCallArgs -> record(sessionKey, request.model, bytes = e.fragment.length.toLong(), agentId = agentId)
                    else -> Unit
                }
                emit(e)
            }
        }
    }

    private fun requestBytes(r: ModelRequest): Long =
        r.system.length.toLong() + r.messages.sumOf { it.toString().length.toLong() } + r.tools.sumOf { (it.description.length + it.parametersSchema.length).toLong() }

    companion object {
        const val PARK_TEXT = "Budget atteint · continuer\u00A0?"
    }
}

/**
 * PB1-12 (RV-H8c S2): a side call (the /compact summary) refused by [BudgetGuard] at the cap. Its message is the park line
 * the chat shows (« Budget atteint · continuer ? (jetons : …) »), so the person reads why, not a generic failure.
 */
class BudgetParkedException(message: String) : IllegalStateException(message)
