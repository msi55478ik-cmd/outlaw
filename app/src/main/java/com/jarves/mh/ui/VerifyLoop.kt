package com.jarves.mh.ui

import com.jarves.mh.session.ChatSessionState

import com.jarves.mh.harness.VerifyPlanner
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.VerifyResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the verify loop needs from the app; the view model implements it. */
internal interface VerifyHost {
    fun workspaceRoot(project: Project): File
    /** The project's own check (npm test, gradle test…), or null when none is found. */
    fun detectCommand(workspace: File): String? = VerifyPlanner.detect(workspace)
    /** Runs [command] in the project inside the Linux guest: (exit code, output tail, timed out). */
    suspend fun runCommand(project: Project, command: String): Triple<Int, String, Boolean>
    fun persistMessages()
    /** The project's verify settings (app-wide, per project): on/off and the override command. */
    fun verifyEnabled(): Boolean
    fun verifyCommand(): String
    /** The command found in the project, when the person set none (shown in the model sheet). */
    fun noteDetectedCommand(command: String) {}
    /** Sends the automatic fix request as a new (auto) turn. */
    fun startAutoFix(project: Project, prompt: String, attempt: Int, max: Int)
}

/**
 * The verify → fix loop of the 0.3 harness, split out of MainViewModel (M14). After a turn that
 * changed files, runs the project's check, adds a verify card, and on failure asks the agent to
 * fix it, at most [VerifyPlanner.MAX_AUTO_FIXES] times per request. A manual run never auto-fixes.
 */
internal class VerifyLoop(
    private val state: MutableStateFlow<ChatSessionState>,
    private val scope: CoroutineScope,
    private val host: VerifyHost,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Auto-fix attempts made for the current request. */
    var attempts = 0
        private set
    internal var job: Job? = null
        private set

    val isRunning: Boolean get() = job?.isActive == true

    /** A new request from the person (not an auto-fix) gets a fresh fix budget. */
    fun onUserRequest() { attempts = 0 }

    /** After a completed turn: verifies when the turn changed files or was itself a fix. */
    fun afterTurn(filesChanged: Boolean, wasAutoFix: Boolean, planTurn: Boolean) {
        val current = state.value
        val project = current.project ?: return
        if (!host.verifyEnabled() || current.agentKind != com.jarves.mh.model.AgentKind.ANTIGRAVITY || planTurn) return
        if (!filesChanged && !wasAutoFix) return
        launch(project, autoFix = true)
    }

    /** Runs the check now, from the sheet or the "Verify" action; no auto-fix on a manual run. */
    fun runNow() {
        val project = state.value.project ?: return
        if (state.value.isRunning || isRunning) return
        attempts = VerifyPlanner.MAX_AUTO_FIXES
        launch(project, autoFix = false)
    }

    /** Stop: cancels a running check and spends the fix budget so nothing restarts on its own. */
    fun cancel() {
        if (!isRunning) return
        job?.cancel()
        attempts = VerifyPlanner.MAX_AUTO_FIXES
        state.update { it.copy(verifyRunning = null) }
    }

    private fun launch(project: Project, autoFix: Boolean) {
        job?.cancel()
        job = scope.launch {
            val workspace = host.workspaceRoot(project)
            val command = host.verifyCommand().trim().ifBlank { null }
                ?: withContext(io) { runCatching { host.detectCommand(workspace) }.getOrNull() }
                ?: return@launch
            // v2i security: what the chat shows and keeps (the command, its log) has secret-shaped tokens masked — a key
            // typed into the command (« OPENAI_API_KEY=sk-… npm test ») is run, never echoed into the transcript.
            val shown = com.jarves.mh.outlaw.context.SecretRedaction.redact(command)
            state.update { it.copy(verifyRunning = shown) }
            host.noteDetectedCommand(command)
            val startedAt = clock()
            val (exit, log, timedOut) = withContext(io) { host.runCommand(project, command) }
            val result = VerifyResult(shown, exit, com.jarves.mh.outlaw.context.SecretRedaction.redact(log.takeLast(12_000)), clock() - startedAt, attempts + 1, timedOut)
            if (state.value.project?.id != project.id) return@launch
            state.update { it.copy(verifyRunning = null, messages = it.messages + ChatMessage(fromUser = false, text = "", verify = result)) }
            host.persistMessages()
            if (!result.passed && autoFix && attempts < VerifyPlanner.MAX_AUTO_FIXES && !state.value.isRunning) {
                attempts++
                host.startAutoFix(project, VerifyPlanner.fixPrompt(command, exit, log, attempts), attempts, VerifyPlanner.MAX_AUTO_FIXES)
            }
        }
    }
}
