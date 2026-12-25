package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HF126 SEC-DSH: DeepSeek Harness runs with DSH_PERMISSION_MODE=danger-full-access and no approval channel, so it must be
 * refused in any project that is not « Auto » (never auto-approve in « Demander » / « Plan »), labelled « Auto uniquement »
 * in the engine picker, and the README must not claim otherwise. Source guards (red on 49fe4951, which ran dsh everywhere).
 */
class Hf126DshAutoOnlyTest {
    private fun main(path: String): File = listOf(File("src/main/$path"), File("app/src/main/$path")).first { it.exists() }
    private val bridge get() = main("java/com/jarves/mh/runtime/DshRuntimeBridge.kt").readText()

    @Test
    fun startSessionRefusesEveryNonAutoProjectBeforeLaunchingDsh() {
        val src = bridge
        val start = src.indexOf("override suspend fun startSession(")
        val gate = src.indexOf("!= ProjectApprovalMode.AUTO", start)
        assertTrue("startSession has no « Auto only » gate", start >= 0 && gate > start)
        assertTrue("the gate must emit the AUTO_ONLY failure", src.indexOf("DshFailure.AUTO_ONLY", gate) in gate..gate + 300)
        val launch = listOf("runCatching {", "startForegroundRuntime(", "danger-full-access").map { src.indexOf(it, start) }
        launch.forEach { assertTrue("dsh is prepared before the « Auto only » gate", it > gate) }
    }

    @Test
    fun unknownWiringFailsClosedAndTheAppWiresTheProjectMode() {
        assertTrue(Regex("""approvalModeFor:\s*\(projectId: String\)\s*->\s*ProjectApprovalMode\s*=\s*\{\s*ProjectApprovalMode\.DEMANDER\s*\}""").containsMatchIn(bridge))
        val vm = main("java/com/jarves/mh/ui/MainViewModel.kt").readText()
        assertTrue("MainViewModel must give dsh the project's mode", Regex("""DshRuntimeBridge\((?:[^()]|\([^()]*\))*approvalModeFor\s*=""").containsMatchIn(vm))
        assertFalse(bridge.contains("nothing is ever requested"))
    }

    @Test
    fun pickerSaysAutoOnlyAndReadmeTellsTheTruth() {
        val en = main("res/values/strings.xml").readText()
        val fr = main("res/values-fr/strings.xml").readText()
        // 2.2: the engine list row says it (no subtitle sentence): « Installé · Auto uniquement ».
        assertTrue(Regex("""name="engine_state_auto_only">Auto only<""").containsMatchIn(main("res/values/strings_hf126.xml").readText()))
        assertTrue(Regex("""name="engine_state_auto_only">Auto uniquement<""").containsMatchIn(main("res/values-fr/strings_hf126.xml").readText()))
        val row = main("java/com/jarves/mh/ui/engines/EngineRow.kt").readText()
        assertTrue(Regex("""row\.id == EngineId\.DEEPSEEK\) parts \+= stringResource\(R\.string\.engine_state_auto_only\)""").containsMatchIn(row))
        assertTrue(en.isNotEmpty() && fr.isNotEmpty())
        val readme = listOf(File("README.md"), File("../README.md")).first { it.isFile }.readLines().take(12).joinToString(" ")
        assertTrue("README must say DeepSeek Harness is Auto only", readme.contains("except DeepSeek Harness") && readme.contains("Auto uniquement"))
    }
}
