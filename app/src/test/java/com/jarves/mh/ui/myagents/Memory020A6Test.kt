package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.assert
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.MemoryNotes
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.hypot

/** OUTLAW 0.2.0 A6: the Mémoire tab as Muse « Identity » — « Âme », « Mémoire », Liste / Graphe, « Oublier ». */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Memory020A6Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val memory = """
        ## Personnes
        - @Awa, sa sœur, vit à Abidjan.

        ## Projets
        - **Outlaw** : l’appli Android, sortie 0.2.0.
        - Le site du restaurant, en `HTML`.

        ## Préférences
        - Préfère les réponses courtes.
        Travaille tôt le matin avec @Koffi.
    """.trimIndent() + "\n"

    @Test fun theMemoryIsReadAsNotesUnderTheirHeadings() {
        val n = MemoryNotes.notes(memory)
        assertEquals(5, n.size)
        assertEquals(listOf("Personnes", "Projets", "Projets", "Préférences", "Préférences"), n.map { it.section })
        assertEquals("Outlaw : l’appli Android, sortie 0.2.0.", n[1].text)
        assertEquals("Le site du restaurant, en HTML.", n[2].text)
        assertEquals(listOf("Awa"), n[0].people)
        assertEquals(listOf("Koffi"), n[4].people)
        assertEquals(
            listOf(MemoryNotes.Kind.PERSON, MemoryNotes.Kind.PROJECT, MemoryNotes.Kind.PROJECT, MemoryNotes.Kind.PREFERENCE, MemoryNotes.Kind.PREFERENCE),
            n.map { it.kind },
        )
        // No heading: a note's own words say what it is.
        val loose = MemoryNotes.notes("- Préfère le thé.\n- Le projet Atlas avance.\n- Rendez-vous avec @Moussa.\n- Il pleut.")
        assertEquals(listOf(MemoryNotes.Kind.PREFERENCE, MemoryNotes.Kind.PROJECT, MemoryNotes.Kind.PERSON, MemoryNotes.Kind.NOTE), loose.map { it.kind })
        // Code fences, rules and blank lines are not notes; an indented line continues its bullet.
        val more = MemoryNotes.notes("- Un\n  suite du un\n---\n```\n- pas une note\n```\n\n- Deux")
        assertEquals(listOf("Un suite du un", "Deux"), more.map { it.text })
    }

    @Test fun forgettingRemovesTheNoteAndItsHeadingWhenNothingIsLeftUnderIt() {
        val n = MemoryNotes.notes(memory)
        val noAwa = MemoryNotes.forget(memory, n[0])
        assertFalse(noAwa.contains("Awa"))
        assertFalse(noAwa.contains("## Personnes"))
        assertTrue(noAwa.startsWith("## Projets"))
        val noSite = MemoryNotes.forget(memory, n[2])
        assertFalse(noSite.contains("restaurant"))
        assertTrue(noSite.contains("## Projets\n- **Outlaw**"))
        assertEquals(4, MemoryNotes.notes(noSite).size)
        // A note that is no longer there changes nothing.
        assertEquals(noSite, MemoryNotes.forget(noSite, n[2]))
        // The last note: an empty memory.
        assertEquals("", MemoryNotes.forget("- Seule note\n", MemoryNotes.notes("- Seule note\n")[0]))
    }

    @Test fun theGraphIsTheSameEveryTimeInsideItsSquareAndEveryDotKeepsItsTarget() {
        val g = MemoryNotes.graph(memory, "Jules")
        assertEquals(g, MemoryNotes.graph(memory, "Jules"))
        assertEquals(1 + 3 + 5 + 2, g.nodes.size)
        assertEquals("Jules", g.nodes.first { it.type == MemoryNotes.Type.CENTER }.label)
        assertTrue(g.edges.contains(MemoryNotes.Edge("g:Projets", "n:1")))
        assertTrue(g.edges.contains(MemoryNotes.Edge("p:awa", "n:0")))
        assertTrue(g.edges.contains(MemoryNotes.Edge(MemoryNotes.CENTER_KEY, "g:Préférences")))
        fun minGap(gr: MemoryNotes.Graph) = gr.nodes.flatMap { a -> gr.nodes.filter { it !== a }.map { b -> hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) } }.min()
        g.nodes.forEach { assertTrue(it.x in 0.05f..0.95f && it.y in 0.05f..0.95f) }
        // 48 dp of 312 dp ≈ 0.154: every target stays clear of the others.
        assertTrue("min gap ${minGap(g)}", minGap(g) >= 0.149)
        // Many notes: at most 16 dots, the middle still opens all of them.
        val big = (1..30).joinToString("\n") { "- Note $it" }
        val bg = MemoryNotes.graph(big, "Jules")
        assertEquals(MemoryNotes.MAX_NOTE_DOTS, bg.nodes.count { it.type == MemoryNotes.Type.NOTE })
        assertEquals(30, bg.nodes.first { it.type == MemoryNotes.Type.CENTER }.notes.size)
        assertTrue("min gap ${minGap(bg)}", minGap(bg) >= 0.149)
        val headings = (1..6).joinToString("\n") { "## Thème $it\n- a$it @P$it\n- b$it" }
        assertTrue("min gap ${minGap(MemoryNotes.graph(headings, "Jules"))}", minGap(MemoryNotes.graph(headings, "Jules")) >= 0.149)
    }

    @Test fun theSoulAndTheMemoryReachTheNextBrief() {
        val agent = PersonalAgent("a", "Jules", "r", personality = "Calme, bref, un peu d’humour.")
        val before = AgentBrief.wrap(agent, memory).before
        assertTrue(before.contains("Calme, bref, un peu d’humour."))
        assertTrue(before.contains("Awa"))
        val forgotten = MemoryNotes.forget(memory, MemoryNotes.notes(memory)[0])
        assertFalse(AgentBrief.wrap(agent, forgotten).before.contains("Awa"))
    }

    private var saved: String? = null
    private var soul: String? = null

    private fun tab(view: MemoryView = MemoryView.LIST, personality: String? = "Calme, bref, un peu d’humour.") {
        compose.setContent {
            var mem by androidx.compose.runtime.remember { mutableStateOf(memory) }
            ScreenshotFrame(false) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    AgentIdentityTab("a", "Jules", personality, mem, onSavePersonality = { soul = it }, onSaveMemory = { saved = it; mem = it }, initialView = view)
                }
            }
        }
    }

    @Test fun theTabShowsTheSoulTheMemoryAsTextAndWhenItIsRead() {
        tab()
        compose.onNodeWithText("Âme").assertExists()
        compose.onNodeWithText("Calme, bref, un peu d’humour.").assertExists()
        compose.onNodeWithText("Liste").assertExists()
        compose.onNodeWithText("Graphe").assertExists()
        compose.onNodeWithText("Projets").assertExists()
        compose.onNodeWithText("Outlaw : l’appli Android, sortie 0.2.0.").assertExists()
        compose.onNodeWithTag(IDENTITY_READ_LINE_TAG).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Lue au début de chaque conversation · rangée chaque jour").assertExists()
        // Never the raw marks.
        listOf("## Projets", "- @Awa, sa sœur, vit à Abidjan.", "**Outlaw**").forEach { compose.onNodeWithText(it, substring = true).assertDoesNotExist() }
    }

    @Test fun threeNotesThenToutVoirShowsTheRestAndAnAtNameIsDrawnWithoutItsAt() {
        tab()
        compose.onNodeWithText("Préfère les réponses courtes.").assertDoesNotExist()
        compose.onNodeWithTag(IDENTITY_SEE_ALL_TAG).performScrollTo().performClick()
        compose.onNodeWithText("Préfère les réponses courtes.").assertExists()
        compose.onNodeWithText("Awa, sa sœur, vit à Abidjan.").assertExists()
        assertEquals("**Koffi**, le lundi.", shownWords("@Koffi, le lundi."))
        assertEquals("avec **Awa.B**.", shownWords("avec @Awa.B."))
    }

    @Test fun oublierAsksOnceThenTheNoteLeavesMemoryMd() {
        tab()
        compose.onNodeWithContentDescription("Oublier\u202F: Le site du restaurant, en HTML.").performScrollTo().performClick()
        compose.onNodeWithText("Oublier cette note\u202F?").assertExists()
        compose.onNodeWithTag(IDENTITY_FORGET_CONFIRM_TAG).performClick()
        assertFalse(saved!!.contains("restaurant"))
        assertTrue(saved!!.contains("Outlaw"))
        compose.onNodeWithText("Le site du restaurant, en HTML.").assertDoesNotExist()
    }

    @Test fun theSoulOpensFullScreenAndEnregistrerSavesIt() {
        tab(personality = null)
        compose.onNodeWithText("Pas encore écrite").assertExists()
        compose.onNodeWithTag(IDENTITY_SOUL_TAG).performClick()
        compose.onNodeWithTag(IDENTITY_SOUL_EDITOR_TAG).performTextReplacement("Direct et chaleureux.")
        compose.onNodeWithTag(IDENTITY_EDITOR_SAVE_TAG).performClick()
        assertEquals("Direct et chaleureux.", soul)
        // Annuler keeps what was there.
        soul = null
        compose.onNodeWithTag(IDENTITY_SOUL_TAG).performClick()
        compose.onNodeWithTag(IDENTITY_SOUL_EDITOR_TAG).performTextReplacement("Autre")
        compose.onNodeWithTag(IDENTITY_EDITOR_CANCEL_TAG).performClick()
        assertEquals(null, soul)
    }

    @Test fun theMemoryEditorSavesTheWholeText() {
        tab()
        compose.onNodeWithTag(AGENT_MEMORY_MORE_TAG).performScrollTo().performClick()
        compose.onNodeWithTag(AGENT_MEMORY_EDITOR_TAG).performTextReplacement("- Une seule note")
        compose.onNodeWithTag(IDENTITY_EDITOR_SAVE_TAG).performClick()
        assertEquals("- Une seule note", saved)
    }

    @Test fun graphDotsSpeakAndOpenTheirNoteWithOublier() {
        tab()
        compose.onNodeWithTag(IDENTITY_VIEW_TAG + "graph").performClick()
        compose.onNodeWithTag(IDENTITY_GRAPH_TAG).assertExists()
        compose.onNodeWithContentDescription("Personne\u202F: Awa").assertExists()
        compose.onNodeWithContentDescription("Thème\u202F: Projets").assertExists()
        compose.onNodeWithContentDescription("Toute sa mémoire\u202F: Jules").assertExists()
        compose.onNodeWithContentDescription("Projet\u202F: Le site du restaurant, en HTML.").performClick()
        compose.onNodeWithTag(IDENTITY_NOTE_SHEET_TAG).assertExists()
        // 0.2.1 carryover: a long note sheet scrolls.
        compose.onNodeWithTag(IDENTITY_NOTE_SHEET_TAG).assert(androidx.compose.ui.test.hasScrollAction())
        compose.onNodeWithTag(IDENTITY_FORGET_TAG + "2").performClick()
        compose.onNodeWithTag(IDENTITY_FORGET_CONFIRM_TAG).performClick()
        assertFalse(saved!!.contains("restaurant"))
    }

    @Test fun theStringsAreInSevenLocalesWithTheSameKeysAndFrenchSpacing() {
        val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
        val locales = listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")
        val keys = locales.associateWith { l ->
            Regex("name=\"(v020m_[a-z_]+)\">([^<]*)<").findAll(File(res, "$l/strings_v020m.xml").readText()).associate { it.groupValues[1] to it.groupValues[2] }
        }
        locales.forEach { assertEquals(it, keys.getValue("values").keys, keys.getValue(it).keys) }
        keys.getValue("values-fr").values.forEach { v ->
            assertFalse(v, Regex(" [?:;!»]|« ").containsMatchIn(v))
        }
        // The tidy that runs once a day is real: the line says « chaque jour », never a night it does not keep.
        assertFalse(keys.getValue("values-fr").getValue("v020m_read_line").contains("nuit"))
        val emoji = Regex("[\\x{1F300}-\\x{1FAFF}\\x{2600}-\\x{27BF}]")
        keys.values.flatMap { it.values }.forEach { assertFalse(it, emoji.containsMatchIn(it)) }
    }
}
