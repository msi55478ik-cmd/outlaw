package com.jarves.mh.outlaw.genui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 2 (Astryx, github.com/meta/astryx, MIT): the dashboard components follow Astryx's component spec, and the
 * agent gets a compact catalogue of them (names, props, one rule, one example each), the way Astryx's CLI/MCP hands its
 * component docs to an agent, so the first program it writes is valid.
 */
class V026OpenUiCatalogTest {
    private fun root(): File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "THIRD_PARTY_NOTICES").exists() }

    @Test fun everyLibraryComponentIsInTheCatalogue() {
        val lib = OpenUiDashboard.LIBRARY.components.keys.toList()
        assertEquals(lib.sorted(), OpenUiCatalog.ENTRIES.map { it.name }.sorted())
    }

    @Test fun everyExampleOfTheCatalogueDocEvaluatesToItsComponent() {
        val doc = File(root(), "app/src/main/assets/outlaw/openui-catalog.md").readText()
        assertEquals("the shipped doc is the catalogue's own text", OpenUiCatalog.doc(), doc)
        val examples = OpenUiCatalog.examples(doc)
        assertEquals(OpenUiCatalog.ENTRIES.size, examples.size)
        for ((name, example) in examples) {
            val entry = OpenUiCatalog.ENTRIES.first { it.name == name }
            val surface = OpenUiDashboard.surface(OpenUiCatalog.program(example))
            assertTrue("$name: no surface for $example", surface != null)
            assertTrue("$name: errors ${surface!!.errors}", surface.errors.isEmpty())
            assertTrue("$name draws ${entry.draws}: ${surface.components.values.map { it.type }}", surface.components.values.any { it.type == entry.draws })
        }
    }

    @Test fun theBriefCarriesTheCompactCatalogue() {
        val brief = OpenUiCatalog.brief()
        OpenUiCatalog.ENTRIES.forEach { assertTrue(it.name, brief.contains(it.name + "(")) }
        assertTrue("compact: ${brief.length}", brief.length < 4200)
        val agentBrief = com.jarves.mh.outlaw.agents.AgentCards.briefHints(emptyList(), "fais-moi un tableau de bord des ventes")
        assertTrue(agentBrief.contains(brief.trim().lines().first()))
    }

    @Test fun astryxSpecRidesOurComponents() {
        val program = """
            root = Card([kpi, Table([Col("Jour", ["Lun"]), Col("État", [Tag("Payé", null, "sm", "success")])]), Button("Voir", Action([@ToAssistant("Voir")]), "secondary")])
            kpi = Card([TextContent("42", "large-heavy")], "sunk")
        """.trimIndent()
        val s = OpenUiDashboard.surface(program)!!
        val cards = s.components.values.filter { it.type == "Card" }
        assertTrue(cards.any { it.props.optString("variant") == "sunk" })
        val cell = s.components.values.first { it.type == "Table" }.props.getJSONArray("columns").getJSONObject(1).getJSONArray("cells").getJSONObject(0)
        assertEquals("Payé", cell.getString("tag"))
        assertEquals("success", cell.getString("variant"))
        assertEquals("secondary", s.components.values.first { it.type == "Button" }.props.getString("variant"))
    }

    @Test fun astryxIsAttributed() {
        listOf("THIRD_PARTY_NOTICES", "app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt").forEach {
            val t = File(root(), it).readText()
            assertTrue(it, t.contains("Astryx — https://github.com/meta/astryx — MIT License"))
        }
    }
}
