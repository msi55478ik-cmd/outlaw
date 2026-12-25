package com.jarves.mh.ui.mention

import java.nio.file.Files
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** beta2 « @ »: the token at the cursor, the fuzzy list, the insert, the walk and the engine reference (pure). */
class MentionsTest {
    @Test fun activeTokenOnlyAtAWordStart() {
        assertEquals(ActiveMention(0, 3, "pa"), Mentions.active("@pa", 3))
        assertEquals(ActiveMention(8, 9, ""), Mentions.active("Corrige @", 9))
        assertNull("an e-mail is not a mention", Mentions.active("moi@site", 8))
        assertNull(Mentions.active("@pa fini", 8))
        assertNull(Mentions.active("", 0))
    }

    @Test fun fuzzyRanksPrefixThenSubstringThenSubsequence() {
        val files = listOf("app/panier/page.tsx", "components/WaveButton.tsx", "src/Panier.kt", "docs/pa.md")
        val got = Mentions.suggest("pa", files, emptyList()).map { (it as MentionCandidate.FileRef).shortName }
        assertEquals("pa.md", got.first())
        assertTrue(got.containsAll(listOf("page.tsx", "Panier.kt")))
        assertEquals(listOf("WaveButton.tsx"), Mentions.suggest("wvb", files, emptyList()).map { (it as MentionCandidate.FileRef).shortName })
        assertTrue(Mentions.suggest("zzz", files, emptyList()).isEmpty())
        assertTrue(Mentions.suggest("", List(20) { "f$it.kt" }, emptyList()).size <= Mentions.MAX_SUGGESTIONS)
    }

    @Test fun sessionsAndFilesTogetherNeverARawPath() {
        val s = SessionEntry(Mentions.sessionName("Outlaw Web", "Claude Code"), "Claude Code", "Outlaw Web", busy = true)
        assertEquals("outlaw-web-claude-code", s.name)
        val list = Mentions.suggest("", listOf("app/x.kt"), listOf(s))
        assertTrue(list.first() is MentionCandidate.SessionRef)
        val f = list.filterIsInstance<MentionCandidate.FileRef>().single()
        assertEquals("x.kt", f.shortName); assertEquals("app", f.folder)
        assertFalse(f.token.contains("/"))
    }

    @Test fun insertReplacesTheQueryWithTheToken() {
        val a = Mentions.active("Corrige @pa stp", 11)!!
        val (text, cursor) = Mentions.insert("Corrige @pa stp", a, MentionCandidate.FileRef("app/panier/page.tsx"))
        assertEquals("Corrige @page.tsx stp", text)
        assertEquals("Corrige @page.tsx ".length, cursor)
    }

    @Test fun walkIsRelativeAndSkipsVendorFolders() {
        val root = Files.createTempDirectory("ws").toFile()
        try {
            File(root, "app/a.kt").apply { parentFile?.mkdirs(); writeText("x") }
            File(root, "node_modules/lib/i.js").apply { parentFile?.mkdirs(); writeText("x") }
            File(root, ".git/HEAD").apply { parentFile?.mkdirs(); writeText("x") }
            File(root, "README.md").writeText("x")
            assertEquals(listOf("README.md", "app/a.kt"), Mentions.walk(root))
            assertEquals(1, Mentions.walk(root, max = 1).size)
        } finally { root.deleteRecursively() }
    }

    @Test fun referenceBlockForTheEngine() {
        assertNull(Mentions.referencesBlock(emptyList()))
        val b = Mentions.referencesBlock(listOf(SessionEntry("ttf-antigravity", "Antigravity", "ttf", busy = false), SessionEntry("w-claude-code", "Claude Code", "w", busy = true, doing = "Tests\nsecond line")))!!
        assertTrue(b.startsWith("<referenced_sessions>")); assertTrue(b.endsWith("</referenced_sessions>"))
        assertTrue(b.contains("@ttf-antigravity — Antigravity, project « ttf », idle"))
        assertTrue(b.contains("busy: Tests")); assertFalse(b.contains("second line"))
    }
}
