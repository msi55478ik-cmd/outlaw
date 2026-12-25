package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.harness.VerifyPlanner
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.Project
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** M14: the verify → fix loop, out of the view model, with a fake command runner. */
class VerifyLoopTest {
    private val project = Project(id = "p1", name = "site", description = "", language = "ts")
    private val state = MutableStateFlow(
        ChatSessionState(project = project, agentKind = AgentKind.ANTIGRAVITY),
    )
    /** The project's verify settings live app-wide (L5): the host answers them. */
    private var enabled = true
    private var command = "npm test"
    private val exits = ArrayDeque<Int>()
    private val fixes = mutableListOf<String>()
    private val runs = mutableListOf<String>()
    private val loop = VerifyLoop(state, CoroutineScope(Dispatchers.Unconfined), object : VerifyHost {
        override fun workspaceRoot(project: Project) = File("/nonexistent")
        override fun detectCommand(workspace: File): String? = null
        override suspend fun runCommand(project: Project, command: String): Triple<Int, String, Boolean> {
            runs += command
            val exit = exits.removeFirstOrNull() ?: 0
            return Triple(exit, if (exit == 0) "ok" else "FAIL src/a.test.ts", false)
        }
        override fun persistMessages() {}
        override fun verifyEnabled() = enabled
        override fun verifyCommand() = command
        override fun startAutoFix(project: Project, prompt: String, attempt: Int, max: Int) { fixes += prompt }
    }, Dispatchers.Unconfined, clock = { 1_000L })

    private fun verifyCards() = state.value.messages.mapNotNull { it.verify }

    @Test fun passingCheck_cardNoFix() {
        loop.onUserRequest()
        loop.afterTurn(filesChanged = true, wasAutoFix = false, planTurn = false)
        assertEquals(1, verifyCards().size)
        assertTrue(verifyCards().single().passed)
        assertTrue(fixes.isEmpty())
        assertNull(state.value.verifyRunning)
    }

    @Test fun failingCheck_autoFixesAtMostTwice() {
        exits.addAll(listOf(1, 1, 1))
        loop.onUserRequest()
        loop.afterTurn(filesChanged = true, wasAutoFix = false, planTurn = false)
        loop.afterTurn(filesChanged = false, wasAutoFix = true, planTurn = false)
        loop.afterTurn(filesChanged = false, wasAutoFix = true, planTurn = false)
        assertEquals(3, verifyCards().size)
        assertEquals(VerifyPlanner.MAX_AUTO_FIXES, fixes.size)
        assertEquals(listOf(1, 2, 3), verifyCards().map { it.attempt })
        assertTrue(fixes.first().contains("npm test"))
    }

    @Test fun noVerifyWithoutChanges_inPlanMode_orWhenOff() {
        loop.afterTurn(filesChanged = false, wasAutoFix = false, planTurn = false)
        loop.afterTurn(filesChanged = true, wasAutoFix = false, planTurn = true)
        enabled = false
        loop.afterTurn(filesChanged = true, wasAutoFix = false, planTurn = false)
        assertTrue(runs.isEmpty())
    }

    @Test fun manualRun_neverAutoFixes() {
        exits.add(2)
        loop.runNow()
        assertEquals(1, verifyCards().size)
        assertFalse(verifyCards().single().passed)
        assertTrue(fixes.isEmpty())
    }

    @Test fun noCommand_nothingRuns() {
        command = ""
        loop.afterTurn(filesChanged = true, wasAutoFix = false, planTurn = false)
        assertTrue(runs.isEmpty())
        assertTrue(verifyCards().isEmpty())
    }

    @Test fun resultForAnotherProject_isDropped() {
        val other = Project(id = "p2", name = "x", description = "", language = "ts")
        val switching = VerifyLoop(state, CoroutineScope(Dispatchers.Unconfined), object : VerifyHost {
            override fun workspaceRoot(project: Project) = File("/nonexistent")
            override suspend fun runCommand(project: Project, command: String): Triple<Int, String, Boolean> {
                state.value = state.value.copy(project = other)
                return Triple(0, "", false)
            }
            override fun persistMessages() {}
        override fun verifyEnabled() = enabled
        override fun verifyCommand() = command
            override fun startAutoFix(project: Project, prompt: String, attempt: Int, max: Int) {}
        }, Dispatchers.Unconfined)
        switching.runNow()
        assertTrue(verifyCards().isEmpty())
    }
}
