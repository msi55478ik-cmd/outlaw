package com.jarves.mh.ui

import android.text.format.Formatter
import com.jarves.mh.R
import com.jarves.mh.runtime.LinuxUpgradeNoSpace
import com.jarves.mh.runtime.LinuxUpgradeRolledBack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * UI contract for the opt-in Ubuntu 24.04 move (0.4 L6). Lane D renders it in Settings/Agent:
 * a card titled R.string.l04_linux_upgrade_title with [downloadLabel] under it
 * and the actions "Mettre à jour" ([MainViewModel.upgradeLinuxBase]) / "Plus tard" (hide locally), a progress
 * row while [LinuxUpgradePhase.Running], and the result text of Done/RolledBack/Failed with an OK that calls
 * [MainViewModel.dismissLinuxUpgradeResult]. [baseLabel] is the Settings label ("Ubuntu 24.04 LTS (PRoot,
 * sans root)") built from R.string.l04_linux_env_label.
 */
data class LinuxUpgradeState(
    /** e.g. "Ubuntu 24.04 LTS (PRoot, sans root)"; empty until the runtime is ready. */
    val baseLabel: String = "",
    /** Show the upgrade card (an existing 20.04 install on the online flavour, nothing running). */
    val upgradeAvailable: Boolean = false,
    /** The download size, formatted ("73,5 Mo"). */
    val downloadLabel: String = "",
    val phase: LinuxUpgradePhase = LinuxUpgradePhase.Idle,
)

sealed interface LinuxUpgradePhase {
    data object Idle : LinuxUpgradePhase

    data class Running(
        val message: String,
        val progress: Float,
        val indeterminate: Boolean,
        val downloadedBytes: Long?,
        val totalBytes: Long?,
    ) : LinuxUpgradePhase

    /** The new base is active. [message] may name stacks that could not be reinstalled. */
    data class Done(val message: String) : LinuxUpgradePhase

    /** The new base failed its health check; the old one is back, unchanged. */
    data class RolledBack(val message: String) : LinuxUpgradePhase

    /** Stopped before the swap (no space, download, unpack…); nothing changed. */
    data class Failed(val message: String) : LinuxUpgradePhase
}

/** F4 « Réinitialiser Linux » on the Ordinateur page: idle, wiping (done of total entries, 0 total while counting), or why it stopped. */
sealed interface LinuxResetPhase {
    data object Idle : LinuxResetPhase
    data class Running(val done: Int, val total: Int) : LinuxResetPhase
    data class Failed(val message: String) : LinuxResetPhase
}

internal class LinuxBaseController(vm: MainViewModel) : VmPart(vm) {
    private val _upgrade = MutableStateFlow(LinuxUpgradeState())
    val state: StateFlow<LinuxUpgradeState> = _upgrade.asStateFlow()
    private val _reset = MutableStateFlow<LinuxResetPhase>(LinuxResetPhase.Idle)
    val resetState: StateFlow<LinuxResetPhase> = _reset.asStateFlow()

    /**
     * F4: wipes the Ubuntu root (after the person confirmed on the Ordinateur page), then starts the normal install with
     * its own progress. Projects are kept (LinuxReset). Refused while anything runs in Linux.
     */
    fun reset() {
        if (_reset.value is LinuxResetPhase.Running) return
        if (!canReset()) return
        val current = _state.value
        if (current.openCodeServer.status != com.jarves.mh.runtime.OpenCodeServerStatus.STOPPED) vm.stopOpenCodeServer()
        _reset.value = LinuxResetPhase.Running(0, 0)
        viewModelScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching { com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli() }
                // Critic F4 S1: nothing (a routine, a warm pool) may start PRoot while the old root is being deleted.
                com.jarves.mh.runtime.GuestQuiet.refusingSpawns("Linux is being reset") {
                    runCatching {
                        vm.installer.linuxReset { com.jarves.mh.runtime.GuestQuiet.stopDescendants() }
                            .reset { done, total -> _reset.value = LinuxResetPhase.Running(done, total) }
                    }.getOrElse { e -> com.jarves.mh.runtime.LinuxReset.Outcome.Refused(e.message ?: e.javaClass.simpleName) }
                }
            }
            when (outcome) {
                is com.jarves.mh.runtime.LinuxReset.Outcome.Done -> {
                    _reset.value = LinuxResetPhase.Idle
                    _state.update { it.copy(startupStage = StartupStage.SETUP_REQUIRED, startupProgress = 0f, installedAgentVersions = emptyMap()) }
                    vm.startRuntimeSetup()
                }
                is com.jarves.mh.runtime.LinuxReset.Outcome.Refused ->
                    // Critic F4 S5: the reason in the person's words (the raw one is English, for logs).
                    _reset.value = LinuxResetPhase.Failed(str(R.string.f4_lx_reset_refused, str(resetWhy(outcome.why))))
                is com.jarves.mh.runtime.LinuxReset.Outcome.Partial -> {
                    // The old root is set aside (not installed any more): the setup screen offers the install; the leftover
                    // is deleted by the next reset.
                    // Critic F4 R2 N-7: the share erased, as the running line shows it (not raw entry counts).
                    _reset.value = LinuxResetPhase.Failed(str(R.string.f4_lx_reset_partial, if (outcome.total > 0) (outcome.deleted * 100L / outcome.total).toInt().coerceIn(0, 99) else 0))
                    _state.update { it.copy(startupStage = StartupStage.SETUP_REQUIRED, startupProgress = 0f, installedAgentVersions = emptyMap()) }
                }
            }
        }
    }

    /** Critic F4 S5: whether a reset may start now; false shows why (checked before the confirmation, and again on it). */
    fun canReset(): Boolean {
        val current = _state.value
        // Critic F4 S1: agentBusy is the open chat only; a background mission or another chat's run counts too.
        val liveRuns = runCatching { vm.runHost.host.liveRuns().isNotEmpty() }.getOrDefault(true)   // unreadable counts as busy (R2 N-9)
        // Critic F4 R3 N-6: a Godot start's quiet window holds paused processes; a reset would kill them under it.
        if (isRunning || liveRuns || com.jarves.mh.runtime.GuestQuiet.isHeld() || current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning ||
            current.agentInstalling != null || current.agentUpdating != null || current.startupStage == StartupStage.INSTALLING
        ) {
            _state.update { it.copy(toastMessage = str(R.string.f4_lx_reset_busy)) }
            return false
        }
        return true
    }

    fun dismissResetError() {
        if (_reset.value is LinuxResetPhase.Failed) _reset.value = LinuxResetPhase.Idle
    }

    init {
        viewModelScope.launch {
            _state.map { it.startupStage == StartupStage.READY }.distinctUntilChanged().collect { ready ->
                if (ready) refresh()
            }
        }
    }

    suspend fun refresh() {
        val status = runCatching { withContext(Dispatchers.IO) { vm.installer.linuxBaseStatus() } }.getOrNull() ?: return
        _upgrade.update {
            it.copy(
                baseLabel = status.installed?.let { base -> str(R.string.l04_linux_env_label, base.displayName) }.orEmpty(),
                upgradeAvailable = status.upgradeAvailable && it.phase !is LinuxUpgradePhase.Running,
                downloadLabel = Formatter.formatShortFileSize(getApplication(), status.downloadBytes),
            )
        }
    }

    fun upgrade() {
        if (_upgrade.value.phase is LinuxUpgradePhase.Running) return
        val current = _state.value
        if (current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning ||
            current.agentInstalling != null || current.agentUpdating != null
        ) {
            _state.update { it.copy(toastMessage = str(R.string.l04_linux_upgrade_busy)) }
            return
        }
        // OpenCode's web server runs inside the root that is about to be swapped out.
        if (current.openCodeServer.status != com.jarves.mh.runtime.OpenCodeServerStatus.STOPPED) vm.stopOpenCodeServer()
        _upgrade.update {
            it.copy(
                upgradeAvailable = false,
                phase = LinuxUpgradePhase.Running(str(R.string.rt_install_preparing_runtime), 0f, true, null, null),
            )
        }
        com.jarves.mh.runtime.LinuxUpgradeNotice.update(str(R.string.rt_install_preparing_runtime), null)
        com.jarves.mh.runtime.RuntimeSetupService.upgradeStarted(getApplication())
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    vm.installer.upgradeLinuxBase { progress ->
                        com.jarves.mh.runtime.LinuxUpgradeNotice.update(
                            progress.message, progress.fraction.coerceIn(0f, 1f).takeUnless { progress.indeterminate },
                        )
                        _upgrade.update {
                            it.copy(
                                phase = LinuxUpgradePhase.Running(
                                    message = progress.message,
                                    progress = progress.fraction.coerceIn(0f, 1f),
                                    indeterminate = progress.indeterminate,
                                    downloadedBytes = progress.downloadedBytes,
                                    totalBytes = progress.totalBytes,
                                ),
                            )
                        }
                    }
                }
            }
            val phase = result.fold(
                onSuccess = { outcome ->
                    if (outcome.failedStacks.isEmpty()) {
                        LinuxUpgradePhase.Done(str(R.string.l04_linux_upgrade_done, outcome.to.displayName))
                    } else {
                        LinuxUpgradePhase.Done(
                            str(
                                R.string.l04_linux_upgrade_stacks_failed,
                                outcome.to.displayName,
                                outcome.failedStacks.joinToString(", ") { it.localizedLabel(getApplication()) },
                            ),
                        )
                    }
                },
                onFailure = { error ->
                    when (error) {
                        is LinuxUpgradeNoSpace -> LinuxUpgradePhase.Failed(
                            str(
                                R.string.l04_linux_upgrade_no_space,
                                Formatter.formatShortFileSize(getApplication(), error.neededBytes),
                                Formatter.formatShortFileSize(getApplication(), error.freeBytes),
                            ),
                        )
                        is LinuxUpgradeRolledBack -> LinuxUpgradePhase.RolledBack(
                            str(R.string.l04_linux_upgrade_rolled_back, error.reason.take(MAX_DETAIL)),
                        )
                        is kotlinx.coroutines.CancellationException -> throw error
                        else -> LinuxUpgradePhase.Failed(
                            str(R.string.l04_linux_upgrade_failed, (error.message ?: error.javaClass.simpleName).take(MAX_DETAIL)),
                        )
                    }
                },
            )
            _upgrade.update { it.copy(phase = phase) }
            _state.update {
                it.copy(
                    installedDevStacks = vm.installer.installedStacks(),
                    installedAgentVersions = vm.installer.installedAgentVersions(),
                )
            }
            refresh()
        }.invokeOnCompletion { com.jarves.mh.runtime.RuntimeSetupService.upgradeEnded(getApplication()) }
    }

    val isRunning: Boolean get() = _upgrade.value.phase is LinuxUpgradePhase.Running

    /** True (and a toast) while the Linux root is being swapped: nothing may run in it then. */
    fun blockWhileRunning(): Boolean {
        if (!isRunning) return false
        _state.update { it.copy(toastMessage = str(R.string.l04_linux_upgrade_wait)) }
        return true
    }

    fun dismissResult() {
        if (_upgrade.value.phase is LinuxUpgradePhase.Running) return
        _upgrade.update { it.copy(phase = LinuxUpgradePhase.Idle) }
    }

    private companion object {
        const val MAX_DETAIL = 200
    }
}

@androidx.annotation.StringRes
internal fun resetWhy(why: com.jarves.mh.runtime.LinuxReset.Why): Int = when (why) {
    com.jarves.mh.runtime.LinuxReset.Why.LINK -> R.string.f4_lx_why_link
    com.jarves.mh.runtime.LinuxReset.Why.OUTSIDE -> R.string.f4_lx_why_outside
    com.jarves.mh.runtime.LinuxReset.Why.UNREADABLE -> R.string.f4_lx_why_unreadable
    com.jarves.mh.runtime.LinuxReset.Why.STILL_RUNNING -> R.string.f4_lx_why_running
    com.jarves.mh.runtime.LinuxReset.Why.OVERLAP -> R.string.f4_lx_why_overlap
    com.jarves.mh.runtime.LinuxReset.Why.MOVE_FAILED -> R.string.f4_lx_why_move
}
