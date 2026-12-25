package com.jarves.mh.outlaw.herdr

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.5 item 8 (Guest: HERDR, github.com/herdrdev/herdr, Apache-2.0 — the runtime coding agents live on). Herdr 0.9.5
 * runs headless in Outlaw's PRoot (`herdr server`, measured Nov 7 on x64: no terminal needed) and owns the terminals of the
 * CLI engines, so they keep working when Outlaw closes. Outlaw talks to it over its socket API (newline JSON,
 * {"id","method","params"} → {"id","result"|"error"}, protocol 22) and shows a native « Agents » panel: Travaille /
 * Bloqué / Question / Fini / Inactif, a filter, and one Android notification per change. Pure logic here (requests,
 * parsing, states, changes); the socket is [HerdrClient], the binary [HerdrPins].
 */
object Herdr {
    /** What the panel says; Herdr's own words are idle, working, blocked, done, unknown. */
    enum class State { TRAVAILLE, BLOQUE, QUESTION, FINI, INACTIF }

    data class Agent(
        val paneId: String,
        val name: String,
        val kind: String?,
        val state: State,
        val stateSeq: Long,
        val cwd: String?,
        val workspaceId: String,
    )

    /** A blocked agent whose last words end on a question is asking the person something, not stuck. */
    fun stateOf(status: String?, lastLine: String? = null): State = when (status) {
        "working" -> State.TRAVAILLE
        "blocked" -> if (lastLine?.trim()?.endsWith("?") == true) State.QUESTION else State.BLOQUE
        "done" -> State.FINI
        else -> State.INACTIF
    }

    /** The agents of an agent.list answer (a whole line, or its result); malformed entries are skipped. */
    fun parseAgents(line: String?, lastLines: Map<String, String> = emptyMap()): List<Agent> = runCatching {
        val o = JSONObject(line ?: return emptyList())
        val list = (o.optJSONObject("result") ?: o).optJSONArray("agents") ?: return emptyList()
        (0 until list.length()).mapNotNull { i ->
            val a = list.optJSONObject(i) ?: return@mapNotNull null
            val pane = a.optString("pane_id").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val kind = a.optString("agent").ifBlank { null }
            val name = a.optString("name").ifBlank { null } ?: a.optString("display_agent").ifBlank { null } ?: kind ?: pane
            Agent(pane, name, kind, stateOf(a.optString("agent_status"), lastLines[pane]), a.optLong("state_change_seq"), a.optString("cwd").ifBlank { null }, a.optString("workspace_id"))
        }
    }.getOrDefault(emptyList())

    data class Change(val agent: Agent, val from: State?, val to: State)

    /** What changed between two readings (a new agent counts once it works or needs the person). */
    fun changes(before: List<Agent>, after: List<Agent>): List<Change> {
        val old = before.associateBy { it.paneId }
        return after.mapNotNull { a ->
            val prev = old[a.paneId]
            when {
                prev == null -> if (a.state == State.INACTIF) null else Change(a, null, a.state)
                prev.state != a.state -> Change(a, prev.state, a.state)
                else -> null
            }
        }
    }

    /** The panel's filter: null = all; the counts per state for its chips. */
    fun filter(agents: List<Agent>, state: State?): List<Agent> =
        agents.filter { state == null || it.state == state }.sortedWith(compareBy<Agent> { attention(it.state) }.thenByDescending { it.stateSeq })

    fun counts(agents: List<Agent>): Map<State, Int> = State.values().associateWith { s -> agents.count { it.state == s } }

    /** Who needs the person first: a question, then blocked, then working, done, idle. */
    fun attention(s: State): Int = when (s) { State.QUESTION -> 0; State.BLOQUE -> 1; State.TRAVAILLE -> 2; State.FINI -> 3; State.INACTIF -> 4 }

    // ---- Requests (one line each) ----

    fun request(id: String, method: String, params: JSONObject = JSONObject()): String =
        JSONObject().put("id", id).put("method", method).put("params", params).toString() + "\n"

    fun agentList(id: String = "outlaw-agents") = request(id, "agent.list")

    /** Agent to agent (Guest: « agent-to-agent via Herdr control API »): submit [text] to [target], waiting until it is done or blocked. */
    fun prompt(target: String, text: String, timeoutMs: Long = 600_000, id: String = "outlaw-prompt") =
        request(id, "agent.prompt", JSONObject().put("target", target).put("text", text)
            .put("wait", JSONObject().put("until", JSONArray(listOf("done", "blocked"))).put("timeout_ms", timeoutMs)))

    /** One git worktree per agent: its own checkout and branch, opened as its own Herdr workspace. */
    fun worktreeCreate(repo: String, agentName: String, id: String = "outlaw-worktree") =
        request(id, "worktree.create", JSONObject().put("cwd", repo).put("branch", branchFor(agentName)).put("label", agentName).put("trust_repository", true))

    /** « outlaw/jules », « outlaw/mariner-2 »: a branch name git accepts, from any agent name. */
    fun branchFor(agentName: String): String {
        val slug = java.text.Normalizer.normalize(agentName, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifBlank { "agent" }
        return "outlaw/$slug"
    }

    /** The error code of an answer line, or null when it succeeded. */
    fun errorOf(line: String?): String? = runCatching { JSONObject(line ?: return "no_answer").optJSONObject("error")?.optString("code")?.ifBlank { "error" } }.getOrDefault("bad_answer")
}
