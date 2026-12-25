package com.jarves.mh.outlaw.tool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.2 A3-12 (Guest's audit 3, n°12): non-interactive by default, and the prompts say the same thing. */
class V022eNonInteractiveTest {
    private fun main(p: String) = java.io.File("src/main/$p").readText()

    @Test fun everyShellCommandStartsNonInteractive() {
        assertEquals("1", ShellTool.RUN_ENV["CI"])
        assertEquals("noninteractive", ShellTool.RUN_ENV["DEBIAN_FRONTEND"])
        assertEquals("true", ShellTool.RUN_ENV["npm_config_yes"])
        ShellTool.SCRUBBED_VARS.forEach { assertEquals("", ShellTool.RUN_ENV[it]) }
        assertFalse("the shell tool runs with the non-interactive env", "dir, SCRUB_ENV" in main("java/com/jarves/mh/outlaw/tool/ShellTool.kt"))
    }

    @Test fun theEngineProcessStartsNonInteractiveToo() {
        assertTrue("NonInteractiveEnv.VARS + personKeys()" in main("java/com/jarves/mh/ui/AgyKeyController.kt"))
        assertTrue("NonInteractiveEnv.PROMPT_LINE" in main("java/com/jarves/mh/runtime/AntigravityRuntimeBridge.kt"))
    }

    @Test fun everyProfilePromptSaysToPassTheYesFlagAndNamesNoScriptThatDoesNotExist() {
        val dir = java.io.File("src/main/assets/outlaw/prompts")
        val prompts = dir.listFiles { f -> f.name.endsWith(".md") }.orEmpty()
        assertTrue(prompts.size >= 5)
        prompts.forEach { f ->
            val t = f.readText()
            assertTrue("${f.name} carries the non-interactive line", "`npx --yes`" in t && "CI=1" in t)
            assertFalse("${f.name} names no script the runtime does not ship", "outlaw-check.sh" in t)
        }
    }

    @Test fun theStudioManifestNoLongerContradictsTheEngine() {
        val sw = main("java/com/jarves/mh/atelier/StudioWorkspace.kt")
        assertFalse("pas besoin de relire le journal toutes les 10 s" in sw)
        assertTrue("run_command et manage_task" in sw)
    }
}
