package com.jarves.mh.hooks

import com.jarves.mh.harness.AgyMode
import java.io.File
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Root decision 2026-10-15 07:38Z: the mode chip reads the mode the run actually uses. For a project with no
 * explicit choice it reads « Demander » and Claude asks; an explicit Auto reads Auto and only then gets the blanket hook.
 */
class EffectiveModeTest {
    @After fun tearDown() { AgyDemanderGate.requestModeProven = false }

    private val now = 1_760_510_000_000L
    private val claude = ModeMigration.Engine.CLAUDE
    private val agy = ModeMigration.Engine.AGY
    private val unchosen04Auto = """{"mode":"auto","actMode":"auto","model":"m"}"""
    private val explicitAuto = ModeMigration.withMode(unchosen04Auto, ProjectApprovalMode.AUTO, now)
    private val explicitDemander = ModeMigration.withMode(unchosen04Auto, ProjectApprovalMode.DEMANDER, now)

    private fun blanketHook(mode: ProjectApprovalMode): Boolean {
        val s = JSONObject(ClaudePermissionSettings.settingsJson(mode))
        val allow = s.getJSONObject("permissions").getJSONArray("allow").toString()
        return "\"Bash\"" in allow && !ClaudePermissionSettings.hookScript(mode).contains(".outlaw/approval-hook.sh")
    }

    @Test fun unchosen04ProjectReadsDemanderAndClaudeAsks() {
        assertEquals(AgyMode.REVIEW, EffectiveMode.chip(unchosen04Auto, claude, agyProven = false))
        assertEquals(AgyMode.REVIEW, EffectiveMode.chipAct(unchosen04Auto, claude, agyProven = false))
        val mode = ModeMigration.claudeMode(unchosen04Auto)
        assertEquals(ProjectApprovalMode.DEMANDER, mode)
        assertFalse(blanketHook(mode))
        assertTrue(ClaudePermissionSettings.hookScript(mode).contains(".outlaw/approval-hook.sh"))
        // Nothing stored at all: same.
        assertEquals(AgyMode.REVIEW, EffectiveMode.chip(null, claude, false))
    }

    @Test fun explicitAutoReadsAutoAndHasTheBlanketHook() {
        assertEquals(AgyMode.AUTO, EffectiveMode.chip(explicitAuto, claude, false))
        assertEquals(AgyMode.AUTO, EffectiveMode.chip(explicitAuto, agy, true))
        val mode = ModeMigration.claudeMode(explicitAuto)
        assertEquals(ProjectApprovalMode.AUTO, mode)
        assertTrue(blanketHook(mode))
    }

    @Test fun explicitDemanderReadsDemander() {
        assertEquals(AgyMode.REVIEW, EffectiveMode.chip(explicitDemander, claude, false))
        assertEquals(AgyMode.REVIEW, EffectiveMode.chip(explicitDemander, agy, false))
        assertEquals(AgyMode.REVIEW, EffectiveMode.chip(explicitDemander, agy, true))
        assertFalse(blanketHook(ModeMigration.claudeMode(explicitDemander)))
    }

    @Test fun agyShowsWhatItRunsUntilH0ThenDemander() {
        // Root decision 2026-10-15 08:50Z: agy before H0 item 0 (b) shows its stored mode (Auto for an unchosen 0.4
        // project), because that is what runs; once the probe proves approval in accept-edits, unchosen agy → « Demander ».
        assertEquals(AgyMode.AUTO, EffectiveMode.chip(unchosen04Auto, agy, agyProven = false))
        assertEquals(AgyMode.AUTO, EffectiveMode.chip(null, agy, agyProven = false))
        assertEquals(AgyMode.REVIEW, EffectiveMode.chip(unchosen04Auto, agy, agyProven = true))
    }

    @Test fun storedPlanStaysPlanWithADemanderAct() {
        val plan04 = """{"mode":"plan","actMode":"auto"}"""
        assertEquals(AgyMode.PLAN, EffectiveMode.chip(plan04, claude, false))
        assertEquals(AgyMode.REVIEW, EffectiveMode.chipAct(plan04, claude, false))
    }

    @Test fun aDerivedChipValueIsNeverWrittenBackAsAChoice() {
        val derived = EffectiveMode.chip(unchosen04Auto, claude, false)
        // A model change saves the screen state, which shows the derived « Demander »: the stored Auto is kept.
        assertEquals(AgyMode.AUTO, EffectiveMode.toStore(unchosen04Auto, derived, derived, EffectiveMode.storedMode(unchosen04Auto)))
        assertFalse(EffectiveMode.isChosen(unchosen04Auto))
        // A screen value that differs from the derived one is stored as shown.
        assertEquals(AgyMode.PLAN, EffectiveMode.toStore(unchosen04Auto, AgyMode.PLAN, derived, AgyMode.AUTO))
        // With an explicit choice on file, the screen value is stored as is.
        assertEquals(AgyMode.REVIEW, EffectiveMode.toStore(explicitDemander, AgyMode.REVIEW, AgyMode.REVIEW, AgyMode.REVIEW))
        assertNull(EffectiveMode.toStore(null, AgyMode.REVIEW, EffectiveMode.chip(null, claude, false), null))
    }

    @Test fun chipLabelReadsDemanderInFrench() {
        val fr = File("src/main/res/values-fr/strings_l03.xml").readText()
        assertTrue(fr.contains("<string name=\"l03_mode_review\">Demander</string>"))
        val en = File("src/main/res/values/strings_l03.xml").readText()
        assertTrue(en.contains("<string name=\"l03_mode_review\">Ask</string>"))
    }
}
