package com.jarves.mh.atelier

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Atelier level 1: apply, refuse (old value kept), undo, revert to any version, the history, and the live snapshot. */
class AtelierStoreTest {
    @Test fun applyThenUndoThenRevert() {
        val s = AtelierTestKit.store()
        assertTrue(s.state.value.tokens.isDefault)
        val a = s.apply("theme.json", AtelierTestKit.BLUE_THEME, "agent:antigravity", "Accent bleu") as AtelierStore.Result.Applied
        assertEquals(0xFF3B82F6L, s.state.value.tokens.darkColors["accent"])
        val b = s.apply("loop.json", """{"maxSteps":30}""", "agent:outlaw", "30 étapes") as AtelierStore.Result.Applied
        assertEquals(30, s.state.value.loop.maxSteps)

        assertTrue(s.undo(a.change.n) is AtelierStore.Result.Applied)
        assertTrue("undo restores the theme", s.state.value.tokens.isDefault)
        assertEquals("undo of one change leaves the other", 30, s.state.value.loop.maxSteps)

        assertTrue(s.revertTo(a.change.n) is AtelierStore.Result.Applied)
        assertEquals(0xFF3B82F6L, s.state.value.tokens.darkColors["accent"])
        assertNull("at version a, the loop change b did not exist yet", s.state.value.loop.maxSteps)
        assertTrue(b.change.n > a.change.n)

        val h = s.history()
        assertEquals("newest first", "revert", h.first().kind)
        assertTrue(h.any { it.kind == "undo" && it.target == a.change.n })
    }

    @Test fun anInvalidValueKeepsTheOldOneAndSaysWhy() {
        val s = AtelierTestKit.store()
        s.apply("theme.json", AtelierTestKit.BLUE_THEME, "person", "bleu")
        val before = s.read("theme.json")
        val r = s.apply("theme.json", """{"typography":{"scale":9}}""", "agent:antigravity", "énorme")
        assertTrue(r is AtelierStore.Result.Invalid)
        assertTrue((r as AtelierStore.Result.Invalid).message.contains("typography.scale"))
        assertEquals(before, s.read("theme.json"))
        assertEquals(0xFF3B82F6L, s.state.value.tokens.darkColors["accent"])
    }

    @Test fun deleteGoesBackToTheShippedDefaultAndSameValueIsUnchanged() {
        val s = AtelierTestKit.store()
        s.apply("theme.json", AtelierTestKit.BLUE_THEME, "person", "bleu")
        assertTrue(s.apply("theme.json", AtelierTestKit.BLUE_THEME, "person", "bleu") is AtelierStore.Result.Unchanged)
        assertTrue(s.apply("theme.json", null, "person", "origine") is AtelierStore.Result.Applied)
        assertTrue(s.state.value.tokens.isDefault)
        assertNull(s.read("theme.json"))
    }

    @Test fun theStateSurvivesARestart() {
        val dir = AtelierTestKit.tmp()
        AtelierTestKit.store(dir).apply("theme.json", AtelierTestKit.BLUE_THEME, "person", "bleu")
        val again = AtelierTestKit.store(dir)
        assertEquals(0xFF3B82F6L, again.state.value.tokens.darkColors["accent"])
        assertTrue(again.history().isNotEmpty())
    }
}
