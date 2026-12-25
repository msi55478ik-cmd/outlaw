package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentCards
import com.jarves.mh.outlaw.agents.AgentLibrary
import com.jarves.mh.outlaw.agents.LibraryItem
import com.jarves.mh.outlaw.agents.MemoryImport
import com.jarves.mh.outlaw.agents.MemoryTidy
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.SharedFacts
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** OUTLAW 0.2.0 lot AD: importing a memory, the nightly tidy, shared facts, the agent's Bibliothèque. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Memory020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val export = """
        # Ce que je sais de toi
        - Tu t’appelles Awa.
        - Tu préfères les réponses courtes.
        1. Tu travailles chez Orange.
        - tu t'appelles awa
        ---
    """.trimIndent()

    @Test fun anExportBecomesAListAndOnlyTheTickedFactsAreFiled() {
        val items = MemoryImport.items(export)
        assertEquals(listOf("Tu t’appelles Awa.", "Tu préfères les réponses courtes.", "Tu travailles chez Orange."), items)
        val mem = MemoryImport.file("- Tu préfères les réponses courtes.\n", listOf(items[0], items[1]))
        assertEquals("- Tu préfères les réponses courtes.\n- Tu t’appelles Awa.\n", mem)
    }

    @Test fun theSheetFilesWhatStaysTicked() {
        var filed = emptyList<String>()
        compose.setContent { ScreenshotFrame(false) { MemoryImportSheet(initial = export) { filed = it } } }
        compose.onNodeWithText("Lire").performClick()
        compose.onNodeWithText("Tu travailles chez Orange.").performClick()
        compose.onNodeWithTag(MEMORY_IMPORT_FILE_TAG).performClick()
        assertEquals(listOf("Tu t’appelles Awa.", "Tu préfères les réponses courtes."), filed)
    }

    @Test fun theNightlyTidyMergesDuplicatesOnly() {
        val r = MemoryTidy.tidy("- Awa aime le thé.\n- awa aime le the\n\n\n- Réunion le lundi.\n- Awa aime le thé !")
        assertEquals(2, r.merged)
        assertEquals("- Awa aime le thé.\n\n- Réunion le lundi.", r.text)
        assertTrue(MemoryTidy.due(10, 11)); assertFalse(MemoryTidy.due(11, 11))
    }

    @Test fun sharedFactsReachEveryAgentButEachKeepsItsOwnMemory() {
        val line = SharedFacts.line(SharedFacts.Facts("Awa", "Africa/Abidjan", "français"))
        assertEquals("Faits partagés : prénom Awa ; fuseau Africa/Abidjan ; langue français.\n", line)
        val a = AgentBrief.wrap(PersonalAgent("a", "Jules", "r"), "note de Jules", shared = line).before
        val b = AgentBrief.wrap(PersonalAgent("b", "Todd", "r"), "note de Todd", shared = line).before
        assertTrue(a.contains("prénom Awa") && b.contains("prénom Awa"))
        assertTrue(a.contains("note de Jules") && !a.contains("note de Todd"))
        assertFalse(AgentBrief.wrap(PersonalAgent("a", "Jules", "r"), "").before.contains("Faits partagés"))
    }

    @Test fun theLibraryKeepsLinksAndProjectFilesPinnedFirst() {
        assertNull(AgentLibrary.parse(org.json.JSONObject("""{"title":"x","url":"http://insecure.example"}""")))
        assertNull(AgentLibrary.parse(org.json.JSONObject("""{"title":"x","path":"../../secrets"}""")))
        assertNull(AgentLibrary.parse(org.json.JSONObject("""{"title":"x","path":"/data/data/x"}""")))
        val link = AgentCards.parse("outlaw-keep", """{"title":"Guide","url":"https://example.com/guide"}""") as LibraryItem
        val lib = AgentLibrary(File.createTempFile("library", "").apply { delete(); mkdirs() })
        lib.keep("a", link.copy(at = 1))
        lib.keep("a", LibraryItem("Rapport", "rapport.pdf", LibraryItem.Kind.FILE, false, 2))
        assertEquals(listOf("Rapport", "Guide"), lib.all("a").map { it.title })
        lib.setPinned("a", link.key, true)
        assertEquals(listOf("Guide", "Rapport"), lib.all("a").map { it.title })
        compose.setContent {
            ScreenshotFrame(false) { AgentMemoryExtras("a", "", {}, lib.all("a"), onPin = { _, _ -> }, onOpenItem = {}) }
        }
        compose.onNodeWithTag(LIBRARY_PINNED_TAG).assertExists()
        compose.onNodeWithText("Épinglés").assertExists()
    }
}
