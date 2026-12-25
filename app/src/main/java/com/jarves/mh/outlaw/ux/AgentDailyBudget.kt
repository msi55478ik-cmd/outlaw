package com.jarves.mh.outlaw.ux

import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * 0.2.5 ROOT STEER 1 (ORDERS item 10, ALTERNATIVES_1107 « un budget vérifié avant de commencer, avec un arrêt pour la
 * journée ») — each agent's own daily budget (tokens, dollars, megabytes; blank = none), across every project it works in.
 * [BudgetGuard] checks it BEFORE each model call of the agent's runs (so a run of an agent whose day is spent never
 * reaches the provider) and pauses the agent with the project-cap card; only the person's « Continuer » gives one more
 * day's worth, for today only. The day is the phone's local date; the next day starts at zero.
 */
class AgentDailyBudget(
    dir: File,
    private val today: () -> String = { java.time.LocalDate.now().toString() },
    private val io: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "outlaw-agent-budget").apply { isDaemon = true } },
) {
    /** What one agent spent on one local day, and how many day-caps the person allowed with « Continuer ». */
    data class Day(val date: String, val tokens: Long = 0, val costMicros: Long = 0, val bytes: Long = 0, val allowance: Int = 1) {
        val megabytes: Double get() = bytes / 1_048_576.0
    }

    private val capStore = BudgetCapStore(File(dir, "agent_budget_caps.tsv"), io)
    private val dayFile = File(dir, "agent_budget_days.tsv")
    private val _days = MutableStateFlow(loadDays())

    val caps: StateFlow<Map<String, BudgetCaps>> get() = capStore.caps
    val days: StateFlow<Map<String, Day>> = _days

    fun cap(agentId: String): BudgetCaps = capStore.get(agentId)

    fun setCap(agentId: String, caps: BudgetCaps) = capStore.set(agentId, caps)

    /** Today's spend of [agentId] (a day that is not today reads as zero). */
    fun today(agentId: String): Day = today().let { d -> _days.value[agentId]?.takeIf { it.date == d } ?: Day(d) }

    /** Why [agentId] is over its budget for today, or null (no cap = never). */
    fun over(agentId: String): String? {
        val c = cap(agentId)
        if (c.none) return null
        val d = today(agentId)
        val n = d.allowance
        val t = EngineTexts.current
        return when {
            c.maxTokens != null && d.tokens >= c.maxTokens * n -> t.overTokens
            c.maxCostMicros != null && d.costMicros >= c.maxCostMicros * n -> t.overCost
            c.maxMegabytes != null && d.megabytes >= c.maxMegabytes * n -> t.overData
            else -> null
        }
    }

    /** « 1,2 k jetons · 0,0 Mo · 0,01 $ » — today's spend, in the meter's words. */
    fun line(agentId: String, t: EngineTexts = EngineTexts.current): String = today(agentId).let { d ->
        BudgetMeter(usage = com.jarves.mh.outlaw.core.UsageTotals(inputTokens = d.tokens), bytes = d.bytes, costMicros = d.costMicros).line(t)
    }

    internal fun record(agentId: String, tokens: Long, costMicros: Long, bytes: Long) {
        if (tokens == 0L && costMicros == 0L && bytes == 0L) return
        _days.update { all ->
            val d = today(agentId)
            all + (agentId to d.copy(tokens = d.tokens + tokens, costMicros = d.costMicros + costMicros, bytes = d.bytes + bytes))
        }
        // Megabytes move with every streamed chunk: written with the next token / cost count, not per chunk.
        if (tokens != 0L || costMicros != 0L) io.execute { persist() }
    }

    /** The person's « Continuer » on the paused agent: one more day-cap's worth, today only. */
    fun continueToday(agentId: String) {
        _days.update { all -> val d = today(agentId); all + (agentId to d.copy(allowance = d.allowance + 1)) }
        io.execute { persist() }
    }

    /** Waits for the writes queued so far (tests, shutdown). */
    fun flush() { capStore.flush(); io.submit {}.get() }

    @Synchronized private fun persist() = runCatching {
        dayFile.parentFile?.mkdirs()
        val tmp = File(dayFile.path + ".tmp")
        tmp.writeText(_days.value.entries.joinToString("") { (k, d) -> "$k\t${d.date}\t${d.tokens}\t${d.costMicros}\t${d.bytes}\t${d.allowance}\n" })
        if (!tmp.renameTo(dayFile)) { dayFile.writeText(tmp.readText()); tmp.delete() }
    }

    private fun loadDays(): Map<String, Day> = runCatching {
        if (!dayFile.isFile) return@runCatching emptyMap()
        dayFile.readLines().mapNotNull { l ->
            val f = l.split('\t')
            if (f.size < 6 || f[0].isBlank()) null
            else f[0] to Day(f[1], f[2].toLongOrNull() ?: 0, f[3].toLongOrNull() ?: 0, f[4].toLongOrNull() ?: 0, f[5].toIntOrNull()?.coerceAtLeast(1) ?: 1)
        }.toMap()
    }.getOrDefault(emptyMap())
}
