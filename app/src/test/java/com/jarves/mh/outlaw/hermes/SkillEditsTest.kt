package com.jarves.mh.outlaw.hermes

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** F4 (audit B #43): a skill opened from « Mémoire et skills » can be read, edited and deleted, safely. */
class SkillEditsTest {
    private val root: File = Files.createTempDirectory("f4skill").toFile()
    @After fun clean() { root.deleteRecursively() }

    private fun skill(slug: String, text: String) = AgentSkills.file(root, slug).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun readSaveDelete() {
        skill("revue-pr", "---\nname: revue-pr\n---\nRelire.\n")
        assertEquals("---\nname: revue-pr\n---\nRelire.\n", SkillEdits.read(root, "revue-pr"))
        assertNull(SkillEdits.save(root, "revue-pr", "---\nname: revue-pr\n---\nRelire deux fois.\n"))
        assertTrue(AgentSkills.file(root, "revue-pr").readText().contains("deux fois"))
        var forgot = 0
        assertNull(SkillEdits.delete(root, "revue-pr") { forgot++ })
        assertFalse(AgentSkills.file(root, "revue-pr").parentFile!!.exists())
        assertEquals(1, forgot)
    }

    @Test fun refusesNamesOutsideTheSkillsFolderAndTooLongText() {
        skill("a", "x")
        assertEquals(SkillEdits.Failure.UNSAFE_PATH, SkillEdits.delete(root, ""))
        assertEquals(SkillEdits.Failure.UNSAFE_PATH, SkillEdits.delete(root, ".."))
        assertEquals(SkillEdits.Failure.UNSAFE_PATH, SkillEdits.save(root, "../../evil", "x"))
        assertTrue("an empty name must not delete every skill", AgentSkills.file(root, "a").isFile)
        assertEquals(SkillEdits.Failure.TOO_LONG, SkillEdits.save(root, "a", "y".repeat(AgentSkills.MAX_CHARS + 1)))
        assertEquals("x", AgentSkills.file(root, "a").readText())
    }

    @Test fun deleteRemovesALinkAsALinkAndNeverWhatItPointsTo() {
        val outside = File(root, "projet").apply { mkdirs(); File(this, "main.kt").writeText("garde-moi") }
        val s = skill("lien", "x")
        Files.createSymbolicLink(File(s.parentFile, "assets").toPath(), outside.toPath())
        assertNull(SkillEdits.delete(root, "lien"))
        assertEquals("garde-moi", File(outside, "main.kt").readText())
        assertFalse(s.parentFile!!.exists())
    }

    @Test fun aSkillFolderThatIsALinkIsRefused() {
        val elsewhere = File(root, "ailleurs").apply { mkdirs(); File(this, "SKILL.md").writeText("x") }
        AgentSkills.base(root).mkdirs()
        Files.createSymbolicLink(File(AgentSkills.base(root), "piege").toPath(), elsewhere.toPath())
        assertNull(SkillEdits.read(root, "piege"))
        assertEquals(SkillEdits.Failure.UNSAFE_PATH, SkillEdits.delete(root, "piege"))
        assertTrue(File(elsewhere, "SKILL.md").isFile)
    }
}
