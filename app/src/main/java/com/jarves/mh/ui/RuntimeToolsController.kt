package com.jarves.mh.ui

import android.app.Application
import android.app.ActivityManager
import android.Manifest
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.SystemClock
import android.os.Build
import android.os.StatFs
import android.os.Debug
import android.system.Os
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.data.ApiKeyVault
import com.jarves.mh.data.ApiKeyInfo
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectKind
import com.jarves.mh.model.ProjectType
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.model.projectSlug
import com.jarves.mh.model.generateQuickChatIdentity
import com.jarves.mh.model.providerProtocolForAgent
import com.jarves.mh.network.ConnectionValidation
import com.jarves.mh.network.ModelDiscoveryResult
import com.jarves.mh.network.ProviderApiClient
import com.jarves.mh.network.GitHubRepository
import com.jarves.mh.runtime.ClaudeRuntimeBridge
import com.jarves.mh.runtime.DshRuntimeBridge
import com.jarves.mh.runtime.AgentRegistry
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.runtime.AntigravityAuthController
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.runtime.AntigravityRuntimeBridge
import com.jarves.mh.runtime.NativeSpawnProcess
import com.jarves.mh.runtime.RuntimeInstallProgress
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.RuntimeSetupController
import com.jarves.mh.runtime.RuntimeSetupService
import com.jarves.mh.runtime.RuntimeSetupSnapshot
import com.jarves.mh.harness.VerifyPlanner
import com.jarves.mh.model.VerifyResult
import com.jarves.mh.runtime.RuntimeSetupStatus
import com.jarves.mh.runtime.readHeadBytes
import com.jarves.mh.runtime.readTailText
import com.jarves.mh.runtime.supportsArm64Runtime
import com.jarves.mh.runtime.AndroidAppInstaller
import com.jarves.mh.runtime.AndroidBuildPhase
import com.jarves.mh.runtime.AndroidBuildRecord
import com.jarves.mh.runtime.AndroidAction
import com.jarves.mh.runtime.AndroidApkInfo
import com.jarves.mh.runtime.AndroidBuildIssue
import com.jarves.mh.runtime.AndroidBuildStage
import com.jarves.mh.runtime.AndroidHealthCheck
import com.jarves.mh.runtime.AndroidHealthFix
import com.jarves.mh.runtime.AndroidHealthStatus
import com.jarves.mh.runtime.AndroidLogLevel
import com.jarves.mh.runtime.AndroidLogLine
import com.jarves.mh.runtime.AndroidLogcatState
import com.jarves.mh.runtime.AndroidProjectTemplateGenerator
import com.jarves.mh.runtime.RuntimeExecutionService
import com.jarves.mh.runtime.RuntimeTaskController
import com.jarves.mh.runtime.androidGradleCommand
import com.jarves.mh.runtime.diagnoseAndroidBuildFailure
import com.jarves.mh.runtime.findAndroidProjectRoot
import com.jarves.mh.runtime.findDebugApk
import com.jarves.mh.runtime.findReusableDebugApk
import com.jarves.mh.runtime.inferAndroidBuildStage
import com.jarves.mh.runtime.isDebugApkStale
import com.jarves.mh.runtime.parseAndroidBuildIssues
import com.jarves.mh.update.AppUpdateInfo
import com.jarves.mh.update.AppUpdater
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.net.UnknownHostException
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.UUID
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Agent CLIs, OpenCode and dev stacks: install, update and removal.
 *
 * A feature slice of [MainViewModel] (0.4 M14 split): the view model keeps the public entry points
 * as one-line delegates and owns the shared state; this class owns the behaviour.
 */
private const val ENGINE_UPDATE_PREFS = "outlaw_engine_updates"
private const val LAST_CHECK_KEY = "last_check_ms"

internal class RuntimeToolsController(vm: MainViewModel) : VmPart(vm) {
    /** Installs the other agent on demand (Settings) with live progress, then switches to it. */
    fun installAgent(kind: AgentKind) {
        if (_state.value.agentInstalling != null) return
        if (_state.value.agentBusy) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_agent_before_switching)) }
            return
        }
        if (vm.installer.isAgentInstalled(kind)) {
            vm.selectAgent(kind)
            return
        }
        _state.update {
            it.copy(
                agentInstalling = kind,
                agentMessage = str(R.string.vm_preparing_named, kind.localizedTitle(getApplication())),
                agentProgress = 0f,
                agentDownloadedBytes = null,
                agentTotalBytes = null,
                agentBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            var sampleBytes = 0L
            var sampleAt = SystemClock.elapsedRealtime()
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    vm.agentRegistry.require(kind).install(vm.installer) { progress ->
                        val now = SystemClock.elapsedRealtime()
                        val bytes = progress.downloadedBytes
                        val elapsed = now - sampleAt
                        val speed = if (bytes != null && elapsed >= 500L) {
                            ((bytes - sampleBytes).coerceAtLeast(0L) * 1_000L / elapsed.coerceAtLeast(1L)).also {
                                sampleBytes = bytes
                                sampleAt = now
                            }
                        } else _state.value.agentBytesPerSecond
                        _state.update { current ->
                            current.copy(
                                agentMessage = progress.message,
                                agentProgress = progress.fraction.coerceIn(0f, 1f),
                                agentDownloadedBytes = bytes ?: current.agentDownloadedBytes,
                                agentTotalBytes = progress.totalBytes ?: current.agentTotalBytes,
                                agentBytesPerSecond = speed,
                            )
                        }
                    }
                }
            }
            result.onSuccess {
                if (kind == AgentKind.DEEPSEEK_HARNESS) vm.preferences.dshVersion = vm.installer.dshVersion
                vm.selectAgent(kind)
            }
            _state.update { current ->
                current.copy(
                    installedAgentVersions = vm.installer.installedAgentVersions(),
                    agentInstalling = null,
                    agentProgress = 0f,
                    agentDownloadedBytes = null,
                    agentTotalBytes = null,
                    agentBytesPerSecond = null,
                    agentMessage = result.fold(
                        onSuccess = { str(R.string.vm_agent_ready, kind.localizedTitle(getApplication())) },
                        onFailure = { _ -> result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_install_failed_named, kind.localizedTitle(getApplication())) },
                    ),
                )
            }
        }
    }

    fun checkAgentUpdates() {
        if (_state.value.agentUpdatesChecking || _state.value.agentUpdating != null || _state.value.agentBusy) return
        _state.update { it.copy(agentUpdatesChecking = true, agentUpdateMessage = str(R.string.vm_checking_agent_releases)) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { vm.installer.checkAgentUpdates() } }
            _state.update {
                it.copy(
                    agentUpdates = result.getOrDefault(emptyMap()),
                    agentUpdatesChecking = false,
                    agentUpdatesCheckedAt = if (result.isSuccess) System.currentTimeMillis() else it.agentUpdatesCheckedAt,
                    agentUpdateMessage = result.fold(
                        onSuccess = { updates -> if (updates.isEmpty()) str(R.string.vm_agents_up_to_date) else plural(R.plurals.vm_agent_updates_available, updates.size, updates.size) },
                        // 0.2.2 (no raw errors): the person reads one plain sentence, never the exception's words.
                        onFailure = { str(R.string.vm_agent_update_check_failed) },
                    ),
                )
            }
        }
    }

    fun updateAgent(kind: AgentKind) {
        val update = _state.value.agentUpdates[kind] ?: return
        if (_state.value.agentUpdating != null || _state.value.agentInstalling != null || _state.value.agentBusy) return
        _state.update {
            it.copy(
                agentUpdating = kind,
                agentUpdateMessage = str(R.string.vm_preparing_version, kind.localizedTitle(getApplication())),
                agentUpdateProgress = 0f,
                agentUpdateIndeterminate = false,
                agentUpdateDownloadedBytes = null,
                agentUpdateTotalBytes = null,
                agentUpdateBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            var sampleBytes = 0L
            var sampleAt = SystemClock.elapsedRealtime()
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    vm.installer.updateAgent(kind, update.latestVersion) { progress ->
                        val now = SystemClock.elapsedRealtime()
                        val bytes = progress.downloadedBytes
                        val elapsed = now - sampleAt
                        val speed = if (bytes != null && elapsed >= 500L) {
                            ((bytes - sampleBytes).coerceAtLeast(0L) * 1_000L / elapsed.coerceAtLeast(1L)).also {
                                sampleBytes = bytes
                                sampleAt = now
                            }
                        } else _state.value.agentUpdateBytesPerSecond
                        _state.update {
                            it.copy(
                                agentUpdateMessage = progress.message,
                                agentUpdateProgress = progress.fraction.coerceIn(0f, 1f),
                                agentUpdateIndeterminate = progress.indeterminate,
                                agentUpdateDownloadedBytes = bytes ?: it.agentUpdateDownloadedBytes,
                                agentUpdateTotalBytes = progress.totalBytes ?: it.agentUpdateTotalBytes,
                                agentUpdateBytesPerSecond = speed,
                            )
                        }
                    }
                }
            }
            _state.update { current ->
                current.copy(
                    installedAgentVersions = vm.installer.installedAgentVersions(),
                    agentUpdates = if (result.isSuccess) current.agentUpdates - kind else current.agentUpdates,
                    agentRollbacks = rollbackKinds(),
                    agentUpdating = null,
                    agentUpdateMessage = result.fold(
                        onSuccess = { str(R.string.vm_agent_updated_to, kind.localizedTitle(getApplication())) },
                        onFailure = { error -> error.message?.take(220) ?: str(R.string.vm_update_failed_named, kind.localizedTitle(getApplication())) },
                    ),
                    agentUpdateProgress = if (result.isSuccess) 1f else 0f,
                    agentUpdateIndeterminate = false,
                    agentUpdateDownloadedBytes = null,
                    agentUpdateTotalBytes = null,
                    agentUpdateBytesPerSecond = null,
                )
            }
        }
    }

    /** 0.2.1: the engines that can go back to the version before their last update (« Revenir à la version précédente »). */
    internal fun refreshAgentRollbacks() {
        val kinds = rollbackKinds()
        _state.update { it.copy(agentRollbacks = kinds) }
    }

    private fun rollbackKinds(): Set<AgentKind> =
        listOf(AgentKind.ANTIGRAVITY, AgentKind.CODEX).filter { runCatching { vm.installer.rollbackAvailable(it) }.getOrDefault(false) }.toSet()

    /**
     * 0.2.1 « Tout mettre à jour »: every offered update, one after the other (each verified before it replaces anything;
     * a failure stops the chain and leaves the rest offered).
     */
    fun updateAllAgents() {
        if (_state.value.agentUpdating != null || _state.value.agentInstalling != null) return
        viewModelScope.launch {
            for (kind in _state.value.agentUpdates.keys.sortedBy { it.ordinal }) {
                if (!_state.value.agentUpdates.containsKey(kind)) continue
                updateAgent(kind)
                // updateAgent runs on its own job: wait for it to finish before the next one.
                while (_state.value.agentUpdating != null) kotlinx.coroutines.delay(250)
                if (_state.value.agentUpdates.containsKey(kind)) break
            }
        }
    }

    /** 0.2.1 « Revenir à la version précédente » (Antigravity, Codex): the build before the last update, verified again. */
    fun rollbackAgent(kind: AgentKind) {
        val current = _state.value
        if (current.agentUpdating != null || current.agentInstalling != null || kind !in current.agentRollbacks) return
        if (kind == current.agentKind && current.agentBusy) return
        _state.update { it.copy(agentUpdating = kind, agentUpdateMessage = null, agentUpdateProgress = 0f, agentUpdateIndeterminate = true) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    vm.installer.rollbackAgent(kind) { progress ->
                        _state.update { it.copy(agentUpdateMessage = progress.message, agentUpdateProgress = progress.fraction.coerceIn(0f, 1f)) }
                    }
                }
            }
            if (result.isFailure) com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "engines", "rollback $kind failed: ${result.exceptionOrNull()?.message}")
            _state.update { s ->
                s.copy(
                    installedAgentVersions = vm.installer.installedAgentVersions(),
                    agentUpdating = null,
                    agentUpdateIndeterminate = false,
                    agentUpdateProgress = if (result.isSuccess) 1f else 0f,
                    agentUpdateMessage = if (result.isSuccess) str(R.string.v021_rolled_back, kind.localizedTitle(getApplication()))
                    else str(R.string.v021_rollback_failed, kind.localizedTitle(getApplication())),
                )
            }
            refreshAgentRollbacks()
            if (result.isSuccess) checkAgentUpdates()
        }
    }

    /** 0.2.1: the quiet once-a-day check on app open (nothing is installed: the rows only say « Mise à jour disponible »). */
    fun dailyAgentUpdateCheck(now: Long = System.currentTimeMillis()) {
        val prefs = getApplication<android.app.Application>().getSharedPreferences(ENGINE_UPDATE_PREFS, android.content.Context.MODE_PRIVATE)
        refreshAgentRollbacks()
        if (!com.jarves.mh.runtime.EngineUpdateSources.dailyCheckDue(prefs.getLong(LAST_CHECK_KEY, 0L), now)) return
        prefs.edit().putLong(LAST_CHECK_KEY, now).apply()
        checkAgentUpdates()
    }

    // ---------------------------------------------------------------------------------------
    // OpenCode Web (fork)
    // ---------------------------------------------------------------------------------------

    internal fun refreshOpenCodeInstallState() {
        _state.update {
            it.copy(
                openCodeInstalled = vm.installer.isOpenCodeInstalled(),
                openCodeVersion = vm.installer.openCodeVersion,
            )
        }
    }

    fun installOpenCode() {
        val current = _state.value
        if (current.openCodeInstalling || !vm.installer.isInstalled()) return
        val update = current.openCodeUpdateVersion
        _state.update {
            it.copy(openCodeInstalling = true, openCodeInstallProgress = 0f, openCodeInstallMessage = null, openCodeInstallBytes = null)
        }
        viewModelScope.launch {
            val wasRunning = current.openCodeServer.status == com.jarves.mh.runtime.OpenCodeServerStatus.RUNNING
            if (wasRunning) withContext(Dispatchers.IO) { com.jarves.mh.runtime.OpenCodeWebServer.stop(getApplication()) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    vm.installer.installOpenCode { progress ->
                        _state.update {
                            it.copy(
                                openCodeInstallProgress = progress.fraction.coerceIn(0f, 1f),
                                openCodeInstallMessage = progress.message,
                                openCodeInstallBytes = progress.downloadedBytes?.let { bytes ->
                                    progress.totalBytes?.let { total -> bytes to total }
                                } ?: it.openCodeInstallBytes,
                            )
                        }
                    }
                }
            }
            refreshOpenCodeInstallState()
            _state.update {
                it.copy(
                    openCodeInstalling = false,
                    openCodeUpdateVersion = if (result.isSuccess) null else it.openCodeUpdateVersion,
                    openCodeInstallMessage = result.exceptionOrNull()?.let { error ->
                        error.message?.take(220) ?: str(R.string.hci_opencode_install_failed)
                    },
                    toastMessage = if (result.isSuccess && update != null) str(R.string.vm_agent_updated_to, "OpenCode") else it.toastMessage,
                )
            }
            if (result.isSuccess && wasRunning) startOpenCodeServer()
        }
    }

    fun uninstallOpenCode() {
        if (_state.value.openCodeInstalling) return
        viewModelScope.launch(Dispatchers.IO) {
            com.jarves.mh.runtime.OpenCodeWebServer.stop(getApplication())
            vm.installer.uninstallOpenCode()
            refreshOpenCodeInstallState()
        }
    }

    /** Starts (or reuses) `opencode web` for the active project. */
    fun startOpenCodeServer() {
        val project = _state.value.activeProject ?: return
        if (!vm.installer.isInstalled() || !vm.installer.isOpenCodeInstalled()) return
        if (_state.value.openCodeServer.status == com.jarves.mh.runtime.OpenCodeServerStatus.STARTING) return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                com.jarves.mh.runtime.OpenCodeWebServer.start(
                    context = getApplication(),
                    installer = vm.installer,
                    workspace = vm.projectWorkspaceRoot(project),
                    guestWorkspacePath = vm.projectGuestRoot(project),
                    projectId = project.id,
                )
            }.onFailure { error ->
                _state.update { it.copy(toastMessage = error.message ?: str(R.string.hci_opencode_start_failed)) }
            }
        }
    }

    /**
     * UXV1 (D-UXV1-2): starts DeepSeek Harness's own web interface for [projectId] (Libre projects only, see DshWebServer.refusal);
     * the provider set for DeepSeek in Outlaw is handed over when it has a saved key.
     */
    fun startDshWeb(projectId: String?) {
        if (com.jarves.mh.runtime.DshWebServer.state.value.status == com.jarves.mh.runtime.DshWebStatus.STARTING) return
        val project = projectId?.let { id -> _state.value.projects.firstOrNull { it.id == id } }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val provider = runCatching { vm.preferences.loadProvider(vm.vault, AgentKind.DEEPSEEK_HARNESS) }.getOrNull()
                com.jarves.mh.runtime.DshWebServer.start(
                    context = getApplication(),
                    installer = vm.installer,
                    workspace = project?.let { vm.projectWorkspaceRoot(it) },
                    guestWorkspacePath = project?.let { vm.projectGuestRoot(it) },
                    projectId = project?.id,
                    // F5: the project's approval level (Libre opens it), not the old engine mode nothing saves any more.
                    level = project?.let { vm.approvalLevelFor(it.id) },
                    provider = provider,
                    secret = provider?.let { vm.vault.get(it.kind.name) },
                )
            }.onFailure { error ->
                // Class only (SEC-P5e): never the message.
                Log.w("DshWeb", "start threw ${error.javaClass.simpleName}")
            }
        }
    }

    fun stopDshWeb() {
        viewModelScope.launch(Dispatchers.IO) { com.jarves.mh.runtime.DshWebServer.stop() }
    }

    fun stopOpenCodeServer() {
        viewModelScope.launch(Dispatchers.IO) { com.jarves.mh.runtime.OpenCodeWebServer.stop(getApplication()) }
    }

    fun checkOpenCodeUpdate() {
        if (!vm.installer.isOpenCodeInstalled()) return
        viewModelScope.launch {
            val update = withContext(Dispatchers.IO) { vm.installer.openCodeUpdateOrNull() }
            _state.update { it.copy(openCodeUpdateVersion = update?.version) }
        }
    }

    /** Called from the first-launch tool picker; persists the choice for setup and Settings. */
    fun toggleDevStack(stack: DevStack) {
        if (stack == DevStack.WEB) return
        val updated = _state.value.selectedDevStacks.toMutableSet().apply {
            if (!add(stack)) remove(stack)
        }
        vm.preferences.selectedDevStacks = updated.map { it.name }.toSet()
        _state.update { it.copy(selectedDevStacks = updated) }
    }

    /** Installs one development stack on demand (Settings) with live progress. */
    fun installDevStack(stack: DevStack, refreshAndroidHealthAfter: Boolean = false) {
        if (_state.value.devStackInstalling != null) return
        _state.update {
            it.copy(
                devStackInstalling = stack,
                devStackRemoving = false,
                devStackMessage = str(R.string.vm_preparing_named, stack.localizedLabel(getApplication())),
                devStackProgress = 0f,
                devStackBytes = null,
                devStackBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            var sampleBytes = 0L
            var sampleTime = android.os.SystemClock.elapsedRealtime()
            var latestSpeed: Long? = null
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    vm.installer.ensureStackInstalled(stack) { progress ->
                        val transfer = progress.totalBytes?.let { total ->
                            (progress.downloadedBytes ?: 0L) to total
                        }
                        if (transfer != null) {
                            val now = android.os.SystemClock.elapsedRealtime()
                            val elapsed = now - sampleTime
                            val delta = transfer.first - sampleBytes
                            if (delta < 0L) {
                                sampleBytes = transfer.first
                                sampleTime = now
                                latestSpeed = null
                            } else if (elapsed >= 500L) {
                                latestSpeed = (delta * 1_000L / elapsed).coerceAtLeast(0L)
                                sampleBytes = transfer.first
                                sampleTime = now
                            }
                        } else {
                            sampleBytes = 0L
                            sampleTime = android.os.SystemClock.elapsedRealtime()
                            latestSpeed = null
                        }
                        _state.update { current ->
                            current.copy(
                                devStackMessage = progress.message,
                                devStackProgress = progress.fraction.coerceIn(0f, 1f),
                                devStackBytes = transfer,
                                devStackBytesPerSecond = latestSpeed,
                            )
                        }
                    }
                }
            }
            _state.update { current ->
                current.copy(
                    devStackInstalling = null,
                    devStackRemoving = false,
                    installedDevStacks = if (result.isSuccess) current.installedDevStacks + stack else current.installedDevStacks,
                    devStackProgress = 0f,
                    devStackBytes = null,
                    devStackBytesPerSecond = null,
                    devStackMessage = result.fold(
                        onSuccess = { str(R.string.vm_stack_tools_ready, stack.localizedLabel(getApplication())) },
                        onFailure = { _ -> result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_install_failed_named, stack.localizedLabel(getApplication())) },
                    ),
                    androidHealthRunning = if (refreshAndroidHealthAfter) false else current.androidHealthRunning,
                )
            }
            if (refreshAndroidHealthAfter) vm.androidBuild.refreshAndroidHealth()
        }
    }

    /** Removes an optional toolchain after the Settings confirmation dialog. */
    fun removeDevStack(stack: DevStack) {
        if (_state.value.devStackInstalling != null || stack == DevStack.WEB) return
        if (_state.value.agentBusy || _state.value.projectTerminalRunning) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_before_removing_tools)) }
            return
        }
        _state.update {
            it.copy(
                devStackInstalling = stack,
                devStackRemoving = true,
                devStackMessage = str(R.string.vm_removing_named, stack.localizedLabel(getApplication())),
                devStackProgress = 0.1f,
                devStackBytes = null,
                devStackBytesPerSecond = null,
            )
        }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    vm.installer.removeStack(stack) { progress ->
                        _state.update { current ->
                            current.copy(
                                devStackMessage = progress.message,
                                devStackProgress = progress.fraction.coerceIn(0f, 1f),
                            )
                        }
                    }
                }
            }
            if (result.isSuccess) {
                val selected = _state.value.selectedDevStacks - stack
                vm.preferences.selectedDevStacks = selected.map { it.name }.toSet()
            }
            _state.update { current ->
                current.copy(
                    selectedDevStacks = if (result.isSuccess) current.selectedDevStacks - stack else current.selectedDevStacks,
                    installedDevStacks = if (result.isSuccess) current.installedDevStacks - stack else current.installedDevStacks,
                    devStackInstalling = null,
                    devStackRemoving = false,
                    devStackProgress = 0f,
                    devStackMessage = result.fold(
                        onSuccess = { str(R.string.vm_removed_named, stack.localizedLabel(getApplication())) },
                        onFailure = { result.exceptionOrNull()?.message?.take(200) ?: str(R.string.vm_remove_failed_named, stack.localizedLabel(getApplication())) },
                    ),
                    toastMessage = result.fold(
                        onSuccess = { str(R.string.vm_removed_named, stack.localizedLabel(getApplication())) },
                        onFailure = { str(R.string.vm_remove_failed_named, stack.localizedLabel(getApplication())) },
                    ),
                )
            }
        }
    }
}
