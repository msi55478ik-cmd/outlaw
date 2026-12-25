package com.jarves.mh.outlaw.tool.builtin


import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/** Built-in « Réflexion pas à pas » (sequential-thinking): numbered thoughts, revisions and branches, per run. READ. */
object ThinkingServer {
    const val ID = "sequential-thinking"
    private const val MAX_HISTORY = 200

    fun tools(): List<Tool> = listOf(Think())

    class Think : BuiltinTool(ID, "sequentialthinking",
        "Think step by step: one thought per call (thoughtNumber/totalThoughts), revise (isRevision, revisesThought) or branch (branchFromThought, branchId); nextThoughtNeeded=false when done.",
        objectSchema(listOf(
            "thought" to stringProp("This thought"), "nextThoughtNeeded" to boolProp("Another thought follows"),
            "thoughtNumber" to intProp("1-based"), "totalThoughts" to intProp("Estimate, may change"),
            "isRevision" to boolProp("Revises an earlier thought"), "revisesThought" to intProp("Which one"),
            "branchFromThought" to intProp("Branch point"), "branchId" to stringProp("Branch name"), "needsMoreThoughts" to boolProp("Extend past the estimate"),
        ), listOf("thought", "nextThoughtNeeded", "thoughtNumber", "totalThoughts")), ToolAccess.READ) {
        private val history = ConcurrentHashMap<String, MutableList<JSONObject>>()

        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val o = runCatching { JSONObject(call.argumentsJson) }.getOrNull() ?: return err("arguments are not a JSON object")
            val thought = o.optString("thought").ifBlank { return bad("thought is missing", """{"thought":"…","nextThoughtNeeded":true,"thoughtNumber":1,"totalThoughts":3}""") }
            val n = o.optInt("thoughtNumber", 0).takeIf { it >= 1 } ?: return bad("thoughtNumber must be >= 1", """{"thoughtNumber":1}""")
            val total = maxOf(o.optInt("totalThoughts", n), n)
            val list = history.getOrPut(context.runId) { ArrayList() }
            synchronized(list) {
                list += JSONObject().put("thought", thought.take(4000)).put("thoughtNumber", n).put("branchId", o.optString("branchId"))
                while (list.size > MAX_HISTORY) list.removeAt(0)
                val branches = list.mapNotNull { it.optString("branchId").takeIf(String::isNotBlank) }.distinct()
                val out = JSONObject().put("thoughtNumber", n).put("totalThoughts", total)
                    .put("nextThoughtNeeded", o.optBoolean("nextThoughtNeeded")).put("branches", JSONArray(branches)).put("thoughtHistoryLength", list.size)
                return ToolOutcome(out.toString(), "réflexion $n/$total")
            }
        }
    }
}

/** Built-in « Heure » (time): now in a zone, convert HH:MM between IANA zones. READ, offline. */
object TimeServer {
    const val ID = "time"

    fun tools(clock: Clock = Clock.systemUTC()): List<Tool> = listOf(Now(clock), Convert(clock))

    private fun zone(id: String?): ZoneId? = runCatching { ZoneId.of(id?.trim().orEmpty()) }.getOrNull()

    internal fun describe(t: ZonedDateTime): JSONObject = JSONObject().put("timezone", t.zone.id)
        .put("datetime", t.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)).put("day_of_week", t.dayOfWeek.toString())
        .put("is_dst", t.zone.rules.isDaylightSavings(t.toInstant()))

    class Now(private val clock: Clock) : BuiltinTool(ID, "get_current_time", "Current time in an IANA timezone (e.g. Africa/Abidjan).",
        objectSchema(listOf("timezone" to stringProp("IANA name")), listOf("timezone")), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val z = zone(args(call)?.str("timezone")) ?: return err("unknown timezone; use an IANA name like Europe/Paris")
            return ToolOutcome(describe(ZonedDateTime.now(clock.withZone(z))).toString(), "heure : ${z.id}")
        }
    }

    class Convert(private val clock: Clock) : BuiltinTool(ID, "convert_time", "Convert a time today (HH:MM, 24 h) from one IANA timezone to another.",
        objectSchema(listOf("source_timezone" to stringProp("From"), "time" to stringProp("HH:MM"), "target_timezone" to stringProp("To")), listOf("source_timezone", "time", "target_timezone")), ToolAccess.READ) {
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            val a = args(call) ?: return err("arguments are not a JSON object")
            val from = zone(a.str("source_timezone")) ?: return err("unknown source_timezone")
            val to = zone(a.str("target_timezone")) ?: return err("unknown target_timezone")
            val t = runCatching { LocalTime.parse(a.str("time").orEmpty().trim()) }.getOrNull() ?: return err("time must be HH:MM (24 h)")
            val src = ZonedDateTime.of(LocalDate.now(clock.withZone(from)), t, from)
            val dst = src.withZoneSameInstant(to)
            val diffH = (dst.offset.totalSeconds - src.offset.totalSeconds) / 3600.0
            val out = JSONObject().put("source", describe(src)).put("target", describe(dst)).put("time_difference", (if (diffH >= 0) "+" else "") + (if (diffH % 1.0 == 0.0) diffH.toInt().toString() else diffH.toString()) + "h")
            return ToolOutcome(out.toString(), "conversion ${from.id} → ${to.id}")
        }
    }
}
