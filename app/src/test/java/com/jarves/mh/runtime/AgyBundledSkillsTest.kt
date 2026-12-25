package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** v22-ag (steer 12:53Z): the Blender and Godot skills Outlaw ships to agy's global skill folder. */
class AgyBundledSkillsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun bothSkillsAreWrittenAndSeenAsSlashCommands() {
        val home = tmp.newFolder("root")
        assertEquals(listOf("blender", "godot"), AgyBundledSkills.ensure(home))
        val skills = AgySlash.skills(null, home)
        assertEquals(listOf("blender", "godot"), skills.map { it.name })
        assertTrue(skills.all { it.description.isNotBlank() })
    }

    @Test fun anUnchangedSkillIsNotRewritten() {
        val home = tmp.newFolder("root")
        AgyBundledSkills.ensure(home)
        assertEquals(emptyList<String>(), AgyBundledSkills.ensure(home))
    }

    @Test fun anOlderManagedSkillIsRefreshed() {
        val home = tmp.newFolder("root")
        val f = File(home, "${AgyBundledSkills.GLOBAL_DIR}/blender/SKILL.md").apply { parentFile!!.mkdirs() }
        f.writeText("---\nname: blender\ndescription: old\n---\n${AgyBundledSkills.MARK}\nold body\n")
        assertEquals(listOf("blender", "godot"), AgyBundledSkills.ensure(home))
        assertEquals(AgyBundledSkills.BLENDER.text, f.readText())
    }

    @Test fun thePersonsOwnVersionIsKept() {
        val home = tmp.newFolder("root")
        val f = File(home, "${AgyBundledSkills.GLOBAL_DIR}/godot/SKILL.md").apply { parentFile!!.mkdirs() }
        f.writeText("---\nname: godot\ndescription: mine\n---\nmy rules\n")
        assertEquals(listOf("blender"), AgyBundledSkills.ensure(home))
        assertEquals("---\nname: godot\ndescription: mine\n---\nmy rules\n", f.readText())
    }

    @Test fun aPlantedSymlinkIsNeverFollowed() {
        val home = tmp.newFolder("root")
        val victim = tmp.newFile("app-secret.txt").apply { writeText("keep") }
        val dir = File(home, "${AgyBundledSkills.GLOBAL_DIR}/blender").apply { mkdirs() }
        java.nio.file.Files.createSymbolicLink(File(dir, "SKILL.md").toPath(), victim.toPath())
        java.nio.file.Files.createSymbolicLink(File(dir, "SKILL.md.tmp").toPath(), victim.toPath())
        assertEquals(listOf("godot"), AgyBundledSkills.ensure(home))
        assertEquals("keep", victim.readText())
    }

    @Test fun skillsTellTheAgentTheTruthAboutThePhone() {
        AgyBundledSkills.ALL.forEach { s ->
            assertTrue(s.folder, s.text.startsWith("---\nname: ${s.folder}\n"))
            assertTrue(s.folder, "phone" in s.text)
            assertTrue(s.folder, "do NOT" in s.text) // never a silent 760 MB install by the model
            assertTrue(s.folder, "timeout" in s.text)
        }
        assertTrue("CPU only" in AgyBundledSkills.BLENDER.text)
        assertTrue("asset_handoff/" in AgyBundledSkills.GODOT.text)
    }

    @Test fun aLinkHigherUpThePathIsNeverFollowed() {
        val home = tmp.newFolder("root2")
        val elsewhere = tmp.newFolder("app-files")
        File(home, ".gemini").mkdirs()
        java.nio.file.Files.createSymbolicLink(File(home, ".gemini/antigravity-cli").toPath(), elsewhere.toPath())
        assertEquals(emptyList<String>(), AgyBundledSkills.ensure(home))
        assertEquals(0, elsewhere.walkTopDown().count { it.isFile })
    }
}
