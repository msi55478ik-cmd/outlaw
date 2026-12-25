package com.jarves.mh.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import com.jarves.mh.runtime.ClaudeSignIn
import com.jarves.mh.runtime.ClaudeSignInSession
import com.jarves.mh.runtime.ClaudeSignInState
import com.jarves.mh.runtime.RuntimeInstaller
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * F8 (beta 4): the phone side of « Se connecter » for Claude ([ClaudeSignIn]). The CLI runs in the Linux runtime in a
 * pseudo-terminal; its sign-in page opens in the phone's browser; the token it prints is saved through [saveToken] (the
 * encrypted key vault, the same place a pasted token goes) and never kept here.
 */
internal class ClaudeSignInController(
    private val app: Application,
    private val installer: RuntimeInstaller,
    private val scope: CoroutineScope,
    private val saveToken: (String) -> Unit,
) {
    private val _state = MutableStateFlow<ClaudeSignInState>(ClaudeSignInState.Idle)
    val state: StateFlow<ClaudeSignInState> = _state.asStateFlow()

    private var session: ClaudeSignInSession? = null
    private var follow: Job? = null

    // Critic SHOULD-3: a sign-in killed with the app never ran its wipe; its output and URL file go first.
    // v23-int (critic F8 R2-2): kept, so start() waits for it and a cold-start sign-in's fresh output is never wiped.
    private val leftoversWiped: Job = scope.launch(Dispatchers.IO) {
        val rt = runCatching { installer.installedRuntime() }.getOrNull()
        ClaudeSignInSession.wipeLeftovers(outputFile(), rt?.let { File(it.rootfs, ClaudeSignIn.URL_FILE_GUEST.removePrefix("/")) })
    }

    private fun outputFile() = File(app.noBackupFilesDir, "claude-signin.out")

    fun start() {
        cancel()
        _state.value = ClaudeSignInState.Starting
        scope.launch(Dispatchers.IO) {
            leftoversWiped.join()
            val rt = runCatching { installer.installedRuntime() }.getOrNull()
            if (rt == null || !File(rt.rootfs, "usr/local/bin/claude").exists()) {
                _state.value = ClaudeSignInState.Failed(ClaudeSignIn.Reason.NO_CLAUDE)
                return@launch
            }
            val ok = runCatching {
                File(rt.rootfs, ClaudeSignIn.HELPER_GUEST.removePrefix("/")).apply {
                    parentFile?.mkdirs()
                    writeText(ClaudeSignIn.helperScript())
                    setExecutable(true, false)
                }
            }.isSuccess
            if (!ok) {
                _state.value = ClaudeSignInState.Failed(ClaudeSignIn.Reason.FAILED)
                return@launch
            }
            val out = outputFile()
            val workspace = File(app.filesDir, "claude-signin").apply { mkdirs() }
            val s = ClaudeSignInSession(
                scope = scope,
                spawn = { env ->
                    installer.process(
                        rt.proot, rt.rootfs, workspace, env, ClaudeSignIn.command,
                        outputFile = out, pseudoTerminal = true, ptyRows = ClaudeSignIn.PTY_ROWS, ptyColumns = ClaudeSignIn.PTY_COLUMNS,
                    )
                },
                output = out,
                urlFile = File(rt.rootfs, ClaudeSignIn.URL_FILE_GUEST.removePrefix("/")),
                open = ::openBrowser,
                save = { token -> withContext(Dispatchers.IO) { runCatching { saveToken(token) }.isSuccess } },
            )
            session = s
            follow = scope.launch { s.state.collect { if (it != ClaudeSignInState.Idle) _state.value = it } }
            s.start()
        }
    }

    fun submitCode(code: String) {
        val s = session ?: return
        scope.launch { s.submitCode(code) }
    }

    fun cancel() {
        follow?.cancel()
        session?.cancel()
        session = null
        _state.value = ClaudeSignInState.Idle
    }

    private fun openBrowser(url: String) {
        scope.launch(Dispatchers.Main) {
            runCatching {
                app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { cancel(); _state.value = ClaudeSignInState.Failed(ClaudeSignIn.Reason.FAILED) }
        }
    }
}

/** The app's one sign-in, set by the view model; null in previews and screenshot tests. */
internal object ClaudeSignInHub {
    @Volatile var current: ClaudeSignInController? = null
}
