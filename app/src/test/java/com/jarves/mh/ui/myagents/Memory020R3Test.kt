package com.jarves.mh.ui.myagents

import com.jarves.mh.outlaw.agents.MemoryNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0.2.0 gauntlet R3 on A6: « Oublier » never touches a code block, reads the Mémoire as it is now, dots say two words. */
class Memory020R3Test {
    private fun src(rel: String) = listOf(File("src/main/java/com/jarves/mh/$rel"), File("app/src/main/java/com/jarves/mh/$rel")).first { it.exists() }.readText()

    private val md = "## Projets\n- Outlaw, l’appli\n\n```bash\n# build\nmake\n```\n\n- Site web du client\n"

    @Test fun aHashInsideACodeBlockIsNeverTakenForTheHeading() {
        val notes = MemoryNotes.notes(md)
        assertEquals(listOf("Outlaw, l’appli", "Site web du client"), notes.map { it.text })
        assertEquals(0, MemoryNotes.headingLineOf(md, notes[1].lines.first))
        // Forgetting both notes drops their heading, never the « # build » line inside the block.
        val once = MemoryNotes.forget(md, notes[1])
        assertTrue(once, once.contains("## Projets") && once.contains("# build"))
        val twice = MemoryNotes.forget(once, MemoryNotes.notes(once).single())
        assertTrue(twice, !twice.contains("## Projets") && twice.contains("# build") && twice.contains("make"))
    }

    @Test fun forgetReadsTheMemoryAsItIsNow() {
        assertTrue(src("ui/myagents/Identity020.kt").contains("MemoryNotes.forget(readMemory(), n)"))
        assertTrue(src("ui/myagents/MyAgentsHost.kt").contains("readMemory = { store.memory(agent.id) }"))
        // A note a running turn added meanwhile survives « Oublier » on another one.
        val shown = "- A\n- B\n"
        val now = "- A\n- B\n- C ajoutée pendant le tour\n"
        val a = MemoryNotes.notes(shown).first()
        assertEquals("- B\n- C ajoutée pendant le tour\n", MemoryNotes.forget(now, a))
    }

    // Gauntlet R4 (code S1): « Enregistrer » keeps the notes a running turn appended while the editor was open.
    @Test fun savingTheEditorKeepsNotesAddedMeanwhile() {
        val opened = "- A\n- B\n"
        assertEquals("- A édité\n", MemoryNotes.mergeEdit(opened, "- A édité\n", opened))
        assertEquals("- A édité\n\n- C du tour\n", MemoryNotes.mergeEdit(opened, "- A édité\n", opened + "- C du tour\n"))
        assertEquals("- mien\n", MemoryNotes.mergeEdit(opened, "- mien\n", "- tout autre\n"))
        assertTrue(src("ui/myagents/Identity020.kt").contains("MemoryNotes.mergeEdit(memory, edited, readMemory())"))
    }

    @Test fun aNoteDotSaysTwoWords() {
        assertEquals("Awa préfère", MemoryNotes.shortLabel("Awa préfère les réunions le matin."))
        assertEquals("voisine", MemoryNotes.shortLabel("@Awa, ta voisine, relit tout"))
        assertEquals("site du client", MemoryNotes.shortLabel("Le site du client est en ligne"))
        assertEquals("Projet", MemoryNotes.shortLabel("  Projet. "))
        assertEquals("", MemoryNotes.shortLabel(""))
    }
}
