package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 0.2.6 item 4: flawless-ui-ux (github.com/smokeeaasd/flawless-ui-ux, MIT) ships inside Outlaw as a built-in UI/UX skill:
 * an offline copy in the APK, put into each CLI engine's own skill folder in Outlaw's Linux (the folders its
 * installer, src/install.js, names), so an agent asked for a screen or a site has it. No download at run time.
 */
class V026UiSkillTest {
    private fun root(): File = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "THIRD_PARTY_NOTICES").exists() }
    private val assets by lazy { File(root(), "app/src/main/assets") }
    private fun list(a: String): List<String> = File(assets, a).takeIf { it.isDirectory }?.list()?.sorted().orEmpty()
    private fun open(a: String) = File(assets, a).takeIf { it.isFile }?.inputStream()
    private fun home() = Files.createTempDirectory("v026home").toFile()

    @Test fun theSkillIsBundledAsItShips() {
        val dir = File(assets, BuiltinUiSkill.ASSET)
        val skill = File(dir, "SKILL.md").readText()
        assertTrue(skill.startsWith("---\nname: flawless-ui-ux\n"))
        assertEquals(listOf("anti-slop.md", "calibration.md", "craft.md", "design-studies.md", "direction.md", "inspection.md", "interaction.md", "review.md", "structure.md"), File(dir, "references").list()!!.sorted())
        val license = File(dir, "LICENSE").readText()
        assertTrue(license.startsWith("MIT License") && "smokeeaasd" in license)
    }

    @Test fun eachEngineGetsItInItsOwnFolder() {
        val home = home()
        val written = BuiltinUiSkill.ensure(home, "58", ::list, ::open)
        assertEquals(BuiltinUiSkill.TARGETS.keys.toList(), written)
        for ((engine, folder) in BuiltinUiSkill.TARGETS) {
            val skill = File(home, "$folder/${BuiltinUiSkill.NAME}/SKILL.md")
            assertTrue("$engine: $skill", skill.isFile)
            assertTrue(File(home, "$folder/${BuiltinUiSkill.NAME}/references/review.md").isFile)
        }
        assertEquals("claude-code", BuiltinUiSkill.TARGETS.keys.first())
        assertEquals(".claude/skills", BuiltinUiSkill.TARGETS["claude-code"])
        assertEquals(".codex/skills", BuiltinUiSkill.TARGETS["codex"])
        assertEquals(AgyBundledSkills.GLOBAL_DIR, BuiltinUiSkill.TARGETS["antigravity"])
        assertEquals("same version: nothing rewritten", emptyList<String>(), BuiltinUiSkill.ensure(home, "58", ::list, ::open))
        assertEquals("a new app version refreshes ours", BuiltinUiSkill.TARGETS.keys.toList(), BuiltinUiSkill.ensure(home, "59", ::list, ::open))
        assertEquals(listOf("claude-code"), BuiltinUiSkill.ensure(home(), "58", ::list, ::open, only = listOf("claude-code")))
    }

    @Test fun thePersonsOwnCopyAndLinksAreLeftAlone() {
        val home = home()
        val mine = File(home, ".claude/skills/${BuiltinUiSkill.NAME}/SKILL.md").apply { parentFile.mkdirs(); writeText("my own version") }
        val elsewhere = Files.createTempDirectory("elsewhere").toFile()
        Files.createSymbolicLink(File(home, ".codex").toPath(), elsewhere.toPath())
        val written = BuiltinUiSkill.ensure(home, "58", ::list, ::open)
        assertEquals("my own version", mine.readText())
        assertFalse("claude-code" in written); assertFalse("codex" in written)
        assertTrue("a link is never followed", elsewhere.list()!!.isEmpty())
    }

    @Test fun noDownloadAndEveryEngineIsWired() {
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/runtime")
        assertFalse("offline copy only", "http" in main.resolve("BuiltinUiSkill.kt").readText())
        for (bridge in listOf("ClaudeRuntimeBridge.kt", "AcpRuntimeBridge.kt", "AntigravityRuntimeBridge.kt", "DshRuntimeBridge.kt")) {
            assertTrue(bridge, "BuiltinUiSkill.forGuest(" in main.resolve(bridge).readText())
        }
        listOf("THIRD_PARTY_NOTICES", "app/src/main/assets/licenses/THIRD_PARTY_NOTICES.txt").forEach {
            assertTrue(it, "flawless-ui-ux — https://github.com/smokeeaasd/flawless-ui-ux — MIT License" in File(root(), it).readText())
        }
    }
}
