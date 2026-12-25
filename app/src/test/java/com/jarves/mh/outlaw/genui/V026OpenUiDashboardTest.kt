package com.jarves.mh.outlaw.genui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 2: an agent's ```openui dashboard (charts, a table, a filter) drawn by our A2UI catalogue; a picked filter is
 * state the program reads again; streaming draws what has arrived; A2UI JSON (json-render shape) keeps working and can
 * use the same new components.
 */
class V026OpenUiDashboardTest {
    private val program = """
        root = Card([header, $0week, Stack([sales, mix], "row"), table, ask])
        header = CardHeader("Ventes", "par semaine")
        ${'$'}week = "s1"
        filter = Select("week", [SelectItem("s1", "Semaine 1"), SelectItem("s2", "Semaine 2")], "Semaine", null, ${'$'}week)
        rows = [{w: "s1", day: "Lun", n: 12, ok: "oui"}, {w: "s1", day: "Mar", n: 15, ok: "non"}, {w: "s2", day: "Lun", n: 30, ok: "oui"}]
        shown = @Filter(rows, "w", "==", ${'$'}week)
        sales = BarChart(shown.day, [Series("Commandes", shown.n), Series("Retours", [1, 2])])
        mix = PieChart(["Web", "App"], [60, 40], "donut")
        table = Table([Col("Jour", shown.day), Col("Commandes", shown.n), Col("Payé", @Each(shown, "r", Tag(r.ok, null, "sm", r.ok == "oui" ? "success" : "danger")))])
        ask = Button("Analyser", Action([@ToAssistant("Analyse la semaine")]))
    """.trimIndent().replace("$0week", "filter")

    private fun s(state: Map<String, Any?> = emptyMap()) = OpenUiDashboard.surface(program, state)!!

    @Test fun aDashboardBecomesOurSurface() {
        val surface = s()
        val types = surface.components.values.map { it.type }
        assertEquals("Card", surface.root!!.type)
        assertTrue(types.toString(), types.containsAll(listOf("Chart", "Table", "Select", "Button", "Row")))
        val bar = surface.components.values.first { it.type == "Chart" && it.props.getString("kind") == "bar" }
        assertEquals(2, bar.props.getJSONArray("series").length())
        assertEquals("Lun", bar.props.getJSONArray("labels").getString(0))
        val pie = surface.components.values.first { it.type == "Chart" && it.props.getString("kind") == "donut" }
        assertEquals(60.0, pie.props.getJSONArray("series").getJSONObject(0).getJSONArray("values").getDouble(0), 0.0)
        val table = surface.components.values.first { it.type == "Table" }.props.getJSONArray("columns")
        assertEquals("Commandes", table.getJSONObject(1).getString("label"))
        assertEquals(listOf("12", "15"), (0 until 2).map { table.getJSONObject(1).getJSONArray("cells").getString(it) })
        assertEquals("oui", table.getJSONObject(2).getJSONArray("cells").getJSONObject(0).getString("tag"))
        val select = surface.components.values.first { it.type == "Select" }.props
        assertEquals("\$week", select.getString("bind"))
        assertEquals("s1", select.getString("value"))
        val button = surface.components.values.first { it.type == "Button" }
        assertEquals("[a2ui:openui] Analyse la semaine", A2ui.actionText(surface, button))
    }

    @Test fun aPickedFilterIsReadAgain() {
        val table = s(mapOf("\$week" to "s2")).components.values.first { it.type == "Table" }.props.getJSONArray("columns")
        assertEquals("30", table.getJSONObject(1).getJSONArray("cells").getString(0))
        assertEquals(1, table.getJSONObject(1).getJSONArray("cells").length())
    }

    @Test fun whileStreamingWhatHasArrivedIsDrawn() {
        val cut = program.substring(0, program.indexOf("rows ="))
        val surface = OpenUiDashboard.surface(cut, streaming = true)
        assertNotNull("the header and the filter show before the data arrives", surface)
        assertTrue(surface!!.components.values.any { it.type == "Select" })
        assertNull("nothing yet before root", OpenUiDashboard.surface("hea", streaming = true))
    }

    @Test fun a2uiJsonKeepsWorkingAndCanDrawACharts() {
        val body = listOf(
            """{"createSurface":{"surfaceId":"k","catalogId":"outlaw"}}""",
            """{"updateComponents":{"surfaceId":"k","components":[{"id":"root","component":"Column","children":["c"]},{"id":"c","component":"Chart","kind":"line","labels":["a","b"],"series":[{"name":"x","values":[1,2]}]}]}}""",
        ).joinToString("\n")
        val surface = A2ui.parse(body)!!
        assertTrue(surface.errors.toString(), surface.errors.isEmpty())
        assertEquals("Chart", surface.components["c"]!!.type)
    }

    @Test fun anOpenUiBlockIsAnAgentCardAndDrawsWhileItStreams() {
        assertTrue(com.jarves.mh.outlaw.agents.AgentCards.parse("openui", program) is com.jarves.mh.outlaw.agents.AgentA2ui)
        val md = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui/MarkdownText.kt").readText()
        assertTrue("MarkdownText draws an openui block, closed or still streaming", "OpenUiCard(" in md)
    }

    @Test fun theAgentBriefTeachesTheDashboardLanguage() {
        val brief = com.jarves.mh.outlaw.agents.AgentCards.briefHints(emptyList(), "un tableau de bord des ventes")
        assertTrue(brief, "```openui" in brief && "BarChart(" in brief && "Select(" in brief)
    }
}
