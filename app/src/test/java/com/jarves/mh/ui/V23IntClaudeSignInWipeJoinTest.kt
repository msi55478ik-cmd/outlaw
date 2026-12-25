package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v23-int (critic F8 R2-2): the startup wipe of a dead sign-in's output and URL file ran as a free job, so a « Se
 * connecter » tapped in the same instant on a cold start could have its fresh output deleted under it. start() must wait
 * for that wipe before it touches anything. A source pin: the controller runs on Dispatchers.IO with a real
 * RuntimeInstaller, so the interleaving cannot be forced under Robolectric. Red on 420102ee (the wipe was not kept).
 */
class V23IntClaudeSignInWipeJoinTest {
    private val src = File(listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }, "com/jarves/mh/ui/ClaudeSignInController.kt").readText()

    @Test fun theStartupWipeIsAKeptJob() {
        assertTrue("the init wipe is kept as a Job", Regex("""private val leftoversWiped: Job = scope\.launch\(Dispatchers\.IO\)""").containsMatchIn(src))
    }

    @Test fun startJoinsTheWipeBeforeAnythingElse() {
        val start = src.substringAfter("fun start() {").substringBefore("\n    fun ")
        val body = start.substringAfter("scope.launch(Dispatchers.IO) {").trimStart()
        assertTrue("start()'s first step is leftoversWiped.join(): ${body.take(80)}", body.startsWith("leftoversWiped.join()"))
    }
}
