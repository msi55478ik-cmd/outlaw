package com.jarves.mh.outlaw.genui

import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.6 item 2: OpenUI dashboards in the thread. An agent writes a ```openui block (OpenUI Lang, [OpenUi]) with the
 * component signatures of OpenUI's own library (packages/react-ui/src/genui-lib, MIT: Card, Stack, TextContent, charts
 * with Series, Table of Col, Select of SelectItem bound to a $filter, Tag, Callout, Button); the program is evaluated
 * here and handed to our A2UI catalogue as a flat surface ([toSurface]), so json-render / A2UI JSON blocks and OpenUI
 * programs are drawn by the same Compose components. A filter the person picks is state: the program is evaluated
 * again with it (nothing is fetched; the agent refreshes the data by writing a new block).
 */
object OpenUiDashboard {
    val LIBRARY = OpenUi.Library(
        root = "Card",
        components = listOf(
            "Card(children: any[], variant?: \"card\" | \"sunk\" | \"clear\")",
            "CardHeader(title?: string, subtitle?: string)",
            "Stack(children: any[], direction?: \"row\" | \"column\", gap?: string, align?: string, justify?: string, wrap?: boolean)",
            "TextContent(text: string, size?: \"small\" | \"default\" | \"large\" | \"small-heavy\" | \"large-heavy\")",
            "Tag(text: string, icon?: string, size?: \"sm\" | \"md\" | \"lg\", variant?: \"neutral\" | \"info\" | \"success\" | \"warning\" | \"danger\")",
            "Callout(variant: \"info\" | \"warning\" | \"error\" | \"success\" | \"neutral\", title: string, description: string)",
            "Separator(orientation?: \"horizontal\" | \"vertical\", decorative?: boolean)",
            "BarChart(labels: string[], series: Series[], variant?: \"grouped\" | \"stacked\", xLabel?: string, yLabel?: string, height?: number)",
            "LineChart(labels: string[], series: Series[], variant?: \"linear\" | \"natural\" | \"step\", xLabel?: string, yLabel?: string, height?: number)",
            "AreaChart(labels: string[], series: Series[], variant?: \"linear\" | \"natural\" | \"step\", xLabel?: string, yLabel?: string, height?: number)",
            "PieChart(labels: string[], values: number[], variant?: \"pie\" | \"donut\", appearance?: string)",
            "Series(category: string, values: number[])",
            "Table(columns: Col[])",
            "Col(label: string, data: any, type?: \"string\" | \"number\" | \"action\")",
            "Select(name: string, items: SelectItem[], placeholder?: string, rules?: any, value?: \$binding<string>, size?: string)",
            "SelectItem(value: string, label: string)",
            "Button(label: string, action?: ActionExpression, variant?: \"primary\" | \"secondary\" | \"tertiary\")",
            "Buttons(buttons: Button[], direction?: \"row\" | \"column\")",
        ),
    )

    val CARD_VARIANTS = setOf("card", "sunk", "clear")
    const val MAX_ROWS = 50
    const val MAX_POINTS = 24

    /** The program in [code] as a surface (with the person's [state] over its defaults); null while nothing drawable came yet. */
    fun surface(code: String, state: Map<String, Any?> = emptyMap(), streaming: Boolean = false): A2ui.Surface? = runCatching {
        val r = if (streaming) OpenUi.Stream(LIBRARY).also { it.userState.putAll(state) }.push(code) else OpenUi.parse(code, LIBRARY, state)
        toSurface(r)
    }.getOrNull()

    fun toSurface(r: OpenUi.Result): A2ui.Surface? {
        val root = r.root ?: return null
        val comps = LinkedHashMap<String, A2ui.Component>()
        var n = 0
        fun add(type: String, props: JSONObject, id: String = "n${n++}"): String {
            if (comps.size >= A2ui.MAX_COMPONENTS) return id
            comps[id] = A2ui.Component(id, type, props.put("id", id).put("component", type))
            return id
        }
        fun text(s: String, variant: String? = null) = add("Text", JSONObject().put("text", s).also { o -> variant?.let { o.put("variant", it) } })
        fun str(v: Any?): String = when (v) { is OpenUi.Element -> (v.props["text"] ?: v.props["label"] ?: v.props["title"])?.let(::str).orEmpty(); else -> OpenUi.jsString(v) }
        // Astryx Table: rich cell content is a component (a Badge via renderCell) — here a Tag stays a tag in its cell.
        fun cell(v: Any?): Any = when {
            v is OpenUi.Element && v.type == "Tag" -> JSONObject().put("tag", str(v.props["text"])).put("variant", v.props["variant"] as? String ?: "neutral")
            v is Double -> OpenUi.numText(v)
            else -> str(v)
        }
        fun nums(v: Any?): JSONArray = JSONArray((v as? List<*>).orEmpty().take(MAX_POINTS).map { OpenUi.toNumber(it) })

        fun node(v: Any?, depth: Int, id: String? = null): String? {
            if (depth > A2ui.MAX_DEPTH) return null
            val e = v as? OpenUi.Element ?: return when (v) {
                null -> null
                is List<*> -> add("Column", JSONObject().put("children", JSONArray(v.mapNotNull { node(it, depth + 1) })))
                else -> text(str(v))
            }
            val p = e.props
            fun kids(key: String) = JSONArray((p[key] as? List<*>).orEmpty().mapNotNull { node(it, depth + 1) })
            fun put(type: String, o: JSONObject) = if (id != null) add(type, o, id) else add(type, o)
            return when (e.type) {
                "Card" -> put("Card", JSONObject().put("children", kids("children")).put("variant", (p["variant"] as? String)?.takeIf { it in CARD_VARIANTS } ?: "card"))
                "Stack" -> put(if (p["direction"] == "row") "Row" else "Column", JSONObject().put("children", kids("children")))
                "Buttons" -> put(if (p["direction"] == "column") "Column" else "Row", JSONObject().put("children", kids("buttons")))
                "CardHeader" -> put("Column", JSONObject().put("children", JSONArray(listOfNotNull(
                    p["title"]?.let { text(str(it), "h2") }, p["subtitle"]?.let { text(str(it), "caption") },
                ))))
                "TextContent" -> put("Text", JSONObject().put("text", str(p["text"])).put("variant", when (p["size"]) { "large-heavy", "large" -> "h2"; "small-heavy" -> "h3"; "small" -> "caption"; else -> "body" }))
                "Tag" -> put("Tag", JSONObject().put("text", str(p["text"])).put("variant", p["variant"] as? String ?: "neutral"))
                "Callout" -> put("Callout", JSONObject().put("variant", p["variant"] as? String ?: "info").put("title", str(p["title"])).put("description", str(p["description"])))
                "Separator" -> put("Divider", JSONObject())
                "BarChart", "LineChart", "AreaChart" -> {
                    val series = (p["series"] as? List<*>).orEmpty().mapNotNull { it as? OpenUi.Element }.filter { it.type == "Series" }.take(6)
                    put("Chart", JSONObject()
                        .put("kind", e.type.removeSuffix("Chart").lowercase())
                        .put("stacked", p["variant"] == "stacked")
                        .put("labels", JSONArray((p["labels"] as? List<*>).orEmpty().take(MAX_POINTS).map(::str)))
                        .put("series", JSONArray(series.map { s -> JSONObject().put("name", str(s.props["category"])).put("values", nums(s.props["values"])) }))
                        .also { o -> p["xLabel"]?.let { o.put("xLabel", str(it)) }; p["yLabel"]?.let { o.put("yLabel", str(it)) } })
                }
                "PieChart" -> put("Chart", JSONObject().put("kind", if (p["variant"] == "donut") "donut" else "pie")
                    .put("labels", JSONArray((p["labels"] as? List<*>).orEmpty().take(MAX_POINTS).map(::str)))
                    .put("series", JSONArray(listOf(JSONObject().put("name", "").put("values", nums(p["values"]))))))
                "Table" -> {
                    val cols = (p["columns"] as? List<*>).orEmpty().mapNotNull { it as? OpenUi.Element }.filter { it.type == "Col" }.take(8)
                    put("Table", JSONObject().put("columns", JSONArray(cols.map { c ->
                        val data = c.props["data"].let { d -> if (d is List<*>) d else listOfNotNull(d) }
                        JSONObject().put("label", str(c.props["label"])).put("numeric", c.props["type"] == "number" || data.isNotEmpty() && data.all { it is Number })
                            .put("cells", JSONArray(data.take(MAX_ROWS).map { cell(it) }))
                    })))
                }
                "Select" -> {
                    val items = (p["items"] as? List<*>).orEmpty().mapNotNull { it as? OpenUi.Element }.filter { it.type == "SelectItem" }.take(12)
                    val bind = (p["value"] as? OpenUi.Binding)?.state
                    put("Select", JSONObject().put("name", str(p["name"])).put("label", str(p["placeholder"] ?: p["name"])).put("placeholder", str(p["placeholder"] ?: ""))
                        .put("options", JSONArray(items.map { JSONObject().put("value", str(it.props["value"])).put("label", str(it.props["label"] ?: it.props["value"])) }))
                        .also { o -> bind?.let { o.put("bind", it); r.state[it]?.let { v -> o.put("value", str(v)) } } ?: (p["value"] as? String)?.let { o.put("value", it) } })
                }
                "Button" -> {
                    val steps = (p["action"] as? OpenUi.ActionList)?.steps.orEmpty()
                    val say = steps.firstOrNull { it.action == "ToAssistant" }?.args?.firstOrNull()?.let(::str)
                    put("Button", JSONObject().put("label", str(p["label"])).put("primary", p["variant"] != "secondary" && p["variant"] != "tertiary")
                        .put("variant", when (p["variant"]) { "secondary" -> "secondary"; "tertiary", "ghost" -> "ghost"; else -> "primary" })
                        .put("action", JSONObject().put("name", say ?: str(p["label"]))))
                }
                "Series", "Col", "SelectItem" -> null
                else -> text(str(e))
            }
        }
        node(root, 0, "root") ?: return null
        return A2ui.Surface("openui", comps, JSONObject(), r.errors.filter { it.fatal || it.code == "unknown-component" }.map { it.code })
    }
}
