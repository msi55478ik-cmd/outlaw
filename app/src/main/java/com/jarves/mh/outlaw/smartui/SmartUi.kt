package com.jarves.mh.outlaw.smartui

import org.json.JSONArray
import org.json.JSONObject

/**
 * B4.4 D « Interface intelligente » (Guest 2026-10-29, « comme intelligent ui »): an agent may answer with native
 * interactive UI inline in the chat — a card, a table, a chart, progress steps, a checklist, buttons or a form — on
 * every engine. The agent writes a fenced ```outlaw-ui block holding one JSON object of this small versioned schema
 * (data only, from this fixed catalogue: nothing in it is ever run); our own Compose code draws it
 * (com.jarves.mh.ui.smartui). A tap or a form goes back to the same agent as the person's next message ([answer]),
 * which only says what was picked: anything the agent then does still goes through the usual approvals. An invalid or
 * unknown block reads as plain text ([parse] = null), and an export reads it as text ([asText]).
 *
 * Read for the design, not copied: OpenUI's « How ChatGPT's Intelligent UI works » and CopilotKit/OpenIntelligentUI
 * (MIT); this is our own Kotlin.
 */
object SmartUi {
    const val LANG = "outlaw-ui"
    const val VERSION = 1

    const val MAX_JSON = 20_000
    const val MAX_TEXT = 300
    const val MAX_BLOCKS = 6
    const val MAX_ROWS = 50
    const val MAX_COLUMNS = 8
    const val MAX_SERIES = 4
    const val MAX_POINTS = 60
    const val MAX_ITEMS = 30
    const val MAX_FIELDS = 12
    const val MAX_OPTIONS = 8

    sealed interface Block { val title: String? }

    data class Field(val label: String, val value: String)
    data class Card(override val title: String?, val subtitle: String?, val fields: List<Field>) : Block
    data class Table(override val title: String?, val columns: List<String>, val rows: List<List<String>>) : Block
    data class Series(val name: String, val values: List<Double>)
    enum class ChartKind { BAR, LINE }
    data class Chart(override val title: String?, val kind: ChartKind, val labels: List<String>, val series: List<Series>, val unit: String?) : Block
    enum class StepState { DONE, ACTIVE, TODO }
    data class Step(val label: String, val state: StepState)
    data class Steps(override val title: String?, val steps: List<Step>) : Block

    /** The interactive blocks carry an [id]: the agent reads it back on the answer (« [outlaw-ui:<id>] »). */
    sealed interface Interactive : Block { val id: String }
    data class Item(val id: String, val label: String, val checked: Boolean)
    data class Checklist(override val id: String, override val title: String?, val items: List<Item>, val submit: String?) : Interactive
    data class Option(val id: String, val label: String)
    /** 0.2.2 C: [multi] = the person ticks several options, then « Valider (N) » ([SmartUiMore.answer]). */
    data class Buttons(override val id: String, override val title: String?, val options: List<Option>, val multi: Boolean = false, val submit: String? = null) : Interactive
    enum class FieldKind { TEXT, NUMBER, CHOICE, TOGGLE, SLIDER }
    data class FormField(
        val id: String,
        val label: String,
        val kind: FieldKind,
        val options: List<String> = emptyList(),
        val min: Double = 0.0,
        val max: Double = 10.0,
        val step: Double = 1.0,
        val value: String? = null,
        val placeholder: String? = null,
        /**
         * 0.2.2: a key, a token or a password. Drawn as the secure-key card (masked, « Coller »), stored in the vault on
         * « Enregistrer », and its value never reaches the answer, the thread or the agent ([answer] writes [AnswerLabels.secretKept]).
         */
        val secret: Boolean = false,
        /**
         * 0.2.2 (root decision): the environment variable an engine reads this key from (« NVIDIA_API_KEY »), from the
         * field's `env` or an id written like one. The key is injected into that engine's process at each launch.
         */
        val env: String? = null,
        /** 0.2.2 C: "date" / "time" (a TEXT field drawn as a picker), "segmented" (a CHOICE drawn as one control); null = plain. */
        val style: String? = null,
    )
    data class Form(override val id: String, override val title: String?, val fields: List<FormField>, val submit: String?) : Interactive

    /** One parsed `outlaw-ui` block: one or more [blocks], drawn one under the other. */
    data class Ui(val blocks: List<Block>)

    fun isUiLang(lang: String): Boolean = lang.trim().lowercase() == LANG

    private val cache = object : LinkedHashMap<String, Ui?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Ui?>?) = size > 32
    }

    /** [parse], remembered for the last 32 blocks (the chat redraws them often). */
    fun parseCached(json: String): Ui? = synchronized(cache) { if (cache.containsKey(json)) cache[json] else parse(json).also { cache[json] = it } }

    /** The UI in [json], or null when it is not valid v1 data from the catalogue (then the chat shows it as text). */
    fun parse(json: String): Ui? = runCatching {
        if (json.length > MAX_JSON) return null
        val root = JSONObject(json.trim())
        if (root.optInt("v", -1) != VERSION) return null
        val list = root.optJSONArray("blocks")
        val blocks = if (list != null) {
            if (list.length() == 0 || list.length() > MAX_BLOCKS) return null
            (0 until list.length()).map { i -> block(list.optJSONObject(i) ?: return null) ?: return null }
        } else listOf(block(root) ?: return null)
        // Two interactive blocks with the same id would mix their answers.
        val ids = blocks.filterIsInstance<Interactive>().map { it.id }
        if (ids.size != ids.toSet().size) return null
        Ui(blocks)
    }.getOrNull()

    private fun block(o: JSONObject): Block? {
        val title = text(o, "title")
        return when (o.optString("type")) {
            "card" -> {
                val fields = objects(o.optJSONArray("fields"), MAX_ITEMS) { f -> Field(text(f, "label") ?: return@objects null, text(f, "value", multiline = true) ?: "") } ?: emptyList()
                val subtitle = text(o, "subtitle")
                if (title == null && subtitle == null && fields.isEmpty()) null else Card(title, subtitle, fields)
            }
            "table" -> {
                val columns = strings(o.optJSONArray("columns"), MAX_COLUMNS) ?: return null
                if (columns.isEmpty()) return null
                val raw = o.optJSONArray("rows") ?: return null
                if (raw.length() > MAX_ROWS) return null
                val rows = (0 until raw.length()).map { i ->
                    val r = raw.optJSONArray(i) ?: return null
                    if (r.length() > columns.size) return null
                    (0 until columns.size).map { j -> if (j < r.length()) cell(r.opt(j)) else "" }
                }
                Table(title, columns, rows)
            }
            "chart" -> {
                val kind = when (o.optString("chart", "bar")) { "bar" -> ChartKind.BAR; "line" -> ChartKind.LINE; else -> return null }
                val labels = strings(o.optJSONArray("labels"), MAX_POINTS) ?: return null
                if (labels.isEmpty()) return null
                val series = objects(o.optJSONArray("series"), MAX_SERIES) { s ->
                    val v = s.optJSONArray("values") ?: return@objects null
                    if (v.length() != labels.size) return@objects null
                    val values = (0 until v.length()).map { i -> v.optDouble(i, Double.NaN).takeIf { it.isFinite() } ?: return@objects null }
                    Series(text(s, "name") ?: "", values)
                } ?: return null
                if (series.isEmpty()) return null
                Chart(title, kind, labels, series, text(o, "unit"))
            }
            "steps" -> {
                val steps = objects(o.optJSONArray("steps"), MAX_ITEMS) { s ->
                    val state = when (s.optString("state", "todo")) { "done" -> StepState.DONE; "active" -> StepState.ACTIVE; "todo" -> StepState.TODO; else -> return@objects null }
                    Step(text(s, "label") ?: return@objects null, state)
                } ?: return null
                if (steps.isEmpty()) null else Steps(title, steps)
            }
            "checklist" -> {
                val id = id(o) ?: return null
                val items = objects(o.optJSONArray("items"), MAX_ITEMS) { i ->
                    Item(id(i) ?: return@objects null, text(i, "label") ?: return@objects null, i.optBoolean("checked", false))
                } ?: return null
                if (items.isEmpty() || items.map { it.id }.toSet().size != items.size) null else Checklist(id, title, items, text(o, "submit"))
            }
            "buttons" -> {
                val id = id(o) ?: return null
                val options = objects(o.optJSONArray("options"), MAX_OPTIONS) { b -> Option(id(b) ?: return@objects null, text(b, "label") ?: return@objects null) } ?: return null
                if (options.isEmpty()) null else Buttons(id, title, options, multi = o.optBoolean("multi", false), submit = text(o, "submit"))
            }
            "form" -> {
                val id = id(o) ?: return null
                val fields = objects(o.optJSONArray("fields"), MAX_FIELDS) { f -> formField(f) } ?: return null
                if (fields.isEmpty() || fields.map { it.id }.toSet().size != fields.size) null else Form(id, title, fields, text(o, "submit"))
            }
            // 0.2.2 C: code, images, link, progress (SmartUiMore).
            else -> SmartUiMore.block(o)
        }
    }

    /** [text] for [SmartUiMore]'s parser (same cleaning, same bounds). */
    internal fun textOf(o: JSONObject, key: String): String? = text(o, key)

    private fun formField(f: JSONObject): FormField? {
        val id = id(f) ?: return null
        val label = text(f, "label") ?: return null
        val rawKind = f.optString("kind", "text")
        val kind = when (rawKind) {
            "text", "secret", "password" -> FieldKind.TEXT; "number" -> FieldKind.NUMBER; "choice" -> FieldKind.CHOICE
            "toggle" -> FieldKind.TOGGLE; "slider" -> FieldKind.SLIDER
            // 0.2.2 C: a date or a time is a TEXT value picked with the system picker; « segmented » is a short CHOICE.
            "date", "time" -> FieldKind.TEXT; "segmented" -> FieldKind.CHOICE
            else -> return null
        }
        val style = rawKind.takeIf { it == "date" || it == "time" || it == "segmented" }
        val options = strings(f.optJSONArray("options"), MAX_OPTIONS) ?: emptyList()
        if (kind == FieldKind.CHOICE && options.isEmpty()) return null
        val min = f.optDouble("min", 0.0).takeIf { it.isFinite() } ?: 0.0
        val max = f.optDouble("max", if (kind == FieldKind.SLIDER) 10.0 else 0.0).takeIf { it.isFinite() } ?: 10.0
        val step = f.optDouble("step", 1.0).takeIf { it.isFinite() && it > 0 } ?: 1.0
        if (kind == FieldKind.SLIDER && (max <= min || (max - min) / step > 1000)) return null
        val placeholder = text(f, "placeholder")
        // 0.2.2: a field asking for a key is secret whatever the agent called it (Guest's NVIDIA form was a plain « text »).
        val secret = rawKind == "secret" || rawKind == "password" || f.optBoolean("secret", false) ||
            (kind == FieldKind.TEXT && listOfNotNull(id, label, placeholder).any { looksSecret(it) })
        // A secret is never pre-filled by the agent (a value it wrote would be a key it already holds, shown in clear).
        val value = if (secret) null else if (f.has("value") && !f.isNull("value")) cell(f.opt("value")) else null
        val env = if (!secret || style != null) null else (text(f, "env") ?: id)?.trim()?.takeIf { com.jarves.mh.outlaw.vault.EngineKeyEnv.validName(it) }
        return FormField(id, label, kind, options, min, max, step, value, placeholder, secret && style == null, env, style)
    }

    private val SECRET_WORDS = Regex(
        "(^|[^a-z])(api[ _-]?key|apikey|cle( d\u0027api| api| secrete| privee)?|key|token|secret|password|passwd|mot de passe|passphrase|bearer)([^a-z]|$)",
    )

    /** True for a label or id that asks for a key, a token or a password (« Clé API NVIDIA », « api_key », « Token »). */
    fun looksSecret(text: String): Boolean {
        val t = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase()
        return SECRET_WORDS.containsMatchIn(t)
    }

    /** A form that asks for a secret: drawn as the secure-key card. */
    fun isSecretForm(f: Form): Boolean = f.fields.any { it.secret }

    /** The service a secret form is for: its title without « Configuration », « Clé API », « Token »… (« NVIDIA »). */
    fun serviceOf(f: Form): String {
        val title = f.title?.trim().orEmpty()
        val words = title.split(Regex("\\s+")).filter { w ->
            val k = java.text.Normalizer.normalize(w, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase().trim(':', '·', '-', '—')
            k.isNotEmpty() && k !in SERVICE_NOISE
        }
        // A title in another script (« إعداد مفتاح لـ NVIDIA ») names the service in Latin letters: keep those.
        val latin = words.filter { w -> w.length >= 2 && w.all { it.isLetterOrDigit() && it.code < 0x250 } && w.any { it.isLetter() } }
        if (latin.isNotEmpty() && latin.size < words.size && words.any { w -> w.any { it.isLetter() && it.code >= 0x250 } }) return latin.joinToString(" ")
        return words.joinToString(" ").ifBlank { title }
    }

    private val SERVICE_NOISE = setOf(
        "configuration", "configurer", "config", "setup", "set", "up", "cle", "cles", "api", "key", "keys", "token", "jeton", "secret",
        "de", "du", "des", "la", "le", "les", "ta", "ton", "votre", "your", "the", "for", "pour", "d\u0027api", "l\u0027api", "acces", "access", "ajouter", "add",
    )

    private val ID = Regex("[A-Za-z0-9_.-]{1,40}")
    private fun id(o: JSONObject): String? = o.optString("id").trim().takeIf { ID.matches(it) }

    private fun text(o: JSONObject, key: String, multiline: Boolean = false): String? =
        if (!o.has(key) || o.isNull(key)) null else clean(o.opt(key)?.toString().orEmpty(), multiline).takeIf { it.isNotEmpty() }

    /**
     * Display text: control characters dropped and, code review SHOULD 10, the invisible format characters too (bidi
     * overrides and isolates, marks, zero-width spaces) — what a button shows is exactly what it sends. A line break
     * reads as a space except in a card's value ([multiline]). The joiners (U+200C/U+200D) stay: scripts need them.
     * Capped at [MAX_TEXT].
     */
    internal fun clean(s: String, multiline: Boolean = false): String = buildString {
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when {
                cp == '\n'.code -> append(if (multiline) '\n' else ' ')
                cp < 0x20 || cp == 0x7F -> Unit
                cp == 0x200C || cp == 0x200D -> appendCodePoint(cp)
                Character.getType(cp) == Character.FORMAT.toInt() -> Unit
                else -> appendCodePoint(cp)
            }
        }
    }.replace(Regex(" {2,}"), " ").trim().take(MAX_TEXT)

    private fun cell(v: Any?): String = when (v) {
        null, JSONObject.NULL -> ""
        is Number -> numberText(v.toDouble())
        is String, is Boolean -> clean(v.toString())
        else -> ""
    }

    private fun strings(a: JSONArray?, max: Int): List<String>? {
        a ?: return null
        if (a.length() > max) return null
        return (0 until a.length()).map { i -> cell(a.opt(i)) }
    }

    private inline fun <T> objects(a: JSONArray?, max: Int, map: (JSONObject) -> T?): List<T>? {
        a ?: return null
        if (a.length() > max) return null
        val out = ArrayList<T>(a.length())
        for (i in 0 until a.length()) out += map(a.optJSONObject(i) ?: return null) ?: return null
        return out
    }

    /** A number as people write it (no « .0 »). */
    fun numberText(d: Double): String = if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) d.toLong().toString() else d.toBigDecimal().stripTrailingZeros().toPlainString()

    // ---------------------------------------------------------------------------------------------------------------
    // The person's answer: the next message of the chat, readable by the person and by the agent.
    // ---------------------------------------------------------------------------------------------------------------

    /** « [outlaw-ui:<id>] » heads every answer; the teaching note tells each engine so. */
    fun answerHead(id: String): String = "[$LANG:$id]"

    fun answer(b: Buttons, picked: Option): String = answerHead(b.id) + " " + picked.label

    fun answer(c: Checklist, checked: Set<String>): String = buildString {
        append(answerHead(c.id)); c.title?.let { append(' ').append(it) }
        for (i in c.items) append("\n- [").append(if (i.id in checked) 'x' else ' ').append("] ").append(i.label)
    }

    /** [values] by field id (a toggle « true »/« false », a slider or a number as written); an empty field reads « — ». */
    /**
     * How an answer reads, in the person's language (it is their bubble too): yes/no for a toggle, the « label: value »
     * pattern of their locale, numbers in their locale. [PLAIN] is the language-free form.
     */
    data class AnswerLabels(
        val yes: String,
        val no: String,
        val field: String,
        val locale: java.util.Locale? = null,
        /** 0.2.2: what a secret field reads in the answer (« dans le Coffre »): never its value. */
        val secretKept: String = "stored in Outlaw's vault (value not shared)",
    ) {
        companion object { val PLAIN = AnswerLabels("yes", "no", "%1\$s: %2\$s") }
    }

    /** [values] by field id (a toggle « true »/« false », a slider or a number as written); an empty field reads « — ». */
    fun answer(f: Form, values: Map<String, String>, labels: AnswerLabels = AnswerLabels.PLAIN): String = buildString {
        append(answerHead(f.id)); f.title?.let { append(' ').append(it) }
        for (field in f.fields) {
            val raw = values[field.id]?.trim().orEmpty().take(MAX_TEXT).replace('\n', ' ')
            val v = when {
                field.secret -> labels.secretKept
                field.kind == FieldKind.TOGGLE -> if (raw == "true") labels.yes else labels.no
                field.kind == FieldKind.NUMBER || field.kind == FieldKind.SLIDER -> raw.toDoubleOrNull()?.let { displayNumber(it, labels.locale) } ?: raw
                else -> raw
            }
            append("\n- ").append(String.format(labels.field, field.label, v.ifEmpty { "—" }))
        }
    }

    /** A number for people: their locale's decimal sign (« 2,5 » in French), no « .0 ». */
    fun displayNumber(d: Double, locale: java.util.Locale?): String =
        if (locale == null) numberText(d) else java.text.NumberFormat.getInstance(locale).apply { maximumFractionDigits = 6 }.format(d)

    /** True when the form holds something to send (a typed or picked value; toggles and sliders always hold one). */
    fun canSend(f: Form, values: Map<String, String>): Boolean {
        val free = f.fields.filter { it.kind == FieldKind.TEXT || it.kind == FieldKind.NUMBER || it.kind == FieldKind.CHOICE }
        return free.isEmpty() || free.any { values[it.id]?.isNotBlank() == true }
    }

    private val HEAD = Regex("^\\[$LANG:([A-Za-z0-9_.-]{1,40})\\] ?")

    /** An answer split for the chat: the « [outlaw-ui:id] » head the agent reads, and the words the person reads. */
    fun splitAnswer(text: String): Pair<String, String> {
        val m = HEAD.find(text) ?: return "" to text
        return m.value.trimEnd() to text.substring(m.range.last + 1)
    }

    /** The person's words of a message (an answer without its head; anything else unchanged). */
    fun stripAnswerHead(text: String): String = splitAnswer(text).second

    /** A form's starting values: what the agent pre-filled, else nothing (a toggle off, a slider at its minimum). */
    fun initialValues(f: Form): Map<String, String> = f.fields.associate { field ->
        field.id to (field.value ?: when (field.kind) {
            FieldKind.TOGGLE -> "false"
            FieldKind.SLIDER -> numberText(field.min)
            else -> ""
        })
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Exports (#10 share) and previews: the blocks read as text, never as raw JSON.
    // ---------------------------------------------------------------------------------------------------------------

    private val FENCE = Regex("```[ \\t]*$LANG[ \\t]*\\n([\\s\\S]*?)\\n?```", RegexOption.IGNORE_CASE)

    /**
     * 0.2.2 B3 (V22MediaRegistryGuardTest): the local pictures the message's ```outlaw-ui « images » blocks name, in order.
     * The chat never decodes them inside the widget: [com.jarves.mh.ui.obsidian.TurnMediaRegistry] plans them with the
     * turn's other media (never the person's own attachment, never a picture the turn already showed) and the planned
     * strip draws them. Remote pictures (https) stay in the widget.
     */
    fun localImagesIn(message: String): List<String> {
        if (!message.contains("```")) return emptyList()
        return FENCE.findAll(message).flatMap { m ->
            parseCached(m.groupValues[1])?.blocks.orEmpty().asSequence().filterIsInstance<SmartUiMore.Images>()
                .flatMap { b -> b.images.asSequence().map { it.src } }
        }.filter { !SmartUiMore.isRemote(it) }.map { it.removePrefix("./") }.distinct().toList()
    }

    /** [message] with each valid ```outlaw-ui block replaced by its readable text (an invalid one is kept as written). */
    fun asText(message: String): String {
        if (!message.contains("```")) return message
        return FENCE.replace(message) { m -> parse(m.groupValues[1])?.let { text(it) } ?: m.value }
    }

    fun text(ui: Ui): String = ui.blocks.joinToString("\n\n") { text(it) }

    private fun text(b: Block): String = buildString {
        b.title?.let { append(it).append('\n') }
        when (b) {
            is Card -> { b.subtitle?.let { append(it).append('\n') }; b.fields.forEach { append("- ").append(it.label).append(": ").append(it.value).append('\n') } }
            is Table -> {
                append("| ").append(b.columns.joinToString(" | ")).append(" |\n")
                append("|").append(b.columns.joinToString("") { " --- |" }).append('\n')
                b.rows.forEach { r -> append("| ").append(r.joinToString(" | ") { it.replace("|", "/") }).append(" |\n") }
            }
            is Chart -> b.series.forEach { s ->
                val name = s.name.ifEmpty { "" }
                append("- ").append(if (name.isEmpty()) "" else "$name: ")
                append(b.labels.indices.joinToString(", ") { i -> b.labels[i] + " " + numberText(s.values[i]) + (b.unit?.let { u -> " $u" } ?: "") })
                append('\n')
            }
            is Steps -> b.steps.forEach { s -> append("- [").append(when (s.state) { StepState.DONE -> 'x'; StepState.ACTIVE -> '~'; StepState.TODO -> ' ' }).append("] ").append(s.label).append('\n') }
            is Checklist -> b.items.forEach { i -> append("- [").append(if (i.checked) 'x' else ' ').append("] ").append(i.label).append('\n') }
            is Buttons -> b.options.forEach { o -> append("- ").append(o.label).append('\n') }
            is Form -> b.fields.forEach { f -> append("- ").append(f.label).append(": ").append(f.value ?: "").append('\n') }
            is SmartUiMore.Code -> append("```").append(b.language.orEmpty()).append('\n').append(b.code).append("\n```\n")
            is SmartUiMore.Images -> b.images.forEach { i -> append("- ").append(i.caption ?: i.src).append('\n') }
            is SmartUiMore.Link -> { append(b.site).append(" — ").append(b.url).append('\n'); b.description?.let { append(it).append('\n') } }
            is SmartUiMore.Progress -> append(b.label ?: "").append(' ').append(Math.round(b.value * 100)).append(" %").append(b.detail?.let { " · $it" } ?: "").append('\n')
        }
    }.trimEnd()

    // ---------------------------------------------------------------------------------------------------------------
    // What every engine is taught (folded into the chat's first message, so a rebuilt history keeps it).
    // ---------------------------------------------------------------------------------------------------------------

    val NOTE: String = """
        [Outlaw interface] When it helps the person, you may answer with native interactive UI that Outlaw draws in the chat: a fenced ```$LANG block holding ONE JSON object (data only, never code), with "v":1 and a "type" from this list:
        card {title, subtitle, fields:[{label,value}]} · table {title, columns:[…], rows:[[…]]} · chart {title, chart:"bar"|"line", labels:[…], series:[{name, values:[numbers]}], unit} · steps {title, steps:[{label, state:"done"|"active"|"todo"}]} · checklist {id, title, items:[{id,label,checked}], submit} · buttons {id, title, options:[{id,label}]} · form {id, title, fields:[{id,label,kind:"text"|"number"|"choice"|"toggle"|"slider"|"secret",options,min,max,step,value}], submit}. Several: {"v":1,"blocks":[…]} (max 6).
        To ask for an API key, a token or a password, use ONE form titled with the service's name and one field of kind "secret" with "env" set to the environment variable your commands read it from (e.g. "env":"NVIDIA_API_KEY"; the key is then in your environment as ${'$'}NVIDIA_API_KEY at each launch), no other fields: Outlaw draws its secure card, keeps the value in its vault on the phone, and your answer only says it is stored — you never see the value. Never ask for a key in plain text, never add a table of security advice, never show file paths or variable names to the person.
        A tap or a sent form comes back as the person's next message starting with [$LANG:<id>]. Keep plain text for everything else.
        Example: ```$LANG
        {"v":1,"type":"buttons","id":"stack","title":"Which stack?","options":[{"id":"kt","label":"Kotlin"},{"id":"rn","label":"React Native"}]}
        ```
        Example: ```$LANG
        {"v":1,"type":"chart","chart":"bar","title":"Tests","labels":["Mon","Tue"],"series":[{"name":"passed","values":[40,52]}]}
        ```
    """.trimIndent()

    /** [wrap] with [note] in front (the first message of a chat, or a new engine conversation). */
    /** 0.2.2 C: the rules carry the new types too ([SmartUiMore.NOTE_MORE]: code, images, link, progress, multi-select, date / time / segmented). */
    val NOTE_ALL: String get() = NOTE + "\n" + SmartUiMore.NOTE_MORE + "\n" + com.jarves.mh.harness.SmartTitles.NOTE

    fun withNote(wrap: com.jarves.mh.model.PromptWrap?, note: String = NOTE_ALL): com.jarves.mh.model.PromptWrap =
        if (wrap == null) com.jarves.mh.model.PromptWrap(note + "\n\n") else wrap.copy(before = note + "\n\n" + wrap.before)
}
