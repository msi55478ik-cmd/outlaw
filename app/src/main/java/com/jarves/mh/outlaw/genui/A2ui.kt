package com.jarves.mh.outlaw.genui

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.5 item 7 (LOOP_STUDY_025 §4, Guest « notre propre moteur A2UI en Compose »): A2UI v0.9 surfaces (a2ui-project/a2ui,
 * Apache-2.0 — spec read, our own Kotlin) drawn by our own Compose catalogue. The agent writes a ```outlaw-a2ui block of
 * JSON lines — createSurface, updateComponents (a FLAT list linked by id, drawn once `root` exists), updateDataModel,
 * deleteSurface. Nothing in it is ever run: only components of [CATALOG]; an unknown one is an error line, and the
 * agent hears it. A button's action goes back to the agent as the person's next message ([actionText]).
 */
object A2ui {
    const val LANG = "outlaw-a2ui"
    const val MAX_JSON = 30_000
    const val MAX_COMPONENTS = 80
    const val MAX_DEPTH = 8

    // 0.2.6 item 2: Chart, Table, Select, Tag and Callout (OpenUI dashboards land here too; A2UI JSON may use them).
    val CATALOG = setOf("Text", "Row", "Column", "List", "Card", "Divider", "Button", "CheckBox", "TextField", "Image", "Icon", "Chart", "Table", "Select", "Tag", "Callout")

    /** One component: its [id], its catalogue [type] and its raw properties. */
    data class Component(val id: String, val type: String, val props: JSONObject) {
        fun children(): List<String> = props.optJSONArray("children")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) } }
            ?: props.optJSONObject("children")?.optJSONArray("explicitList")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotEmpty) } }
            ?: props.optString("child").takeIf { it.isNotEmpty() }?.let { listOf(it) }
            ?: emptyList()
    }

    data class Surface(
        val id: String,
        val components: Map<String, Component>,
        val data: JSONObject,
        val errors: List<String>,
    ) {
        val key: String get() = "a2ui-" + id + "-" + Integer.toHexString(components.keys.sorted().joinToString().hashCode())
        val root: Component? get() = components["root"]

        /** A literal, or {"path":"/a/b"} read from the data model; null when neither. */
        fun text(v: Any?): String? = when (v) {
            is String -> v
            is JSONObject -> v.optString("literalString").takeIf { v.has("literalString") } ?: v.optString("path").takeIf { v.has("path") }?.let { read(it)?.toString() }
            is Number, is Boolean -> v.toString()
            else -> null
        }

        fun read(path: String): Any? {
            var cur: Any? = data
            path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { k -> cur = (cur as? JSONObject)?.opt(k) }
            return cur?.takeIf { it != JSONObject.NULL }
        }
    }

    /** The surface the lines build, or null when nothing drawable came out (no root). Never throws. */
    fun parse(body: String): Surface? = runCatching {
        if (body.length > MAX_JSON) return null
        val objs = ArrayList<JSONObject>()
        val t = body.trim()
        if (t.startsWith("[")) JSONArray(t).let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(objs::add) }
        else t.lines().map { it.trim() }.filter { it.startsWith("{") }.forEach { objs += JSONObject(it) }
        var surfaceId: String? = null
        val comps = LinkedHashMap<String, Component>()
        val data = JSONObject()
        val errors = ArrayList<String>()
        for (o in objs) {
            o.optJSONObject("createSurface")?.let { surfaceId = surfaceId ?: it.optString("surfaceId").ifBlank { "s" } }
            o.optJSONObject("updateComponents")?.let { u ->
                surfaceId = surfaceId ?: u.optString("surfaceId").ifBlank { "s" }
                val list = u.optJSONArray("components") ?: JSONArray()
                for (i in 0 until list.length()) {
                    val c = list.optJSONObject(i) ?: continue
                    val id = c.optString("id").takeIf { it.isNotBlank() } ?: continue
                    // v0.9 « component »: "Text"; v0.8 « component »: {"Text": {...}} — both read.
                    val (type, props) = when (val k = c.opt("component")) {
                        is String -> k to c
                        is JSONObject -> (k.keys().asSequence().firstOrNull() ?: "") to (k.optJSONObject(k.keys().asSequence().firstOrNull() ?: "") ?: JSONObject())
                        else -> "" to c
                    }
                    if (type !in CATALOG) { errors += "unknown component '$type' ($id)"; continue }
                    if (comps.size < MAX_COMPONENTS) comps[id] = Component(id, type, props)
                }
            }
            o.optJSONObject("updateDataModel")?.let { d ->
                val path = d.optString("path").trim('/')
                val value = d.opt("value")
                if (path.isEmpty()) { (value as? JSONObject)?.keys()?.forEach { k -> data.put(k, value.get(k)) } }
                else {
                    var cur = data
                    val parts = path.split('/')
                    parts.dropLast(1).forEach { k -> cur = cur.optJSONObject(k) ?: JSONObject().also { n -> cur.put(k, n) } }
                    cur.put(parts.last(), value)
                }
            }
            if (o.has("deleteSurface")) return null
        }
        if ("root" !in comps) return null
        Surface(surfaceId ?: "s", comps, data, errors)
    }.getOrNull()

    /** What a button sends back: « [a2ui:<surface>] <action> » + its context as JSON when it has one. */
    fun actionText(surface: Surface, button: Component, values: Map<String, String> = emptyMap()): String {
        val action = button.props.optJSONObject("action")
        val name = action?.optString("name")?.ifBlank { null } ?: button.id
        val ctx = JSONObject()
        action?.optJSONObject("context")?.let { c -> c.keys().forEach { k -> ctx.put(k, surface.text(c.opt(k)) ?: c.opt(k)) } }
        values.forEach { (k, v) -> ctx.put(k, v) }
        return "[a2ui:${surface.id}] $name" + if (ctx.length() > 0) " " + readable(ctx.toString()) else ""
    }

    /** Some org.json builds write « € » as \u20ac; the agent and the transcript get the character itself (not a control, quote or backslash). */
    internal fun readable(json: String): String = Regex("(?<!\\\\)((?:\\\\\\\\)*)\\\\u([0-9a-fA-F]{4})").replace(json) { m ->
        val c = m.groupValues[2].toInt(16).toChar()
        if (c < ' ' || c == '"' || c == '\\' || c == '\u2028' || c == '\u2029' || c.isSurrogate()) m.value else m.groupValues[1] + c
    }
}
