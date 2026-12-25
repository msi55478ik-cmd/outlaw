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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.drop
import org.json.JSONArray
import org.json.JSONObject

enum class StartupStage { CHECKING, SETUP_REQUIRED, INSTALLING, MODEL_SETUP, INITIALIZING, READY, ERROR }

enum class ApiPingStatus { IDLE, PINGING, OK, FAILED }
enum class AppUpdateStatus { AVAILABLE, PERMISSION_REQUIRED, DOWNLOADING, INSTALLING, ERROR }
enum class GitHubAuthStatus { DISCONNECTED, STARTING, AWAITING_USER, CONNECTED, ERROR }

data class ExportSelection(
    val defaultIncluded: Boolean = true,
    val overrides: Map<String, Boolean> = emptyMap(),
) {
    fun includes(path: String): Boolean {
        val normalized = path.trim('/')
        return overrides.entries
            .asSequence()
            .filter { (rule, _) -> normalized == rule || normalized.startsWith("$rule/") }
            .maxByOrNull { it.key.length }
            ?.value ?: defaultIncluded
    }

    fun canContainIncluded(path: String): Boolean {
        val normalized = path.trim('/')
        return includes(normalized) || overrides.any { (rule, included) ->
            included && rule.startsWith("$normalized/")
        }
    }

    fun toggled(path: String, directory: Boolean): ExportSelection {
        val normalized = path.trim('/')
        val nextValue = !includes(normalized)
        val next = overrides.toMutableMap()
        if (directory) next.keys.filter { it.startsWith("$normalized/") }.forEach(next::remove)
        next[normalized] = nextValue
        return copy(overrides = next)
    }
}

data class DeveloperDiagnostics(
    val loading: Boolean = false,
    val appPssBytes: Long = 0L,
    val javaHeapBytes: Long = 0L,
    val javaHeapMaxBytes: Long = 0L,
    val activeProcesses: List<String> = emptyList(),
    val messageCount: Int = 0,
    val liveActivityCount: Int = 0,
    val terminalBufferBytes: Long = 0L,
    val buildLogBytes: Long = 0L,
    val logcatLines: Int = 0,
    val fileEntries: Int = 0,
    val runtimeCacheBytes: Long = 0L,
    val recentExit: String? = null,
    val refreshedAtMillis: Long? = null,
)

/** Counts UTF-8 storage without allocating a second byte array for large logs. */
internal fun utf8SizeInBytes(value: String): Long {
    var bytes = 0L
    var index = 0
    while (index < value.length) {
        val char = value[index]
        when {
            char.code < 0x80 -> bytes += 1
            char.code < 0x800 -> bytes += 2
            char.isHighSurrogate() && index + 1 < value.length && value[index + 1].isLowSurrogate() -> {
                bytes += 4
                index += 1
            }
            else -> bytes += 3
        }
        index += 1
    }
    return bytes
}

enum class FileReadOnlyReason { TOO_LARGE, BINARY, INVALID_UTF8, UNSAFE, READ_ERROR }

data class OpenedFileState(
    val path: String,
    val content: String? = null,
    val draft: String = "",
    val loading: Boolean = true,
    val editing: Boolean = false,
    val saving: Boolean = false,
    val dirty: Boolean = false,
    val conflict: Boolean = false,
    val readOnlyReason: FileReadOnlyReason? = null,
    val originalFingerprint: String? = null,
    val lineEnding: String = "\n",
    val hadTrailingNewline: Boolean = false,
    val targetLine: Int? = null,
    val targetColumn: Int? = null,
)

data class TerminalOutputLine(
    val id: String = java.util.UUID.randomUUID().toString(),
    val command: String,
    val output: String,
    val exitCode: Int = 0,
)

// Code critic r3 S2 / r4 N5: also ESC ( ) * + (charset), ESC # (line attributes) and ESC % (character set), each with
// optional intermediates, so a complete one is removed and no longer holds back the output after it.
internal val ANSI_TERMINAL_SEQUENCE = Regex("\\u001B(?:\\][^\\u0007]*(?:\\u0007|\\u001B\\\\)|\\[[0-?]*[ -/]*[@-~]|[()*+][ -/]*[0-~]|#[ -/]*[0-~]|%[ -/]*[@-~])")

internal fun sanitizeTerminalOutput(text: String): String = text
    .replace(ANSI_TERMINAL_SEQUENCE, "")
    .filter { it == '\n' || it == '\r' || it == '\t' || it.code >= 0x20 }

private val ANTIGRAVITY_MODEL_EFFORT = Regex("^(.*)-(minimal|low|medium|high|xhigh|max)$")

private fun antigravityEffortFromModel(model: String): String? = com.jarves.mh.runtime.AgyEffort.suffixOf(model)

/** The effort state always holds what a run really uses (M1): see [com.jarves.mh.runtime.AgyEffort]. */
private fun antigravityEffectiveEffort(model: String, chosen: String): String =
    com.jarves.mh.runtime.AgyEffort.effective(model, chosen).orEmpty()

private fun antigravityModelWithEffort(model: String, effort: String): String? {
    val match = ANTIGRAVITY_MODEL_EFFORT.matchEntire(model) ?: return null
    return "${match.groupValues[1]}-$effort"
}

internal data class ProjectTerminalSnapshot(
    val lines: List<TerminalOutputLine> = emptyList(),
    val cwd: String = "/workspace",
)

internal data class ProjectTerminalResult(
    val output: String,
    val exitCode: Int,
    val cwd: String,
)

private data class RuntimeRetryRequest(
    val runtime: com.jarves.mh.runtime.RuntimeBridge,
    val project: Project,
    val prompt: String,
    val history: List<ChatMessage>,
    val provider: ProviderProfile,
)

/** A new chat's greeting; its displayed text is localized by the chat screen. */
internal fun welcomeChatMessage() = ChatMessage(fromUser = false, text = com.jarves.mh.model.LEGACY_WELCOME_TEXT, welcome = true)

data class QueuedFollowUp(
    val id: String = UUID.randomUUID().toString(),
    val projectId: String,
    val prompt: String,
    val attachments: List<ChatAttachment>,
    /** A one-turn mode override ("Run this plan", "Relancer en Auto") the queued turn keeps; null = the saved mode. */
    val modeOverride: com.jarves.mh.harness.AgyMode? = null,
    /** The chat it was typed in (null in 0.3.0-rc1 items: the project's chat on screen). */
    val chatId: String? = null,
    /** A Retry/Edit queued offline carries the fresh-conversation preamble it was built with. */
    val historyPreamble: String? = null,
    /** hf2: an agent's brief around [prompt], engine-only (the queued card and the bubble show [prompt]). */
    val wrap: com.jarves.mh.model.PromptWrap? = null,
    val engine: TurnEngine? = null,
)

/**
 * B4.4 group fix (GROUPS_SPEC §1.1): the engine (and model) a queued message runs on — a group member's or a delegate's
 * own — switched to just before that message starts. Null on a [QueuedFollowUp] = the app's engine, as before.
 */
data class TurnEngine(
    val kind: AgentKind,
    val model: String? = null,
    val modelEngine: AgentKind? = null,
    /** Code review MUST 2: a « Par défaut » member — the person's own engine, whatever a previous member switched to. */
    val person: Boolean = false,
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("kind", kind.stableId)
        .also { o -> model?.let { o.put("model", it) } }
        .also { o -> modelEngine?.let { o.put("modelEngine", it.stableId) } }
        .also { o -> if (person) o.put("person", true) }

    companion object {
        /** Null for no object, or an engine this build does not know (the app's engine then runs the message). */
        fun fromJson(o: org.json.JSONObject?): TurnEngine? {
            o ?: return null
            val kind = AgentKind.entries.firstOrNull { it.stableId == o.optString("kind") } ?: return null
            return TurnEngine(
                kind,
                o.optString("model").takeIf { it.isNotBlank() },
                AgentKind.entries.firstOrNull { it.stableId == o.optString("modelEngine") },
                o.optBoolean("person", false),
            )
        }

        /** The person's own engine (a « Par défaut » group member). */
        val PERSON = TurnEngine(AgentKind.CLAUDE_CODE, person = true)
    }
}

private data class TranscriptWrite(
    val projectId: String,
    val chatId: String,
    val messages: List<ChatMessage>,
)

internal data class ImportedZipProject(
    val project: Project,
    val sourceAttachment: ChatAttachment,
)

data class AppUiState(
    val startupStage: StartupStage = StartupStage.CHECKING,
    val startupProgress: Float = 0f,
    val startupMessage: String = "Checking this device…",
    val startupBytes: Pair<Long, Long>? = null,
    val startupLogs: List<String> = emptyList(),
    val startupIndeterminate: Boolean = false,
    val startupError: String? = null,
    val startupErrorIsOffline: Boolean = false,
    val showDetailedSetupProgress: Boolean = false,
    val onboardingComplete: Boolean = false,
    val backgroundSetupComplete: Boolean = false,
    val initialLanguageSelected: Boolean = false,
    /** S2: first run — engine chosen, first project created or skipped (FirstRunStore). */
    val firstRunEngineChosen: Boolean = false,
    val firstRunProjectDone: Boolean = false,
    val provider: ProviderProfile = ProviderProfile(ProviderKind.ANTHROPIC),
    /** P2 (RV-P M1): each provider's model list as last discovered from its API (persisted); the picker's only source. */
    val discoveredModels: Map<ProviderKind, List<com.jarves.mh.network.DiscoveredModel>> = emptyMap(),
    val providerModelsLoading: Boolean = false,
    val providerModelsError: String? = null,
    val activeApiKeyName: String? = null,
    val themeMode: com.jarves.mh.ui.theme.AppThemeMode = com.jarves.mh.ui.theme.AppThemeMode.SYSTEM,
    val languageCode: String = "system",
    val apiPingStatus: ApiPingStatus = ApiPingStatus.IDLE,
    val apiPingMessage: String? = null,
    /** FL5: Google refused the signed-in agy account (Agent screen card); cleared by a working test or a switch. */
    val antigravityAccountBlock: com.jarves.mh.harness.AgyAccountBlock? = null,
    /** FL5: the one-line real agy turn after a sign-in ("Vérification du compte…"), skippable. */
    val antigravityAccountChecking: Boolean = false,
    /** FL6: Gemini API-key mode for agy (see [AgyKeyUi]). */
    val agyKey: AgyKeyUi = AgyKeyUi(),
    val projects: List<Project> = emptyList(),
    val projectImporting: Boolean = false,
    val projectImportMessage: String? = null,
    val gitCloneRunning: Boolean = false,
    val gitCloneMessage: String? = null,
    val githubAuthStatus: GitHubAuthStatus = GitHubAuthStatus.DISCONNECTED,
    val githubLogin: String? = null,
    val githubUserCode: String? = null,
    val githubVerificationUri: String? = null,
    val githubMessage: String? = null,
    val githubRepositories: List<GitHubRepository> = emptyList(),
    val githubRepositoriesLoading: Boolean = false,
    val activeProject: Project? = null,
    val workspaceVisible: Boolean = false,
    val readOnlyProject: Project? = null,
    val readOnlyProjectChats: List<ProjectChat> = emptyList(),
    val readOnlyChatId: String? = null,
    val readOnlyMessages: List<ChatMessage> = emptyList(),
    val projectChats: List<ProjectChat> = emptyList(),
    val activeChatId: String? = null,
    val workspaceFiles: List<WorkspaceEntry> = emptyList(),
    val androidProjectDetected: Boolean = false,
    val filesLoading: Boolean = false,
    val diagnostics: DeveloperDiagnostics = DeveloperDiagnostics(),
    val openedFile: OpenedFileState? = null,
    val projectExportRunning: Boolean = false,
    val projectExportSucceededAtMillis: Long? = null,
    val previewReady: Boolean = false,
    val previewUrl: String? = null,
    /** 0.2: bumped each time the agent starts a server at a new address — the Aperçu opens by itself. */
    val previewOpenSeq: Int = 0,
    /** 0.2: bumped when the agent changes project files — the open Aperçu reloads. */
    val previewReloadSeq: Int = 0,
    val toastMessage: String? = null,
    val projectTerminalLines: List<TerminalOutputLine> = emptyList(),
    val projectTerminalLiveOutput: String = "",
    val projectTerminalRunning: Boolean = false,
    val projectTerminalCwd: String = "/workspace",
    val projectTerminalCommand: String? = null,
    val projectTerminalDraft: String? = null,
    val pendingTerminalCommand: String? = null,
    val suggestedProjectRoot: String? = null,
    val selectedDevStacks: Set<DevStack> = emptySet(),
    val installedDevStacks: Set<DevStack> = emptySet(),
    val devStackInstalling: DevStack? = null,
    val devStackRemoving: Boolean = false,
    val devStackMessage: String? = null,
    val devStackProgress: Float = 0f,
    val devStackBytes: Pair<Long, Long>? = null,
    val devStackBytesPerSecond: Long? = null,
    val agentKind: AgentKind = AgentKind.CLAUDE_CODE,
    val primaryAgentKind: AgentKind = AgentKind.CLAUDE_CODE,
    val installedAgentVersions: Map<AgentKind, String> = emptyMap(),
    val agentInstalling: AgentKind? = null,
    val agentMessage: String? = null,
    val agentProgress: Float = 0f,
    val agentDownloadedBytes: Long? = null,
    val agentTotalBytes: Long? = null,
    val agentBytesPerSecond: Long? = null,
    val agentUpdates: Map<AgentKind, AgentUpdateInfo> = emptyMap(),
    val agentUpdatesChecking: Boolean = false,
    /** 0.2.2 n°3: when the engines' update check last answered (null = not since the app started) — « Vérifier » when old. */
    val agentUpdatesCheckedAt: Long? = null,
    /** 0.2.1: engines whose previous version can be put back (« Revenir à la version précédente »). */
    val agentRollbacks: Set<AgentKind> = emptySet(),
    val agentUpdating: AgentKind? = null,
    val agentUpdateMessage: String? = null,
    val agentUpdateProgress: Float = 0f,
    val agentUpdateIndeterminate: Boolean = false,
    val agentUpdateDownloadedBytes: Long? = null,
    val agentUpdateTotalBytes: Long? = null,
    val agentUpdateBytesPerSecond: Long? = null,
    val antigravityAuth: AntigravityAuthState = AntigravityAuthState(),
    val antigravityModel: String = "",
    val antigravityEffort: String = "high",
    /** Plan · Valider · Auto (B2), remembered per project. */
    val antigravityMode: com.jarves.mh.harness.AgyMode = com.jarves.mh.harness.AgyMode.AUTO,
    /** The acting mode (Valider or Auto) "Run this plan" uses: the last one chosen before Plan. */
    val antigravityActMode: com.jarves.mh.harness.AgyMode = com.jarves.mh.harness.AgyMode.AUTO,
    /** 0.3 verify loop: run the project's check after each change and auto-fix failures. */
    val verifyEnabled: Boolean = true,
    /** Per-project override; blank = auto-detected [detectedVerifyCommand]. */
    val verifyCommand: String = "",
    val detectedVerifyCommand: String? = null,
    val antigravityModels: List<String> = emptyList(),
    /** Minor 9: chats of the open project with a message waiting for the network (drawer badge). */
    val queuedChatIds: Set<String> = emptySet(),
    val antigravityModelsLoading: Boolean = false,
    /** Why the live model list is empty or stale (sign-in needed, CLI error), shown with a retry. */
    val antigravityModelsError: String? = null,
    val antigravityModelsFetchedAt: Long = 0L,
    val agyAutoUpdating: Boolean = false,
    // OpenCode Web (fork)
    val openCodeInstalled: Boolean = false,
    val openCodeVersion: String = "",
    val openCodeInstalling: Boolean = false,
    val openCodeInstallProgress: Float = 0f,
    val openCodeInstallMessage: String? = null,
    val openCodeInstallBytes: Pair<Long, Long>? = null,
    val openCodeUpdateVersion: String? = null,
    val openCodeServer: com.jarves.mh.runtime.OpenCodeServerState = com.jarves.mh.runtime.OpenCodeServerState(),
    val androidBuildRunning: Boolean = false,
    val androidBuildMessage: String? = null,
    val androidBuildPhase: AndroidBuildPhase = AndroidBuildPhase.IDLE,
    val androidBuildAction: AndroidAction = AndroidAction.NONE,
    val androidBuildStage: AndroidBuildStage = AndroidBuildStage.IDLE,
    val androidBuildIssues: List<AndroidBuildIssue> = emptyList(),
    val androidBuildLog: String = "",
    val androidBuildStartedAtMillis: Long? = null,
    val androidBuildFinishedAtMillis: Long? = null,
    val androidBuildApkPath: String? = null,
    val androidBuildApkSizeBytes: Long? = null,
    val androidBuildRecentDurationsMillis: List<Long> = emptyList(),
    val androidApkInfo: AndroidApkInfo? = null,
    val androidHealthChecks: List<AndroidHealthCheck> = emptyList(),
    val androidHealthRunning: Boolean = false,
    val androidLogcat: AndroidLogcatState = AndroidLogcatState(),
    val appUpdate: AppUpdateInfo? = null,
    val appUpdateStatus: AppUpdateStatus? = null,
    val appUpdateDownloadedBytes: Long = 0L,
    val appUpdateTotalBytes: Long = -1L,
    val appUpdateError: String? = null,
    /** S4 Mises à jour: a check the person asked for is running / failed (network), and when it last answered. */
    val appUpdateChecking: Boolean = false,
    val appUpdateCheckFailed: Boolean = false,
    val appUpdateLastCheckedAt: Long = 0L,
    /**
     * The chat on screen (0.4 L5): its own [ChatSession] owns this state; the view model mirrors the
     * open chat's copy here. Per-chat fields moved out of this class into [ChatSessionState].
     */
    val chat: com.jarves.mh.session.ChatSessionState = com.jarves.mh.session.ChatSessionState(),
    /** The chat whose turn is running, in any chat of the open project (one run at a time); null when idle. */
    val runningChatId: String? = null,
    /** 0.4 L5: show the one-time "Te prévenir quand c'est fini ?" card (Android 13+ notification permission). */
    val notificationAsk: Boolean = false,
    /** C8: the latest transcript write failed (disk full): the chat shows « Stockage plein — la discussion n’est plus enregistrée ». */
    val transcriptSaveFailed: Boolean = false,
) {
    // Read-only views of the chat on screen, so screens keep reading `state.messages` and friends.
    val messages: List<ChatMessage> get() = chat.messages
    val pendingAttachments: List<ChatAttachment> get() = chat.pendingAttachments
    val pendingApproval: ToolRequest? get() = chat.pendingApproval
    val activity: List<ActivityItem> get() = chat.activity
    val liveProcess: List<ActivityItem> get() = chat.liveProcess
    val liveThinking: Boolean get() = chat.liveThinking
    val activeThinkingBlockId: Long? get() = chat.activeThinkingBlockId
    val taskStartedAtMillis: Long? get() = chat.taskStartedAtMillis
    val taskFinishedAtMillis: Long? get() = chat.taskFinishedAtMillis
    val workSegmentStartedAtMillis: Long? get() = chat.workSegmentStartedAtMillis
    val currentTaskRequest: String? get() = chat.currentTaskRequest
    val isRunning: Boolean get() = chat.isRunning
    val queuedFollowUps: List<QueuedFollowUp> get() = chat.queuedFollowUps
    val activeSessionId: String? get() = chat.activeSessionId
    val reviewStalled: Boolean get() = chat.reviewStalled
    val networkResuming: Boolean get() = chat.networkResuming
    val verifyRunning: String? get() = chat.verifyRunning
    val harness: HarnessState get() = chat.harness
    val liveThinkingText: String get() = chat.liveThinkingText

    /** A turn runs in some chat (not necessarily the one on screen). */
    val agentBusy: Boolean get() = runningChatId != null
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    /** Resolves a user-visible string in the language selected in the app. */
    internal fun str(@StringRes id: Int, vararg args: Any): String = AppStrings.get(getApplication(), id, *args)

    internal fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): String =
        AppStrings.context(getApplication()).resources.getQuantityString(id, count, *args)
    internal val vault = ApiKeyVault(application)
    internal val preferences = AppPreferences(application)
    internal val claudeRuntime = ClaudeRuntimeBridge(
        application,
        secretFor = { profile -> vault.get(profile.kind.name) },
        approvalModeFor = { id, override -> projectSettings.approvalMode(id, com.jarves.mh.hooks.ModeMigration.Engine.CLAUDE, override) },
    )
    internal val dshRuntime = DshRuntimeBridge(
        application,
        secretFor = { profile -> vault.get(profile.kind.name) },
        // HF126 SEC-DSH + HF126d (RV-126 MUST-1): the project's SAVED mode only, no turn override — dsh runs only in « Auto ».
        approvalModeFor = { id -> com.jarves.mh.runtime.DshApprovalWiring.modeFor(projectSettings, id) },
    )
    internal val installer = RuntimeInstaller(application)

    /** F8: Claude's « Se connecter » finished on the phone; the token goes to the same encrypted vault as a pasted one. */
    internal val claudeSignIn: ClaudeSignInController = ClaudeSignInController(application, installer, viewModelScope) { token -> saveClaudeSignIn(token) }
        .also { ClaudeSignInHub.current = it }
    internal val antigravityRuntime = AntigravityRuntimeBridge(
        application,
        model = { _state.value.let { agyLaunchModel(agyModelOverride ?: it.antigravityModel, it.agyKey.active) } },
        effort = { _state.value.antigravityEffort },
        // Plan mode is fixed per turn in startPrompt, so a one-turn "Run this plan" never touches the saved mode.
        mode = { sessions.turnOwner?.turnMode ?: com.jarves.mh.harness.AgyMode.AUTO },
        // The conversation of the chat whose turn runs (L5: not necessarily the chat on screen).
        conversationId = { projectId ->
            sessions.turnOwner?.takeIf { it.project.id == projectId }?.let {
                preferences.loadAgentConversation(AgentKind.ANTIGRAVITY, projectId, it.chatId)
            }
        },
        saveConversationId = { projectId, id ->
            sessions.turnOwner?.takeIf { it.project.id == projectId }?.let {
                preferences.saveAgentConversation(AgentKind.ANTIGRAVITY, projectId, it.chatId, id)
            }
        },
        onUsage = { projectId, tokens -> sessions.turnOwner?.takeIf { it.project.id == projectId }?.onUsage(tokens) },
        // FL6: GEMINI_API_KEY only in key mode, and agy's settings.json switch re-asserted per launch.
        agyEnvironment = { agyKeys.launchEnvironment() },
        agyKeyNames = { agyKeys.personKeyNames() },
    )
    init {
        // v2k: agy's warm session joins the app-wide warm-engine rules (one warm engine process on the phone).
        com.jarves.mh.runtime.WarmCliSessions.register(
            antigravityRuntime,
            cli = false,
            shutdown = { antigravityRuntime.shutdownWarmSession() },
            shutdownIfIdle = { idle -> antigravityRuntime.shutdownWarmSessionIfIdle(idle) },
        )
        // v2k (security): any key or token change, from any screen, ends every warm CLI started with the old one.
        ApiKeyVault.onChange = { namespace -> com.jarves.mh.runtime.WarmCliSessions.vaultChanged(namespace) }
    }
    /** L6: Cursor / Copilot sign-in (CLI login or a saved token). */
    internal val acpAuth = AcpAuthController(this)
    private fun acpRuntime(
        profile: com.jarves.mh.runtime.acp.AcpEngineProfile,
        modelFor: (com.jarves.mh.runtime.acp.AcpEngineProfile) -> String? = { null },
    ) = com.jarves.mh.runtime.AcpRuntimeBridge(
        getApplication(),
        profile,
        tokenFor = { acpAuth.token(it) },
        // ACP engines follow Claude's rule: « Demander » unless the person chose Auto for the project.
        approvalModeFor = { id, override -> projectSettings.approvalMode(id, com.jarves.mh.hooks.ModeMigration.Engine.CLAUDE, override) },
        modelFor = modelFor,
    )
    internal val cursorRuntime = acpRuntime(com.jarves.mh.runtime.acp.AcpEngines.CURSOR)
    internal val copilotRuntime = acpRuntime(com.jarves.mh.runtime.acp.AcpEngines.COPILOT)
    internal val hermesRuntime = acpRuntime(com.jarves.mh.runtime.acp.AcpEnginesB2.HERMES)
    internal val openClawRuntime = acpRuntime(com.jarves.mh.runtime.acp.AcpEnginesB2.OPENCLAW)
    internal val geminiRuntime = acpRuntime(com.jarves.mh.runtime.acp.AcpEngineGemini.GEMINI) { geminiModelOverride ?: preferences.geminiCliModel }
    internal val codexRuntime = acpRuntime(com.jarves.mh.runtime.acp.AcpEngineCodex.CODEX)
    internal val acpAuthActions get() = AcpAuthActions(
        state = acpAuth.ui.value,
        hasToken = acpAuth::hasToken,
        onStartLogin = acpAuth::startLogin,
        onSaveToken = acpAuth::saveToken,
        onForgetToken = acpAuth::forgetToken,
        geminiModel = preferences.geminiCliModel,
        onGeminiModel = { preferences.geminiCliModel = it },
    )
    /**
     * H1b: the native « Outlaw » engine (its own key store, model profiles, tools, context engine). Built here; it reads
     * the broker, the Linux exec and the projects only when a run is prepared.
     */
    internal val outlaw = OutlawEngineWiring(this) { id, override ->
        projectSettings.approvalMode(id, com.jarves.mh.hooks.ModeMigration.Engine.CLAUDE, override)
    }
    internal val agentRegistry = AgentRegistry.builtIns(claudeRuntime, dshRuntime, antigravityRuntime, cursorRuntime, copilotRuntime, outlaw.bridge, hermesRuntime, openClawRuntime, geminiRuntime, codexRuntime)
    internal fun activeRuntime(): com.jarves.mh.runtime.RuntimeBridge = agentRegistry.require(_state.value.agentKind).runtime
    private val providerApi = ProviderApiClient(application)
    private fun appUpdater(): AppUpdater = AppUpdater(
        getApplication(),
        if (BuildConfig.DEBUG) preferences.debugUpdateManifestUrl else "",
    )
    @Volatile private var setupCompletionHandled: Boolean = false
    @Volatile private var lastOpenedAntigravityAuthUrl: String? = null
    /** Real reachability (validated network + 204 probe), shared with the offline banner (M3). */
    internal val reachability = com.jarves.mh.runtime.ReachabilityMonitor.get(application)


    private val initialAgentKind = AgentKind.fromStored(preferences.agentKind)
    private val initialPrimaryAgentKind = preferences.primaryAgentKind
        .takeIf(String::isNotBlank)
        ?.let(AgentKind::fromStored)
        ?: initialAgentKind
    private val antigravityAuthController = AntigravityAuthController(
        application,
        preferences.antigravitySignedIn,
        preferences.antigravityAccountEmail,
    ) { signedIn, email ->
        preferences.antigravitySignedIn = signedIn
        preferences.antigravityAccountEmail = email.orEmpty()
        if (!signedIn) com.jarves.mh.ui.agy.forgetAgyAccount(preferences)
    }
    internal val firstRun by lazy {
        com.jarves.mh.ui.firstrun.FirstRunStore(getApplication<Application>()).also {
            it.seedFromLegacy(preferences.onboardingComplete, preferences.runtimeSetupComplete)
        }
    }

    internal val _state = MutableStateFlow(
        AppUiState(
            startupMessage = str(R.string.vm_checking_device),
            onboardingComplete = preferences.onboardingComplete,
            backgroundSetupComplete = preferences.backgroundSetupComplete,
            initialLanguageSelected = preferences.initialLanguageSelected,
            firstRunEngineChosen = firstRun.engineChosen,
            firstRunProjectDone = firstRun.projectDone,
            agentKind = initialAgentKind,
            primaryAgentKind = initialPrimaryAgentKind,
            provider = preferences.loadProvider(vault, initialAgentKind),
            discoveredModels = preferences.allDiscoveredModels(),
            activeApiKeyName = vault.list(preferences.loadProvider(vault, initialAgentKind).kind.name)
                .firstOrNull(ApiKeyInfo::isActive)?.name,
            antigravityAuth = AntigravityAuthState(
                status = if (preferences.antigravitySignedIn) AntigravityAuthStatus.SIGNED_IN else AntigravityAuthStatus.SIGNED_OUT,
                message = preferences.antigravityAccountEmail.takeIf(String::isNotBlank)?.let { str(R.string.vm_connected_as, it) },
                accountEmail = preferences.antigravityAccountEmail.takeIf(String::isNotBlank),
            ),
            antigravityModel = preferences.antigravityModel,
            antigravityEffort = antigravityEffectiveEffort(preferences.antigravityModel, preferences.antigravityEffort),
            antigravityMode = com.jarves.mh.harness.AgyMode.fromKey(preferences.antigravityMode) ?: com.jarves.mh.harness.AgyMode.AUTO,
            agyKey = agyKeyInitialUi(vault, preferences),
            antigravityModels = if (preferences.antigravitySignedIn || preferences.agyKeyMode) preferences.antigravityModelsCache else emptyList(),
            antigravityModelsFetchedAt = if (preferences.antigravitySignedIn || preferences.agyKeyMode) preferences.antigravityModelsFetchedAt else 0L,
            themeMode = runCatching { com.jarves.mh.ui.theme.AppThemeMode.valueOf(preferences.themeMode.uppercase()) }
                .getOrDefault(com.jarves.mh.ui.theme.AppThemeMode.SYSTEM),
            languageCode = preferences.languageCode,
            projects = preferences.loadProjects(),
            githubAuthStatus = GitHubAuthStatus.DISCONNECTED,
            githubLogin = preferences.githubLogin.takeIf(String::isNotBlank),
            selectedDevStacks = preferences.selectedDevStacks.mapNotNull { name ->
                runCatching { DevStack.valueOf(name) }.getOrNull()
            }.toSet() + DevStack.WEB,
        ),
    )


    /** Feature slices (0.4 M14): each owns one area's behaviour; the public entry points below delegate to them. */
    internal val terminal = TerminalController(this)
    /** H6a: run ownership — the app-scoped RunHost owns the turns' scope and records every turn as a run. */
    internal val runHost = VmRunHost(this)
    private val sessionHost = VmSessionHost(this)
    /** One [com.jarves.mh.session.ChatSession] per chat of the open project (0.4 L5); its scope is the RunHost's (H6a). */
    internal val sessions = com.jarves.mh.session.ChatSessionManager(sessionHost, sessionHost, runHost.chatScope, runs = runHost)
    private val _liveStream = MutableStateFlow(LiveStream.EMPTY)
    /** The assistant message being streamed in the chat on screen, published at most ~15 times a second. */
    val liveStream: StateFlow<LiveStream> = _liveStream.asStateFlow()

    /** The open chat's summary/review buttons (ChatTab). */
    internal val harnessActions: ChatHarnessActions = object : ChatHarnessActions {
        private fun on(block: ChatHarnessActions.() -> Unit) = activeSession?.harnessActions?.block() ?: Unit
        override fun compact() = on { compact() }
        override fun btw(question: String, onAnswer: (String?) -> Unit) = activeSession?.harnessActions?.btw(question, onAnswer) ?: onAnswer(null)
        override fun cancelCompaction() = on { cancelCompaction() }
        override fun undoCompaction() = on { undoCompaction() }
        override fun snoozeCompactHint() = on { snoozeCompactHint() }
        override fun review(messageId: String) = on { review(messageId) }
        override fun cancelReview() = on { cancelReview() }
        override fun fixFromReview(messageId: String) = on { fixFromReview(messageId) }
        override fun setAutoReview(enabled: Boolean) = on { setAutoReview(enabled) }
        override fun reviewAll(messageId: String) = on { reviewAll(messageId) }
        override fun confirmRerunInAuto() = on { confirmRerunInAuto() }
        override fun cancelRerunInAuto() = on { cancelRerunInAuto() }
    }

    init {
        // The screen shows the open chat: mirror its session's state and its live stream.
        viewModelScope.launch {
            sessions.active.collectLatest { session ->
                if (session == null) {
                    _liveStream.value = LiveStream.EMPTY
                    _state.update { it.copy(chat = com.jarves.mh.session.ChatSessionState()) }
                    return@collectLatest
                }
                coroutineScope {
                    launch { session.live.collect { _liveStream.value = it } }
                    session.state.collect { chat -> _state.update { it.copy(chat = chat) } }
                }
            }
        }
    }
    internal val diagnostics = DiagnosticsController(this)
    internal val agyKeys = AgyKeyController(this)
    /** v22-ag « Ordinateur cloud »: one per process so a rotation keeps the running job and its Annuler. */
    private val agyCloudLazy = lazy {
        com.jarves.mh.ui.agy.AgyCloudController.create(
            getApplication(),
            viewModelScope,
            key = { runCatching { vault.get(com.jarves.mh.runtime.AgyKeyMode.VAULT_ID) }.getOrNull() },
            project = { _state.value.activeProject?.let { p -> runCatching { p.id to projectWorkspaceRoot(p) }.getOrNull() } },
        )
    }
    internal val agyCloud by agyCloudLazy
    /**
     * S1 « Moteurs »: [kind]'s provider profile has a saved credential (the Claude Code / DeepSeek row's « Connecté »).
     * Reads the vault index only (names, never key values).
     */
    fun providerConfigured(kind: AgentKind): Boolean = runCatching {
        val current = _state.value
        val provider = if (current.agentKind == kind) current.provider else preferences.loadProvider(vault, kind)
        vault.list(provider.kind.name).isNotEmpty()
    }.getOrDefault(false)

    /** FL6: stable lambdas for the Gemini key UI (Agent screen, onboarding, chat dialog). */
    internal val agyKeyActions = AgyKeyActions(
        onExpand = { agyKeys.setExpanded(it) },
        onVerify = { agyKeys.verify(it) },
        onUseGoogle = { agyKeys.useGoogle() },
        onForget = { agyKeys.forgetKey() },
    )
    internal val tools = RuntimeToolsController(this)
    internal val projectImport = ProjectImportController(this)
    internal val git = GitController(this)
    internal val files = WorkspaceFilesController(this)
    internal val androidBuild = AndroidBuildController(this)
    internal val linuxBase = LinuxBaseController(this)
    /** 0.4 L7: MCP / hooks + approvals / git backends for lane D's tools screens. */
    internal val toolBackends = ToolsController(this)
    /** 1.0 process death (0.4 L8): where the person was, brought back on the first READY. */
    internal val restore = RestoreController(this)
    private var restoreStarted = false
    val toolsReady: StateFlow<Boolean> get() = toolBackends.ready
    fun toolsBackends(ready: Boolean): com.jarves.mh.ui.tools.ToolsBackends = toolBackends.backends(ready)

    init {
        viewModelScope.launch {
            _state.map { it.startupStage }.distinctUntilChanged().collect { stage ->
                if (stage == StartupStage.READY) {
                    // 1.0 process death: the first READY restores (and starts the tools); later ones only refresh.
                    if (!restoreStarted) { restoreStarted = true; restore.onReady() } else toolBackends.refreshReady()
                }
            }
        }
    }
    init {
        // Messages sent while offline leave on their own, in order, once the network answers again.
        // N-M2: messages queued before the process was killed are still there.
        viewModelScope.launch { reachability.online.collect { online -> if (online) sessions.drain(anyChat = true) } }
        // beta2: a new network path (4G re-attach, Wi-Fi ↔ 4G, new IPv6 prefix) kills agy's open connection; with no turn
        // running, agy is restarted now so the next message dials fresh (a running turn is retried with a restart first).
        viewModelScope.launch {
            // v2j: a burst of path reports (4G flapping, a SIM switch reported as lost + available + new capabilities) is
            // acted on once, PATH_CHANGE_SETTLE_MS after the last one (collectLatest cancels the wait on each new report).
            reachability.pathChanges.drop(1).collectLatest {
                delay(com.jarves.mh.runtime.AgyFreshConnection.PATH_CHANGE_SETTLE_MS)
                // v2j: the guest's resolv.conf follows the new network (every engine, running or not) — rewritten by the agy
                // restart itself when there is one, here otherwise.
                val restarted = _state.value.agentKind == AgentKind.ANTIGRAVITY &&
                    com.jarves.mh.runtime.AgyFreshConnection.onPathChange(turnRunning = sessions.anyBusy) &&
                    withContext(Dispatchers.IO) { runCatching { antigravityRuntime.restartForFreshConnection("network change") }.getOrDefault(false) }
                if (!restarted) withContext(Dispatchers.IO) { runCatching { antigravityRuntime.refreshGuestDns() } }
            }
        }
        viewModelScope.launch {
            // v2j: new DNS servers on the same path (no socket died): only the guest's resolv.conf is rewritten.
            reachability.dnsChanges.drop(1).collect { withContext(Dispatchers.IO) { runCatching { antigravityRuntime.refreshGuestDns() } } }
        }
    }

    init {
        viewModelScope.launch {
            AndroidAppInstaller.events.collect { event ->
                if (event.operationId != androidBuild.pendingAndroidInstallId) return@collect
                val project = _state.value.activeProject
                val launchRequested = androidBuild.pendingAndroidInstallLaunch
                androidBuild.pendingAndroidInstallId = null
                androidBuild.pendingAndroidInstallLaunch = false
                if (event.success) {
                    if (event.launched) androidBuild.androidLaunchAtMillis = System.currentTimeMillis()
                    val message = when {
                        event.launched -> str(R.string.an_app_installed_launched)
                        launchRequested -> str(R.string.an_app_installed_no_launcher)
                        else -> str(R.string.an_apk_installed)
                    }
                    _state.update {
                        it.copy(
                            androidBuildRunning = false,
                            androidBuildPhase = AndroidBuildPhase.SUCCEEDED,
                            androidBuildStage = AndroidBuildStage.COMPLETE,
                            androidBuildMessage = message,
                            androidBuildFinishedAtMillis = System.currentTimeMillis(),
                            toastMessage = message,
                        )
                    }
                    project?.let { androidBuild.saveAndroidBuildRecord(it.id) }
                    refreshAndroidApkInfo()
                } else {
                    val message = event.message ?: str(R.string.an_apk_install_failed)
                    _state.update {
                        it.copy(
                            androidBuildRunning = false,
                            androidBuildPhase = AndroidBuildPhase.FAILED,
                            androidBuildStage = AndroidBuildStage.FAILED,
                            androidBuildMessage = message,
                            androidBuildIssues = listOf(AndroidBuildIssue(title = str(R.string.rt_apk_install_failed), detail = message)),
                            androidBuildFinishedAtMillis = System.currentTimeMillis(),
                            toastMessage = message,
                        )
                    }
                    project?.let { androidBuild.saveAndroidBuildRecord(it.id) }
                }
            }
        }
        // GitHub's official CLI owns its OAuth credential. Remove credentials from
        // the retired custom OAuth implementation and discover the real CLI status.
        vault.remove(LEGACY_GITHUB_TOKEN_KEY)
        viewModelScope.launch { git.refreshGitHubConnection() }
        RuntimeSetupController.restore(application)
        watchAgentRunsForMemory()
        viewModelScope.launch {
            com.jarves.mh.runtime.OpenCodeWebServer.state.collect { server ->
                _state.update { it.copy(openCodeServer = server) }
            }
        }
        // H6a: the five bridges' events are collected in the RunHost's chat scope (VmRunHost.start), not here.
        viewModelScope.launch {
            var previousAuthStatus: AntigravityAuthStatus? = null
            antigravityAuthController.state.collect { auth ->
                val justSignedIn = auth.status == AntigravityAuthStatus.SIGNED_IN &&
                    previousAuthStatus != null && previousAuthStatus != AntigravityAuthStatus.SIGNED_IN
                val justSignedOut = auth.status == AntigravityAuthStatus.SIGNED_OUT &&
                    previousAuthStatus == AntigravityAuthStatus.SIGNED_IN
                previousAuthStatus = auth.status
                _state.update {
                    it.copy(
                        antigravityAuth = auth,
                        antigravityModels = if (justSignedOut) emptyList() else it.antigravityModels,
                        antigravityModelsFetchedAt = if (justSignedOut) 0L else it.antigravityModelsFetchedAt,
                    )
                }
                // Upstream bug: the live list was only fetched on a manual refresh, so a fresh
                // Google sign-in kept showing a stale hard-coded list. Fetch it right away.
                if (justSignedIn) {
                    loadAntigravityModels(silent = true)
                    // FL5: `agy models` passing does not prove turns work (Google's eligibility check
                    // only runs on a real turn): one tiny turn right after the sign-in.
                    runAccountCheck()
                }
                // AUDIT 07: opened without a tap, so the same Google-only policy as « Vérifier mon compte »
                // (AgyAccountErrors.isAllowed): the fallback parser takes any https URL agy prints.
                auth.authorizationUrl?.takeIf { it != lastOpenedAntigravityAuthUrl && com.jarves.mh.harness.AgyAccountErrors.isAllowed(it) }?.let { url ->
                    lastOpenedAntigravityAuthUrl = url
                    runCatching {
                        getApplication<Application>().startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }.onFailure {
                        _state.update { state -> state.copy(toastMessage = str(R.string.vm_browser_open_failed_signin)) }
                    }
                }
            }
        }
        // agy keeps its own credential file. If it exists but the app does not consider the
        // account signed in, ask agy itself (`agy models`): a live list is the proof. Never start
        // the interactive login on its own and never sign out on a slow or failed check.
        if (antigravityAuthController.hasOfficialCredential() && !preferences.antigravitySignedIn) {
            loadAntigravityModels(silent = true)
        }
        if (!preferences.legacySeededCredentialRemoved) {
            vault.remove(ProviderKind.CUSTOM.name)
            preferences.legacySeededCredentialRemoved = true
            _state.update { current ->
                if (current.provider.kind == ProviderKind.CUSTOM) {
                    current.copy(provider = current.provider.copy(hasSecret = false))
                } else current
            }
        }
        if (
            BuildConfig.TEST_OPENROUTER_API_KEY.isNotBlank() &&
            preferences.testProviderDefaultsVersion < TEST_PROVIDER_DEFAULTS_VERSION
        ) {
            val testProvider = ProviderProfile(
                kind = ProviderKind.CUSTOM,
                baseUrl = TEST_OPENROUTER_BASE_URL,
                model = TEST_OPENROUTER_MODEL,
                hasSecret = true,
            )
            vault.put(ProviderKind.CUSTOM.name, BuildConfig.TEST_OPENROUTER_API_KEY)
            preferences.saveProvider(testProvider, _state.value.agentKind)
            preferences.testProviderDefaultsVersion = TEST_PROVIDER_DEFAULTS_VERSION
            _state.update { it.copy(provider = testProvider) }
        }

        val loadedProjects = preferences.loadProjects()
        val cleanedProjects = loadedProjects.filter { project ->
            if (project.kind == ProjectKind.QUICK_PROJECT) {
                val chats = preferences.loadProjectChats(project.id)
                val userMessages = chats.sumOf { preferences.loadMessages(project.id, it.id).count { m -> m.fromUser } }
                val workspaceDir = File(application.filesDir, "workspaces/${project.id}")
                val userFiles = if (workspaceDir.isDirectory) {
                    // C12: one file is enough to keep the project; stop at the first instead of counting the whole tree.
                    if (workspaceDir.walkTopDown().any { file ->
                            file.isFile && !file.name.startsWith(".claude") && file.name != ".pocket-dev-stacks.json"
                        }
                    ) 1 else 0
                } else 0
                // IH26 (DEV121-N1): an empty quick project is only cleaned up once it is 24 h old (QuickProjectCleanup).
                // C9: a chat file that could not be read was set aside by loadMessages above: never delete then.
                val keep = !QuickProjectCleanup.shouldDelete(userMessages, userFiles, project.updatedAtMillis, System.currentTimeMillis(),
                    damagedChatData = preferences.hasDamagedChatData(project.id))
                if (!keep) {
                    workspaceDir.deleteRecursively()
                    terminal.terminalHistoryFile(project.id).delete()
                    preferences.deleteProjectChats(project.id)
                }
                keep
            } else true
        }
        if (cleanedProjects.size != loadedProjects.size) {
            _state.update { it.copy(projects = cleanedProjects) }
            persistProjects()
        }
    }

    val state: StateFlow<AppUiState> = _state.asStateFlow()

    /** 2.0 item 2: the live session's telemetry (tokens, tok/s, duration, context %) for the chat header gauge. */
    val telemetry: StateFlow<com.jarves.mh.v2arch.telemetry.TelemetrySnapshot?> get() = com.jarves.mh.v2arch.coordinator.TelemetryHub.current

    internal fun projectGuestRoot(project: Project): String = "/workspace/${project.slug}"

    internal fun projectWorkspaceRoot(project: Project): File {
        val base = File(getApplication<Application>().filesDir, "workspaces/${project.id}")
            .apply { mkdirs() }
            .canonicalFile
        if (project.rootPath.isBlank()) return base
        val selected = File(base, project.rootPath).canonicalFile
        require(selected.toPath().startsWith(base.toPath())) { str(R.string.vm_unsafe_project_root) }
        return selected.apply { mkdirs() }
    }

    fun toggleTheme() {
        val next = if (_state.value.themeMode == com.jarves.mh.ui.theme.AppThemeMode.DARK) {
            com.jarves.mh.ui.theme.AppThemeMode.LIGHT
        } else {
            com.jarves.mh.ui.theme.AppThemeMode.DARK
        }
        setThemeMode(next)
    }

    fun setThemeMode(mode: com.jarves.mh.ui.theme.AppThemeMode) {
        preferences.themeMode = mode.name.lowercase()
        _state.update { it.copy(themeMode = mode) }
    }

    fun setLanguage(code: String) {
        preferences.languageCode = code
        _state.update { it.copy(languageCode = code) }
    }

    fun finishInitialLanguageSetup() {
        preferences.initialLanguageSelected = true
        _state.update { it.copy(initialLanguageSelected = true) }
    }

    fun reopenInitialLanguageSetup() {
        preferences.initialLanguageSelected = false
        _state.update { it.copy(initialLanguageSelected = false) }
    }

    fun getSavedApiKey(kind: ProviderKind): String = vault.get(kind.name).orEmpty()

    fun getSavedApiKeys(kind: ProviderKind): List<ApiKeyInfo> = vault.list(kind.name)

    fun addApiKey(kind: ProviderKind, name: String, secret: String): List<ApiKeyInfo> {
        vault.add(kind.name, name, secret)
        val keys = vault.list(kind.name)
        refreshActiveApiKey(kind)
        return keys
    }

    /** F8: the token a finished « Se connecter » printed, saved in the encrypted vault. */
    internal fun saveClaudeSignIn(token: String) {
        // Critic MUST-1: an older token on file must not stay the one Claude Code uses; activate also ends warm CLIs.
        val entry = vault.add(ProviderKind.CLAUDE.name, "Claude", token)
        activateApiKey(ProviderKind.CLAUDE, entry.id)
    }

    fun activateApiKey(kind: ProviderKind, keyId: String): List<ApiKeyInfo> {
        // v2k: a warm engine process started with the previous key never answers with it again.
        com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli()
        vault.activate(kind.name, keyId)
        refreshActiveApiKey(kind)
        return vault.list(kind.name)
    }

    fun removeApiKey(kind: ProviderKind, keyId: String): List<ApiKeyInfo> {
        // v2k: a warm engine process never outlives the key it was started with.
        com.jarves.mh.runtime.WarmCliSessions.shutdownAllCli()
        vault.remove(kind.name, keyId)
        refreshActiveApiKey(kind)
        return vault.list(kind.name)
    }

    private fun refreshActiveApiKey(kind: ProviderKind) {
        if (_state.value.provider.kind != kind) return
        val keys = vault.list(kind.name)
        _state.update { current ->
            current.copy(
                activeApiKeyName = keys.firstOrNull(ApiKeyInfo::isActive)?.name,
                provider = current.provider.copy(hasSecret = keys.isNotEmpty()),
            )
        }
    }

    /** Keeps both agent bridges mapped to the same workspace root; the active one is used. */
    internal fun configureBridgeRoots(projectId: String, rootPath: String) {
        claudeRuntime.configureProjectRoot(projectId, rootPath)
        dshRuntime.configureProjectRoot(projectId, rootPath)
        antigravityRuntime.configureProjectRoot(projectId, rootPath)
        cursorRuntime.configureProjectRoot(projectId, rootPath)
        copilotRuntime.configureProjectRoot(projectId, rootPath)
        hermesRuntime.configureProjectRoot(projectId, rootPath)
        openClawRuntime.configureProjectRoot(projectId, rootPath)
        geminiRuntime.configureProjectRoot(projectId, rootPath)
        codexRuntime.configureProjectRoot(projectId, rootPath)
    }

    init {
        viewModelScope.launch { RuntimeSetupController.snapshot.collect(::onSetupSnapshot) }
        runHost.start()
        viewModelScope.launch { bootstrap() }
    }

    private suspend fun bootstrap() {
        if (!supportsArm64Runtime(android.os.Build.SUPPORTED_ABIS, System.getProperty("os.arch"))) {
            _state.update {
                it.copy(
                    startupStage = StartupStage.SETUP_REQUIRED,
                    startupMessage = str(R.string.vm_arm64_required),
                    startupError = null,
                    startupErrorIsOffline = false,
                )
            }
            return
        }
        val setupSnapshot = RuntimeSetupController.snapshot.value
        if (setupSnapshot.status == RuntimeSetupStatus.RUNNING) {
            onSetupSnapshot(setupSnapshot)
            resumeRuntimeSetupService()
            return
        }
        val installed = withContext(Dispatchers.IO) {
            // Upgrades from the old single-bundle layout keep every already-installed tool.
            installer.migrateLegacyToolMarkers()
            installer.isInstalled().also { ready ->
                if (ready) installer.cleanupLegacyWorkspaceScaffolding()
            }
        }
        _state.update { current ->
            current.copy(
                installedDevStacks = if (installed) installer.installedStacks() else current.installedDevStacks,
                installedAgentVersions = if (installed) installer.installedAgentVersions() else emptyMap(),
            )
        }
        when {
            !installed && setupSnapshot.status == RuntimeSetupStatus.ERROR -> onSetupSnapshot(setupSnapshot)
            !installed -> _state.update { it.copy(startupStage = StartupStage.SETUP_REQUIRED, startupProgress = 0f) }
            !preferences.onboardingComplete -> {
                preferences.runtimeSetupComplete = true
                _state.update { it.copy(startupStage = StartupStage.MODEL_SETUP, startupProgress = 1f) }
            }
            else -> initializeRuntime()
        }
    }

    /** UXV1: « Arrêter le téléchargement » — the setup service's own pause (the download resumes with « Reprendre »). */
    fun pauseRuntimeSetup() {
        val app = getApplication<Application>()
        runCatching { app.startService(Intent(app, RuntimeSetupService::class.java).setAction(RuntimeSetupService.ACTION_STOP)) }
    }

    fun startRuntimeSetup() {
        if (state.value.startupStage == StartupStage.INSTALLING) return
        setupCompletionHandled = false
        _state.update {
            it.copy(
                startupStage = StartupStage.INSTALLING,
                startupProgress = 0.01f,
                startupMessage = str(R.string.vm_preparing_workspace),
                startupBytes = null,
                startupLogs = listOf("\$ " + str(R.string.vm_preparing_workspace)),
                startupIndeterminate = false,
                startupError = null,
                startupErrorIsOffline = false,
                showDetailedSetupProgress = true,
            )
        }
        resumeRuntimeSetupService()
    }

    fun retryStartup() {
        viewModelScope.launch {
            // isInstalled() touches the rootfs (and repairs links): keep it off the main thread.
            if (withContext(Dispatchers.IO) { installer.isInstalled() }) initializeRuntime() else {
                _state.update { it.copy(startupStage = StartupStage.SETUP_REQUIRED, startupError = null) }
                startRuntimeSetup()
            }
        }
    }

    private fun resumeRuntimeSetupService() {
        val stacks = _state.value.selectedDevStacks.joinToString(",") { it.name }
        ContextCompat.startForegroundService(
            getApplication(),
            Intent(getApplication(), RuntimeSetupService::class.java)
                .setAction(RuntimeSetupService.ACTION_START)
                .putExtra(RuntimeSetupService.EXTRA_STACKS, stacks)
                .putExtra(RuntimeSetupService.EXTRA_AGENT, _state.value.agentKind.name),
        )
    }

    private fun onSetupSnapshot(snapshot: RuntimeSetupSnapshot) {
        when (snapshot.status) {
            RuntimeSetupStatus.RUNNING -> _state.update {
                it.copy(
                    startupStage = StartupStage.INSTALLING,
                    startupProgress = snapshot.progress,
                    startupMessage = snapshot.message,
                    startupBytes = snapshot.totalBytes?.let { total -> (snapshot.downloadedBytes ?: 0L) to total },
                    startupLogs = snapshot.logs,
                    startupIndeterminate = snapshot.indeterminate,
                    startupError = null,
                    startupErrorIsOffline = false,
                )
            }
            RuntimeSetupStatus.COMPLETE -> {
                if (setupCompletionHandled) return
                setupCompletionHandled = true
                preferences.runtimeSetupComplete = true
                viewModelScope.launch {
                    val (installedStacks, installedAgents) = withContext(Dispatchers.IO) {
                        installer.installedStacks() to installer.installedAgentVersions()
                    }
                    _state.update {
                        it.copy(
                            installedDevStacks = installedStacks,
                            installedAgentVersions = installedAgents,
                        )
                    }
                    if (preferences.onboardingComplete) {
                        initializeRuntime()
                    } else {
                        _state.update {
                            it.copy(
                                startupStage = StartupStage.MODEL_SETUP,
                                startupProgress = 1f,
                                startupBytes = null,
                                startupIndeterminate = false,
                            )
                        }
                    }
                }
            }
            RuntimeSetupStatus.ERROR -> _state.update {
                it.copy(
                    startupStage = StartupStage.ERROR,
                    startupMessage = snapshot.message,
                    startupProgress = snapshot.progress,
                    startupLogs = snapshot.logs,
                    startupIndeterminate = false,
                    startupError = snapshot.errorMessage,
                    startupErrorIsOffline = snapshot.offline,
                )
            }
            RuntimeSetupStatus.CANCELLED -> _state.update {
                it.copy(
                    startupStage = StartupStage.SETUP_REQUIRED,
                    startupMessage = str(R.string.vm_setup_paused),
                    startupProgress = snapshot.progress,
                    startupLogs = snapshot.logs,
                    startupIndeterminate = false,
                )
            }
            RuntimeSetupStatus.IDLE -> Unit
        }
    }

    private suspend fun initializeRuntime() {
        val startedAt = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                startupStage = StartupStage.INITIALIZING,
                startupProgress = 0.05f,
                startupMessage = str(R.string.vm_opening_workspace),
                startupBytes = null,
                startupLogs = listOf("\$ " + str(R.string.vm_opening_workspace)),
                startupIndeterminate = false,
                startupError = null,
                startupErrorIsOffline = false,
            )
        }
        val result = runCatching {
            withContext(Dispatchers.IO) {
                installer.initializeExisting { progress ->
                    _state.update { current ->
                        current.copy(
                            startupProgress = 0.05f + progress.fraction * 0.95f,
                            startupMessage = progress.message,
                            startupBytes = null,
                            startupLogs = mergeStartupLog(current.startupLogs, progress),
                        )
                    }
                }
            }
        }
        if (result.isSuccess) {
            // The real version probe can finish in a fraction of a second on fast phones.
            // Keep the successful loading state visible long enough to be understandable.
            val remaining = MINIMUM_INITIALIZATION_SCREEN_MS - (SystemClock.elapsedRealtime() - startedAt)
            if (remaining > 0) delay(remaining)
            _state.update {
                it.copy(
                    startupStage = StartupStage.READY,
                    startupProgress = 1f,
                    installedDevStacks = installer.installedStacks(),
                    installedAgentVersions = installer.installedAgentVersions(),
                )
            }
            autoPingApi()
            checkForAppUpdate()
            registerReaIfInstalled()
            refreshAntigravityAtStartup()
            // 0.2.1: once a day, a quiet look for newer engines (offered on their rows; nothing installs on its own).
            tools.dailyAgentUpdateCheck()
            tools.refreshOpenCodeInstallState()
            checkOpenCodeUpdate()
        } else {
            showStartupError(result.exceptionOrNull() ?: IllegalStateException(str(R.string.vm_initialization_failed)))
        }
    }

    /**
     * beta2: when REA (`npm i -g rea-agents`) is installed in the Linux root, register it for every engine present in
     * the exact shape `rea doctor` calls aligned (absolute launcher, compact input schemas, the person's env kept).
     * Idempotent and silent: a file already aligned is not touched; a file REA cannot safely edit is left alone.
     */
    private fun registerReaIfInstalled() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val results = com.jarves.mh.mcp.ReaRegistration.ensure(installer.installedRuntime().rootfs)
                results.filter { it.outcome == com.jarves.mh.mcp.ReaRegistration.Outcome.WRITTEN || it.detail.isNotEmpty() }
                    .forEach { android.util.Log.i("OutlawRea", "${it.target.client}: ${it.outcome} ${it.detail}") }
            }
        }
    }

    fun checkForAppUpdate(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - preferences.lastAppUpdateCheckMillis < 24L * 60L * 60L * 1000L) return
        viewModelScope.launch(Dispatchers.IO) {
            val update = runCatching { appUpdater().check() }.getOrNull()
            preferences.lastAppUpdateCheckMillis = System.currentTimeMillis()
            if (update != null) {
                _state.update {
                    it.copy(appUpdate = update, appUpdateStatus = AppUpdateStatus.AVAILABLE, appUpdateError = null)
                }
            }
        }
    }

    /** S4 Réglages › Mises à jour › « Rechercher »: always asks the channel now and says what it answered. */
    fun checkForAppUpdateNow() {
        if (_state.value.appUpdateChecking) return
        _state.update { it.copy(appUpdateChecking = true, appUpdateCheckFailed = false) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching { appUpdater().check() }
            val at = System.currentTimeMillis()
            if (result.isSuccess) preferences.lastAppUpdateCheckMillis = at
            val info = result.getOrNull()
            _state.update {
                when {
                    info != null -> it.copy(
                        appUpdateChecking = false, appUpdateLastCheckedAt = at,
                        appUpdate = info, appUpdateStatus = AppUpdateStatus.AVAILABLE, appUpdateError = null,
                    )
                    result.isFailure -> it.copy(appUpdateChecking = false, appUpdateCheckFailed = true)
                    else -> it.copy(appUpdateChecking = false, appUpdateLastCheckedAt = at)
                }
            }
        }
    }

    /** When the update channel last answered (this session's check, else the stored daily check). */
    fun lastAppUpdateCheckMillis(state: AppUiState = _state.value): Long =
        state.appUpdateLastCheckedAt.takeIf { it > 0L } ?: preferences.lastAppUpdateCheckMillis

    /** Debug builds only: persist a manifest URL override and re-check immediately. */
    fun setDebugUpdateManifestUrl(url: String) {
        if (!BuildConfig.DEBUG) return
        preferences.debugUpdateManifestUrl = url.trim()
        preferences.lastAppUpdateCheckMillis = 0L
        checkForAppUpdate(force = true)
    }

    /** Debug builds only: clear the manifest URL override and re-check the default channel. */
    fun clearDebugUpdateManifestUrl() {
        if (!BuildConfig.DEBUG) return
        preferences.debugUpdateManifestUrl = ""
        preferences.lastAppUpdateCheckMillis = 0L
        checkForAppUpdate(force = true)
    }

    /** Debug builds only: the currently-active manifest URL override (empty = default). */
    fun debugUpdateManifestUrl(): String = if (BuildConfig.DEBUG) preferences.debugUpdateManifestUrl else ""

    fun installAppUpdate() {
        val info = _state.value.appUpdate ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getApplication<Application>().packageManager.canRequestPackageInstalls()) {
            _state.update { it.copy(appUpdateStatus = AppUpdateStatus.PERMISSION_REQUIRED) }
            return
        }
        if (_state.value.appUpdateStatus == AppUpdateStatus.DOWNLOADING) return
        _state.update {
            it.copy(appUpdateStatus = AppUpdateStatus.DOWNLOADING, appUpdateDownloadedBytes = 0L, appUpdateTotalBytes = info.sizeBytes, appUpdateError = null)
        }
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                appUpdater().download(info) { downloaded, total ->
                    _state.update { current -> current.copy(appUpdateDownloadedBytes = downloaded, appUpdateTotalBytes = total) }
                }
            }.onSuccess { apk ->
                _state.update { it.copy(appUpdateStatus = AppUpdateStatus.INSTALLING) }
                runCatching { AndroidAppInstaller.install(getApplication(), apk) }.onFailure { error ->
                    _state.update { it.copy(appUpdateStatus = AppUpdateStatus.ERROR, appUpdateError = error.message ?: str(R.string.vm_installer_start_failed)) }
                }
            }.onFailure { error ->
                _state.update { it.copy(appUpdateStatus = AppUpdateStatus.ERROR, appUpdateError = error.message ?: str(R.string.vm_update_download_failed)) }
            }
        }
    }

    fun dismissAppUpdateError() {
        _state.update { it.copy(appUpdateStatus = AppUpdateStatus.AVAILABLE, appUpdateError = null) }
    }

    private fun mergeStartupLog(
        existing: List<String>,
        progress: RuntimeInstallProgress,
    ): List<String> {
        val prefix = "\$ ${progress.message}"
        val bytes = progress.totalBytes?.let { total ->
            val downloaded = progress.downloadedBytes ?: 0L
            " — %.1f / %.1f MB".format(downloaded / 1_048_576.0, total / 1_048_576.0)
        }.orEmpty()
        val nextLine = prefix + bytes
        val updated = if (existing.lastOrNull()?.startsWith(prefix) == true) {
            existing.dropLast(1) + nextLine
        } else {
            existing + nextLine
        }
        return updated.takeLast(80)
    }

    private fun showStartupError(error: Throwable) {
        val isOffline = generateSequence(error as Throwable?) { it.cause }
            .any { cause ->
                cause is UnknownHostException ||
                    cause.message.orEmpty().contains("unable to resolve host", ignoreCase = true) ||
                    cause.message.orEmpty().contains("no address associated with hostname", ignoreCase = true)
            }
        val message = if (isOffline) {
            str(R.string.vm_setup_offline)
        } else {
            error.message?.take(300) ?: str(R.string.vm_setup_generic_error)
        }
        _state.update {
            it.copy(
                startupStage = StartupStage.ERROR,
                startupError = message,
                startupErrorIsOffline = isOffline,
            )
        }
    }

    fun finishOnboarding(profile: ProviderProfile, secret: String) {
        vault.put(profile.kind.name, secret)
        val saved = profile.copy(
            hasSecret = secret.isNotBlank() || vault.contains(profile.kind.name),
        )
        preferences.saveProvider(saved, _state.value.agentKind)
        preferences.onboardingComplete = true
        _state.update { it.copy(onboardingComplete = true, provider = saved, startupStage = StartupStage.READY) }
        refreshActiveApiKey(profile.kind)
        autoPingApi()
    }

    /** Lane P: the picker's model for Claude Code / DeepSeek; the saved key is left as it is. */
    fun setProviderModel(model: String) {
        val id = model.trim()
        val s = _state.value
        if (id.isBlank() || s.provider.model == id) return
        if (s.agentKind != AgentKind.CLAUDE_CODE && s.agentKind != AgentKind.DEEPSEEK_HARNESS) return
        val saved = s.provider.copy(model = id)
        preferences.saveProvider(saved, s.agentKind)
        _state.update { it.copy(provider = saved) }
    }

    fun finishAntigravityOnboarding() {
        check(_state.value.agyReady) {
            str(R.string.vm_antigravity_sign_in_first)
        }
        preferences.onboardingComplete = true
        _state.update { it.copy(onboardingComplete = true, startupStage = StartupStage.READY) }
    }

    /** Lets first-run users escape a provider/login failure without losing saved credentials. */
    fun chooseOnboardingAgent(kind: AgentKind) {
        selectAgent(kind)
        _state.update {
            it.copy(
                startupStage = if (installer.isAgentInstalled(kind)) {
                    StartupStage.MODEL_SETUP
                } else {
                    StartupStage.SETUP_REQUIRED
                },
                startupError = null,
                startupErrorIsOffline = false,
            )
        }
    }

    fun updateProvider(profile: ProviderProfile, secret: String) = finishOnboarding(profile, secret)

    // ---- S2: Outlaw's own first run (ui/firstrun, ui/projects) ----
    /** The « Outlaw » engine is pre-selected the first time the engine step shows, never again after that. */
    fun preselectFirstRunEngine() {
        if (firstRun.outlawPreselected) return
        firstRun.outlawPreselected = true
        selectAgent(AgentKind.OUTLAW)
    }

    fun chooseFirstRunEngine() {
        firstRun.engineChosen = true
        _state.update { it.copy(firstRunEngineChosen = true) }
    }

    /** Onboarding V3: back from the Ubuntu screen (nothing downloading) reopens « Comment faire marcher l’IA ? ». */
    fun reopenFirstRunEngine() {
        firstRun.engineChosen = false
        _state.update { it.copy(firstRunEngineChosen = false) }
    }

    /**
     * Onboarding V3: the key pasted on the « IA » screen goes to the Coffre and becomes the Outlaw engine's provider.
     * Unlike [finishOnboarding] it does NOT end the first run (Ubuntu comes next).
     */
    fun saveFirstRunKey(kind: ProviderKind, secret: String) {
        val clean = secret.trim()
        if (clean.isEmpty()) return
        vault.put(kind.name, clean)
        val saved = (_state.value.provider.takeIf { it.kind == kind } ?: ProviderProfile(kind)).copy(hasSecret = true)
        preferences.saveProvider(saved, _state.value.agentKind)
        _state.update { it.copy(provider = saved) }
        refreshActiveApiKey(kind)
    }

    /** Ends the sign-in step: keys and logins were saved by the real « Moteurs » sections; « Plus tard » ends it too. */
    fun finishFirstRunSignIn() {
        preferences.onboardingComplete = true
        _state.update { it.copy(onboardingComplete = true, startupStage = StartupStage.READY) }
        refreshActiveApiKey(_state.value.provider.kind)
        autoPingApi()
    }

    /** Bytes of the Linux download already kept on the phone (.part files resume with a Range request). */
    fun pendingRuntimeDownloadBytes(): Long = installer.pendingDownloadBytes()

    fun firstRunDraft(): com.jarves.mh.ui.projects.ProjectDraft = firstRun.draft()

    fun saveFirstRunDraft(draft: com.jarves.mh.ui.projects.ProjectDraft) = firstRun.saveDraft(draft)

    fun skipFirstProject() {
        firstRun.projectDone = true
        firstRun.clearDraft()
        _state.update { it.copy(firstRunProjectDone = true) }
    }

    /**
     * The project sheet's « Créer le projet » (first run and the Projets screen): the real create / folder copy / git
     * clone / zip import. S2b (RV-S2 MUST 1): the sheet's name, approval mode and engine are applied by the controller's
     * `prepare` hook to the exact project THIS call creates, before it is saved or shown — never to another project.
     * A refused or failed create applies nothing (no watcher outlives the call); « Demander » unless the person picked
     * another mode. [fromFirstRun] also closes the first-run project step on success.
     */
    fun createProjectFromDraft(draft: com.jarves.mh.ui.projects.ProjectDraft, fromFirstRun: Boolean = true) {
        if (com.jarves.mh.ui.projects.ProjectDrafts.validate(draft) != null) return
        val prepare: (com.jarves.mh.model.Project) -> com.jarves.mh.model.Project = { created ->
            val named = when (draft.source) {
                com.jarves.mh.ui.projects.ProjectSource.GIT, com.jarves.mh.ui.projects.ProjectSource.ZIP ->
                    com.jarves.mh.ui.projects.ProjectDrafts.displayName(draft)?.let { name ->
                        val used = _state.value.projects.mapTo(mutableSetOf()) { it.slug }
                        created.copy(name = name.take(60), slug = com.jarves.mh.ui.projects.ProjectDrafts.uniqueSlug(name, used))
                    } ?: created
                else -> created
            }
            projectSettings.setApprovalMode(named.id, draft.mode, System.currentTimeMillis())
            if (fromFirstRun) {
                firstRun.projectDone = true
                firstRun.clearDraft()
                _state.update { it.copy(firstRunProjectDone = true) }
            }
            // F4 (audit C #35): the engine picked in the sheet is this project's (stored with it, used when it is open),
            // no longer the whole app's; only an installed one is offered and stored.
            draft.engine.agent?.takeIf { com.jarves.mh.ui.projects.ProjectEngines.usable(it, _state.value.installedAgentVersions.keys) }
                ?.let { projectSettings.setEngine(named.id, it.stableId) }
            named
        }
        when (draft.source) {
            com.jarves.mh.ui.projects.ProjectSource.NEW -> draft.androidTemplate
                ?.let { projectImport.createAndroidProject(draft.name, it, prepare) }
                ?: projectImport.createProject(draft.name, prepare)
            com.jarves.mh.ui.projects.ProjectSource.GIT -> git.clonePublicGitRepository(draft.gitUrl.trim(), prepare)
            com.jarves.mh.ui.projects.ProjectSource.ZIP -> draft.pickedUri?.let { projectImport.importZipProject(Uri.parse(it), prepare) }
            com.jarves.mh.ui.projects.ProjectSource.FOLDER -> draft.pickedUri?.let { projectImport.importFolderProject(Uri.parse(it), draft.name, prepare) }
        }
    }

    fun finishBackgroundSetup() {
        preferences.backgroundSetupComplete = true
        _state.update { it.copy(backgroundSetupComplete = true) }
    }

    /** Called from the first-launch setup screen; persists the agent choice for setup and Settings. */
    fun selectAgent(kind: AgentKind) {
        // The person picked an engine themselves: no group member's switch is undone over it later.
        turnEngines.forget()
        switchAgent(kind, persist = true)
    }

    /**
     * [persist] false (F4, a project's own engine): the engine runs for the open project but the app's engine (what other
     * projects use, Réglages) is not changed.
     */
    private fun switchAgent(kind: AgentKind, persist: Boolean) {
        if (_state.value.agentKind == kind) return
        if (_state.value.agentBusy) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_agent_before_switching)) }
            return
        }
        // RV-127 S2: a warm agy never outlives an engine switch. v2k: nor any other warm engine (Claude, dsh, ACP).
        antigravityRuntime.shutdownWarmSession()
        com.jarves.mh.runtime.WarmCliSessions.shutdownAll()
        val selectingInitialAgent = persist && !preferences.runtimeSetupComplete
        if (persist) preferences.agentKind = kind.stableId
        if (selectingInitialAgent) preferences.primaryAgentKind = kind.stableId
        _state.update { current ->
            preferences.saveProvider(current.provider, current.agentKind)
            val provider = preferences.loadProvider(vault, kind)
            current.copy(
                agentKind = kind,
                primaryAgentKind = if (selectingInitialAgent) kind else current.primaryAgentKind,
                provider = provider,
                activeApiKeyName = vault.list(provider.kind.name).firstOrNull(ApiKeyInfo::isActive)?.name,
                // Ping results belong to the previous agent; never leak them across.
                apiPingStatus = ApiPingStatus.IDLE,
                apiPingMessage = null,
            )
        }
        // 0.5 lane A: the chip follows the engine that runs next (Claude never shows Auto while it asks).
        _state.value.activeProject?.let { applyAgentSettingsForProject(it.id) }
    }

    fun startAntigravityLogin() {
        if (_state.value.agentInstalling != null || _state.value.agentBusy) return
        lastOpenedAntigravityAuthUrl = null
        viewModelScope.launch { antigravityAuthController.beginLogin() }
    }

    fun submitAntigravityCode(code: String) {
        runCatching { antigravityAuthController.submitCode(code) }
            .onFailure { error -> _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_submit_code_failed)) } }
    }

    fun logoutAntigravity() {
        // RV-127 S2: a parked agy holding the old sign-in must not write a refreshed token back after the sign-out.
        antigravityRuntime.shutdownWarmSession()
        viewModelScope.launch {
            runCatching { antigravityAuthController.logout() }
                .onFailure { error -> _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_sign_out_failed)) } }
        }
    }

    /** B4H2: an agent's task sets the saved model of its engine (Antigravity's or Gemini CLI's, [AgentEngineBridge.MODEL_ENGINES]). */
    internal fun setEngineModel(kind: AgentKind, model: String) {
        when (kind) {
            AgentKind.ANTIGRAVITY -> setAntigravityModel(model)
            AgentKind.GEMINI_CLI -> preferences.geminiCliModel = model
            else -> Unit
        }
    }

    /** B4H2: the saved model of [kind] ("" for an engine whose model Outlaw does not hold). */
    internal fun engineModel(kind: AgentKind): String = when (kind) {
        AgentKind.ANTIGRAVITY -> _state.value.antigravityModel
        AgentKind.GEMINI_CLI -> preferences.geminiCliModel
        else -> ""
    }

    fun setAntigravityModel(model: String) {
        preferences.antigravityModel = model
        // FL5: an id agy does not list is the person's own ("Modèle personnalisé…"): kept across syncs.
        if (_state.value.antigravityModels.isNotEmpty() && model !in _state.value.antigravityModels) preferences.antigravityCustomModel = model
        val modelEffort = antigravityEffortFromModel(model)
        if (modelEffort != null) preferences.antigravityEffort = modelEffort
        _state.update {
            it.copy(
                antigravityModel = model,
                antigravityEffort = antigravityEffectiveEffort(model, modelEffort ?: preferences.antigravityEffort),
            )
        }
        saveAgentSettingsForActiveProject()
    }

    fun setAntigravityEffort(effort: String) {
        if (effort !in com.jarves.mh.runtime.ANTIGRAVITY_EFFORTS) return
        val current = _state.value
        // FL5: a bare id with suffixed siblings (agy encodes effort in the id) takes the sibling.
        val matchingModel = com.jarves.mh.runtime.AgyEffort.variantFor(current.antigravityModel, effort, current.antigravityModels)
        if (current.antigravityModel.isNotBlank() &&
            !com.jarves.mh.runtime.AgyEffort.takesFlag(current.antigravityModel) &&
            matchingModel == null
        ) {
            _state.update { it.copy(toastMessage = str(R.string.vm_model_no_effort, str(agyEffortLabelRes(effort) ?: R.string.chat_effort))) }
            return
        }
        preferences.antigravityEffort = effort
        matchingModel?.let { preferences.antigravityModel = it }
        _state.update {
            it.copy(
                antigravityEffort = effort,
                antigravityModel = matchingModel ?: it.antigravityModel,
            )
        }
        saveAgentSettingsForActiveProject()
    }

    fun refreshAntigravityModels() = loadAntigravityModels(silent = false)

    // ---------------------------------------------------------------------------------------
    // v1 chat: plan mode, retry/edit, per-project model settings
    // ---------------------------------------------------------------------------------------

    /** Plan · Valider · Auto (B2): saved for the project (and as the default for new ones). */
    fun setAntigravityMode(mode: com.jarves.mh.harness.AgyMode) {
        // RV_UXB1 M1: a free chat is always « Demander »: the chip cannot move it to Auto or Plan, nor the default for new projects.
        if (_state.value.activeProject?.kind == ProjectKind.QUICK_PROJECT) {
            val fixed = com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER.agyMode
            _state.update { it.copy(antigravityMode = fixed, antigravityActMode = fixed) }
            return
        }
        preferences.antigravityMode = mode.key
        _state.update {
            it.copy(
                antigravityMode = mode,
                antigravityActMode = if (mode.isPlan) it.antigravityActMode else mode,
            )
        }
        saveAgentSettingsForActiveProject(explicitChoice = true)
    }

    /**
     * "Run this plan" (critique M2): a ONE-turn override. That turn runs outside plan mode (the
     * non-plan mode the person had: Auto, the only other mode today); the saved per-project mode
     * is never changed, so the next message is planned again.
     */
    fun runProposedPlan() {
        if (_state.value.agentBusy) return
        modeOverrideForNextSend = _state.value.antigravityActMode
        try {
            sendPrompt(str(R.string.chat_run_plan_prompt))
        } finally {
            modeOverrideForNextSend = null
        }
    }

    /** Set only around a sendPrompt call: the mode override the resulting turn (or its queue entry) carries. */
    private var modeOverrideForNextSend: com.jarves.mh.harness.AgyMode? = null


    // ---------------------------------------------------------------------------------------
    // Chats (0.4 L5): one ChatSession per chat; the view model routes the screen to the open one.
    // ---------------------------------------------------------------------------------------

    /** The chat on screen (null before a project opens). */
    internal val activeSession: com.jarves.mh.session.ChatSession? get() = sessions.active.value

    /** Per project, off by default: review every turn that changed files (model sheet). */
    private var projectAutoReview = false

    internal fun setProjectAutoReview(enabled: Boolean) {
        projectAutoReview = enabled
        sessions.all().forEach { it.setAutoReview(enabled) }
        saveAgentSettingsForActiveProject()
    }

    /** Shows [chatId] of [project]; a turn running in another chat keeps running in its session. */
    internal fun showChat(project: Project, chatId: String, messages: List<ChatMessage>? = null) {
        if (refusedWhileMoving(chatId)) return
        activeSession?.let { it.flush(); it.persistMessages() }
        _state.update { it.copy(activeChatId = chatId) }
        restore.chatShown(project.id, chatId)
        val session = sessions.open(project, chatId, messages)
        backgroundRuns.chatShown(chatId)
        session.setAutoReview(projectAutoReview)
        _state.update { it.copy(chat = session.state.value) }
        session.onShown()
        viewModelScope.launch {
            delay(300)
            sessions.drain()
        }
    }

    /** Running chat and queue badges, after any session change (and the background service, L5 step 2). */
    internal fun onSessionsChanged() {
        backgroundRuns.sessionsChanged(sessions.queuedCount)
        val running = sessions.running.value
        _state.update {
            it.copy(
                runningChatId = running?.chatId,
                queuedChatIds = sessions.queuedChatIds(it.activeProject?.id),
                chat = activeSession?.state?.value ?: it.chat,
            )
        }
    }

    /** Background runs (0.4 L5): which chat the foreground service works for, result notifications. */
    internal val backgroundRuns by lazy { BackgroundRuns(this) }

    /** H6a: the approval mode a turn starts in (persisted with its RunHost run; unknown = « Demander », never Auto). */
    internal fun runStartMode(projectId: String): com.jarves.mh.hooks.ProjectApprovalMode =
        runCatching { projectSettings.approvalMode(projectId, VmRunHost.modeEngineOf(_state.value.agentKind)) }
            .getOrDefault(com.jarves.mh.hooks.ProjectApprovalMode.DEMANDER)

    /** A turn started in [session]. */
    internal fun onTurnStarted(session: com.jarves.mh.session.ChatSession) {
        restore.turnStarted(session.project.id, session.chatId)
        backgroundRuns.turnStarted(session, sessions.queuedCount)
    }

    /** A turn ended in [session] (completed or not). */
    internal fun onTurnEnded(session: com.jarves.mh.session.ChatSession, completed: Boolean) {
        if (sessions.running.value.let { it == null || it === session }) restore.turnEnded()
        backgroundRuns.turnEnded(session, completed)
        groupTurnEnded?.invoke(session.project.id, session.chatId, completed)
    }

    /** "Autoriser" or "Plus tard" on the notification card (the system dialog is the screen's). */
    fun answerNotificationAsk() = backgroundRuns.notificationAskAnswered()

    /** A tap on a "Terminé / Échec · <chat>" notification: that chat, in its project. */
    fun openChatFromNotification(projectId: String, chatId: String) {
        val current = _state.value
        if (current.activeProject?.id != projectId) {
            val project = current.projects.firstOrNull { it.id == projectId } ?: return
            openProject(project)
        }
        val now = _state.value
        if (now.activeProject?.id != projectId) {
            // A run holds another project: this one opened read-only — on the mission that was tapped, not its
            // first chat (RV-N MUST 1).
            if (now.readOnlyProject?.id == projectId) switchReadOnlyChat(chatId)
            return
        }
        if (!now.workspaceVisible) _state.update { it.copy(workspaceVisible = true) }
        switchChat(chatId)
    }

    fun createChat() {
        tryCreateChat()
    }

    /**
     * 0.2.1 n°8 (a plugin's example requests): a NEW conversation — in the open project, else a free chat — opened with
     * [prompt] in its composer, NOT sent. False when it cannot be written (the toast says why).
     */
    fun createChatWithDraft(prompt: String): Boolean {
        val (projectId, chatId) = createAgentChat(_state.value.activeProject?.id, str(R.string.vm_new_chat)) ?: return false
        restore.store.saveDraft(chatId, prompt)
        openChatFromNotification(projectId, chatId)
        return true
    }

    /**
     * Code critic r8 M1: a new chat exists once its index entry is written. On a full disk that write throws; it used to
     * crash the app on the main thread (and lose a brief typed on the home or Poste). Now nothing is created and a toast
     * says why; false tells [startMission] the brief did not leave, so the composer keeps it. Never a chat kept in memory
     * without its index entry: the transcript writer would read it as deleted and drop its messages.
     */
    private fun tryCreateChat(): Boolean {
        val project = _state.value.activeProject ?: return false
        val chat = ProjectChat(title = str(R.string.vm_new_chat))
        val chats = listOf(chat) + _state.value.projectChats
        try {
            preferences.saveProjectChats(project.id, chats)
        } catch (e: java.io.IOException) {
            Log.w("Outlaw", "chat not created: ${e.javaClass.simpleName}")
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_chat)) }
            return false
        }
        _state.update { it.copy(projectChats = chats) }
        showChat(project, chat.id, listOf(welcomeChatMessage()))
        return true
    }

    /**
     * F5 (AUDIT A P1 #12): a chat of its own for an agent's routine, created without opening it — a new chat in
     * [projectId], or with no project a new free chat (its hidden container) named [title]. Null when it cannot be written
     * (the toast says why).
     */
    fun createAgentChat(projectId: String?, title: String): Pair<String, String>? {
        if (projectId == null) {
            val p = projectImport.newQuickContainer(title, withFirstChat = true) ?: run {
                _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_chat)) }
                return null
            }
            val chat = runCatching { preferences.loadProjectChats(p.id).firstOrNull() }.getOrNull() ?: return null
            return p.id to chat.id
        }
        val chat = ProjectChat(title = title)
        try {
            preferences.saveProjectChats(projectId, listOf(chat) + preferences.loadProjectChats(projectId))
        } catch (e: java.io.IOException) {
            Log.w("Outlaw", "agent chat not created: ${e.javaClass.simpleName}")
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_new_chat)) }
            return null
        }
        if (_state.value.activeProject?.id == projectId) _state.update { it.copy(projectChats = listOf(chat) + it.projectChats) }
        return projectId to chat.id
    }

    /** M12 drawer: purge a chat the user deleted, once its Undo window ended. Never the running chat. */
    fun deleteChat(chatId: String) {
        val current = _state.value
        val project = current.activeProject ?: return
        if (current.projectChats.none { it.id == chatId }) return
        if (sessions.running.value?.chatId == chatId) return
        // Code critics r7 S1 / r9 S2: on a full disk the chat is kept, listed and whole (its session too), and the person
        // is told; never an index written without its replacement chat, never a crash. Logs the class only.
        fun keep(why: String) {
            Log.w("Outlaw", "chat not deleted: $why")
            _state.update { it.copy(toastMessage = str(R.string.rob_storage_full_delete_chat)) }
        }
        if (current.activeChatId == chatId) {
            // The drawer already switched away; this covers a purge that arrives later (expired tombstone).
            val next = current.projectChats.filter { it.id != chatId }.maxByOrNull { it.updatedAtMillis }
            if (next != null) switchChat(next.id) else if (!tryCreateChat()) return keep("no replacement chat")
        }
        val chats = _state.value.projectChats.filter { it.id != chatId }
        try {
            preferences.saveProjectChats(project.id, chats)
        } catch (e: java.io.IOException) {
            return keep(e.javaClass.simpleName)
        }
        sessions.forget(chatId)
        sessions.dropQueued(project.id, chatId)
        restore.chatDeleted(chatId)
        preferences.deleteChatMessages(project.id, chatId)
        _state.update { it.copy(projectChats = chats) }
    }

    /** Opens another chat of the project, even while a turn runs (it keeps running in its own chat). */
    fun switchChat(chatId: String) {
        val current = _state.value
        val project = current.activeProject ?: return
        if (current.activeChatId == chatId) return
        if (current.projectChats.none { it.id == chatId }) return
        showChat(project, chatId)
    }

    /**
     * v21 (beta2 R2 code S9): the composer's key guard, held here so a message waiting on « Mettre dans le Coffre ? »
     * survives a rotation or a theme change. Memory only: never saved state, never disk.
     */
    val keyPasteGuard: com.jarves.mh.ui.connect.KeyPasteGuard by lazy { com.jarves.mh.ui.connect.KeyPasteGuard { sendPrompt(it) } }

    /** 0.1.1 J (perf audit P0-3): Outlaw's own memory reading, answered with the trim it amounts to (Android 14+ sends none). */
    fun probeMemory() {
        com.jarves.mh.runtime.MemoryProbe.read(getApplication())?.let(::onTrimMemory)
    }

    fun sendPrompt(prompt: String) {
        probeMemory()
        if (refusedWhileMoving(_state.value.activeChatId)) return
        // 0.1.1 groups: in a group's conversation every member answers the person's message, each in turn.
        val p = _state.value.activeProject?.id
        val c = _state.value.activeChatId
        if (p != null && c != null && groupRouter?.invoke(p, c, prompt) == true) return
        activeSession?.let { sendIn(it, prompt) }
    }

    /** 0.1.1 groups: set by the app — sends [prompt] to every member when [projectId]/[chatId] is a group's thread (true). */
    @Volatile internal var groupRouter: ((projectId: String, chatId: String, prompt: String) -> Boolean)? = null

    /** 0.1.1 groups: [prompt] in the chat on screen, around [wrap], on [engine] (one group member's turn). */
    internal fun sendToActiveChat(prompt: String, wrap: com.jarves.mh.model.PromptWrap?, engine: TurnEngine?): Boolean {
        if (refusedWhileMoving(_state.value.activeChatId)) return false
        return activeSession?.let { sendIn(it, prompt, wrap, engine) } ?: false
    }

    /** 0.2.4 group rooms: [prompt] in the chat [chatId] (open or not), around [wrap], on [engine] (one member's turn). */
    internal fun sendToChat(chatId: String, prompt: String, wrap: com.jarves.mh.model.PromptWrap?, engine: TurnEngine?): Boolean {
        if (refusedWhileMoving(chatId)) return false
        return sessions.session(chatId)?.let { sendIn(it, prompt, wrap, engine) } ?: false
    }

    /** 0.2.4 group rooms: set by the app — told when a turn ends in a chat (the room hands out the next member's turn). */
    @Volatile internal var groupTurnEnded: ((projectId: String, chatId: String, completed: Boolean) -> Unit)? = null

    /** F5 (AUDIT A P1 #22): [sendPrompt] that says whether the chat took it (an agent card shows « Validé » only then). */
    fun trySendPrompt(prompt: String): Boolean = trySendPrompt(prompt, null)

    /** B4.4 D: [wrap] goes to the engine around [prompt]; the bubble shows [prompt] only. */
    fun trySendPrompt(prompt: String, wrap: com.jarves.mh.model.PromptWrap?): Boolean {
        if (refusedWhileMoving(_state.value.activeChatId)) return false
        return activeSession?.let { sendIn(it, prompt, wrap) } ?: false
    }

    /** beta2 gauntlet R2 (code S6): a note for one chat (an agent's « mail sent ») lands there, whichever chat is open now. */
    fun sendPromptToChat(chatId: String, prompt: String) {
        if (refusedWhileMoving(chatId)) return
        sessions.session(chatId)?.let { sendIn(it, prompt) }
    }

    // ---- Lane N: Poste (home). The index, slot and asks live here only until lane H6 moves runs out of the view
    // model; PosteController itself depends on no Activity/ViewModel (ADR 0002), so a background runner can host it.

    internal val poste: com.jarves.mh.ui.poste.PosteController by lazy {
        com.jarves.mh.ui.poste.PosteController(
            context = getApplication(),
            scope = viewModelScope,
            sessions = sessions,
            slots = sessions.slots as com.jarves.mh.mission.RunSlots,
            projects = _state.map { s -> s.projects.map { com.jarves.mh.ui.poste.ProjectChip(it.id, it.name, free = it.kind == ProjectKind.QUICK_PROJECT) } }
                .distinctUntilChanged()
                .stateIn(viewModelScope, SharingStarted.Eagerly, _state.value.projects.map { com.jarves.mh.ui.poste.ProjectChip(it.id, it.name, free = it.kind == ProjectKind.QUICK_PROJECT) }),
            app = combine(_state, reachability.online, linuxBase.state) { s, online, linux ->
                com.jarves.mh.ui.poste.PosteController.AppSignals(
                    online = online,
                    upgradeAvailable = linux.upgradeAvailable,
                    blocked = s.antigravityAccountBlock != null,
                    activeProjectId = s.activeProject?.id,
                )
            }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, com.jarves.mh.ui.poste.PosteController.AppSignals()),
        )
    }

    /** Poste's « Te demande »: the live broker through lane A's mapper; taps are the broker's own card path. */
    internal val posteAsks: com.jarves.mh.ui.poste.BrokerApprovalPort by lazy {
        com.jarves.mh.ui.poste.BrokerApprovalPort(
            scope = viewModelScope,
            brokerFlow = poste.brokers,
            identity = {
                val s = _state.value
                val running = sessions.running.value
                com.jarves.mh.ui.approval.AgentIdentity(
                    preset = s.agentKind.title,
                    engine = s.agentKind.title,
                    model = s.antigravityModel,
                    mission = running?.let { r -> s.projectChats.firstOrNull { it.id == r.chatId }?.title } ?: running?.project?.name.orEmpty(),
                )
            },
            onOpenMission = { _ -> sessions.running.value?.let { openChatFromNotification(it.project.id, it.chatId) } },
        )
    }

    /**
     * Poste « Supprimer » once its Undo window is over (or an older tombstone found later): the mission's messages and
     * list entry go, in any project — not only the open one. Never the running mission.
     */
    fun purgeMission(projectId: String, chatId: String) {
        if (sessions.running.value?.chatId == chatId) return
        deletedMissions -= chatId
        heldForUndo.remove(chatId)
        purgeJobs.remove(chatId)?.cancel()
        // Its queued messages go with it (RV-N MUST 2): no ghost « En file » row, nothing stuck at the queue's head.
        sessions.dropQueued(projectId, chatId)
        poste.index.remove(chatId)
        if (_state.value.activeProject?.id == projectId) {
            deleteChat(chatId)
            viewModelScope.launch(Dispatchers.IO) { ChatIndexStore.forProject(getApplication<Application>().filesDir, projectId).forget(listOf(chatId)) }
            return
        }
        sessions.forget(chatId)
        restore.chatDeleted(chatId)
        viewModelScope.launch(Dispatchers.IO) {
            val chats = preferences.loadProjectChats(projectId)
            if (chats.any { it.id == chatId }) {
                preferences.saveProjectChats(projectId, chats.filter { it.id != chatId })
                preferences.deleteChatMessages(projectId, chatId)
            }
            ChatIndexStore.forProject(getApplication<Application>().filesDir, projectId).forget(listOf(chatId))
        }
    }

    /** Missions tombstoned in this process whose purge has not run yet (RV-N2 MUST 1): drain never starts them. */
    private val deletedMissions = mutableSetOf<String>()
    /** Their queued items, taken out of the queue at « Supprimer » and put back by Undo. */
    private val heldForUndo = mutableMapOf<String, List<QueuedFollowUp>>()
    /** One purge timer per mission (RV-N2 SHOULD 1): delete → Undo → delete restarts the window, never two timers. */
    private val purgeJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    internal fun isMissionDeleted(chatId: String): Boolean = chatId in deletedMissions
    internal fun purgeJobFor(chatId: String): kotlinx.coroutines.Job? = purgeJobs[chatId]

    /**
     * Poste « Supprimer »: hidden at once (tombstone), its queued run taken out of the queue at once so a run that
     * ends inside the Undo window cannot start it (RV-N2 MUST 1), and purged once the window is over.
     */
    /** Returns false (nothing happens, no Undo snackbar) for a mission whose run is live. */
    fun deleteMission(projectId: String, chatId: String): Boolean {
        // RV-N3 SHOULD 1: a mission that runs or is parked (it holds the slot) is never deleted under its run.
        if (sessions.running.value?.chatId == chatId || sessions.slots.holder == chatId) return false
        deletedMissions += chatId
        val taken = sessions.takeQueued(projectId, chatId)
        if (taken.isNotEmpty()) heldForUndo[chatId] = heldForUndo[chatId].orEmpty() + taken
        poste.mutateMeta(projectId) { it.markDeleted(chatId) }
        schedulePurge(projectId, chatId)
        return true
    }

    /** Undo of [deleteMission]: the tombstone goes, the timer is cancelled, the queued run is back in line. */
    fun undoDeleteMission(projectId: String, chatId: String) {
        purgeJobs.remove(chatId)?.cancel()
        deletedMissions -= chatId
        poste.mutateMeta(projectId) { it.restore(chatId) }
        val held = heldForUndo.remove(chatId).orEmpty()
        if (held.isNotEmpty()) {
            // RV-N3 SHOULD 3: back in its original place in the queue, not at the tail.
            sessions.restoreQueued(held)
            // The run it waited behind may have ended inside the window: it leaves now if nothing else runs.
            // RV-N3 SHOULD 2: the restored chat is preferred, so it drains even when another project is on screen.
            sessions.drain(preferred = sessions.session(chatId), anyChat = true)
        }
    }

    /**
     * The purge waits out the Undo window in the view model's scope, not in Poste's composition (RV-N SHOULD) —
     * leaving Poste, opening a mission or rotating no longer cancels it. Undo cancels the timer and clears the
     * tombstone; a cleared tombstone is never purged.
     */
    fun schedulePurge(projectId: String, chatId: String) {
        purgeJobs.remove(chatId)?.cancel()
        purgeJobs[chatId] = viewModelScope.launch {
            delay(ChatIndexStore.UNDO_WINDOW_MILLIS)
            val still = chatId in deletedMissions || withContext(Dispatchers.IO) {
                ChatIndexStore.forProject(getApplication<Application>().filesDir, projectId)[chatId].deleted
            }
            purgeJobs.remove(chatId)
            if (still) purgeMission(projectId, chatId)
        }
    }

    /** Deletes whose Undo window ended while the app was closed: purged when Poste opens (was the drawer's job). */
    fun purgeExpiredMissions() {
        val projectIds = _state.value.projects.map { it.id }
        viewModelScope.launch {
            val expired = withContext(Dispatchers.IO) {
                projectIds.flatMap { p -> ChatIndexStore.forProject(getApplication<Application>().filesDir, p).expiredTombstones().map { p to it } }
            }
            expired.forEach { (p, c) -> purgeMission(p, c) }
        }
    }

    /**
     * Poste composer / suggestion chip: a new mission (= a new chat) in [projectId], started with [brief].
     * Returns true when the brief really left (started or queued); false means it did not, the person was told why,
     * and the composer keeps the text (RV-N MUST 1: a brief is never lost).
     */
    fun startMission(projectId: String, rawBrief: String, attachments: List<Uri> = emptyList(), wrap: com.jarves.mh.model.PromptWrap? = null, engine: TurnEngine? = null): Boolean {
        // beta2 gauntlet M3: masked before anything is made of it (the chat's title, the brief), not only at sendIn.
        // hf2: [rawBrief] is what the person typed (the bubble, the title); [wrap] is an agent's brief, engine-only.
        val brief = keySafe(rawBrief)
        val text = brief.trim().ifEmpty { if (attachments.isNotEmpty()) str(R.string.l5_attachments_only_prompt) else "" }
        if (text.isEmpty()) return false
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return false
        val current = _state.value
        if (current.activeProject?.id != projectId && (current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning)) {
            // Another project holds the run: switching would only open this one read-only. Say so; keep the brief.
            val busyIn = current.activeProject?.name ?: current.projects.firstOrNull { p -> p.id == sessions.running.value?.project?.id }?.name.orEmpty()
            _state.update { it.copy(toastMessage = str(R.string.n_brief_kept_busy, busyIn)) }
            return false
        }
        // Refusals sendIn would give AFTER the new chat exists: checked first, so no empty mission is left behind.
        (sendRefusal() ?: terminalRefusal(projectId))?.let { reason ->
            _state.update { it.copy(toastMessage = reason) }
            return false
        }
        val previous = current.activeProject
        if (current.activeProject?.id != projectId) openProject(project)
        if (_state.value.activeProject?.id != projectId) return false
        if (!tryCreateChat()) {
            // Code critic r9 N1: a refused brief (full disk) leaves the person where they typed it, next to its kept text:
            // the project that was open stays open, and Poste stays on screen.
            if (previous != null && previous.id != projectId) openProject(previous)
            _state.update { it.copy(workspaceVisible = current.workspaceVisible) }
            return false
        }
        if (!_state.value.workspaceVisible) _state.update { it.copy(workspaceVisible = true) }
        val session = activeSession ?: return false
        return sendWithHomeAttachments(session, text, attachments, wrap, engine)
    }

    /**
     * UX-B S1 (chat-first): the Poste composer with no project. The brief starts a free chat: a quick project named after
     * the message, holding the one chat [ProjectImportController.createQuickProject] seeds, opened, and the brief sent there.
     * Same contract as [startMission]: true when the brief left (started or queued); false when it did not, the person was
     * told why, nothing was created, and the composer keeps the text.
     */
    fun startFreeChat(rawBrief: String, attachments: List<Uri> = emptyList(), wrap: com.jarves.mh.model.PromptWrap? = null, engine: TurnEngine? = null): Boolean {
        // beta2 gauntlet M3: masked first — the quick project is named after this text (a key never names a project).
        // hf2: named after what the person typed, never after an agent's [wrap] (engine-only).
        val brief = keySafe(rawBrief)
        val text = brief.trim().ifEmpty { if (attachments.isNotEmpty()) str(R.string.l5_attachments_only_prompt) else "" }
        if (text.isEmpty()) return false
        val current = _state.value
        if (current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning) {
            // Another project holds the guest: a new container would only open read-only. Say so; keep the brief.
            val busyIn = current.activeProject?.name ?: current.projects.firstOrNull { p -> p.id == sessions.running.value?.project?.id }?.name.orEmpty()
            _state.update { it.copy(toastMessage = str(R.string.n_brief_kept_busy, busyIn)) }
            return false
        }
        sendRefusal()?.let { reason ->
            _state.update { it.copy(toastMessage = reason) }
            return false
        }
        val project = projectImport.createQuickProject(title = text) ?: return false
        if (_state.value.activeProject?.id != project.id) return false
        if (!_state.value.workspaceVisible) _state.update { it.copy(workspaceVisible = true) }
        val session = activeSession ?: return false
        return sendWithHomeAttachments(session, text, attachments, wrap, engine)
    }

    /**
     * Outlaw 0.2 item 3 (« Créer une appli »): a new app from one description — a quick project holding the offline web
     * starter, opened, and the agent started on it with the builder brief (engine-only; the bubble is what was typed).
     */
    /** Outlaw 0.2 item 4: the open project's web app as a home-screen shortcut (Android asks to confirm). */
    fun pinWebAppToHome() {
        val project = _state.value.activeProject ?: return
        val app = getApplication<Application>()
        val ok = com.jarves.mh.ui.webapp.WebAppShortcut.workspaceFor(app, project.id) != null &&
            com.jarves.mh.ui.webapp.WebAppShortcut.pin(app, project.id, project.name)
        if (!ok) _state.update { it.copy(toastMessage = str(R.string.webapp_pin_unsupported)) }
    }

    fun createApp(rawDescription: String): Boolean {
        val text = keySafe(rawDescription).trim()
        if (text.isEmpty()) return false
        val current = _state.value
        if (current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning) {
            val busyIn = current.activeProject?.name ?: current.projects.firstOrNull { p -> p.id == sessions.running.value?.project?.id }?.name.orEmpty()
            _state.update { it.copy(toastMessage = str(R.string.n_brief_kept_busy, busyIn)) }
            return false
        }
        sendRefusal()?.let { reason ->
            _state.update { it.copy(toastMessage = reason) }
            return false
        }
        val project = projectImport.createWebApp(title = text) ?: return false
        if (_state.value.activeProject?.id != project.id) return false
        if (!_state.value.workspaceVisible) _state.update { it.copy(workspaceVisible = true) }
        val session = activeSession ?: return false
        return sendIn(session, text, com.jarves.mh.runtime.AppBuilder.wrap())
    }

    /**
     * Guest 2026-10-24 (« the same composer on the home, attach from the first message »): the files picked on the home
     * are copied into the brand-new chat (the chat composer's own [addChatAttachments] path), then the brief leaves with
     * them. With no files it is [sendIn] as before.
     */
    private fun sendWithHomeAttachments(session: com.jarves.mh.session.ChatSession, text: String, attachments: List<Uri>, wrap: com.jarves.mh.model.PromptWrap? = null, engine: TurnEngine? = null): Boolean {
        if (attachments.isEmpty()) return sendIn(session, text, wrap, engine)
        val project = _state.value.activeProject ?: return false
        viewModelScope.launch {
            val added = withContext(Dispatchers.IO) {
                attachments.take(MAX_ATTACHMENTS_PER_MESSAGE).mapNotNull { uri ->
                    runCatching { copyChatAttachment(project, session.chatId, uri) }.getOrNull()
                }
            }
            session.update { it.copy(pendingAttachments = it.pendingAttachments + added) }
            if (added.size < attachments.size) _state.update { it.copy(toastMessage = str(R.string.vm_attach_failed)) }
            if (added.isNotEmpty()) refreshProjectFiles()
            sendIn(session, text, wrap, engine)
        }
        return true
    }

    /**
     * RV_UXB3 SHOULD 2: the one writer of the projects list, from any thread. It reads the list at write time, one save at
     * a time, so an older snapshot can never land after a newer one (a background container vs a main-thread rename).
     */
    private val projectsWriteLock = Any()
    internal fun persistProjects() {
        synchronized(projectsWriteLock) { preferences.saveProjects(_state.value.projects) }
    }

    /** Code critic r9 S1: the same write, checked (a new project is refused when the list cannot reach the disk). */
    internal fun persistProjectsNow(): Boolean =
        synchronized(projectsWriteLock) { preferences.saveProjectsNow(_state.value.projects) }

    /** RV_UXB3 SHOULD 1: chats whose move is running. Open, send and resend refuse them until the move ends. */
    internal val movingChatIds: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    private fun refusedWhileMoving(chatId: String?): Boolean {
        if (chatId == null || chatId !in movingChatIds) return false
        _state.update { it.copy(toastMessage = str(R.string.uxb_chat_moving)) }
        return true
    }

    /**
     * UX-B S4 (chat-first): attaches a resting conversation to a project ([toProjectId]) or to nothing (null: it becomes
     * a free chat of its own, always « Demander »). Refused out loud while it runs, waits in the queue, asks, or its last
     * turn is still being saved (RV_UXB2 SHOULD 1), and while another run holds the guest if it is the open chat. Every
     * disk read and write runs off the main thread (RV_UXB2 SHOULD 3; [ConversationMover]). Its attachments go with it
     * (D-UXB10-1); a free chat’s container left with no chat goes, or becomes a project of its own when files remain.
     * Returns false when it is refused; a chat that cannot be found or moved ends on the « Rien n’a été perdu » toast,
     * and a failed move puts it back in Récent (RV_UXB2 SHOULD 4).
     */
    fun attachChat(chatId: String, fromProjectId: String, toProjectId: String?): Boolean {
        val cur = _state.value
        val from = cur.projects.firstOrNull { it.id == fromProjectId } ?: return false
        if (toProjectId == fromProjectId) return false
        if (toProjectId == null && from.kind == ProjectKind.QUICK_PROJECT) return false
        val chosen = toProjectId?.let { id -> cur.projects.firstOrNull { it.id == id && it.kind == ProjectKind.PROJECT } ?: return false }
        val guestHeld = cur.agentBusy || cur.projectTerminalRunning || cur.androidBuildRunning
        val summary = poste.index.get(chatId)
        val working = sessions.running.value?.chatId == chatId || chatId in movingChatIds ||
            sessions.session(chatId)?.let { it.hasPendingWork() || it.resendInFlight } == true ||
            summary?.state?.holdsSlot == true || (cur.activeChatId == chatId && guestHeld)
        val queued = chatId in sessions.queuedChatIds(fromProjectId)
        val busy = working || queued
        val asking = summary?.pendingAskId != null
        if (busy || asking) {
            // RV_UXB3 NIT 5: a chat that only waits its turn is not « still working ».
            val why = when {
                working -> R.string.uxb_attach_busy
                queued -> R.string.uxb_attach_queued
                else -> R.string.uxb_attach_asking
            }
            _state.update { it.copy(toastMessage = str(why)) }
            return false
        }
        movingChatIds.add(chatId) // RV_UXB3 SHOULD 1: until the move ends (success, failure or cancel)
        val openChats = cur.projectChats.takeIf { cur.activeProject?.id == fromProjectId }
        val wasOpen = cur.activeChatId == chatId && cur.activeProject?.id == fromProjectId
        if (wasOpen) activeSession?.flush()
        sessions.forget(chatId)
        poste.index.remove(chatId)
        val filesDir = getApplication<Application>().filesDir
        viewModelScope.launch {
            try {
                val chat = (openChats ?: withContext(Dispatchers.IO) { preferences.loadProjectChats(fromProjectId) }).firstOrNull { it.id == chatId }
                val target = when {
                    chat == null -> null
                    chosen != null -> chosen
                    else -> withContext(Dispatchers.IO) { projectImport.newQuickContainer(chat.title, withFirstChat = false) }
                }
                val moved = target != null && withContext(Dispatchers.IO) {
                    ConversationMover.move(filesDir, preferences, chatId, fromProjectId, target.id).also { ok ->
                        // D-UXB10-1: its attachments follow; if they cannot, they stay whole in the old place (a free chat's
                        // container holding them is then kept as a project, see dropEmptyFreeContainer).
                        // RV_UXB3 NIT 2: said out loud when they stay behind.
                        if (ok && runCatching { ConversationMover.moveAttachments(projectWorkspaceRoot(from), projectWorkspaceRoot(target), chatId) }.isFailure) {
                            _state.update { it.copy(toastMessage = str(R.string.uxb_attach_files_kept)) }
                        }
                    }
                }
                if (!moved) {
                    if (chosen == null && target != null) dropEmptyFreeContainer(target.id)
                    summary?.let { poste.index.upsert(it) } // RV_UXB2 SHOULD 4: still where it was, still in Récent
                    // Code critic r9 N2: a free chat's container refused (full disk) says why, not the generic wording.
                    val why = if (chat != null && chosen == null && target == null) R.string.rob_storage_full_move else R.string.uxb_attach_failed
                    _state.update { it.copy(toastMessage = str(why)) }
                    return@launch
                }
                movingChatIds.remove(chatId) // moved: it opens in its new place
                val active = _state.value.activeProject?.id
                if (wasOpen) {
                    openProject(target)
                    if (_state.value.activeProject?.id == target.id) switchChat(chatId)
                } else if (active != null && (active == fromProjectId || active == target.id)) {
                    val reloaded = withContext(Dispatchers.IO) { preferences.loadProjectChats(active) }
                    _state.update { it.copy(projectChats = reloaded) }
                }
                if (from.kind == ProjectKind.QUICK_PROJECT) dropEmptyFreeContainer(from.id)
            } finally {
                movingChatIds.remove(chatId)
            }
        }
        return true
    }

    /**
     * UX-B S4: a free chat’s container with no chat left goes (never the open one). D-UXB10-1 (RV_UXB2 SHOULD 2): when
     * files of its own remain, it is never orphaned: it becomes a project named after the chat, still « Demander »
     * (stored before the change), listed in Projets with its files.
     */
    private suspend fun dropEmptyFreeContainer(projectId: String) {
        val p = _state.value.projects.firstOrNull { it.id == projectId && it.kind == ProjectKind.QUICK_PROJECT } ?: return
        if (_state.value.activeProject?.id == projectId) return
        val workspace = File(getApplication<Application>().filesDir, "workspaces/$projectId")
        val (hasChats, hasFiles) = withContext(Dispatchers.IO) {
            preferences.loadProjectChats(projectId).isNotEmpty() to
                workspace.listFiles().orEmpty().any { it.name != ".claude" && it.name != ".claude.json" && !((it.name == "attachments" || it.name == ".outlaw") && it.walkTopDown().none { f -> f.isFile }) }
        }
        if (hasChats) return
        if (!hasFiles) {
            deleteProject(p.id)
            return
        }
        // RV_UXB3 NIT 6: settings, kind and list are written together even if the move's scope is cancelled meanwhile.
        withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
            projectSettings.save(p.id, projectSettings.load(p.id) ?: com.jarves.mh.data.ProjectAgentSettings())
            _state.update { s -> s.copy(projects = s.projects.map { if (it.id == p.id) it.copy(kind = ProjectKind.PROJECT) else it }) }
            persistProjects()
        }
    }

    /**
     * RV-N2 SHOULD 2: the project's own terminal command holds the guest and the brief would START now (nothing to
     * queue behind): sendIn would refuse (or park it offline) after createChat, leaving an empty Draft mission per attempt. Same toast.
     */
    private fun terminalRefusal(projectId: String): String? {
        val app = _state.value
        if (app.activeProject?.id != projectId || !app.projectTerminalRunning) return null
        // RV-N3 SHOULD 4: offline, the brief queues until the network is back (as before), it is not refused.
        if (!reachability.online.value) return null
        // Behind a run or a build the brief queues as before; otherwise it is refused out loud and kept.
        return if (sessions.anyBusy || app.androidBuildRunning) null else str(R.string.an_wait_terminal_then_send)
    }

    /** Why a send cannot leave right now (the toast), or null. Shared by [sendIn] and [startMission]. */
    private fun sendRefusal(): String? {
        val app = _state.value
        return when {
            linuxBase.isRunning -> str(R.string.l04_linux_upgrade_wait)
            app.agentKind == AgentKind.ANTIGRAVITY && !app.agyReady -> {
                // agy may already hold a valid credential: let agy confirm it instead of asking again.
                if (antigravityAuthController.hasOfficialCredential()) loadAntigravityModels(silent = true)
                str(R.string.vm_antigravity_signin_before_task)
            }
            app.agentKind == AgentKind.DEEPSEEK_HARNESS && app.provider.kind == ProviderKind.CLAUDE -> str(R.string.vm_dsh_claude_unsupported)
            else -> null
        }
    }

    /**
     * The composer, "Corriger" and "Run this plan" all send here: sign-in, queue, one turn at a time.
     * Returns true when the message started or was queued; false when it was refused (a toast says why).
     */
    internal fun sendIn(session: com.jarves.mh.session.ChatSession, rawPrompt: String, rawWrap: com.jarves.mh.model.PromptWrap? = null, engine: TurnEngine? = null): Boolean {
        if (refusedWhileMoving(session.chatId)) return false
        val app = _state.value
        sendRefusal()?.let { reason ->
            _state.update { it.copy(toastMessage = reason) }
            return false
        }
        val attachments = session.state.value.pendingAttachments
        if (rawPrompt.isBlank() && attachments.isEmpty()) return false
        // 0.2.0 S4: « moins d’idées » / « plus d’idées » / « stop les idées » set how often agents propose something.
        com.jarves.mh.outlaw.agents.Ideas.levelFrom(rawPrompt)?.let { com.jarves.mh.outlaw.agents.Ideas.setLevel(getApplication(), it) }
        // 0.2.0 Q3: writing while an approval card is open closes it as a refusal (the run journal records it).
        if (session.supersedeApproval()) _state.update { it.copy(toastMessage = str(R.string.v020_approval_superseded)) }
        val prompt = keySafe(rawPrompt)
        // hf2: an agent's brief is masked too (memory notes could carry a key), part by part, and travels beside the text.
        val wrap = rawWrap?.map(::keySafe)
        val queued = prompt.trim().ifBlank { str(R.string.l5_attachments_only_prompt) }
        when (com.jarves.mh.harness.SendGate.decide(
            online = reachability.online.value,
            busy = sessions.busyFor(session) || app.androidBuildRunning,
        )) {
            com.jarves.mh.harness.SendGate.Decision.QUEUE_WHILE_BUSY -> {
                val behind = if (sessions.enqueue(session, queued, attachments, modeOverrideForNextSend, wrap, engine)) sessions.waitingBehind(session) else null
                // F5 S7: queued because a routine holds this engine's bridge: say so (one session per bridge).
                val routine = !sessions.anyBusy && sessions.routineHoldsEngine()
                // 0.1.1 groups: the next member's turn waiting behind the first is the group working, not a queued message.
                if (wrap?.silent != true) _state.update { it.copy(toastMessage = if (routine) str(R.string.f5_chat_engine_busy) else behind?.let { title -> str(R.string.l5_queued_behind_chat, title) } ?: str(R.string.an_follow_up_queued)) }
                return true
            }
            com.jarves.mh.harness.SendGate.Decision.QUEUE_UNTIL_ONLINE -> {
                // Offline, the queued card itself says "waiting for the network"; no toast on top.
                sessions.enqueue(session, queued, attachments, modeOverrideForNextSend, wrap, engine)
                reachability.recheck()
                return true
            }
            com.jarves.mh.harness.SendGate.Decision.START_NOW -> Unit
        }
        if (app.projectTerminalRunning) {
            _state.update { it.copy(toastMessage = str(R.string.an_wait_terminal_then_send)) }
            return false
        }
        // B4.4 group fix: a group member's or a delegate's message starts on its own engine; the person's own message on
        // theirs again. A switch that did not happen (an engine busy installing) never starts the turn on the wrong one.
        if (!useTurnEngine(engine)) {
            _state.update { it.copy(toastMessage = str(R.string.vm_stop_agent_before_switching)) }
            return false
        }
        session.startPrompt(prompt, attachments, modeOverride = modeOverrideForNextSend, wrap = wrap)
        return true
    }

    /** A short message to the person (the app's one toast line). */
    internal fun toast(text: String) { _state.update { it.copy(toastMessage = text) } }

    /** B4.4 group fix: switch to [engine] (and its model) before a member's turn; Outlaw's own switch, it stays chosen. */
    internal fun useTurnEngine(engine: TurnEngine?): Boolean = turnEngines.use(engine)

    /** B4.4 (code review MUST 2): per-turn engine models of group members, never saved. */
    @Volatile internal var agyModelOverride: String? = null
    @Volatile internal var geminiModelOverride: String? = null

    // Lazy: selectAgent may run before this line's place in the constructor order.
    private val turnEngines by lazy { TurnEngineKeeper(
        currentKind = { _state.value.agentKind },
        switchTo = { kind -> switchAgent(kind, persist = false) },
        setModelOverride = { engine, model ->
            when (engine) {
                AgentKind.ANTIGRAVITY -> agyModelOverride = model
                AgentKind.GEMINI_CLI -> geminiModelOverride = model
                else -> Unit
            }
        },
    ) }

    fun steerQueuedFollowUp(id: String) {
        if (sessions.steeringToFollowUp) return
        val selected = sessions.moveToFront(id) ?: return
        _state.update { it.copy(toastMessage = str(R.string.an_steering_to_follow_up)) }
        val running = sessions.running.value
        when {
            running != null && running.chatId == selected.chatId -> {
                sessions.steeringToFollowUp = true
                viewModelScope.launch { activeRuntime().stopActiveSession() }
            }
            // Another chat's turn: this message goes first once it ends.
            running != null -> Unit
            _state.value.androidBuildRunning -> {
                sessions.steeringToFollowUp = true
                cancelAndroidBuild()
            }
            else -> sessions.drain(preferred = selected.chatId?.let(sessions::session))
        }
    }

    fun removeQueuedFollowUp(id: String) = sessions.remove(id)

    fun retryLastPrompt() = resendLast(null)

    fun editLastPrompt(text: String) = resendLast(text)

    /**
     * 2.0.0-beta2 gauntlet M3: the last line of defence for keys. Every composer (chat, Poste, agent card, group, edit)
     * reaches the engine through [sendIn] or [resendLast]; a key-shaped value is masked here even when no
     * KeyPasteGuard dialog ran on that path, and the person is told where keys belong. Pure masking: nothing is stored.
     */
    private fun keySafe(text: String): String {
        val safe = com.jarves.mh.outlaw.connect.KeyDetector.redact(text)
        if (safe != text) _state.update { it.copy(toastMessage = str(R.string.cb2_key_masked_toast)) }
        return safe
    }

    /** Edit / Retry (critique B1): see ChatSession.resend; nothing else may run meanwhile. */
    private fun resendLast(replacement: String?) {
        if (refusedWhileMoving(_state.value.activeChatId)) return
        val session = activeSession ?: return
        val app = _state.value
        if (sessions.anyBusy || app.androidBuildRunning || app.projectTerminalRunning) return
        if (app.agentKind == AgentKind.ANTIGRAVITY && !app.agyReady) {
            _state.update { it.copy(toastMessage = str(R.string.vm_antigravity_signin_before_task)) }
            return
        }
        session.resend(replacement?.let { keySafe(it) })
    }

    /** Garder: the file (or every waiting file when [path] is null) stays as the agent left it. */
    fun keepTurnChanges(messageId: String, path: String?) = activeSession?.keepTurnChanges(messageId, path)

    /** Annuler: the file (or all of the turn's files) back as before the turn. */
    fun revertTurnChanges(messageId: String, path: String?) = activeSession?.revertTurnChanges(messageId, path)

    /** Rétablir (undo of Annuler). */
    fun reapplyTurnChanges(messageId: String, path: String?) = activeSession?.reapplyTurnChanges(messageId, path)

    /** The unified diff of one file of a turn (for the viewer). */
    suspend fun loadTurnFileDiff(messageId: String, path: String): List<com.jarves.mh.model.DiffLine> =
        activeSession?.loadTurnFileDiff(messageId, path).orEmpty()

    /** "Relancer en Auto" (Valider watchdog), step 1: the confirm dialog's data. */
    fun rerunStalledTurnInAuto() = activeSession?.rerunStalledTurnInAuto()

    /** "Attendre": hides the stalled card. */
    fun dismissReviewStall() = activeSession?.dismissReviewStall()

    /** 1.0 memory (0.4 L8): "Messages précédents" pages older messages of the open chat back in from disk. */
    fun loadOlderMessages() { activeSession?.loadOlder() }

    /** After Android killed the app mid-task: same agy conversation, asked to pick up where it stopped. */
    fun resumeInterruptedTask() {
        val session = activeSession ?: return
        val app = _state.value
        if (sessions.anyBusy) return
        if (app.agentKind == AgentKind.ANTIGRAVITY && !app.agyReady) {
            _state.update { it.copy(toastMessage = str(R.string.vm_antigravity_signin_before_task)) }
            return
        }
        session.resumeInterruptedTask(str(R.string.l5_resume_prompt), droppedPrompt = str(R.string.agycut_resume_prompt))
    }

    /** Runs the check now, from the sheet or the "Verify" action; no auto-fix on a manual run. */
    fun runVerifyNow() = activeSession?.runVerifyNow()

    /** Puts the project files back as they were just before [messageId] ran (0.3 checkpoints). */
    fun restoreCheckpoint(messageId: String) {
        val app = _state.value
        if (sessions.anyBusy || app.androidBuildRunning || app.projectTerminalRunning) return
        activeSession?.restoreCheckpoint(messageId)
    }

    /** F5 (AUDIT A P0 #2): « Annuler la restauration » — same guards as [restoreCheckpoint]. */
    fun undoRestore() {
        val app = _state.value
        if (sessions.anyBusy || app.androidBuildRunning || app.projectTerminalRunning) {
            _state.update { it.copy(toastMessage = str(R.string.fm_busy)) }
            return
        }
        activeSession?.undoRestore()
    }

    fun dismissRestoreUndo() = activeSession?.dismissRestoreUndo()

    fun answerApproval(approved: Boolean) = activeSession?.answerApproval(approved)

    /**
     * 2.2 « Supprimer l’agent » (code critic B1 R2 M3 + S2): archives the agent on this ViewModel's scope — a screen that
     * closes right after cannot cancel the write — then runs [onDone] on the main thread (the list re-reads).
     */
    fun archiveAgent(agentId: String, onDone: () -> Unit = {}) = archiveAgentWith(agentId, ::stopIn, onDone)

    /**
     * Brief R4: Supprimer lives on the agent page (not in its chat's header, which stopped the open chat first), so the
     * archive stops every running chat of this agent itself — a deleted agent never keeps working. Code critic B1 R5 S3:
     * the chats are stopped BEFORE the archive is written (the old order wrote first), and only this agent's chats.
     */
    internal fun archiveAgentWith(agentId: String, stop: (com.jarves.mh.session.ChatSession) -> Unit, onDone: () -> Unit = {}) {
        val filesDir = getApplication<Application>().filesDir
        viewModelScope.launch {
            val store = com.jarves.mh.ui.myagents.agentStore(filesDir)
            val chats = kotlinx.coroutines.withContext(Dispatchers.IO) { com.jarves.mh.outlaw.agents.AgentChats.of(store.all().filter { it.id == agentId }) }
            sessions.all().filter { it.chatId in chats }.forEach(stop)
            kotlinx.coroutines.withContext(Dispatchers.IO) { store.archive(agentId) }
            onDone()
        }
    }

    fun stopTask() {
        activeSession?.let(::stopIn)
    }

    /**
     * 0.2.0 D3: the agent page's « Arrêter » — the same stop as the chat's (each running chat of this agent ends its turn
     * and drops its queue); nothing is archived. [onDone] runs on the main thread once they were asked to stop.
     */
    fun stopAgent(agentId: String, onDone: () -> Unit = {}) {
        val filesDir = getApplication<Application>().filesDir
        viewModelScope.launch {
            val store = com.jarves.mh.ui.myagents.agentStore(filesDir)
            val chats = kotlinx.coroutines.withContext(Dispatchers.IO) { com.jarves.mh.outlaw.agents.AgentChats.of(store.all().filter { it.id == agentId }) }
            sessions.all().filter { it.chatId in chats }.forEach(::stopIn)
            onDone()
        }
    }

    /** Stop in [session]: its turn ends and its queued messages go (other chats keep theirs). */
    internal fun stopIn(session: com.jarves.mh.session.ChatSession) {
        if (!session.stop()) return
        sessions.steeringToFollowUp = false
        sessions.clearQueue(session)
    }

    internal val projectSettings by lazy {
        // UX-B S2: a free chat (QUICK_PROJECT container) is always « Demander » and its mode cannot be changed.
        com.jarves.mh.data.ProjectSettingsRepository(preferences) { id -> _state.value.projects.any { it.id == id && it.kind == ProjectKind.QUICK_PROJECT } }
    }

    /** A2: [projectId]'s approval mode from the ONE store (ProjectSettingsRepository.approvalMode), for every engine. */
    internal fun approvalsFor(projectId: String): com.jarves.mh.hooks.ProjectApprovalMode =
        projectSettings.approvalMode(projectId, com.jarves.mh.hooks.ModeMigration.Engine.OTHER)

    /**
     * Approvals rework (Guest 2026-10-26 10:18Z): the level the broker applies to [projectId] (Prudent / Auto / Libre).
     * [agentOverride] is the running agent's own level, when the agents lane sets one ([com.jarves.mh.hooks.ApprovalLevelOverrides]).
     */
    internal fun approvalLevelFor(projectId: String, agentOverride: com.jarves.mh.hooks.ApprovalLevel? = null): com.jarves.mh.hooks.ApprovalLevel =
        projectSettings.approvalLevel(projectId, preferences.approvalLevelGlobal, agentOverride)

    internal fun approvalChoiceFor(projectId: String): com.jarves.mh.hooks.ApprovalChoice =
        projectSettings.approvalChoice(projectId, preferences.approvalLevelGlobal)

    /** The person picked [choice] for [projectId] in Réglages › Approbations; agy's hook follows at once. */
    internal fun setProjectApprovalChoice(projectId: String, choice: com.jarves.mh.hooks.ApprovalChoice, followDefault: Boolean = false) {
        projectSettings.setApprovalChoice(projectId, choice, System.currentTimeMillis(), followDefault)
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { toolBackends.applyApprovalMode(projectId) } }
    }

    /** A2: « Demander · 3 · Auto · 1 » over every project (Réglages › Projets et approbations). */
    internal fun approvalCounts(): Map<com.jarves.mh.hooks.ProjectApprovalMode, Int> =
        projectSettings.approvalCounts(projectsTabList(_state.value.projects).map { it.id })

    private val _libreWarnFor = MutableStateFlow<String?>(null)
    /** A project whose engine « Auto » pick waits on the one-time Libre warning (code critic B1 R2 S3); null = none. */
    internal val libreWarnFor: StateFlow<String?> = _libreWarnFor.asStateFlow()

    /** The Libre warning was answered: [ok] = « J’ai compris » (Libre is set, the warning is not shown again); else nothing changes. */
    internal fun answerLibreWarning(ok: Boolean) {
        val id = _libreWarnFor.value ?: return
        _libreWarnFor.value = null
        if (com.jarves.mh.hooks.LibreWarningGate.onWarningAnswer(ok) != com.jarves.mh.hooks.LibreWarningGate.Step.SET_LIBRE) return
        preferences.approvalLibreWarned = true
        setProjectApprovalChoice(id, com.jarves.mh.hooks.ApprovalChoice.LIBRE)
    }

    /** A2: the person picked [mode] for [projectId] (stored as an explicit choice); agy's hook follows at once. */
    internal fun setProjectApprovals(projectId: String, mode: com.jarves.mh.hooks.ProjectApprovalMode) {
        // Approvals rework: an « Auto » pick here is the old engine Auto; it is now Libre with the approval hook kept.
        // Code critic B1 R2 S3: Libre is never set without the one-time Libre warning (its honest limits) being seen first.
        if (mode == com.jarves.mh.hooks.ProjectApprovalMode.AUTO) {
            if (com.jarves.mh.hooks.LibreWarningGate.onEngineAutoPick(preferences.approvalLibreWarned) == com.jarves.mh.hooks.LibreWarningGate.Step.SHOW_WARNING) {
                _libreWarnFor.value = projectId; return
            }
            return setProjectApprovalChoice(projectId, com.jarves.mh.hooks.ApprovalChoice.LIBRE)
        }
        projectSettings.setApprovalMode(projectId, mode, System.currentTimeMillis())
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { toolBackends.applyApprovalMode(projectId) } }
    }

    /** 0.5 lane A (REVIEW_A item 6): migration, chip derivation and save rules live in ui/approval/ModeChipController. */
    internal val modeChips by lazy {
        com.jarves.mh.ui.approval.ModeChipController(
            projectSettings,
            com.jarves.mh.hooks.ModeMigrationStore(File(getApplication<Application>().filesDir, "outlaw/mode-migration.json")),
            onModesChanged = { _state.value.activeProject?.let { applyAgentSettingsForProject(it.id) } },
        )
    }

    init {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { modeChips.migrate(preferences.loadProjects()) }
                .onFailure { Log.w("MainViewModel", "mode migration failed; Claude still reads unchosen Auto as Demander", it) }
        }
    }

    /**
     * [explicitChoice]: the person picked the mode (chip) — stored with `actModeChosenAt`. Otherwise a chip value that
     * is only derived ([com.jarves.mh.hooks.EffectiveMode]) is never written back as a choice.
     */
    private fun saveAgentSettingsForActiveProject(explicitChoice: Boolean = false) {
        val project = _state.value.activeProject ?: return
        val current = _state.value
        val (modeToStore, actToStore) = modeChips.toStore(project.id, current.agentKind, current.antigravityMode, current.antigravityActMode, explicitChoice)
        projectSettings.save(
            project.id,
            com.jarves.mh.data.ProjectAgentSettings(
                model = current.antigravityModel,
                effort = current.antigravityEffort,
                mode = modeToStore,
                actMode = actToStore,
                actModeChosenAt = if (explicitChoice) System.currentTimeMillis() else null,
                verifyEnabled = current.verifyEnabled,
                // v21 (v2i open item): a command carrying a key is never written to the project's settings in clear; the
                // last key-free command stays on disk (the typed one is kept in memory for this session — see
                // sessionVerifyCommands — and runs with its key masked in the chat).
                verifyCommand = keyFreeVerifyCommand(current.verifyCommand) ?: keyFreeVerifyCommand(projectSettings.load(project.id)?.verifyCommand).orEmpty(),
                autoReview = projectAutoReview,
            ),
        )
        // REVIEW_A2 R1: an explicit pick may store a safer act mode than the screen held; « Exécuter le plan » reads it.
        if (explicitChoice && actToStore != current.antigravityActMode) _state.update { it.copy(antigravityActMode = actToStore) }
        // Critic B1 R1 S2: the engine's own « Auto » picked on the chip would run WITHOUT the approval hook (no hard-deny,
        // no protected files) until the next start's migration. It becomes Libre at once (« Demander » + Libre: the hook
        // stays on and only the hard-deny list and protected files stop it); a free chat takes Auto, its ceiling.
        if (explicitChoice && (modeToStore == com.jarves.mh.harness.AgyMode.AUTO || actToStore == com.jarves.mh.harness.AgyMode.AUTO)) {
            val choice = if (projectSettings.freeChat(project.id)) com.jarves.mh.hooks.ApprovalChoice.AUTO else com.jarves.mh.hooks.ApprovalChoice.LIBRE
            setProjectApprovalChoice(project.id, choice)
        }
    }

    /** The command trimmed, or null when it carries a key (such a command is never written to disk). */
    private fun keyFreeVerifyCommand(command: String?): String? =
        command?.trim()?.takeUnless { com.jarves.mh.outlaw.connect.KeyDetector.containsKey(it) }

    /**
     * v21 (critic R1 S2/S3/S6): the verify command as typed, per project, in memory only — a command carrying a key is
     * never saved, yet it is what the field shows and what runs until the app process ends (a project reopen or a
     * modes reload no longer swaps it for the key-free one on disk).
     */
    private val sessionVerifyCommands = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Model, effort and mode are remembered per project (PRD: "mémorisé par projet"). */
    @androidx.annotation.VisibleForTesting
    internal fun applyAgentSettingsForProject(projectId: String) {
        // A pending debounced write lands first, in its own project (critic R1 S3).
        flushPendingVerifyCommand()
        val loaded = projectSettings.load(projectId)
        // v21 (critic R1 S2): a key already saved in clear by 2.0 is scrubbed from disk on first load; it stays this
        // session's command in memory so nothing the person set up stops working mid-session.
        val saved = if (loaded != null && com.jarves.mh.outlaw.connect.KeyDetector.containsKey(loaded.verifyCommand)) {
            sessionVerifyCommands.putIfAbsent(projectId, loaded.verifyCommand)
            loaded.copy(verifyCommand = "").also { runCatching { projectSettings.save(projectId, it) } }
        } else loaded
        projectAutoReview = saved?.autoReview ?: false
        sessions.all().forEach { it.setAutoReview(projectAutoReview) }
        _state.update { current ->
            // 0.5 lane A: the chip shows the mode the next run actually uses (ModeChipController.chip).
            val (chipMode, chipAct) = modeChips.chip(projectId, current.agentKind)
            if (saved == null) {
                return@update current.copy(antigravityMode = chipMode, antigravityActMode = chipAct)
            }
            val model = saved.model?.takeIf { current.antigravityModels.isEmpty() || it in current.antigravityModels }
                ?: current.antigravityModel
            current.copy(
                antigravityModel = model,
                antigravityEffort = antigravityEffectiveEffort(model, saved.effort ?: preferences.antigravityEffort),
                antigravityMode = chipMode,
                antigravityActMode = chipAct,
                verifyEnabled = saved.verifyEnabled,
                verifyCommand = sessionVerifyCommands[projectId] ?: saved.verifyCommand,
            )
        }
    }

    /**
     * Runs `agy models` in PRoot and keeps the live list (persisted with a timestamp).
     * [silent] refreshes (sign-in, app start) report problems in the model picker only, never as toasts.
     */
    internal fun loadAntigravityModels(silent: Boolean) {
        if (_state.value.antigravityModelsLoading || !installer.isAgentInstalled(AgentKind.ANTIGRAVITY)) return
        _state.update { it.copy(antigravityModelsLoading = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = runCatching {
                val runtime = installer.installedRuntime()
                val workspace = File(getApplication<Application>().filesDir, "workspaces/antigravity-models").apply { mkdirs() }
                val process = installer.process(
                    runtime.proot,
                    runtime.rootfs,
                    workspace,
                    agyKeys.launchEnvironment(),
                    listOf(com.jarves.mh.runtime.RuntimeInstaller.AGY_GUEST_PATH, "models"),
                    guestWorkspacePath = "/workspace/antigravity-models",
                    emulateHardLinks = false,
                )
                val deadline = SystemClock.elapsedRealtime() + ANTIGRAVITY_MODELS_TIMEOUT_MS
                while (process.isAlive && SystemClock.elapsedRealtime() < deadline) delay(50)
                if (process.isAlive) {
                    process.destroy()
                    com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "status", "agy models: no answer in ${ANTIGRAVITY_MODELS_TIMEOUT_MS / 1000} s (slow network?)")
                    error(str(R.string.vm_antigravity_list_models_failed))
                }
                val exitCode = process.waitFor()
                val output = (process as? NativeSpawnProcess)?.outputFile?.readTailText(MAX_PROCESS_OUTPUT_BYTES).orEmpty()
                com.jarves.mh.runtime.AgentDiagnostics.log(
                    getApplication(),
                    "status",
                    "agy models: exit $exitCode, credential file present: ${antigravityAuthController.hasOfficialCredential()}\n" +
                        sanitizeTerminalOutput(output).trim().takeLast(1_500),
                )
                val models = com.jarves.mh.runtime.AntigravityModelParser.parse(sanitizeTerminalOutput(output))
                check(exitCode == 0 || models.isNotEmpty()) { str(R.string.vm_antigravity_list_models_failed) }
                check(models.isNotEmpty()) { str(R.string.vm_antigravity_no_models) }
                models
            }
            withContext(Dispatchers.Main) {
                result.onSuccess { models ->
                    // FL6: a list read on the Gemini key says nothing about the Google account.
                    if (!_state.value.agyKey.active) {
                        antigravityAuthController.markSignedInFromEvidence("agy models listed ${models.size} models")
                    }
                }
                result.onFailure { error ->
                    if (error is com.jarves.mh.runtime.AntigravityModelParser.SignInRequiredException &&
                        _state.value.antigravityAuth.status == AntigravityAuthStatus.SIGNED_IN &&
                        !_state.value.agyKey.active
                    ) {
                        // agy itself says the account is signed out: that is the only signal that signs out.
                        com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "status", "agy says: please sign in -> signed out")
                        antigravityAuthController.invalidateSession(str(R.string.hci_agy_session_expired))
                    }
                }
                _state.update { current ->
                    result.fold(
                        onSuccess = { models ->
                            val preferred = antigravityModelWithEffort(
                                current.antigravityModel,
                                current.antigravityEffort,
                            )?.takeIf(models::contains)
                            // FL5: a model no longer listed as is (bare id gone, only its -low/-medium/-high
                            // variants listed) stays in its family instead of jumping to the first model.
                            val selected = preferred
                                ?: current.antigravityModel.takeIf(models::contains)
                                ?: current.antigravityModel.takeIf { it.isNotBlank() && it == preferences.antigravityCustomModel }
                                ?: com.jarves.mh.runtime.AgyEffort.familyVariant(current.antigravityModel, current.antigravityEffort.ifBlank { preferences.antigravityEffort }, models)
                                ?: models.first()
                            val selectedEffort = antigravityEffortFromModel(selected) ?: preferences.antigravityEffort
                            val now = System.currentTimeMillis()
                            preferences.antigravityModel = selected
                            preferences.antigravityEffort = selectedEffort
                            preferences.antigravityModelsCache = models
                            preferences.antigravityModelsFetchedAt = now
                            current.copy(
                                antigravityModelsLoading = false,
                                antigravityModels = models,
                                antigravityModelsError = null,
                                antigravityModelsFetchedAt = now,
                                antigravityModel = selected,
                                antigravityEffort = antigravityEffectiveEffort(selected, selectedEffort),
                            )
                        },
                        onFailure = { error ->
                            val message = if (error is com.jarves.mh.runtime.AntigravityModelParser.SignInRequiredException) {
                                str(R.string.hci_antigravity_sign_in_for_models)
                            } else {
                                error.message ?: str(R.string.vm_antigravity_models_load_failed)
                            }
                            current.copy(
                                antigravityModelsLoading = false,
                                antigravityModelsError = message,
                                toastMessage = if (silent) current.toastMessage else message,
                            )
                        },
                    )
                }
            }
        }
    }

    /**
     * At app start (AGY-FIX): keep the Antigravity CLI on the pinned build (AgyPin) — never Google's
     * newest. Reinstalls the pin when another version or a swapped binary is found (in the background,
     * never during a running task), then refreshes the live model list.
     */
    private fun refreshAntigravityAtStartup() {
        if (!installer.isAgentInstalled(AgentKind.ANTIGRAVITY)) return
        viewModelScope.launch {
            val current = installer.installedAgentVersions()[AgentKind.ANTIGRAVITY]
            if (!_state.value.agentBusy && _state.value.agentUpdating == null && _state.value.agentInstalling == null) {
                val repairing = current != com.jarves.mh.runtime.AgyPin.VERSION
                if (repairing) _state.update { it.copy(agyAutoUpdating = true) }
                val pinned = withContext(Dispatchers.IO) { runCatching { installer.enforceAgyPin() } }
                val action = pinned.getOrNull()
                com.jarves.mh.runtime.AgentDiagnostics.log(
                    getApplication(), "agy",
                    when {
                        pinned.isFailure -> "pin ${com.jarves.mh.runtime.AgyPin.VERSION} check failed (installed $current): ${pinned.exceptionOrNull()?.message}"
                        action == com.jarves.mh.runtime.AgyPin.Action.REINSTALL -> "pinned build restored by Outlaw at startup: $current -> ${com.jarves.mh.runtime.AgyPin.VERSION}"
                        else -> "pin ${com.jarves.mh.runtime.AgyPin.VERSION}: $action (installed $current)"
                    },
                )
                val restored = action == com.jarves.mh.runtime.AgyPin.Action.REINSTALL
                _state.update {
                    it.copy(
                        agyAutoUpdating = false,
                        installedAgentVersions = installer.installedAgentVersions(),
                        agentUpdates = it.agentUpdates - AgentKind.ANTIGRAVITY,
                        // OUTLAW 0.2.2 F (Guest's screenshot: « Antigravity CLI remis sur sa version fixée » mid-turn, unasked): this
                        // runs at app start, in the background, and a turn can start while it runs — so it never shows a
                        // message. A plain line is said only after the person's own action (AgyPinNotice).
                        toastMessage = AgyPinNotice.toast(restored, userAction = false)?.let { res -> str(res) } ?: it.toastMessage,
                    )
                }
            }
            if (_state.value.agyReady ||
                preferences.antigravitySignedIn ||
                antigravityAuthController.hasOfficialCredential()
            ) {
                loadAntigravityModels(silent = true)
            }
        }
    }


    // Reference phone: itel P55+ (4 GB real RAM). Below ~6 GB, agy and OpenCode never run together
    // unless the user explicitly opens OpenCode while an agent works; OpenCode stops after a few
    // minutes in background on every device.
    private val lowMemoryDevice: Boolean = runCatching {
        val info = android.app.ActivityManager.MemoryInfo()
        (getApplication<Application>().getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager)
            .getMemoryInfo(info)
        info.totalMem in 1 until LOW_MEMORY_TOTAL_BYTES
    }.getOrDefault(true)
    private var openCodeBackgroundStopJob: kotlinx.coroutines.Job? = null

    /** Activity went to background: OpenCode is stopped after [OPENCODE_BACKGROUND_STOP_MS]. */
    fun onAppBackgrounded() {
        backgroundRuns.appVisible(false, _state.value.activeChatId)
        toolBackends.appVisible(false)
        if (_state.value.openCodeServer.status == com.jarves.mh.runtime.OpenCodeServerStatus.STOPPED) return
        openCodeBackgroundStopJob?.cancel()
        openCodeBackgroundStopJob = viewModelScope.launch {
            delay(if (lowMemoryDevice) OPENCODE_BACKGROUND_STOP_LOW_MEMORY_MS else OPENCODE_BACKGROUND_STOP_MS)
            withContext(Dispatchers.IO) { com.jarves.mh.runtime.OpenCodeWebServer.stop(getApplication()) }
        }
    }

    fun onAppForegrounded() {
        backgroundRuns.appVisible(true, _state.value.activeChatId.takeIf { _state.value.workspaceVisible })
        toolBackends.appVisible(true)
        openCodeBackgroundStopJob?.cancel()
        openCodeBackgroundStopJob = null
        com.jarves.mh.runtime.OpenCodeWebServer.checkAlive()
        // FL5: back from Google's verification page: a verified account may list more models.
        if (com.jarves.mh.harness.AgyVerifyReturn.takeReturned() && _state.value.agentKind == AgentKind.ANTIGRAVITY) {
            com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "status", "back from account verification: model sync")
            loadAntigravityModels(silent = true)
        }
    }

    /** Memory pressure while an agent is working: OpenCode goes first. */
    fun onCriticalMemory() {
        val server = _state.value.openCodeServer.status
        if (_state.value.agentBusy && server != com.jarves.mh.runtime.OpenCodeServerStatus.STOPPED) {
            stopOpenCodeServer()
            _state.update { it.copy(toastMessage = str(R.string.hci_opencode_paused_memory)) }
        }
    }

    private fun watchAgentRunsForMemory() {
        viewModelScope.launch {
            _state.map { it.agentBusy }.distinctUntilChanged().collect { running ->
                if (running && lowMemoryDevice &&
                    _state.value.openCodeServer.status != com.jarves.mh.runtime.OpenCodeServerStatus.STOPPED
                ) {
                    withContext(Dispatchers.IO) { com.jarves.mh.runtime.OpenCodeWebServer.stop(getApplication()) }
                    _state.update { it.copy(toastMessage = str(R.string.hci_opencode_paused_memory)) }
                }
            }
        }
    }

    suspend fun discoverModels(profile: ProviderProfile, secret: String): ModelDiscoveryResult {
        val key = secret.ifBlank { vault.get(profile.kind.name).orEmpty() }
        val result = providerApi.discoverModels(profile.baseUrl, key, providerProtocolForAgent(profile, _state.value.agentKind))
        // P2 (RV-P M1): the discovered list is kept per provider, so « Moteurs » and the picker show the same real models.
        if (result is ModelDiscoveryResult.Success && result.models.isNotEmpty()) {
            preferences.saveDiscoveredModels(profile.kind, result.models)
            _state.update { it.copy(discoveredModels = it.discoveredModels + (profile.kind to result.models)) }
        }
        return result
    }

    /** v2i: [message] with [key] (the provider key that was sent) and any secret-shaped token masked. */
    internal fun maskProviderKey(message: String, key: String): String {
        val withoutKey = if (key.length >= 6) message.replace(key, "••••") else message
        return com.jarves.mh.outlaw.context.SecretRedaction.redact(withoutKey)
    }

    /** P2: the picker's « Actualiser » — the same discovery as « Moteurs », with the active provider and its saved key. */
    fun refreshProviderModels() {
        val profile = _state.value.provider
        if (_state.value.providerModelsLoading) return
        _state.update { it.copy(providerModelsLoading = true, providerModelsError = null) }
        viewModelScope.launch {
            val result = runCatching { discoverModels(profile, "") }.getOrElse { ModelDiscoveryResult.Failure(it.message ?: it.javaClass.simpleName) }
            _state.update {
                it.copy(
                    providerModelsLoading = false,
                    // v2i security: the provider may echo the key it refused (« invalid api key: … »); mask the exact key
                    // at the source, then every secret shape (the sheet masks again before showing it).
                    providerModelsError = (result as? ModelDiscoveryResult.Failure)?.let { f ->
                        maskProviderKey(f.providerMessage ?: f.message, vault.get(profile.kind.name).orEmpty())
                    },
                )
            }
        }
    }

    suspend fun validateProvider(
        profile: ProviderProfile,
        secret: String,
        models: List<com.jarves.mh.network.DiscoveredModel>,
    ): ConnectionValidation {
        val key = secret.ifBlank { vault.get(profile.kind.name).orEmpty() }
        return providerApi.validate(
            profile.baseUrl,
            profile.model,
            key,
            providerProtocolForAgent(profile, _state.value.agentKind),
            models,
            profile.openRouterProviderOrder,
            profile.openRouterAllowFallbacks,
        )
    }

    /**
     * Background check at startup/after setup. Skips Claude subscriptions: their test boots Claude
     * Code (about a minute of heavy work on older phones), so it only runs when the user taps Test.
     */
    private fun autoPingApi() {
        val profile = _state.value.provider
        if (_state.value.agentKind == AgentKind.CLAUDE_CODE && profile.kind == ProviderKind.CLAUDE) return
        pingApi()
    }

    fun pingApi() {
        if (_state.value.agentKind == AgentKind.ANTIGRAVITY) {
            testAntigravityConnection()
            return
        }
        val profile = _state.value.provider
        if (_state.value.agentKind == AgentKind.CLAUDE_CODE && profile.kind == ProviderKind.CLAUDE) {
            testClaudeSubscription(profile)
            return
        }
        if (profile.baseUrl.isBlank() || profile.model.isBlank()) return
        if (_state.value.apiPingStatus == ApiPingStatus.PINGING) return
        _state.update { it.copy(apiPingStatus = ApiPingStatus.PINGING, apiPingMessage = str(R.string.vm_ping_sending)) }
        viewModelScope.launch {
            val key = vault.get(profile.kind.name).orEmpty()
            val result = providerApi.validate(
                profile.baseUrl,
                profile.model,
                key,
                providerProtocolForAgent(profile, _state.value.agentKind),
                emptyList(),
                profile.openRouterProviderOrder,
                profile.openRouterAllowFallbacks,
            )
            when (result) {
                is ConnectionValidation.Success -> _state.update {
                    it.copy(apiPingStatus = ApiPingStatus.OK, apiPingMessage = str(R.string.vm_ping_success))
                }
                is ConnectionValidation.Failure -> _state.update {
                    it.copy(apiPingStatus = ApiPingStatus.FAILED, apiPingMessage = result.message)
                }
            }
        }
    }

    /** Claude subscriptions have no HTTP endpoint to ping, so ask Claude Code itself for a one-word reply. */
    private fun testClaudeSubscription(profile: ProviderProfile) {
        if (_state.value.apiPingStatus == ApiPingStatus.PINGING) return
        _state.update { it.copy(apiPingStatus = ApiPingStatus.PINGING, apiPingMessage = str(R.string.vm_claude_hello)) }
        viewModelScope.launch {
            runCatching { claudeRuntime.hello(profile) }
                .onSuccess {
                    _state.update { it.copy(apiPingStatus = ApiPingStatus.OK, apiPingMessage = str(R.string.vm_claude_working)) }
                }
                .onFailure { error ->
                    _state.update {
                        it.copy(
                            apiPingStatus = ApiPingStatus.FAILED,
                            apiPingMessage = error.message?.replace(Regex("\\s+"), " ")?.trim()?.take(240)
                                ?: str(R.string.vm_unknown_error),
                        )
                    }
                }
        }
    }

    /** Sends a tiny hello to the agy CLI to prove it actually answers. Silent timeout inside. */
    fun testAntigravityConnection() {
        if (_state.value.agentKind != AgentKind.ANTIGRAVITY) return
        if (_state.value.apiPingStatus == ApiPingStatus.PINGING) return
        if (!_state.value.agyReady) {
            _state.update {
                it.copy(
                    apiPingStatus = ApiPingStatus.FAILED,
                    apiPingMessage = str(R.string.vm_antigravity_needs_signin),
                )
            }
            return
        }
        _state.update { it.copy(apiPingStatus = ApiPingStatus.PINGING, apiPingMessage = str(R.string.vm_antigravity_hello)) }
        viewModelScope.launch {
            val result = runCatching { antigravityRuntime.hello() }
            result.onSuccess {
                _state.update {
                    it.copy(
                        apiPingStatus = ApiPingStatus.OK,
                        apiPingMessage = str(R.string.vm_antigravity_working),
                        antigravityAccountBlock = null,
                    )
                }
                accountRefusals = 0
            }.onFailure { error ->
                val failure = com.jarves.mh.runtime.agyFailureOf(error)
                if (failure.reason == com.jarves.mh.model.StopReason.ACCOUNT_NOT_ELIGIBLE) {
                    // FL5: agy's whole words (with the link), never cut; never signs out by itself.
                    val raw = failure.raw.ifBlank { failure.message }
                    _state.update {
                        it.copy(
                            apiPingStatus = ApiPingStatus.FAILED,
                            apiPingMessage = raw,
                            antigravityAccountBlock = nextAccountBlock(raw),
                            agyKey = agyKeyAfterRefusal(it.agyKey),
                        )
                    }
                    com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "status", "hello refused (account not eligible): $raw")
                    return@onFailure
                }
                _state.update {
                    it.copy(apiPingStatus = ApiPingStatus.FAILED, apiPingMessage = helloFailureMessage(error.message.orEmpty()))
                }
            }
        }
    }

    private fun helloFailureMessage(raw: String): String {
        val value = raw.replace(Regex("\\s+"), " ").trim()
        return when {
            value.contains("not installed", true) -> str(R.string.vm_antigravity_cli_missing)
            value.contains("sign-in", true) || value.contains("not signed in", true) ||
                value.contains("authentication", true) -> str(R.string.vm_antigravity_reconnect)
            value.contains("did not answer", true) -> str(R.string.vm_antigravity_no_answer)
            value.isBlank() -> str(R.string.vm_antigravity_no_answer)
            // FL5: agy's words are never cut (the Agent screen folds them behind "Afficher tout").
            else -> value
        }
    }

    private var accountCheckJob: kotlinx.coroutines.Job? = null

    /**
     * FL5: one tiny real `agy -p` turn ("Reply with exactly: ok", cheapest listed model, 30 s) after a
     * sign-in. Google's refusal shows the account card at once; anything else is only logged.
     * Skippable ([skipAccountCheck]); never signs out.
     */
    fun runAccountCheck() {
        if (_state.value.agentKind != AgentKind.ANTIGRAVITY || accountCheckJob?.isActive == true) return
        // FL6: in Gemini key mode a probe would test the key, not the Google account.
        if (_state.value.agyKey.active) return
        accountCheckJob = viewModelScope.launch {
            _state.update { it.copy(antigravityAccountChecking = true) }
            try {
                // The model list is being fetched right now; wait for it a little (never long).
                kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                    while (_state.value.antigravityModelsLoading) kotlinx.coroutines.delay(250L)
                }
                val model = com.jarves.mh.runtime.AgyEffort.cheapestModel(_state.value.antigravityModels)
                val result = runCatching { antigravityRuntime.hello(timeoutMillis = 30_000L, modelOverride = model) }
                result.onSuccess {
                    accountRefusals = 0
                    preferences.agyAccountRefused = false
                    _state.update { it.copy(antigravityAccountBlock = null) }
                    com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "status", "account check ok (${model ?: "default model"})")
                }.onFailure { error ->
                    if (error is kotlinx.coroutines.CancellationException) throw error
                    val failure = com.jarves.mh.runtime.agyFailureOf(error)
                    com.jarves.mh.runtime.AgentDiagnostics.log(getApplication(), "status", "account check: ${failure.reason}: ${failure.raw.ifBlank { failure.message }}")
                    if (failure.reason == com.jarves.mh.model.StopReason.ACCOUNT_NOT_ELIGIBLE) {
                        val raw = failure.raw.ifBlank { failure.message }
                        _state.update {
                            it.copy(
                                antigravityAccountBlock = nextAccountBlock(raw),
                                agyKey = agyKeyAfterRefusal(it.agyKey),
                                apiPingStatus = ApiPingStatus.FAILED,
                                apiPingMessage = raw,
                            )
                        }
                    }
                }
            } finally {
                _state.update { it.copy(antigravityAccountChecking = false) }
            }
        }
    }

    /** FL5: a real turn went through: the account card goes away. */
    internal fun noteAccountWorks() {
        accountRefusals = 0
        preferences.agyAccountRefused = false
        if (_state.value.antigravityAccountBlock != null) _state.update { it.copy(antigravityAccountBlock = null) }
    }

    /**
     * 0.4.1 N-M2: Google's refusals in a row since the last turn or check that went through. From
     * the second one (another account, or "J'ai vérifié, réessayer" failed) the card leads with the
     * Gemini API key. Switching accounts does not reset it: the same refusal on another account is
     * exactly when the key is the way out.
     */
    private var accountRefusals = 0

    private fun nextAccountBlock(raw: String): com.jarves.mh.harness.AgyAccountBlock {
        // AGY-FIX: remembered across sign-out and restarts, so the Gemini key route stays open (not collapsed).
        preferences.agyAccountRefused = true
        return com.jarves.mh.harness.AgyAccountErrors.blockOf(raw, repeated = ++accountRefusals >= 2)
    }

    /** FL5: "Passer" on the account check. */
    fun skipAccountCheck() {
        accountCheckJob?.cancel()
        accountCheckJob = null
        _state.update { it.copy(antigravityAccountChecking = false) }
    }

    /** FL5: a chat turn met Google's account refusal; the Agent screen shows the same card. Never signs out. */
    internal fun noteAccountNotEligible(raw: String) {
        _state.update { it.copy(antigravityAccountBlock = nextAccountBlock(raw), agyKey = agyKeyAfterRefusal(it.agyKey)) }
    }

    /**
     * FL5 "Changer de compte": the person's own explicit choice, so signing out is allowed here
     * (0.1.2 rule: never automatically). Signs out, then opens Google's sign-in for another account.
     */
    fun switchAntigravityAccount(onlyWhenInUse: Boolean = false) {
        // S1b (RV-S1 MUST 1): from « Moteurs » the Google sign-in (URL + code) is drawn only in Antigravity's own section,
        // i.e. while Antigravity is the engine in use. Never sign the person out with no way on screen to sign back in:
        // the screen makes Antigravity the engine first, and if that was refused (a turn still running) nothing happens.
        if (onlyWhenInUse && _state.value.agentKind != AgentKind.ANTIGRAVITY) return
        antigravityRuntime.shutdownWarmSession() // RV-127 S2
        viewModelScope.launch {
            val out = runCatching { antigravityAuthController.logout() }
            out.onFailure { error -> _state.update { it.copy(toastMessage = error.message ?: str(R.string.vm_sign_out_failed)) } }
            if (out.isSuccess) {
                _state.update { it.copy(antigravityAccountBlock = null, apiPingStatus = ApiPingStatus.IDLE, apiPingMessage = null) }
                antigravityAuthController.beginLogin()
            }
        }
    }

    fun openProject(project: Project) {
        activeSession?.flush()
        val current = _state.value
        if (current.activeProject?.id == project.id) {
            _state.update {
                it.copy(
                    workspaceVisible = true,
                    readOnlyProject = null,
                    readOnlyProjectChats = emptyList(),
                    readOnlyChatId = null,
                    readOnlyMessages = emptyList(),
                )
            }
            return
        }
        if (current.agentBusy || current.projectTerminalRunning || current.androidBuildRunning) {
            val chats = preferences.loadProjectChats(project.id).ifEmpty {
                listOf(ProjectChat(title = str(R.string.vm_main_chat)))
            }
            val chat = chats.first()
            _state.update {
                it.copy(
                    readOnlyProject = project,
                    readOnlyProjectChats = chats,
                    readOnlyChatId = chat.id,
                    readOnlyMessages = preferences.loadRecentMessages(project.id, chat.id).messages,
                )
            }
            return
        }
        // Another project's chats close first (nothing runs there: checked above).
        if (current.activeProject != null) sessions.closeAll()
        configureBridgeRoots(project.id, project.rootPath)
        val terminal = terminal.loadProjectTerminal(project)
        val suggestedRoot = if (project.rootPath.isBlank()) detectNestedProjectRoot(project) else null
        val chats = preferences.loadProjectChats(project.id).ifEmpty {
            listOf(ProjectChat(title = str(R.string.vm_main_chat))).also {
                // Code critic r7 S1: on a full disk this ran on the main thread, unguarded (a crash at every open, and at
                // every launch restoring this project). The chat opens anyway; an index that lists no chat answers
                // « unknown » to the transcript writer, which keeps its messages, and the first send writes the index.
                try {
                    preferences.saveProjectChats(project.id, it)
                } catch (e: java.io.IOException) {
                    Log.w("Outlaw", "chat list not saved: ${e.javaClass.simpleName}")
                }
            }
        }
        val activeChat = restore.chatToOpen(project, chats.map { it.id })?.let { id -> chats.firstOrNull { it.id == id } } ?: chats.first()
        restore.projectOpened(project)
        // Code critic r6 M1: through the session host, like every other chat open: a chat whose newest snapshot is not on
        // disk yet (full disk) opens on that snapshot and keeps it, and cards still on their way are shown. The host also
        // gives the C9 notice when the chat file could not be read.
        val msgs = sessionHost.loadMessages(project.id, activeChat.id).ifEmpty { listOf(welcomeChatMessage()) }
        val androidBuild = androidBuild.loadAndroidBuildRecord(project.id)
        _state.update {
            it.copy(
                activeProject = project,
                workspaceVisible = true,
                readOnlyProject = null,
                readOnlyProjectChats = emptyList(),
                readOnlyChatId = null,
                readOnlyMessages = emptyList(),
                projectChats = chats,
                workspaceFiles = emptyList(),
                androidProjectDetected = false,
                filesLoading = true,
                projectTerminalLines = terminal.lines,
                projectTerminalLiveOutput = "",
                projectTerminalRunning = false,
                projectTerminalCwd = terminal.cwd,
                projectTerminalCommand = null,
                projectTerminalDraft = null,
                pendingTerminalCommand = null,
                suggestedProjectRoot = suggestedRoot,
                previewReady = false,
                previewUrl = null,
                androidBuildRunning = false,
                androidBuildPhase = androidBuild.phase,
                androidBuildAction = androidBuild.action,
                androidBuildStage = androidBuild.stage,
                androidBuildIssues = androidBuild.issues,
                androidBuildMessage = androidBuild.message,
                androidBuildLog = androidBuild.log,
                androidBuildStartedAtMillis = androidBuild.startedAtMillis,
                androidBuildFinishedAtMillis = androidBuild.finishedAtMillis,
                androidBuildApkPath = androidBuild.apkPath,
                androidBuildApkSizeBytes = androidBuild.apkSizeBytes,
                androidBuildRecentDurationsMillis = androidBuild.recentDurationsMillis,
            )
        }
        // F4 (audit C #35): the project's own engine when it has one, else the app's engine (nothing runs: checked above).
        com.jarves.mh.ui.projects.ProjectEngines.toUse(projectSettings.engine(project.id), preferences.agentKind, _state.value.installedAgentVersions.keys)?.let { kind ->
            if (kind != _state.value.agentKind) switchAgent(kind, persist = false)
        }
        applyAgentSettingsForProject(project.id)
        showChat(project, activeChat.id, msgs)
        refreshDetectedVerifyCommand()
        refreshProjectFiles()
    }

    /**
     * [autoDeleteEmpty]: the 0.4 Home path deleted a project left with no message and no file. From a mission back
     * to Poste it is false (RV-N SHOULD): "create a project, go back to Poste to type the brief" is the normal flow.
     */
    fun closeProject(autoDeleteEmpty: Boolean = true) {
        activeSession?.flush()
        sessions.all().forEach { it.cancelSideWork() }
        val active = _state.value.activeProject
        if (_state.value.openCodeServer.projectId == active?.id &&
            _state.value.openCodeServer.status != com.jarves.mh.runtime.OpenCodeServerStatus.STOPPED
        ) stopOpenCodeServer()
        activeSession?.persistMessages()
        if (_state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) {
            _state.update {
                it.copy(
                    workspaceVisible = false,
                    toastMessage = when {
                        it.agentBusy -> str(R.string.vm_task_continues_background)
                        it.androidBuildRunning -> str(R.string.an_build_continues_background)
                        else -> str(R.string.vm_terminal_continues_background)
                    },
                )
            }
            return
        }

        if (active != null && autoDeleteEmpty) {
            // Code critic r5 S1(a): asked BEFORE any disk read. A save settling between the two reads is then on disk (read
            // after) or still held here (asked before), never in neither; an op settles only after its save returned.
            val heldByWriter = sessionHost.transcriptHoldsUserMessage(active.id)
            val chats = preferences.loadProjectChats(active.id)
            val userMessages = chats.sumOf { preferences.loadMessages(active.id, it.id).count { m -> m.fromUser } }
            val workspaceDir = File(getApplication<Application>().filesDir, "workspaces/${active.id}")
            val userFiles = if (workspaceDir.isDirectory) {
                // C12: stop at the first user file instead of counting the whole tree.
                if (workspaceDir.walkTopDown().any { file ->
                        file.isFile && !file.name.startsWith(".claude") && file.name != ".pocket-dev-stacks.json"
                    }
                ) 1 else 0
            } else 0

            // C9: an unreadable chat file is not an empty chat: such a project is never deleted.
            // Code critic r3 N6 / r4 M1: nor is one holding a message of the person's the writer has not saved yet (queued,
            // or unsaved on a full disk). The welcome-only snapshot persistMessages just queued above does not count.
            if (userMessages == 0 && userFiles == 0 && !_state.value.agentBusy && !_state.value.projectTerminalRunning &&
                !preferences.hasDamagedChatData(active.id) && !heldByWriter
            ) {
                // Unused empty project; delete immediately so it does not clutter the project list.
                _state.update { current -> current.copy(projects = current.projects.filterNot { it.id == active.id }) }
                persistProjects()
                sessionHost.forgetTranscripts(active.id) // code critic r4 N1: its queued welcome is not written back
                viewModelScope.launch(Dispatchers.IO) {
                    workspaceDir.deleteRecursively()
                    terminal.terminalHistoryFile(active.id).delete()
                    preferences.deleteProjectChats(active.id)
                }
            }
        }

        restore.projectClosed()
        _state.update {
            it.copy(
                activeProject = null,
                workspaceVisible = false,
                projectChats = emptyList(),
                activeChatId = null,
                workspaceFiles = emptyList(),
                androidProjectDetected = false,
                filesLoading = false,
                runningChatId = null,
                projectTerminalLines = emptyList(),
                projectTerminalLiveOutput = "",
                projectTerminalRunning = false,
                projectTerminalCwd = "/workspace",
                projectTerminalCommand = null,
                projectTerminalDraft = null,
                pendingTerminalCommand = null,
                suggestedProjectRoot = null,
                previewReady = false,
                previewUrl = null,
            )
        }
        sessions.closeAll()
    }

    fun closeReadOnlyProject() {
        _state.update {
            it.copy(
                readOnlyProject = null,
                readOnlyProjectChats = emptyList(),
                readOnlyChatId = null,
                readOnlyMessages = emptyList(),
            )
        }
    }

    fun switchReadOnlyChat(chatId: String) {
        val project = _state.value.readOnlyProject ?: return
        if (_state.value.readOnlyProjectChats.none { it.id == chatId }) return
        _state.update {
            it.copy(
                readOnlyChatId = chatId,
                readOnlyMessages = preferences.loadRecentMessages(project.id, chatId).messages,
            )
        }
    }

    fun activateReadOnlyProject() {
        if (_state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        val project = _state.value.readOnlyProject ?: return
        closeReadOnlyProject()
        openProject(project)
    }

    fun consumeToast() = _state.update { it.copy(toastMessage = null) }

    fun renameProject(projectId: String, newName: String) {
        val clean = newName.replace(Regex("\\s+"), " ").trim().take(60)
        if (clean.isBlank()) return
        _state.update { current ->
            val projects = current.projects.map { project ->
                if (project.id == projectId) project.copy(name = clean) else project
            }
            val active = current.activeProject?.let { project ->
                if (project.id == projectId) project.copy(name = clean) else project
            }
            current.copy(projects = projects, activeProject = active)
        }
        persistProjects()
    }

    fun deleteProject(projectId: String) {
        val project = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        if (_state.value.activeProject?.id == projectId || _state.value.agentBusy || _state.value.projectTerminalRunning || _state.value.androidBuildRunning) return
        _state.update { current -> current.copy(projects = current.projects.filterNot { it.id == projectId }) }
        persistProjects()
        files.folderMetadataCache.keys.removeAll { it.startsWith("$projectId:") }
        sessionHost.forgetTranscripts(projectId) // code critic r4 N1
        // v22-mcp R2: the project's bridge tokens (every engine session) stop working with it.
        runCatching { com.jarves.mh.outlaw.tool.mcp.OutlawBridgeHub.current?.forget(project.id) }
        viewModelScope.launch(Dispatchers.IO) {
            val filesDir = getApplication<Application>().filesDir
            // PB2-10: the project's dependency snapshots go with it (they can weigh hundreds of MB).
            runCatching { com.jarves.mh.outlaw.run.Autonomy.env?.forget(File(filesDir, "workspaces/${project.id}")) }
            // R7 (Godot lane, critic R6 SHOULD 4): the project's Godot autoload yeses go with it.
            runCatching { com.jarves.mh.outlaw.godot.GodotEngine.forgetProject(getApplication<Application>(), File(filesDir, "workspaces/${project.id}"), project.id) }
            File(filesDir, "workspaces/${project.id}").deleteRecursively()
            // v22-mcp R3: its Claude config folder under the guest home (it held the project's bridge token) goes too.
            runCatching { com.jarves.mh.mcp.McpEngineServers.forgetProject(File(installer.installedRuntime().rootfs, "root"), project.slug) }
            terminal.terminalHistoryFile(project.id).delete()
            androidBuild.androidBuildRecordFile(project.id).delete()
            preferences.deleteProjectChats(project.id)
        }
    }

    internal fun detectNestedProjectRoot(project: Project): String? {
        val base = File(getApplication<Application>().filesDir, "workspaces/${project.id}")
        if (!base.isDirectory) return null
        val visible = base.listFiles().orEmpty().filterNot { file ->
            file.name == ".claude" || file.name == ".claude.json"
        }
        val onlyDirectory = visible.singleOrNull()?.takeIf(File::isDirectory) ?: return null
        val containsProjectFiles = onlyDirectory.walkTopDown()
            .maxDepth(2)
            .any { it.isFile && it.name !in setOf(".DS_Store", ".claude.json") }
        return onlyDirectory.name.takeIf { containsProjectFiles && !it.contains("..") }
    }

    fun useSuggestedProjectRoot() {
        val current = _state.value
        val project = current.activeProject ?: return
        val root = current.suggestedProjectRoot ?: return
        if (current.agentBusy || current.projectTerminalRunning) return
        val updated = project.copy(rootPath = root)
        configureBridgeRoots(updated.id, updated.rootPath)
        val guestRoot = projectGuestRoot(updated)
        _state.update { s -> s.copy(projects = s.projects.map { if (it.id == updated.id) updated else it }) }
        persistProjects()
        terminal.saveProjectTerminal(updated.id, guestRoot, current.projectTerminalLines)
        _state.update {
            it.copy(
                activeProject = updated,
                suggestedProjectRoot = null,
                projectTerminalCwd = guestRoot,
                toastMessage = str(R.string.vm_project_root_set, root),
            )
        }
        refreshProjectFiles()
    }

    fun addChatAttachments(uris: List<Uri>) {
        val current = _state.value
        val project = current.activeProject ?: return
        val chatId = current.activeChatId ?: return
        if (uris.isEmpty()) return
        val remaining = (MAX_ATTACHMENTS_PER_MESSAGE - current.pendingAttachments.size).coerceAtLeast(0)
        if (remaining == 0) {
            _state.update { it.copy(toastMessage = str(R.string.vm_max_attachments, MAX_ATTACHMENTS_PER_MESSAGE)) }
            return
        }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                val added = mutableListOf<ChatAttachment>()
                val errors = mutableListOf<String>()
                uris.take(remaining).forEach { uri ->
                    runCatching { copyChatAttachment(project, chatId, uri) }
                        .onSuccess(added::add)
                        .onFailure { errors += (it.message ?: str(R.string.vm_attach_failed)) }
                }
                added to errors
            }
            val (added, errors) = result
            sessions.session(chatId)?.update { it.copy(pendingAttachments = it.pendingAttachments + added) }
            _state.update { state ->
                state.copy(
                    toastMessage = errors.firstOrNull() ?: if (uris.size > remaining) plural(R.plurals.vm_more_files_can_be_added, remaining, remaining) else null,
                )
            }
            if (added.isNotEmpty()) refreshProjectFiles()
        }
    }

    /** 0.2.0 P3: long press › move a file about to be sent ([delta] places, Int.MIN_VALUE = first). */
    fun movePendingAttachment(attachmentId: String, delta: Int) {
        activeSession?.update { it.copy(pendingAttachments = AttachmentOrder.move(it.pendingAttachments, attachmentId, delta)) }
    }

    fun removePendingAttachment(attachmentId: String) {
        val current = _state.value
        val project = current.activeProject ?: return
        val attachment = current.pendingAttachments.firstOrNull { it.id == attachmentId } ?: return
        activeSession?.update { it.copy(pendingAttachments = it.pendingAttachments.filterNot { item -> item.id == attachmentId }) }
        viewModelScope.launch(Dispatchers.IO) {
            val root = projectWorkspaceRoot(project)
            val file = File(root, attachment.relativePath).canonicalFile
            if (file.toPath().startsWith(root.canonicalFile.toPath())) file.delete()
        }
    }

    fun openChatAttachment(attachment: ChatAttachment) {
        val project = _state.value.activeProject ?: return
        runCatching {
            val root = projectWorkspaceRoot(project).canonicalFile
            val file = File(root, attachment.relativePath).canonicalFile
            require(file.isFile && file.toPath().startsWith(root.toPath())) { str(R.string.vm_attachment_unavailable) }
            val app = getApplication<Application>()
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, attachment.mimeType.ifBlank { "application/octet-stream" })
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        }.onFailure { error ->
            // 0.2.1 R1 M4: never the system's own words (« No Activity found to handle Intent … »): our sentence only.
            _state.update { it.copy(toastMessage = if (error is IllegalArgumentException) str(R.string.vm_attachment_unavailable) else str(R.string.vm_no_app_for_attachment)) }
        }
    }

    private fun copyChatAttachment(project: Project, chatId: String, uri: Uri): ChatAttachment {
        val resolver = getApplication<Application>().contentResolver
        var displayName = "attachment"
        var declaredSize = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { displayName = cursor.getString(it) ?: displayName }
                cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { declaredSize = cursor.getLong(it) }
            }
        }
        val mimeType = resolver.getType(uri).orEmpty().ifBlank { "application/octet-stream" }
        // v2f (Guest 2026-10-25 « Elle ne peut pas recevoir de vidéos et fichiers »): any type is accepted; only the size is
        // bounded, per type (ChatMediaB2.attachmentCap: videos and audio may be long recordings).
        val cap = com.jarves.mh.ui.obsidian.ChatMediaB2.attachmentCap(mimeType)
        require(declaredSize <= cap || declaredSize < 0) { str(R.string.vm_attachment_too_large, displayName) }
        val safeName = sanitizeAttachmentName(displayName)
        val root = projectWorkspaceRoot(project).canonicalFile
        val folder = File(root, "${com.jarves.mh.ui.obsidian.ChatMediaB2.ATTACH_DIR}/$chatId").apply { mkdirs() }.canonicalFile
        require(folder.toPath().startsWith(root.toPath())) { str(R.string.vm_unsafe_attachment_folder) }
        val stem = safeName.substringBeforeLast('.', safeName)
        val safeExtension = safeName.substringAfterLast('.', "").let { if (it.isBlank()) "" else ".$it" }
        var destination = File(folder, safeName)
        var suffix = 2
        while (destination.exists()) destination = File(folder, "$stem-${suffix++}$safeExtension")
        var copied = 0L
        try {
            resolver.openInputStream(uri)?.buffered()?.use { input ->
                destination.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        copied += count
                        require(copied <= cap) { str(R.string.vm_attachment_too_large, displayName) }
                        output.write(buffer, 0, count)
                    }
                }
            } ?: error(str(R.string.vm_read_named_failed, displayName))
        } catch (error: Throwable) {
            destination.delete()
            throw error
        }
        // 0.2.0 P3: an iPhone photo (HEIC) is sent as a JPEG every model can read; if it cannot be decoded it stays as is.
        if (HeicConvert.isHeic(displayName, mimeType)) HeicConvert.toJpeg(destination)?.let { jpeg ->
            return ChatAttachment(
                displayName = HeicConvert.jpegName(displayName).take(120),
                relativePath = jpeg.relativeTo(root).invariantSeparatorsPath,
                mimeType = "image/jpeg",
                sizeBytes = jpeg.length(),
            )
        }
        return ChatAttachment(
            displayName = displayName.take(120),
            relativePath = destination.relativeTo(root).invariantSeparatorsPath,
            mimeType = mimeType,
            sizeBytes = copied,
        )
    }

    internal fun sanitizeAttachmentName(name: String): String {
        val clean = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._ -]"), "_").trim().trim('.').take(100)
        return clean.ifBlank { "attachment-${UUID.randomUUID().toString().take(8)}" }
    }

    fun setVerifyEnabled(enabled: Boolean) {
        _state.update { it.copy(verifyEnabled = enabled) }
        saveAgentSettingsForActiveProject()
    }

    private var verifySaveJob: kotlinx.coroutines.Job? = null

    fun setVerifyCommand(command: String) {
        // v2i: kept as typed (the field is controlled — trimming here ate every space typed after « npm »);
        // trimmed where it is run (VerifyLoop) and when the project's settings are read back.
        val typed = command.take(500)
        _state.update { it.copy(verifyCommand = typed) }
        val projectId = _state.value.activeProject?.id ?: return
        sessionVerifyCommands[projectId] = typed
        // v21 (v2i open item): one settings write once typing pauses, not one per keystroke — into the project it was
        // typed for, whichever project is open by then; flushed on a project switch and when the view model goes.
        verifySaveJob?.cancel()
        pendingVerifyCommand = projectId to typed
        verifySaveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(VERIFY_SAVE_DEBOUNCE_MS)
            flushPendingVerifyCommand()
        }
    }

    @Volatile private var pendingVerifyCommand: Pair<String, String>? = null

    private fun flushPendingVerifyCommand() {
        val (projectId, typed) = pendingVerifyCommand ?: return
        pendingVerifyCommand = null
        verifySaveJob?.cancel()
        // Never a key on disk: a command carrying one leaves the stored key-free command as it was.
        val clean = keyFreeVerifyCommand(typed) ?: return
        runCatching {
            val saved = projectSettings.load(projectId)
            if (saved != null) projectSettings.save(projectId, saved.copy(verifyCommand = clean))
            else if (_state.value.activeProject?.id == projectId) saveAgentSettingsForActiveProject()
        }
    }

    /** Re-reads the project's verify command (after a task, on project open, when the sheet opens). */
    fun refreshDetectedVerifyCommand() {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch {
            val detected = withContext(Dispatchers.IO) { runCatching { VerifyPlanner.detect(projectWorkspaceRoot(project)) }.getOrNull() }
            _state.update { if (it.activeProject?.id == project.id) it.copy(detectedVerifyCommand = detected) else it }
        }
    }

    /** AGENTS.md at the project root (agy loads it on every request). */
    fun readProjectMemory(): String {
        val project = _state.value.activeProject ?: return ""
        return runCatching { File(projectWorkspaceRoot(project), "AGENTS.md").takeIf(File::isFile)?.readText().orEmpty() }.getOrDefault("")
    }

    fun saveProjectMemory(text: String) {
        val project = _state.value.activeProject ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val file = File(projectWorkspaceRoot(project), "AGENTS.md")
            val result = runCatching {
                if (text.isBlank()) file.delete() else file.writeText(text.trimEnd() + "\n")
            }
            _state.update { it.copy(toastMessage = str(if (result.isSuccess) R.string.memory_saved else R.string.memory_save_failed)) }
        }
    }

    /** Runs [command] in the project inside the Linux guest; (exit code, output tail, timed out). */
    internal suspend fun runVerifyCommand(project: Project, command: String): Triple<Int, String, Boolean> {
        val runtime = installer.installedRuntime()
        val outputFile = File(getApplication<Application>().cacheDir, "verify-${System.nanoTime()}.log")
        return try {
            val process = installer.process(
                runtime.proot, runtime.rootfs, projectWorkspaceRoot(project), emptyMap(),
                listOf("/usr/bin/bash", "-lc", "$command 2>&1"), projectGuestRoot(project), outputFile = outputFile,
            )
            val exit = kotlinx.coroutines.withTimeoutOrNull(VERIFY_TIMEOUT_MS) {
                while (process.isAlive) delay(250)
                process.exitValue()
            }
            if (exit == null) process.destroy()
            Triple(exit ?: -1, sanitizeTerminalOutput(outputFile.readTailText(64 * 1024)).trim(), exit == null)
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            Triple(-1, error.message ?: "Command failed", false)
        } finally {
            outputFile.delete()
        }
    }

    private fun checkpointStore(project: Project) =
        com.jarves.mh.runtime.CheckpointStore(File(getApplication<Application>().filesDir, "turn-checkpoints/${project.id}"))

    internal fun touchProject(projectId: String) {
        val now = System.currentTimeMillis()
        _state.update { current ->
            val updatedProjects = current.projects.map { p ->
                if (p.id == projectId) p.copy(updatedAtMillis = now) else p
            }
            val active = if (current.activeProject?.id == projectId) current.activeProject.copy(updatedAtMillis = now) else current.activeProject
            current.copy(projects = updatedProjects, activeProject = active)
        }
        persistProjects()
    }

    /**
     * FL4 R4-M5: work that must not be cut by the activity finishing: a running turn, a turn's after-snapshot
     * still being written, or the Linux upgrade. [AppViewModels] keeps the view model alive meanwhile.
     */
    /** FL4 minor 9: "Faire confiance à ce projet ?" — the project hooks to list (lane D: a card/dialog). */
    val projectTrustRequest: StateFlow<com.jarves.mh.hooks.ProjectTrust.Request?> get() = toolBackends.trustRequest
    fun trustProjectHooks(projectId: String) = toolBackends.trustProject(projectId)
    fun dismissProjectTrust() = toolBackends.dismissTrust()

    fun hasLiveWork(): Boolean =
        sessions.running.value != null || sessions.all().any { it.hasPendingWork() } || linuxBase.isRunning

    override fun onCleared() {
        // v21 (critic R1 S3): the last ≤ 600 ms of typing in the verify command is written, not dropped.
        flushPendingVerifyCommand()
        // H6a: a live turn is the RunHost's and goes on; an idle one's scope goes with the view model.
        val live = hasLiveWork()
        runHost.cleared(live)
        // v22-mcp critic S4: a live CLI turn still talks to the bridge; otherwise it closes with the view model.
        if (!live) outlaw.closeBridge()
        backgroundRuns.cleared()
        toolBackends.clear()
        stopAndroidLogcat()
        // v22-ag (critic R2): a cloud run must not keep spending the key's budget once nobody watches it. The lazy
        // controller is made at the first composition (MainActivity provides it); isInitialized only avoids making it here.
        if (agyCloudLazy.isInitialized()) agyCloud.cancel()
        super.onCleared()
    }

    companion object {
        /** v21: the verify command is written to the project's settings once typing has paused this long. */
        internal const val VERIFY_SAVE_DEBOUNCE_MS = 600L

        /** A long-running agent can poll a managed command hundreds of times. Keep the chat
         * responsive by retaining the latest useful steps instead of composing an unbounded list. */
        private const val MAX_VISIBLE_WORK_ITEMS = AgentTurnReducer.MAX_VISIBLE_WORK_ITEMS
        private const val STREAM_PERSIST_INTERVAL_MS = 2_000L
        private const val STREAM_PERSIST_INTERVAL_LONG_MS = 5_000L
        private const val LONG_CHAT_MESSAGES = 150
        internal val DEFERRED_FOLDER_METADATA_NAMES = setOf(".git", ".gradle", "build", "node_modules")
        private const val TRANSCRIPT_WRITE_DEBOUNCE_MS = 500L
        internal const val DIAGNOSTICS_REFRESH_COOLDOWN_MS = 1_000L
        internal const val RECENT_EXIT_CACHE_MS = 60_000L
        private const val MINIMUM_INITIALIZATION_SCREEN_MS = 3_000L
        internal const val MAX_EDITABLE_FILE_BYTES = 512_000L
        internal const val MAX_PROJECT_TERMINAL_HISTORY = 100
        internal const val MAX_PROJECT_TERMINAL_OUTPUT = 200_000
        internal const val MAX_ANDROID_BUILD_LOG = 300_000
        internal const val MAX_LOGCAT_LINES = 5_000
        internal const val MEMORY_PRESSURE_TERMINAL_LINES = 20
        internal const val MEMORY_PRESSURE_LOGCAT_LINES = 500
        internal const val MEMORY_PRESSURE_TEXT_CHARS = 64 * 1024
        const val ANTIGRAVITY_MODELS_TIMEOUT_MS = 90_000L
        private const val VERIFY_TIMEOUT_MS = 8 * 60_000L
        private const val LOW_MEMORY_TOTAL_BYTES = 6L * 1024 * 1024 * 1024
        private const val OPENCODE_BACKGROUND_STOP_MS = 10L * 60 * 1000
        private const val OPENCODE_BACKGROUND_STOP_LOW_MEMORY_MS = 3L * 60 * 1000
        val LOGCAT_GRANT_COMMAND = "adb shell pm grant ${com.jarves.mh.BuildConfig.APPLICATION_ID} android.permission.READ_LOGS"
        private const val MAX_ATTACHMENTS_PER_MESSAGE = 5
        internal const val MAX_PROCESS_OUTPUT_BYTES = 512 * 1024
        internal const val MAX_UPLOAD_BYTES = 100L * 1024L * 1024L
        internal const val MAX_IMPORTED_PROJECT_BYTES = 8L * 1024L * 1024L * 1024L
        internal const val MAX_IMPORTED_ZIP_ENTRIES = 100_000
        private const val LEGACY_GITHUB_TOKEN_KEY = "GITHUB_APP"
        internal const val GITHUB_DEVICE_URL = "https://github.com/login/device"
        internal val GITHUB_DEVICE_CODE = Regex("\\b[A-Z0-9]{4}-[A-Z0-9]{4}\\b")
        private const val TEST_PROVIDER_DEFAULTS_VERSION = 1
        private const val TEST_OPENROUTER_BASE_URL = "https://openrouter.ai/api"
        private const val TEST_OPENROUTER_MODEL = "stealth/ox-alpha"
    }

    // --- Delegates to the feature slices (public API kept stable for the UI) ---
    val terminalLines get() = terminal.terminalLines
    val isTerminalRunning get() = terminal.isTerminalRunning
    val terminalLiveOutput get() = terminal.terminalLiveOutput
    val terminalCurrentCommand get() = terminal.terminalCurrentCommand
    fun runTerminalCommand(cmd: String) {
        if (linuxBase.blockWhileRunning()) return
        terminal.runTerminalCommand(cmd)
    }
    fun sendTerminalInput(text: String) = terminal.sendTerminalInput(text)

    /**
     * ENG-C2: « Ouvrir Codync ». Opens the target project's mission and puts the loopback-only launch line into that
     * project's terminal as a DRAFT: the Terminal tab opens on it and the person presses ▶ (nothing auto-runs).
     */
    fun openCodyncInTerminal(command: String) {
        val s = _state.value
        val id = com.jarves.mh.ui.engines.CodyncTerminalRoute.pick(s.activeProject?.id, poste.state.value.project?.id, s.projects.map { it.id })
        val project = s.projects.firstOrNull { it.id == id }
        if (project == null) {
            _state.update { it.copy(toastMessage = str(R.string.engc_need_project)) }
            return
        }
        openProject(project)
        val now = _state.value
        if (now.activeProject?.id != project.id || now.projectTerminalRunning || now.androidBuildRunning) {
            _state.update { it.copy(toastMessage = str(R.string.engc_busy)) }
            return
        }
        terminal.prepareProjectTerminalCommand(command)
    }
    fun interruptTerminalCommand() = terminal.interruptTerminalCommand()
    fun clearTerminal() = terminal.clearTerminal()
    fun requestProjectTerminalCommand(command: String) = terminal.requestProjectTerminalCommand(command)
    fun prepareProjectTerminalCommand(command: String) = terminal.prepareProjectTerminalCommand(command)
    fun consumeProjectTerminalDraft() = terminal.consumeProjectTerminalDraft()
    fun openProjectTerminal() = terminal.openProjectTerminal()
    fun confirmProjectTerminalCommand() {
        if (linuxBase.blockWhileRunning()) return
        terminal.confirmProjectTerminalCommand()
    }

    /** Opt-in Ubuntu 24.04 move (0.4 L6): state for the Settings/Agent card and its actions. */
    val linuxUpgrade: kotlinx.coroutines.flow.StateFlow<LinuxUpgradeState> get() = linuxBase.state
    fun upgradeLinuxBase() = linuxBase.upgrade()
    val linuxReset: kotlinx.coroutines.flow.StateFlow<LinuxResetPhase> get() = linuxBase.resetState
    fun resetLinux() = linuxBase.reset()
    fun canResetLinux(): Boolean = linuxBase.canReset()
    fun dismissLinuxResetError() = linuxBase.dismissResetError()
    fun dismissLinuxUpgradeResult() = linuxBase.dismissResult()
    fun cancelProjectTerminalCommand() = terminal.cancelProjectTerminalCommand()
    fun stopProjectTerminalCommand() = terminal.stopProjectTerminalCommand()
    fun sendProjectTerminalInput(text: String) = terminal.sendProjectTerminalInput(text)
    fun interruptProjectTerminalCommand() = terminal.interruptProjectTerminalCommand()
    fun clearProjectTerminal() = terminal.clearProjectTerminal()
    fun refreshDeveloperDiagnostics() = diagnostics.refreshDeveloperDiagnostics()
    fun stopInactiveDeveloperProcesses() = diagnostics.stopInactiveDeveloperProcesses()
    fun clearDeveloperRuntimeCache() = diagnostics.clearDeveloperRuntimeCache()
    /** onTrimMemory (RUNNING_LOW and up) and « Libérer »: RV-127 S2, the warm agy goes too (one PRoot + agy less in RAM). */
    fun releaseMemoryCaches() {
        antigravityRuntime.shutdownWarmSession()
        com.jarves.mh.runtime.WarmCliSessions.shutdownAll() // v2k: the other warm engines too
        diagnostics.releaseMemoryCaches()
    }

    /**
     * The activity's onTrimMemory (RV-127 SHOULD-A). Diagnostics caches go from RUNNING_LOW (10) up, as before. The warm
     * agy is shut only under real pressure: RUNNING_LOW..RUNNING_CRITICAL (10–15) and, up to Android 13, BACKGROUND and
     * above (≥ 40); from Android 14 BACKGROUND only means the app left the screen ([TrimLevels.shutsWarmAgy], FIX128).
     * On UI_HIDDEN (20, the person only switched apps) it stays open, so the next message after an app switch is still
     * warm; its own 5-min idle timeout still applies. UXA S1: from Android 14 BACKGROUND shuts it once idle ≥ 60 s.
     */
    fun onTrimMemory(level: Int) {
        if (level >= TrimLevels.RUNNING_LOW) diagnostics.releaseMemoryCaches()
        if (level >= TrimLevels.RUNNING_LOW) preferences.releaseEncodeCache() // C14
        if (TrimLevels.shutsWarmAgy(level)) {
            antigravityRuntime.shutdownWarmSession()
            com.jarves.mh.runtime.WarmCliSessions.shutdownAll() // v2k: same trim rules for every warm engine
        } else if (TrimLevels.shutsIdleWarmAgy(level)) {
            antigravityRuntime.shutdownWarmSessionIfIdle(TrimLevels.BACKGROUND_IDLE_MILLIS)
            com.jarves.mh.runtime.WarmCliSessions.shutdownAllIfIdleFor(TrimLevels.BACKGROUND_IDLE_MILLIS)
        }
        if (level >= TrimLevels.RUNNING_CRITICAL) onCriticalMemory()
    }
    fun installAgent(kind: AgentKind) = tools.installAgent(kind)
    fun checkAgentUpdates() = tools.checkAgentUpdates()
    fun updateAgent(kind: AgentKind) = tools.updateAgent(kind)
    fun updateAllAgents() = tools.updateAllAgents()
    fun rollbackAgent(kind: AgentKind) = tools.rollbackAgent(kind)
    fun installOpenCode() = tools.installOpenCode()
    fun uninstallOpenCode() = tools.uninstallOpenCode()
    fun startOpenCodeServer() = tools.startOpenCodeServer()
    fun stopOpenCodeServer() = tools.stopOpenCodeServer()
    fun checkOpenCodeUpdate() = tools.checkOpenCodeUpdate()
    fun toggleDevStack(stack: DevStack) = tools.toggleDevStack(stack)
    fun installDevStack(stack: DevStack, refreshAndroidHealthAfter: Boolean = false) = tools.installDevStack(stack, refreshAndroidHealthAfter)
    fun removeDevStack(stack: DevStack) = tools.removeDevStack(stack)
    fun createProject(name: String) = projectImport.createProject(name)
    fun createAndroidProject(name: String, template: AndroidTemplate) = projectImport.createAndroidProject(name, template)
    fun createQuickProject() {
        projectImport.createQuickProject()
    }
    fun importZipProject(uri: Uri) = projectImport.importZipProject(uri)
    fun exportActiveProject(uri: Uri, selection: ExportSelection) = projectImport.exportActiveProject(uri, selection)
    fun clonePublicGitRepository(url: String) = git.clonePublicGitRepository(url)
    fun cloneGitHubRepository(repository: GitHubRepository) = git.cloneGitHubRepository(repository)
    fun startGitHubLogin() = git.startGitHubLogin()
    fun generateNewGitHubCode() = git.generateNewGitHubCode()
    fun refreshGitHubRepositories() = git.refreshGitHubRepositories()
    fun disconnectGitHub() = git.disconnectGitHub()
    fun refreshProjectFiles() = files.refreshProjectFiles()
    fun loadProjectDirectory(relativePath: String) = files.loadProjectDirectory(relativePath)
    fun openFile(entry: WorkspaceEntry) = files.openFile(entry)
    fun closeFile() = files.closeFile()
    fun beginFileEdit() = files.beginFileEdit()
    fun updateFileDraft(value: String) = files.updateFileDraft(value)
    fun cancelFileEdit() = files.cancelFileEdit()
    fun reloadOpenedFile() = files.reloadOpenedFile()
    fun dismissFileConflict() = files.dismissFileConflict()
    fun saveOpenedFile() = files.saveOpenedFile()
    fun createWorkspaceEntry(parentPath: String, name: String, isDirectory: Boolean) = files.createWorkspaceEntry(parentPath, name, isDirectory)
    fun renameWorkspaceEntry(path: String, newName: String) = files.renameWorkspaceEntry(path, newName)
    fun deleteWorkspaceEntry(path: String) = files.deleteWorkspaceEntry(path)
    fun uploadToWorkspace(parentPath: String, uris: List<Uri>) = files.uploadToWorkspace(parentPath, uris)
    fun shareWorkspaceFile(path: String) = files.shareWorkspaceFile(path)
    fun saveWorkspaceFileCopy(path: String, destination: Uri) = files.saveWorkspaceFileCopy(path, destination)
    fun buildAndRunAndroidApp() = androidBuild.buildAndRunAndroidApp()
    fun performAndroidAction(action: AndroidAction) = androidBuild.performAndroidAction(action)
    fun cleanAndroidProject() = androidBuild.cleanAndroidProject()
    fun cancelAndroidBuild() = androidBuild.cancelAndroidBuild()
    fun refreshAndroidDashboard() = androidBuild.refreshAndroidDashboard()
    fun refreshAndroidApkInfo() = androidBuild.refreshAndroidApkInfo()
    fun shareAndroidApk() = androidBuild.shareAndroidApk()
    fun saveAndroidApk(uri: Uri) = androidBuild.saveAndroidApk(uri)
    fun openInstalledAndroidAppDetails() = androidBuild.openInstalledAndroidAppDetails()
    fun uninstallAndroidApp() = androidBuild.uninstallAndroidApp()
    fun openAndroidIssue(issue: AndroidBuildIssue) = androidBuild.openAndroidIssue(issue)
    fun refreshAndroidHealth() = androidBuild.refreshAndroidHealth()
    fun performAndroidHealthFix(fix: AndroidHealthFix) = androidBuild.performAndroidHealthFix(fix)
    fun startAndroidLogcat() = androidBuild.startAndroidLogcat()
    fun stopAndroidLogcat() = androidBuild.stopAndroidLogcat()
    fun toggleAndroidLogcatPause() = androidBuild.toggleAndroidLogcatPause()
    fun clearAndroidLogcat() = androidBuild.clearAndroidLogcat()
    fun setAndroidLogcatQuery(value: String) = androidBuild.setAndroidLogcatQuery(value)
    fun setAndroidLogcatLevel(value: AndroidLogLevel) = androidBuild.setAndroidLogcatLevel(value)
    fun openAndroidLogLine(line: AndroidLogLine) = androidBuild.openAndroidLogLine(line)
}

/** Changes the chat part of the state (0.4 L5): `state.withChat { copy(isRunning = true) }`. */
internal inline fun AppUiState.withChat(f: com.jarves.mh.session.ChatSessionState.() -> com.jarves.mh.session.ChatSessionState): AppUiState =
    copy(chat = chat.f())
