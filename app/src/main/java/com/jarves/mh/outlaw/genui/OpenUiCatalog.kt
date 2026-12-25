package com.jarves.mh.outlaw.genui

/**
 * 0.2.6 item 2: the agent-ready catalogue of the dashboard components, after Astryx (github.com/meta/astryx, MIT,
 * NOTICE): its CLI and MCP hand an agent each component's doc (name, props, best practices, an example) so the first
 * thing it writes is valid. Here: one entry per component of [OpenUiDashboard.LIBRARY] — its props, one rule taken
 * from the matching Astryx bestPractices (Card, Badge, Banner, Button, Selector, Table, Chart, ChartLegend), and one
 * example. [brief] is what an agent reads when it is asked for a dashboard; [doc] is the same catalogue shipped as
 * assets/outlaw/openui-catalog.md for engines that read files. A test draws every example of that doc.
 */
object OpenUiCatalog {
    /** [draws]: the A2UI component the example becomes on screen (what the test looks for). */
    data class Entry(val name: String, val props: String, val rule: String, val example: String, val draws: String)

    val ENTRIES = listOf(
        Entry("Card", "children[], variant: card|sunk|clear", "la racine ; « sunk » pour un chiffre clé, « clear » sans fond",
            "Card([TextContent(\"Commandes\", \"small\"), TextContent(\"42\", \"large-heavy\")], \"sunk\")", "Card"),
        Entry("CardHeader", "title, subtitle", "un titre court qui dit ce qui est mesuré, le sous-titre dit la période",
            "CardHeader(\"Ventes\", \"cette semaine\")", "Text"),
        Entry("Stack", "children[], direction: row|column", "« row » pour 2 ou 3 chiffres côte à côte",
            "Stack([TextContent(\"Lun\"), TextContent(\"Mar\")], \"row\")", "Row"),
        Entry("TextContent", "text, size: small|default|large|small-heavy|large-heavy", "« large-heavy » pour le chiffre, « small » pour son libellé",
            "TextContent(\"Total : 42\", \"large-heavy\")", "Text"),
        Entry("Tag", "text, icon, size, variant: neutral|info|success|warning|danger", "1 ou 2 mots ; success/warning/danger seulement pour un état à remarquer",
            "Tag(\"En retard\", null, \"sm\", \"warning\")", "Tag"),
        Entry("Callout", "variant: info|success|warning|error, title, description", "titre court ; warning/error restent jusqu’à ce que ce soit réglé",
            "Callout(\"warning\", \"Stock bas\", \"Deux articles sous le seuil.\")", "Callout"),
        Entry("Separator", "", "seulement entre deux parties distinctes",
            "Separator()", "Divider"),
        Entry("BarChart", "labels[], series[], variant: grouped|stacked, xLabel, yLabel", "comparer des catégories ; chaque série a un nom (la couleur seule ne suffit pas)",
            "BarChart([\"Lun\", \"Mar\"], [Series(\"Ventes\", [12, 18]), Series(\"Retours\", [1, 2])])", "Chart"),
        Entry("LineChart", "labels[], series[], variant: linear|natural|step", "une évolution dans le temps",
            "LineChart([\"S1\", \"S2\", \"S3\"], [Series(\"Visites\", [120, 150, 90])])", "Chart"),
        Entry("AreaChart", "labels[], series[], variant", "un volume qui évolue dans le temps",
            "AreaChart([\"S1\", \"S2\", \"S3\"], [Series(\"Heures\", [6, 9, 7])])", "Chart"),
        Entry("PieChart", "labels[], values[], variant: pie|donut", "les parts d’un tout, 2 à 6 parts",
            "PieChart([\"Web\", \"App\"], [60, 40], \"donut\")", "Chart"),
        Entry("Series", "category, values[]", "un nom et autant de valeurs que de labels",
            "BarChart([\"Lun\"], [Series(\"Ventes\", [12])])", "Chart"),
        Entry("Table", "columns: Col[]", "10 lignes visibles ; un état dans une cellule = un Tag",
            "Table([Col(\"Jour\", [\"Lun\"]), Col(\"État\", [Tag(\"Payé\", null, \"sm\", \"success\")])])", "Table"),
        Entry("Col", "label, data (liste ou vus.champ), type: string|number", "type « number » pour les nombres (alignés à droite)",
            "Table([Col(\"Jour\", [\"Lun\", \"Mar\"]), Col(\"Ventes\", [12, 18], \"number\")])", "Table"),
        Entry("Select", "name, items: SelectItem[], placeholder, rules, value: \$état", "un libellé visible ; lié à un \$état il filtre ; plus de 5 choix = un menu",
            "Select(\"semaine\", [SelectItem(\"s1\", \"Semaine 1\"), SelectItem(\"s2\", \"Semaine 2\")], \"Semaine\")", "Select"),
        Entry("SelectItem", "value, label", "un libellé lisible, pas le code",
            "Select(\"mois\", [SelectItem(\"m1\", \"Janvier\")], \"Mois\")", "Select"),
        Entry("Button", "label, action, variant: primary|secondary|tertiary", "un seul « primary » par tableau ; un verbe : « Analyser la semaine »",
            "Button(\"Analyser\", Action([@ToAssistant(\"Analyse les ventes\")]), \"primary\")", "Button"),
        Entry("Buttons", "buttons: Button[], direction: row|column", "2 ou 3 actions, la principale en premier",
            "Buttons([Button(\"Oui\", Action([@ToAssistant(\"Oui\")])), Button(\"Non\", Action([@ToAssistant(\"Non\")]), \"secondary\")])", "Row"),
    )

    /** An example as a whole program: the root card around it. */
    fun program(example: String): String = "root = Card([$example])"

    /** What the agent reads (one line per component): name(props) — rule · ex. */
    fun brief(): String = buildString {
        append("Composants (dessinés par Outlaw, règles Astryx) :\n")
        ENTRIES.forEach { e -> append(e.name).append('(').append(e.props).append(") — ").append(e.rule).append(" · ex. ").append(e.example).append('\n') }
    }

    /** The same catalogue as a file (assets/outlaw/openui-catalog.md). */
    fun doc(): String = buildString {
        append("# Catalogue OpenUI d’Outlaw\n\n")
        append("Les composants d’un bloc ```openui (OpenUI Lang, thesysdev/openui, MIT), dessinés par Outlaw ; structure, états et règles d’après Astryx (meta/astryx, MIT).\n")
        append("Une instruction par ligne, `root = Card([...])` d’abord, les noms définis après. Données mises à jour : réécris le bloc.\n")
        ENTRIES.forEach { e ->
            append("\n## ").append(e.name).append('\n')
            append("Props : ").append(e.props.ifBlank { "aucune" }).append('\n')
            append("Règle : ").append(e.rule).append('\n')
            append("Ex : `").append(e.example).append("`\n")
        }
    }

    /** The examples of a catalogue doc, by component (what the test draws). */
    fun examples(doc: String): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var name: String? = null
        doc.lineSequence().forEach { line ->
            if (line.startsWith("## ")) name = line.removePrefix("## ").trim()
            else if (line.startsWith("Ex : `") && line.endsWith("`")) name?.let { out += it to line.removePrefix("Ex : `").removeSuffix("`") }
        }
        return out
    }
}
