package com.jarves.mh.atelier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta3 chantier 5: harness files proposed while self-improvement is off are kept pending, never deleted. */
class StudioPendingStoreTest {
    @Test fun keptFiles_stayInTheFolder_overTheActiveHarness() {
        val s = StudioPendingStore { 1L }
        s.keep("règle tests", mapOf("rules/tests.md" to "- Lance les tests avant de conclure.", "skills/old.md" to null))
        val shown = s.overlay(mapOf("OUTLAW.md" to "# Outlaw", "skills/old.md" to "x"))
        assertEquals("- Lance les tests avant de conclure.", shown["rules/tests.md"])
        assertEquals("# Outlaw", shown["OUTLAW.md"])
        assertFalse("a pending deletion hides the file", "skills/old.md" in shown)
        assertEquals(2, s.state.value!!.count)
    }

    @Test fun laterProposals_merge_andLaterOnlyHidesTheCard() {
        val s = StudioPendingStore { 2L }
        s.keep("a", mapOf("rules/a.md" to "1"))
        s.hide()
        assertTrue(s.hidden.value)
        s.keep("b", mapOf("tools/b.sh" to "echo"))
        assertFalse("a new proposal shows the card again", s.hidden.value)
        assertEquals(setOf("rules/a.md", "tools/b.sh"), s.state.value!!.files.keys)
    }

    @Test fun activation_takesTheSetOnce() {
        val s = StudioPendingStore()
        s.keep("a", mapOf("rules/a.md" to "1"))
        assertEquals(1, s.take()!!.count)
        assertNull(s.take())
        assertEquals("nothing pending: the folder is the active harness", mapOf("OUTLAW.md" to "x"), s.overlay(mapOf("OUTLAW.md" to "x")))
    }
}
