package com.jarves.mh.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * v22-ag (Guest 2026-10-26 12:05Z « on n'utilise pas les commandes / ou @, boost mode… »): agy 1.3.4 expands slash
 * commands and skills only at the START of a print-mode prompt (embedded changelog: « slash-command and skill expansion
 * to print mode », « stacking multiple leading slash commands »). Commands agy answers itself (/usage, /model…) end a
 * stream-json session with ERROR (docs/cli/headless), and interactive-only ones are refused in print mode.
 */
class AgySlashTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun plainTextHasNoLeadingCommand() {
        val l = AgySlash.leading("fais un jeu de course")
        assertTrue(l.commands.isEmpty())
        assertEquals("fais un jeu de course", l.rest)
        assertEquals(AgySlash.Verdict.Send(emptyList()), AgySlash.check("fais un jeu de course"))
    }

    @Test fun leadingWorkflowCommandIsParsedWithItsRest() {
        val l = AgySlash.leading("  /boost corrige le crash au lancement")
        assertEquals(listOf("boost"), l.commands)
        assertEquals("/boost", l.tokens)
        assertEquals("corrige le crash au lancement", l.rest)
        assertEquals(AgySlash.Verdict.Send(listOf("boost")), AgySlash.check("/boost corrige le crash au lancement"))
    }

    @Test fun stackedCommandsKeepTheirOrder() {
        val l = AgySlash.leading("/plan /grill-me un jeu de plateforme 2D")
        assertEquals(listOf("plan", "grill-me"), l.commands)
        assertEquals("/plan /grill-me", l.tokens)
        assertEquals("un jeu de plateforme 2D", l.rest)
    }

    @Test fun pathsAndDoubleSlashesAreNotCommands() {
        assertTrue(AgySlash.leading("/workspace/demo/app.kt plante").commands.isEmpty())
        assertTrue(AgySlash.leading("//commentaire").commands.isEmpty())
        assertTrue(AgySlash.leading("/ tout seul").commands.isEmpty())
        assertTrue(AgySlash.leading("regarde /boost").commands.isEmpty())
    }

    @Test fun commandAloneHasEmptyRest() {
        val l = AgySlash.leading("/learn")
        assertEquals(listOf("learn"), l.commands)
        assertEquals("", l.rest)
    }

    @Test fun reportCommandAloneIsRunApartFromTheSession() {
        assertEquals(AgySlash.Verdict.Report("usage"), AgySlash.check("/usage"))
        assertEquals(AgySlash.Verdict.Report("credits"), AgySlash.check(" /credits \n"))
        assertEquals(AgySlash.Verdict.Report("quota"), AgySlash.check("/QUOTA"))
    }

    @Test fun reportCommandWithArgumentsOrBesideAnotherIsBlocked() {
        assertEquals(AgySlash.Verdict.Blocked("model"), AgySlash.check("/model gemini-4-argon-max"))
        assertEquals(AgySlash.Verdict.Blocked("usage"), AgySlash.check("/boost /usage"))
    }

    @Test fun interactiveOnlyCommandsAreBlocked() {
        listOf("resume", "rewind", "diff", "clear", "remote-control", "login", "logout", "plugin", "agents").forEach { c ->
            assertEquals(c, AgySlash.Verdict.Blocked(c), AgySlash.check("/$c"))
        }
        assertEquals(AgySlash.Verdict.Blocked("rewind"), AgySlash.check("/plan /rewind tout"))
    }

    /** 0.2.1: /compact and /btw are answered by Outlaw on the phone (agy's own errors in stream-json mode). */
    @Test fun compactAndBtwAreOutlawsOwn() {
        assertEquals(AgySlash.Verdict.Local("compact", ""), AgySlash.check("/compact"))
        assertEquals(AgySlash.Verdict.Local("btw", "c’est quoi ce fichier ?"), AgySlash.check("/btw c’est quoi ce fichier ?"))
        assertEquals(AgySlash.Verdict.Blocked("btw"), AgySlash.check("/btw"))
        assertEquals(AgySlash.Verdict.Blocked("compact"), AgySlash.check("/compact maintenant"))
        assertEquals(AgySlash.Verdict.Blocked("compact"), AgySlash.check("/plan /compact"))
    }

    @Test fun unknownNameIsTreatedAsASkill() {
        // A skill becomes a slash command (docs/skills: « automatically converts it into a slash command »).
        assertEquals(AgySlash.Verdict.Send(listOf("blender")), AgySlash.check("/blender un décor de forêt"))
        assertEquals(AgySlash.Verdict.Send(listOf("godot:export")), AgySlash.check("/godot:export android"))
    }

    @Test fun workspacePromptPutsLeadingCommandsFirst() {
        val p = antigravityWorkspacePrompt("quiet-curie", "/boost corrige le crash")
        assertTrue(p, p.startsWith("/boost "))
        assertTrue(p.indexOf("<pocketdev_workspace>") > 0)
        assertTrue(p.endsWith("corrige le crash"))
        assertFalse(p.substringAfter("</pocketdev_workspace>").contains("/boost"))
    }

    @Test fun workspacePromptWithoutCommandIsUnchangedInShape() {
        val p = antigravityWorkspacePrompt("bold-kalam", "Create hello.py")
        assertTrue(p.startsWith("<pocketdev_workspace>"))
        assertTrue(p.endsWith("Create hello.py"))
    }

    @Test fun workspacePromptNeverHoistsABlockedCommand() {
        val p = antigravityWorkspacePrompt("demo", "/rewind")
        assertTrue(p.startsWith("<pocketdev_workspace>"))
    }

    @Test fun workspacePromptSaysTheAgentRunsOnThePhoneNotInTheCloud() {
        // Guest's screenshot 12:08Z: the agent claimed « un environnement Linux dédié dans le cloud (quiet-curie) ».
        val p = antigravityWorkspacePrompt("quiet-curie", "salut")
        assertTrue(p, "Android phone" in p)
        assertTrue(p, "not a cloud" in p)
    }

    @Test fun skillsAreReadFromTheProjectAndTheGlobalFolder() {
        val ws = tmp.newFolder("ws")
        java.io.File(ws, ".agents/skills/blender").mkdirs()
        java.io.File(ws, ".agents/skills/blender/SKILL.md").writeText("---\nname: blender\ndescription: Pilote Blender en Python\n---\n# x")
        java.io.File(ws, ".agent/skills/legacy").mkdirs()
        java.io.File(ws, ".agent/skills/legacy/SKILL.md").writeText("---\ndescription: Ancien dossier\n---\n")
        java.io.File(ws, ".agents/skills/nofile").mkdirs()
        java.io.File(ws, ".agents/skills/boost").mkdirs()
        java.io.File(ws, ".agents/skills/boost/SKILL.md").writeText("---\ndescription: cache un built-in\n---\n")
        val home = tmp.newFolder("home")
        java.io.File(home, ".gemini/antigravity-cli/skills/godot").mkdirs()
        java.io.File(home, ".gemini/antigravity-cli/skills/godot/SKILL.md").writeText("---\nname: godot\ndescription: \"Godot headless\"\n---\n")
        val skills = AgySlash.skills(ws, home)
        assertEquals(listOf("blender", "godot", "legacy"), skills.map { it.name })
        assertEquals("Pilote Blender en Python", skills.first().description)
        assertEquals("Godot headless", skills[1].description)
    }

    @Test fun skillsToleratesMissingFolders() {
        assertTrue(AgySlash.skills(null, null).isEmpty())
        assertTrue(AgySlash.skills(java.io.File(tmp.root, "absent"), null).isEmpty())
    }

    @Test fun reportRowsSplitTabsAndDropTerminalCodes() {
        val rows = AgySlash.reportRows("model\tgemini-4-argon\n\u001B[1mcredits\u001B[0m\t42\n\n")
        assertEquals(listOf(listOf("model", "gemini-4-argon"), listOf("credits", "42")), rows)
    }

    @Test fun reportCommandLineIsASeparatePrintRun() {
        val cmd = agySlashReportCommand("usage")
        assertEquals(RuntimeInstaller.AGY_GUEST_PATH, cmd.first())
        assertTrue(cmd.containsAll(listOf("--print", "/usage")))
        assertTrue("--input-format" !in cmd)
        assertTrue("--dangerously-skip-permissions" !in cmd)
    }

    @Test(expected = IllegalArgumentException::class)
    fun reportCommandLineRefusesANonReportCommand() {
        agySlashReportCommand("boost")
    }

    @Test fun menuListsTheUsefulCommandsWithPaidAndUnverifiedFlags() {
        val menu = AgySlash.MENU.associateBy { it.name }
        // OUTLAW 0.2.2 G (Guest rejected boost): was « …, "compact", "boost", "browser", … » — /boost left the menu; it stays
        // a known (paid) command when typed.
        assertEquals(listOf("plan", "grill-me", "goal", "schedule", "btw", "learn", "compact", "browser", "usage", "credits"), AgySlash.MENU.map { it.name })
        assertFalse("boost" in menu)
        assertTrue(AgySlash.known("boost")!!.paid)
        assertFalse(menu.getValue("goal").paid)
        assertTrue(menu.getValue("browser").phoneUnverified)
        assertEquals(AgySlash.Kind.REPORT, menu.getValue("usage").kind)
    }

    @Test fun boostToggleAddsAndRemovesTheLeadingPrefix() {
        assertEquals("/boost corrige", AgySlash.toggle("corrige", "boost"))
        assertEquals("corrige", AgySlash.toggle("/boost corrige", "boost"))
        assertEquals("/boost /plan x", AgySlash.toggle("/plan x", "boost"))
        assertEquals("/plan x", AgySlash.toggle("/boost /plan x", "boost"))
        assertEquals("/boost ", AgySlash.toggle("", "boost"))
        assertTrue(AgySlash.isOn("/plan /boost x", "boost"))
        assertFalse(AgySlash.isOn("regarde /boost", "boost"))
    }

    @Test fun aPathOrAnUnknownWordIsNotHoisted() {
        val p = antigravityWorkspacePrompt("demo", "/tmp est plein ?")
        assertTrue(p, p.startsWith("<pocketdev_workspace>"))
        assertTrue(p.endsWith("/tmp est plein ?"))
        assertTrue(antigravityWorkspacePrompt("demo", "/sdcard/x.png ouvre").startsWith("<pocketdev_workspace>"))
    }

    @Test fun onlyTheKnownPrefixLeadsAndTheRestStaysAsTyped() {
        val p = antigravityWorkspacePrompt("demo", "/plan /tmp est plein")
        assertTrue(p, p.startsWith("/plan <pocketdev_workspace>"))
        assertTrue(p, p.endsWith("</pocketdev_workspace>\n\n/tmp est plein"))
        val q = antigravityWorkspacePrompt("demo", "/plan /boost /tmp /goal x")
        assertTrue(q, q.startsWith("/plan /boost <pocketdev_workspace>"))
        assertTrue(q, q.endsWith("/tmp /goal x"))
    }

    @Test fun aSkillAgyHasIsHoistedWithTheWorkflow() {
        val p = antigravityWorkspacePrompt("demo", "/plan /blender fais un cube", skills = setOf("blender"))
        assertTrue(p, p.startsWith("/plan /blender <pocketdev_workspace>"))
        assertTrue(p.endsWith("\n\nfais un cube"))
        assertTrue(antigravityWorkspacePrompt("demo", "/blender fais un cube").startsWith("<pocketdev_workspace>"))
    }
}
