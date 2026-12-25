package com.jarves.mh.outlaw.tool

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.0 AA1/AA3: the person's rules, in their words — « Quand il veut envoyer un mail → Demander d’abord / Refuser » (20 at
 * most) and, per computer, « Demander à chaque fois / Jamais ». There is NO « Autoriser »: a rule can only make the agent
 * ask or refuse, never let anything through on its own (network included). REFUSE becomes deny rules merged into every
 * [PermissionRules.load]; ASK removes the matching « Toujours » entries, so the card shows every time.
 */
object HumanRules {
    enum class Action(val tools: List<String>) {
        WEB(listOf("web_fetch", "web_search", "browser")),
        // Gauntlet R2 (code MUST): the tools' real names — the connectors are `mcp__connecteurs__*`, the phone's calendar
        // `mcp__telephone__calendar_*`; the bare names stay for engines that call them so.
        MAIL_READ(listOf("mail_list", "mail_read", "mcp__connecteurs__mail_list", "mcp__connecteurs__mail_read")),
        MAIL_WRITE(listOf("mail_draft", "mail_flag", "mcp__connecteurs__mail_draft", "mcp__connecteurs__mail_flag")),
        CALENDAR(listOf("calendar_events", "mcp__connecteurs__calendar_events", "mcp__telephone__calendar_read", "mcp__telephone__calendar_add")),
        EDIT_FILES(listOf("write_file", "edit_file", "apply_patch", "str_replace_editor")),
        DELETE_FILES(listOf("delete_file", "shell(rm *)")),
        RUN_COMMANDS(listOf("shell", "process_stop")),
        PUBLISH(listOf("git_push", "github", "mcp__connecteurs__github_create_issue")),
        PHONE_APPS(listOf("device_app")),
        NEW_AGENT(listOf("spawn_agent")),
        SEND_FILE(listOf("send_file")),
    }

    enum class Decision { ASK, REFUSE }

    /** AA3: where the agent's commands run. */
    enum class Computer(val tools: List<String>) {
        PHONE(listOf("shell", "process_stop")),
        CLOUD(listOf("shell(ssh *)")),
    }

    enum class ComputerMode { ASK, NEVER }

    data class Rule(val action: Action, val decision: Decision)

    data class State(val rules: List<Rule> = emptyList(), val computers: Map<Computer, ComputerMode> = emptyMap()) {
        fun decisionOf(a: Action): Decision? = rules.firstOrNull { it.action == a }?.decision
        fun modeOf(c: Computer): ComputerMode = computers[c] ?: ComputerMode.ASK
    }

    const val MAX_RULES = 20
    private const val PREFS = "outlaw_human_rules"

    private val _state = kotlinx.coroutines.flow.MutableStateFlow(State())
    val state: kotlinx.coroutines.flow.StateFlow<State> = _state
    @Volatile private var prefs: android.content.SharedPreferences? = null

    /** Whether the « Règles » screen is wired (the app installs it at start; a plain test does not). */
    val installed: Boolean get() = prefs != null

    fun install(p: android.content.SharedPreferences) {
        prefs = p
        _state.value = runCatching { decode(p.getString("state", null)) }.getOrDefault(State())
    }

    fun install(context: android.content.Context) = install(context.getSharedPreferences(PREFS, 0))

    /** For tests: forget everything. */
    fun reset() { prefs = null; _state.value = State() }

    private fun save(s: State) {
        _state.value = s
        prefs?.edit()?.putString("state", encode(s))?.apply()
    }

    /** Sets (or replaces) the rule for [action]; false when 20 rules exist already. Only ASK and REFUSE exist. */
    fun set(action: Action, decision: Decision): Boolean {
        val s = _state.value
        val others = s.rules.filter { it.action != action }
        if (others.size >= MAX_RULES) return false
        save(s.copy(rules = others + Rule(action, decision)))
        return true
    }

    fun remove(action: Action) = save(_state.value.let { it.copy(rules = it.rules.filter { r -> r.action != action }) })

    fun setComputer(c: Computer, mode: ComputerMode) = save(_state.value.let { it.copy(computers = it.computers + (c to mode)) })

    /** The deny rules the person's REFUSE rules and NEVER computers make (merged into every project's rules). */
    fun denyRules(s: State = _state.value): List<PermissionRules.Rule> {
        val texts = s.rules.filter { it.decision == Decision.REFUSE }.flatMap { it.action.tools } +
            s.computers.filter { it.value == ComputerMode.NEVER }.keys.flatMap { it.tools }
        return texts.distinct().mapNotNull { t -> PermissionRules.parseRule(t)?.copy(source = SOURCE) }
    }

    /** Tool names an ASK rule covers: their « Toujours » entries are not honoured (the card shows every time). */
    fun askTools(s: State = _state.value): Set<String> =
        s.rules.filter { it.decision == Decision.ASK }.flatMap { it.action.tools }.map { it.substringBefore('(') }.toSet()

    const val SOURCE = "Règles"

    fun encode(s: State): String = JSONObject()
        .put("rules", JSONArray().also { a -> s.rules.forEach { a.put(JSONObject().put("action", it.action.name).put("decision", it.decision.name)) } })
        .put("computers", JSONObject().also { o -> s.computers.forEach { (k, v) -> o.put(k.name, v.name) } })
        .toString()

    /** Unknown words are dropped; an « allow » can never be read back (there is no such decision). */
    fun decode(json: String?): State {
        if (json.isNullOrBlank()) return State()
        val o = JSONObject(json)
        val rules = o.optJSONArray("rules")?.let { a ->
            (0 until a.length()).mapNotNull { i ->
                val r = a.optJSONObject(i) ?: return@mapNotNull null
                val act = Action.entries.firstOrNull { it.name == r.optString("action") } ?: return@mapNotNull null
                val dec = Decision.entries.firstOrNull { it.name == r.optString("decision") } ?: return@mapNotNull null
                Rule(act, dec)
            }
        }.orEmpty().distinctBy { it.action }.take(MAX_RULES)
        val comps = o.optJSONObject("computers")?.let { c ->
            Computer.entries.mapNotNull { k -> ComputerMode.entries.firstOrNull { it.name == c.optString(k.name) }?.let { k to it } }.toMap()
        }.orEmpty()
        return State(rules, comps)
    }

    /** AA2: an agent's proposal, parsed from its block — only ASK / REFUSE, never anything that lets a call through. */
    fun proposal(action: String?, decision: String?): Rule? {
        val a = Action.entries.firstOrNull { it.name.equals(action?.trim(), ignoreCase = true) } ?: return null
        val d = when (decision?.trim()?.lowercase()) { "ask" -> Decision.ASK; "refuse", "deny" -> Decision.REFUSE; else -> null } ?: return null
        return Rule(a, d)
    }
}
