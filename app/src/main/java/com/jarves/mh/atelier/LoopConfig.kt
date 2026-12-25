package com.jarves.mh.atelier

import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.provider.RetryPolicy
import org.json.JSONArray
import org.json.JSONObject

/**
 * Atelier (level 1): the agent-loop settings the agent may tune from chat — `loop.json`. Every field optional (absent =
 * the shipped [LoopLimits] / [RetryPolicy]). Tool permissions can only TIGHTEN: [deniedTools] are removed from the run,
 * [askTools] always ask the person (even a read). There is no « allow » field and the schema refuses one: a run can
 * never become less strict through this file (the hard rules are in [AtelierInvariants]).
 */
data class LoopConfig(
    val maxSteps: Int? = null,
    val maxToolCallsPerStep: Int? = null,
    val maxRunMinutes: Int? = null,
    val maxToolOutputChars: Int? = null,
    /** Model-call retries after a retryable provider error (0 = no retry). */
    val retries: Int? = null,
    val deniedTools: Set<String> = emptySet(),
    val askTools: Set<String> = emptySet(),
) {
    /** [base] with this file's values on top. */
    fun applyTo(base: LoopLimits): LoopLimits = base.copy(
        maxSteps = maxSteps ?: base.maxSteps,
        maxToolCallsPerStep = maxToolCallsPerStep ?: base.maxToolCallsPerStep,
        maxRunMillis = maxRunMinutes?.let { it * 60_000L } ?: base.maxRunMillis,
        maxToolOutputChars = maxToolOutputChars ?: base.maxToolOutputChars,
    )

    fun retryPolicy(base: RetryPolicy = RetryPolicy()): RetryPolicy = retries?.let { base.copy(maxAttempts = it + 1) } ?: base

    val isDefault: Boolean get() = this == LoopConfig()
}

object LoopConfigSchema {
    val MAX_STEPS = 1..200
    val MAX_TOOL_CALLS = 1..16
    val MAX_RUN_MINUTES = 1..120
    val MAX_TOOL_OUTPUT = 2_000..64_000
    val RETRIES = 0..8
    private val TOOL = Regex("^[A-Za-z0-9_.:-]{1,64}$")
    private val KEYS = setOf("schema", "maxSteps", "maxToolCallsPerStep", "maxRunMinutes", "maxToolOutputChars", "retries", "tools")

    sealed interface Parsed {
        data class Ok(val config: LoopConfig) : Parsed
        data class Invalid(val errors: List<String>) : Parsed
    }

    fun parse(text: String): Parsed {
        val o = try {
            JSONObject(text)
        } catch (e: org.json.JSONException) {
            return Parsed.Invalid(listOf("JSON illisible : ${e.message.orEmpty().take(120)}"))
        }
        val errors = ArrayList<String>()
        o.keys().asSequence().filter { it !in KEYS }.forEach { errors += "clé inconnue : $it" }
        if (o.has("schema") && o.opt("schema") != 1) errors += "schema doit valoir 1"
        fun int(key: String, range: IntRange): Int? {
            if (!o.has(key)) return null
            val n = o.opt(key)
            if (n !is Int) { errors += "$key doit être un entier"; return null }
            if (n !in range) { errors += "$key doit être entre ${range.first} et ${range.last} (reçu $n)"; return null }
            return n
        }
        val steps = int("maxSteps", MAX_STEPS)
        val calls = int("maxToolCallsPerStep", MAX_TOOL_CALLS)
        val minutes = int("maxRunMinutes", MAX_RUN_MINUTES)
        val chars = int("maxToolOutputChars", MAX_TOOL_OUTPUT)
        val retries = int("retries", RETRIES)
        var denied = emptySet<String>()
        var ask = emptySet<String>()
        if (o.has("tools")) {
            val t = o.opt("tools") as? JSONObject
            if (t == null) errors += "tools doit être un objet"
            else {
                t.keys().asSequence().filter { it != "deny" && it != "ask" }.forEach {
                    errors += "tools : clé « $it » refusée (seuls deny et ask existent : une permission ne peut que se resserrer)"
                }
                denied = names(t, "deny", errors)
                ask = names(t, "ask", errors)
            }
        }
        if (errors.isNotEmpty()) return Parsed.Invalid(errors)
        return Parsed.Ok(LoopConfig(steps, calls, minutes, chars, retries, denied, ask))
    }

    fun toJson(c: LoopConfig): String {
        val o = JSONObject().put("schema", 1)
        c.maxSteps?.let { o.put("maxSteps", it) }
        c.maxToolCallsPerStep?.let { o.put("maxToolCallsPerStep", it) }
        c.maxRunMinutes?.let { o.put("maxRunMinutes", it) }
        c.maxToolOutputChars?.let { o.put("maxToolOutputChars", it) }
        c.retries?.let { o.put("retries", it) }
        if (c.deniedTools.isNotEmpty() || c.askTools.isNotEmpty()) {
            val t = JSONObject()
            if (c.deniedTools.isNotEmpty()) t.put("deny", JSONArray(c.deniedTools.sorted()))
            if (c.askTools.isNotEmpty()) t.put("ask", JSONArray(c.askTools.sorted()))
            o.put("tools", t)
        }
        return o.toString(2) + "\n"
    }

    /** What the agent sees for `get loop.json` when nothing was changed: the shipped values, written out. */
    fun defaultsJson(limits: LoopLimits = LoopLimits(), retry: RetryPolicy = RetryPolicy()): String = toJson(
        LoopConfig(limits.maxSteps, limits.maxToolCallsPerStep, (limits.maxRunMillis / 60_000L).toInt(), limits.maxToolOutputChars, retry.maxAttempts - 1),
    )

    private fun names(t: JSONObject, key: String, errors: MutableList<String>): Set<String> {
        if (!t.has(key)) return emptySet()
        val a = t.opt(key) as? JSONArray ?: return emptySet<String>().also { errors += "tools.$key doit être une liste de noms d’outils" }
        val out = LinkedHashSet<String>()
        for (i in 0 until a.length()) {
            val n = a.opt(i) as? String
            if (n == null || !TOOL.matches(n)) errors += "tools.$key : nom d’outil invalide « ${a.opt(i)} »" else out += n
        }
        if (out.size > 64) errors += "tools.$key : 64 outils au plus"
        return out
    }
}
