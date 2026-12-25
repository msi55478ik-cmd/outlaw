package com.jarves.mh.outlaw.agents

import org.json.JSONObject

/**
 * OUTLAW 0.2.3 — three more generative-UI cards an agent can put in its reply, ported from CopilotKit's generative UI
 * catalogue (MIT, github.com/CopilotKit/CopilotKit — the Table, Citation/Sources and File components; see NOTICE) and
 * drawn after the references in AGENT_SCREENS_023.md (#7 table, #8 sources, #10 file returned):
 *  - ```outlaw-table    {"title":"…","columns":["Besoin","ChatGPT","Outlaw"],"rows":[["…","…","…"]]}  ≤ 4 columns, ≤ 8 rows
 *  - ```outlaw-sources  {"items":[{"title":"…","url":"https://…"}]}                                  ≤ 6, http(s) only
 *  - ```outlaw-file     {"name":"devis.pdf","size":"240 Ko","url":"https://…"}                       url optional
 * Pure parsing (unit-tested); never throws; anything malformed is not a card.
 */
data class AgentTable(val title: String?, val columns: List<String>, val rows: List<List<String>>) : AgentCard

data class AgentSource(val title: String, val url: String) {
    /** « lemonde.fr »: the host without « www. ». */
    val domain: String get() = runCatching { java.net.URI(url).host.orEmpty().removePrefix("www.") }.getOrDefault("")
}

data class AgentSources(val items: List<AgentSource>) : AgentCard

data class AgentFile(val name: String, val size: String?, val url: String?) : AgentCard {
    /** « PDF », « XLSX »: the extension in capitals, or null. */
    val kind: String? get() = name.substringAfterLast('.', "").takeIf { it.isNotEmpty() && it.length <= 5 && it != name }?.uppercase()
}

/**
 * 0.2.3 (8) — an e-mail or message the agent drafted (Grok Bot « Send / Discard », AGENT_SCREENS_023 #9). The card never
 * sends: « Envoyer » asks the agent, whose send tool then asks the person again (sends always ask, never « Toujours »).
 */
data class AgentDraft(val to: String?, val subject: String?, val body: String) : AgentCard {
    /** A send is never « always allowed » (approvals rule: payments and sends ask every time). */
    val canAlwaysAllow: Boolean get() = false
    val key: String get() = "draft:" + (to.orEmpty() + "|" + subject.orEmpty() + "|" + body).hashCode()
}

/**
 * 0.2.3 (8) — the routine an agent offers at the end of its first task (Grok Bot onboarding « Pas maintenant »): a daily,
 * weekday or weekly time of day; never an hourly loop from a card. Nothing is booked before « Créer la routine ».
 */
data class AgentRoutineOffer(
    val title: String,
    val prompt: String,
    val repeat: com.jarves.mh.outlaw.run.ScheduleRepeat,
    val hour: Int,
    val minute: Int,
    /** 1 = Monday … 7 = Sunday (weekly only). */
    val dayOfWeek: Int = 1,
) : AgentCard {
    val clock: String get() = String.format(java.util.Locale.ROOT, "%02d:%02d", hour, minute)
    val key: String get() = "routine:" + (title + "|" + prompt + "|" + repeat + "|" + clock + "|" + dayOfWeek).hashCode()
}

object GenUi023 {
    const val TABLE = "outlaw-table"
    const val SOURCES = "outlaw-sources"
    const val FILE = "outlaw-file"
    const val DRAFT = "outlaw-draft"
    const val ROUTINE = "outlaw-routine"
    val LANGS = setOf(TABLE, SOURCES, FILE, DRAFT, ROUTINE)
    const val MAX_COLUMNS = 4
    const val MAX_ROWS = 8
    const val MAX_SOURCES = 6

    /** Always in the brief: the names only (the brief has a 1 500-character budget beyond memory; PersonalAgentsTest). */
    const val BRIEF = "outlaw-table, -sources, -file, -draft, -routine · "

    /** The formats, added only when the message is about them (like the shop and look how-tos). */
    const val LONG = "outlaw-table {title,columns[≤4],rows[≤8]} pour comparer · outlaw-sources {items:[{title,url}]} tes sources · " +
        "outlaw-file {name,size,url} un fichier rendu · outlaw-draft {to,subject,body} un mail ou message prêt (tu n’envoies qu’après « Envoyer ») · " +
        "outlaw-routine {title,prompt,repeat:daily|weekdays|weekly,hour,minute,day} proposer une routine."

    /** Words that bring [LONG] into the brief (never words of the delegated framing: « Message de … », « Réponds-lui »; Hf2BriefOnceTest). */
    val WORDS = listOf("compar", "tableau", "source", "fichier", "pdf", "mail", "brouillon", "routine", "chaque jour", "chaque matin", "chaque semaine", "tous les jours", "rappel")

    fun parse(lang: String, o: JSONObject): AgentCard? = runCatching {
        when (lang) {
            TABLE -> {
                val cols = o.optJSONArray("columns") ?: return null
                val columns = (0 until cols.length()).map { cols.optString(it).trim().take(40) }.take(MAX_COLUMNS)
                if (columns.size < 2 || columns.any { it.isEmpty() }) return null
                val arr = o.optJSONArray("rows") ?: return null
                val rows = (0 until arr.length()).mapNotNull { k ->
                    val r = arr.optJSONArray(k) ?: return@mapNotNull null
                    (0 until columns.size).map { c -> r.optString(c, "").trim().take(80) }.takeIf { cells -> cells.any { it.isNotEmpty() } }
                }.take(MAX_ROWS)
                if (rows.isEmpty()) null else AgentTable(o.optString("title", "").trim().take(100).ifEmpty { null }, columns, rows)
            }
            SOURCES -> {
                val arr = o.optJSONArray("items") ?: return null
                val items = (0 until arr.length()).mapNotNull { k ->
                    val s = arr.optJSONObject(k) ?: return@mapNotNull null
                    val url = s.optString("url").trim()
                    if (!AgentCards.isWebUrl(url)) return@mapNotNull null
                    AgentSource(s.optString("title").trim().ifEmpty { url }.take(120), url)
                }.distinctBy { it.url }.take(MAX_SOURCES)
                if (items.isEmpty()) null else AgentSources(items)
            }
            FILE -> {
                val name = o.optString("name").trim().substringAfterLast('/').take(80)
                if (name.isEmpty()) return null
                val url = o.optString("url").trim().takeIf { AgentCards.isWebUrl(it) }
                AgentFile(name, o.optString("size").trim().take(16).ifEmpty { null }, url)
            }
            DRAFT -> {
                val body = o.optString("body").trim().take(2000)
                if (body.isEmpty()) return null
                AgentDraft(o.optString("to").trim().take(120).ifEmpty { null }, o.optString("subject").trim().take(140).ifEmpty { null }, body)
            }
            ROUTINE -> {
                val title = o.optString("title").trim().take(60)
                val prompt = o.optString("prompt").trim().take(500)
                if (title.isEmpty() || prompt.isEmpty()) return null
                val repeat = when (o.optString("repeat").trim().lowercase()) {
                    "daily", "" -> com.jarves.mh.outlaw.run.ScheduleRepeat.DAILY
                    "weekdays" -> com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKDAYS
                    "weekly" -> com.jarves.mh.outlaw.run.ScheduleRepeat.WEEKLY
                    else -> return null
                }
                val hour = o.optInt("hour", -1)
                val minute = o.optInt("minute", 0)
                if (hour !in 0..23 || minute !in 0..59) return null
                AgentRoutineOffer(title, prompt, repeat, hour, minute, o.optInt("day", 1).coerceIn(1, 7))
            }
            else -> null
        }
    }.getOrNull()
}
