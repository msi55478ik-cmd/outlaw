package com.jarves.mh.outlaw.agents

import java.io.File
import java.security.SecureRandom
import java.text.Normalizer
import org.json.JSONArray
import org.json.JSONObject

/**
 * OUTLAW 0.2.5 item 5 B (Guest 10:59 Nov 6, Buzz « simple workflows », block/buzz Apache-2.0): a room's automations.
 * When [TriggerKind] happens — a message contains words, someone reacts with an emoji, every day at a time, a webhook is
 * called — a member does the instruction in the room. It asks the person's 👍 first unless [Workflow.ask] is off, and it
 * ALWAYS asks for a payment or a send ([mustAsk]). Saved per room under filesDir/outlaw-agents/buzz-workflows/<room>.json.
 */
object BuzzWorkflows {
    enum class TriggerKind { MESSAGE, REACTION, TIME, WEBHOOK }

    data class Workflow(
        val id: String,
        val name: String,
        val kind: TriggerKind,
        /** MESSAGE: the words; REACTION: the emoji; TIME: « HH:mm »; WEBHOOK: the secret token. */
        val match: String,
        val memberId: String,
        val instruction: String,
        /** Ask the person's 👍 before each run. */
        val ask: Boolean = true,
        val enabled: Boolean = true,
        /** TIME: the app schedule that fires it. */
        val scheduleId: String? = null,
    )

    const val MAX = 20
    private val rng = SecureRandom()

    fun newId(): String = "wf" + java.lang.Long.toHexString(rng.nextLong() and Long.MAX_VALUE)
    fun newToken(): String = ByteArray(16).also { rng.nextBytes(it) }.joinToString("") { "%02x".format(it) }

    private fun fold(s: String): String =
        Normalizer.normalize(s.lowercase().replace('’', '\''), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

    fun firesOnMessage(w: Workflow, text: String): Boolean =
        w.enabled && w.kind == TriggerKind.MESSAGE && w.match.isNotBlank() && fold(text).contains(fold(w.match.trim()))

    fun firesOnReaction(w: Workflow, emoji: String): Boolean =
        w.enabled && w.kind == TriggerKind.REACTION && w.match.isNotBlank() && emoji.trim() == w.match.trim()

    fun firesOnHook(w: Workflow, token: String): Boolean =
        w.enabled && w.kind == TriggerKind.WEBHOOK && w.match.length >= 24 && java.security.MessageDigest.isEqual(w.match.toByteArray(), token.trim().toByteArray())

    fun timeOf(w: Workflow): Pair<Int, Int>? {
        val m = Regex("^(\\d{1,2}):(\\d{2})$").find(w.match.trim()) ?: return null
        val h = m.groupValues[1].toInt(); val min = m.groupValues[2].toInt()
        return if (h in 0..23 && min in 0..59) h to min else null
    }

    /** A payment or a send always asks, whatever [Workflow.ask] says. */
    fun mustAsk(w: Workflow): Boolean = w.ask || !BuzzGates.mayAlways(BuzzGates.kindOf(w.instruction))

    /** Why [w] cannot be saved (a key of the problem), or null. */
    fun problem(w: Workflow): String? = when {
        w.name.isBlank() -> "name"
        w.memberId.isBlank() -> "member"
        w.instruction.isBlank() -> "instruction"
        w.match.isBlank() -> "match"
        w.kind == TriggerKind.TIME && timeOf(w) == null -> "time"
        w.kind == TriggerKind.REACTION && !AgentReactions.valid(w.match.trim()) -> "emoji"
        else -> null
    }

    /** The room message a run posts: the member named first, so only it answers. */
    fun runText(w: Workflow, memberName: String): String = "@$memberName ${w.instruction.trim()}"

    /** The gate a run that must ask puts in the room before it goes. */
    fun gateText(w: Workflow, memberName: String): String =
        "« ${w.name.trim()} » : $memberName va faire ceci.\n```${BuzzGates.LANG}\n${w.instruction.trim().lineSequence().first().take(BuzzGates.MAX_ACTION)}\n```"

    class Store(private val root: File) {
        private val dir get() = File(root, "buzz-workflows")
        private fun file(groupId: String) = File(dir, groupId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".json")

        private fun read(groupId: String): JSONObject = runCatching { JSONObject(file(groupId).readText()) }.getOrDefault(JSONObject())

        private fun write(groupId: String, o: JSONObject) {
            dir.mkdirs()
            val f = file(groupId)
            val t = File(f.parentFile, f.name + ".tmp")
            t.writeText(o.toString())
            if (!t.renameTo(f)) { f.writeText(o.toString()); t.delete() }
        }

        @Synchronized fun list(groupId: String): List<Workflow> {
            val a = read(groupId).optJSONArray("workflows") ?: return emptyList()
            return (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                runCatching {
                    Workflow(
                        o.getString("id"), o.getString("name"), TriggerKind.valueOf(o.getString("kind")), o.getString("match"),
                        o.getString("member"), o.getString("instruction"), o.optBoolean("ask", true), o.optBoolean("enabled", true),
                        o.optString("schedule").takeIf { it.isNotBlank() },
                    )
                }.getOrNull()
            }
        }

        @Synchronized fun save(groupId: String, list: List<Workflow>) {
            val o = read(groupId)
            o.put("workflows", JSONArray().also { a ->
                list.take(MAX).forEach { w ->
                    a.put(JSONObject().put("id", w.id).put("name", w.name).put("kind", w.kind.name).put("match", w.match).put("member", w.memberId)
                        .put("instruction", w.instruction).put("ask", w.ask).put("enabled", w.enabled).also { if (w.scheduleId != null) it.put("schedule", w.scheduleId) })
                }
            })
            write(groupId, o)
        }

        /** The kinds of action this room lets go ahead without asking (« Toujours »); never a payment or a send. */
        @Synchronized fun always(groupId: String): Set<BuzzGates.Kind> {
            val a = read(groupId).optJSONArray("always") ?: return emptySet()
            return (0 until a.length()).mapNotNull { runCatching { BuzzGates.Kind.valueOf(a.getString(it)) }.getOrNull() }.filter { BuzzGates.mayAlways(it) }.toSet()
        }

        @Synchronized fun setAlways(groupId: String, kind: BuzzGates.Kind, on: Boolean) {
            if (on && !BuzzGates.mayAlways(kind)) return
            val now = always(groupId).let { if (on) it + kind else it - kind }
            write(groupId, read(groupId).put("always", JSONArray(now.map { it.name })))
        }

        /** The room and workflow a webhook [token] opens, or null. */
        fun byToken(token: String): Pair<String, Workflow>? {
            val files = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            for (f in files) {
                val g = f.name.removeSuffix(".json")
                list(g).firstOrNull { firesOnHook(it, token) }?.let { return g to it }
            }
            return null
        }
    }
}
