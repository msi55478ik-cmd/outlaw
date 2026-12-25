package com.jarves.mh.outlaw.team

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.5 item 9 (Guest: PAPERCLIP, github.com/paperclipai/paperclip, MIT — « if OpenClaw is an employee, Paperclip is the
 * company »), merged into the existing Équipe screen, no new tab: the team's shared goal, a manager (the lead agent) and
 * members on any engine, tickets À faire / En cours / Bloqué / Fini with threaded comments, and the WATCHDOG — a ticket whose agent stopped is checked: finished (closed with a note)
 * or silently blocked (re-opened and the agent pinged; after [MAX_PINGS] pings it is Bloqué and the person is told).
 * Pure model, unit-tested; [TeamWorkStore] keeps it in one JSON file.
 */
object TeamWork {
    enum class State { A_FAIRE, EN_COURS, BLOQUE, FINI }

    data class Comment(val author: String, val text: String, val at: Long)

    data class Ticket(
        val id: String,
        val title: String,
        val assignee: String?,
        val state: State = State.A_FAIRE,
        val comments: List<Comment> = emptyList(),
        val createdAt: Long,
        val lastActivityAt: Long = createdAt,
        val pings: Int = 0,
    )

    data class Board(
        val goal: String? = null,
        val tickets: List<Ticket> = emptyList(),
    ) {
        fun of(state: State): List<Ticket> = tickets.filter { it.state == state }.sortedByDescending { it.lastActivityAt }
    }

    const val WATCHDOG = "watchdog"
    const val PERSON = "you"
    const val MAX_PINGS = 2
    const val QUIET_MS = 20 * 60_000L

    fun create(b: Board, id: String, title: String, assignee: String?, now: Long): Board =
        b.copy(tickets = b.tickets + Ticket(id, title.trim(), assignee, if (assignee != null) State.EN_COURS else State.A_FAIRE, createdAt = now))

    fun move(b: Board, id: String, to: State, now: Long): Board = edit(b, id) { it.copy(state = to, lastActivityAt = now, pings = if (to == State.EN_COURS) it.pings else 0) }

    fun comment(b: Board, id: String, author: String, text: String, now: Long): Board =
        if (text.isBlank()) b else edit(b, id) { it.copy(comments = it.comments + Comment(author, text.trim(), now), lastActivityAt = now) }

    fun assign(b: Board, id: String, agentId: String?, now: Long): Board = edit(b, id) { it.copy(assignee = agentId, lastActivityAt = now) }

    private fun edit(b: Board, id: String, f: (Ticket) -> Ticket) = b.copy(tickets = b.tickets.map { if (it.id == id) f(it) else it })

    // ---- Watchdog ----

    /** What the watchdog knows of an agent: running now, waiting on the person, when its last run ended and what it said. */
    data class AgentRun(val running: Boolean, val waiting: Boolean, val lastEndAt: Long?, val lastAnswer: String?)

    enum class Verdict { FINISHED, SILENTLY_BLOCKED, GIVE_UP }

    // 0.2.5.2 (Guest 8 nov., itel P55+: ExceptionInInitializerError at TeamWorkStore.init): Android's ICU regex rejects the
    // Unicode-character-class inline flag the JVM takes, so this object's static init died on the phone. Word edges are now
    // spelled with \p{L}/\p{N} lookarounds, which ICU and the JVM read the same way (JDK 19+ \b is ASCII-only without the flag).
    // Lazy: a regex that cannot compile only fails the watchdog's read, never the class.
    private const val WB = "(?<![\\p{L}\\p{N}_])"
    private const val WE = "(?![\\p{L}\\p{N}_])"

    private val doneWords by lazy {
        Regex(
            WB + "(fini|terminé|terminée|c'est fait|c’est fait|done|finished|completed|listo|terminado|готово|сделано)" + WE + "|完成|انتهيت|पूरा",
            RegexOption.IGNORE_CASE,
        )
    }

    private val notDone by lazy { Regex(WB + "(pas (encore )?(fini|terminé)|not (yet )?(done|finished)|no (he )?terminado)" + WE, RegexOption.IGNORE_CASE) }

    fun saysDone(answer: String?): Boolean = answer != null &&
        runCatching { doneWords.containsMatchIn(answer) && !notDone.containsMatchIn(answer) }.getOrDefault(false)

    /** Each En cours ticket whose agent stopped: did it finish, or did it stop without a word on the work? */
    fun watchdog(b: Board, runs: Map<String, AgentRun>, now: Long, quietMs: Long = QUIET_MS): List<Pair<Ticket, Verdict>> =
        b.tickets.filter { it.state == State.EN_COURS && it.assignee != null }.mapNotNull { t ->
            val run = runs[t.assignee] ?: return@mapNotNull null
            if (run.running || run.waiting) return@mapNotNull null
            val ended = run.lastEndAt ?: return@mapNotNull null
            if (ended >= t.lastActivityAt && saysDone(run.lastAnswer)) return@mapNotNull t to Verdict.FINISHED
            if (now - maxOf(ended, t.lastActivityAt) < quietMs) return@mapNotNull null
            t to if (t.pings >= MAX_PINGS) Verdict.GIVE_UP else Verdict.SILENTLY_BLOCKED
        }

    /** Applies the verdicts (notes signed by the watchdog); returns the board and the pings to send (agentId → ticket). */
    fun applyWatchdog(b: Board, verdicts: List<Pair<Ticket, Verdict>>, now: Long, note: (Verdict, Ticket) -> String): Pair<Board, List<Pair<String, Ticket>>> {
        var board = b
        val pings = mutableListOf<Pair<String, Ticket>>()
        verdicts.forEach { (t, v) ->
            board = comment(board, t.id, WATCHDOG, note(v, t), now)
            board = when (v) {
                Verdict.FINISHED -> move(board, t.id, State.FINI, now)
                Verdict.GIVE_UP -> move(board, t.id, State.BLOQUE, now)
                Verdict.SILENTLY_BLOCKED -> edit(board, t.id) { it.copy(pings = it.pings + 1, lastActivityAt = now) }.also { pings += t.assignee!! to t }
            }
        }
        return board to pings
    }

    // ---- 0.2.6 item 1: agents talking on a ticket (Paperclip `issue_comment_mentioned`) ----

    /** The teammates a comment names (« @Mia »), never its author: each is woken on the ticket. */
    fun mentioned(text: String, author: String, team: List<com.jarves.mh.outlaw.agents.BuzzRoom.Member>): List<com.jarves.mh.outlaw.agents.BuzzRoom.Member> {
        val others = team.filter { it.id != author }
        val ids = com.jarves.mh.outlaw.agents.BuzzRoom.mentions(text, others)
        return others.filter { it.id in ids }
    }

    /** An agent's answer on its ticket that names teammates: it becomes the agent's comment and wakes them ([to]). */
    data class Handoff(val ticketId: String, val title: String, val from: String, val text: String, val to: List<com.jarves.mh.outlaw.agents.BuzzRoom.Member>)

    /** En cours tickets whose agent answered since the ticket last moved, naming teammates in that answer. */
    fun handoffs(b: Board, runs: Map<String, AgentRun>, team: List<com.jarves.mh.outlaw.agents.BuzzRoom.Member>): List<Handoff> =
        b.tickets.filter { it.state == State.EN_COURS && it.assignee != null }.mapNotNull { t ->
            val run = runs[t.assignee] ?: return@mapNotNull null
            val ended = run.lastEndAt ?: return@mapNotNull null
            val answer = run.lastAnswer?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            if (run.running || ended <= t.lastActivityAt || t.comments.any { it.author == t.assignee && it.text == answer.take(MAX_COMMENT) }) return@mapNotNull null
            val to = mentioned(answer, t.assignee!!, team).takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            Handoff(t.id, t.title, t.assignee, answer, to)
        }

    /**
     * Posts each handoff as its agent's comment, then keeps the teammates the ticket's [relay] lets it wake (the switch,
     * no ping-pong); returns the board and the wakes to start.
     */
    fun applyHandoffs(b: Board, hs: List<Handoff>, now: Long, relay: (ticketId: String) -> com.jarves.mh.outlaw.agents.AgentRelay): Pair<Board, List<Handoff>> {
        var board = b
        val wakes = hs.mapNotNull { h ->
            board = comment(board, h.ticketId, h.from, h.text.take(MAX_COMMENT), now)
            val r = relay(h.ticketId)
            h.copy(to = h.to.filter { r.relay(h.from, it.id) }).takeIf { it.to.isNotEmpty() }
        }
        return board to wakes
    }

    const val MAX_COMMENT = 1_500

    // ---- JSON ----

    fun toJson(b: Board): String = JSONObject().apply {
        put("goal", b.goal ?: JSONObject.NULL)
        put("tickets", JSONArray(b.tickets.map { t ->
            JSONObject().put("id", t.id).put("title", t.title).put("assignee", t.assignee ?: JSONObject.NULL).put("state", t.state.name)
                .put("createdAt", t.createdAt).put("lastActivityAt", t.lastActivityAt).put("pings", t.pings)
                .put("comments", JSONArray(t.comments.map { JSONObject().put("author", it.author).put("text", it.text).put("at", it.at) }))
        }))
    }.toString()

    fun fromJson(s: String?): Board = runCatching {
        val o = JSONObject(s ?: return Board())
        val ts = o.optJSONArray("tickets") ?: JSONArray()
        Board(
            goal = o.optString("goal").takeIf { !o.isNull("goal") && it.isNotBlank() },
            tickets = (0 until ts.length()).mapNotNull { i ->
                val t = ts.optJSONObject(i) ?: return@mapNotNull null
                val cs = t.optJSONArray("comments") ?: JSONArray()
                Ticket(
                    t.getString("id"), t.optString("title"), t.optString("assignee").takeIf { !t.isNull("assignee") && it.isNotBlank() },
                    runCatching { State.valueOf(t.optString("state")) }.getOrDefault(State.A_FAIRE),
                    (0 until cs.length()).mapNotNull { j -> cs.optJSONObject(j)?.let { Comment(it.optString("author"), it.optString("text"), it.optLong("at")) } },
                    t.optLong("createdAt"), t.optLong("lastActivityAt"), t.optInt("pings"),
                )
            },
        )
    }.getOrDefault(Board())
}
