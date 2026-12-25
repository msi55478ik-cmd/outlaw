package com.jarves.mh.ui

import com.jarves.mh.ui.engines.*

import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.ui.theme.AppThemeMode
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane D 0.4 chunk D5 (R3-M4): the screens the 0.3 matrix never rendered — Files, file viewer, Terminal,
 * the first-run flow (language, Linux setup and its install/loading/error states, Google sign-in,
 * background permission), provider setup and the Agent screen on the Claude Code / DeepSeek tabs.
 */
abstract class D5Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    // 0.4.1: day groups ("Aujourd'hui", "Hier") must not depend on the hour the suite runs.
    @get:org.junit.Rule val middayClock = MiddayTimeZone()

    private val lang get() = when {
        prefix.startsWith("ar") -> "ar"
        prefix.startsWith("en") -> "en"
        else -> "fr"
    }
    private val theme get() = if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT
    /** FD4 minor 12: fixture prose in the shot's own language (runtime messages reach the UI translated). */
    private fun tr(fr: String, en: String, ar: String) = when (lang) { "ar" -> ar; "en" -> en; else -> fr }
    private val now = System.currentTimeMillis()

    private val entries = listOf(
        WorkspaceEntry("app", "app", isDirectory = true, depth = 0, childCount = 6),
        WorkspaceEntry("components", "components", isDirectory = true, depth = 0, childCount = 12),
        WorkspaceEntry("lib", "lib", isDirectory = true, depth = 0, childCount = null),
        WorkspaceEntry("public", "public", isDirectory = true, depth = 0, childCount = 0),
        WorkspaceEntry("AGENTS.md", "AGENTS.md", isDirectory = false, depth = 0, sizeBytes = 1_840, modifiedMillis = now - 2 * 3_600_000),
        WorkspaceEntry("package.json", "package.json", isDirectory = false, depth = 0, sizeBytes = 1_212, modifiedMillis = now - 26 * 3_600_000),
        WorkspaceEntry("README.md", "README.md", isDirectory = false, depth = 0, sizeBytes = 4_310, modifiedMillis = now - 3 * 86_400_000L),
        WorkspaceEntry("next.config.ts", "next.config.ts", isDirectory = false, depth = 0, sizeBytes = 318),
        WorkspaceEntry("tailwind.config.ts", "tailwind.config.ts", isDirectory = false, depth = 0, sizeBytes = 912),
        WorkspaceEntry("tsconfig.json", "tsconfig.json", isDirectory = false, depth = 0, sizeBytes = 640),
    )

    @androidx.compose.runtime.Composable
    private fun Files(files: List<WorkspaceEntry> = entries, loading: Boolean = false, selection: Boolean = false) = FilesTab(
        files = files,
        loading = loading,
        suggestedProjectRoot = null,
        onRefresh = {},
        onLoadDirectory = {},
        onOpenFile = {},
        onUseSuggestedProjectRoot = {},
        selectionMode = selection,
        exportSelection = ExportSelection(),
        exportRunning = false,
        exportEnabled = true,
        onEnterSelection = {},
        onCancelSelection = {},
        onToggleSelection = {},
        onSelectAll = {},
        onDownloadSelection = {},
        fileOpsEnabled = true,
    )

    @Test fun filesTree() = shot("${prefix}_d5_files", dark) { Files() }
    @Test fun filesEmpty() = shot("${prefix}_d5_files_empty", dark) { Files(files = emptyList()) }
    @Test fun filesLoading() = shot("${prefix}_d5_files_loading", dark) { Files(files = emptyList(), loading = true) }
    @Test fun filesSelection() = shot("${prefix}_d5_files_selection", dark) { Files(selection = true) }

    private val sampleCode = "import { fcfa } from '@/lib/format';\n\nexport default function Panier({ items }: Props) {\n  const total = items.reduce((s, i) => s + i.prix * i.qte, 0);\n  return (\n    <main className=\"p-4\">\n      <h1>Panier</h1>\n      <p>Total : {fcfa(total)}</p>\n      <PayerAvecWave montant={total} />\n    </main>\n  );\n}\n"

    @Test fun fileViewer() = shot("${prefix}_d5_file_viewer", dark) {
        FileViewerScreen(
            file = OpenedFileState(path = "/workspace/boutique-abidjan/app/panier/page.tsx", content = sampleCode, loading = false),
            editingAllowed = true,
            onClose = {}, onBeginEdit = {}, onDraftChange = {}, onCancelEdit = {}, onSave = {}, onReload = {}, onDismissConflict = {},
        )
    }

    private val termLines = listOf(
        TerminalOutputLine(id = "1", command = "node --version", output = "v24.19.0"),
        TerminalOutputLine(id = "2", command = "npm test", output = "> boutique-abidjan@0.1.0 test\n> vitest run\n\n ✓ lib/format.test.ts (3 tests) 12ms\n ✓ app/panier/page.test.tsx (4 tests) 48ms\n\n Test Files  2 passed (2)\n      Tests  7 passed (7)"),
        TerminalOutputLine(id = "3", command = "git status --short", output = " M app/panier/page.tsx\n?? lib/wave.ts"),
        TerminalOutputLine(id = "4", command = "cat nope.txt", output = "cat: nope.txt: No such file or directory", exitCode = 1),
    )

    @Test fun terminal() = shot("${prefix}_d5_terminal", dark) {
        TerminalScreen(lines = termLines, isRunning = false, onRun = {}, onClear = {}, onToggleTheme = {}, themeMode = theme, promptPath = "/workspace/boutique-abidjan")
    }
    @Test fun terminalEmpty() = shot("${prefix}_d5_terminal_empty", dark) {
        TerminalScreen(lines = emptyList(), isRunning = false, onRun = {}, onClear = {}, onToggleTheme = {}, themeMode = theme, promptPath = "/workspace/boutique-abidjan")
    }
    @Test fun terminalRunning() = shot("${prefix}_d5_terminal_running", dark) {
        TerminalScreen(
            lines = termLines.take(1), isRunning = true, onRun = {}, onClear = {}, onToggleTheme = {}, themeMode = theme,
            liveOutput = "added 312 packages in 41s\n\n58 packages are looking for funding", currentCommand = "npm install",
            promptPath = "/workspace/boutique-abidjan", onInterrupt = {},
        )
    }

    private fun setupState() = AppUiState(
        startupStage = StartupStage.INSTALLING,
        agentKind = AgentKind.ANTIGRAVITY,
        selectedDevStacks = setOf(DevStack.WEB),
        themeMode = theme,
    )

    @Test fun setupLoading() = shot("${prefix}_d5_setup_loading", dark) {
        StartupLoadingScreen(state = setupState().copy(startupMessage = tr("Vérification…", "Checking…", "جارٍ التحقق…"), startupProgress = 0.9f), themeMode = theme)
    }
    @Test fun setupError() = shot("${prefix}_d5_setup_error", dark) {
        StartupErrorScreen(
            message = "curl: (28) Operation timed out after 30001 milliseconds",
            isOffline = false,
            logs = listOf("rootfs: 30.9 / 73.5 MB", "curl: (28) Operation timed out after 30001 milliseconds"),
            themeMode = theme,
            onRetry = {},
        )
    }
    @Test fun setupErrorOffline() = shot("${prefix}_d5_setup_error_offline", dark) {
        StartupErrorScreen(message = null, isOffline = true, logs = emptyList(), themeMode = theme, onRetry = {})
    }

    @Test fun onboardingBackground() = shot("${prefix}_d5_onb_background", dark) {
        BackgroundTaskSetupScreen(currentLanguageCode = lang, themeMode = theme, onContinue = {})
    }




    @androidx.compose.runtime.Composable
    private fun agentOn(kind: AgentKind) { EnginesScreen(
        state = readyState(dark).copy(
            agentKind = kind,
            installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to "1.3.4", kind to "2.1.0"),
        ),
        onSaveProvider = { _, _ -> },
        onDiscoverModels = { _, _ -> error("unused") },
        onValidateProvider = { _, _, _ -> error("unused") },
        onPing = {},
        getSavedApiKey = { "" },
        getSavedApiKeys = { emptyList() },
        onAddApiKey = { _, _, _ -> emptyList() },
        onActivateApiKey = { _, _ -> emptyList() },
        onRemoveApiKey = { _, _ -> emptyList() },
    ) }

    @Test fun agentClaudeCode() = shot("${prefix}_d5_agent_claude_code", dark) { agentOn(AgentKind.CLAUDE_CODE) }
    @Test fun agentDeepSeek() = shot("${prefix}_d5_agent_deepseek", dark) { agentOn(AgentKind.DEEPSEEK_HARNESS) }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class D5ShotsFrLight : D5Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class D5ShotsFrDark : D5Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class D5ShotsEnLight : D5Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class D5ShotsEnDark : D5Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class D5ShotsFrLightLargeFont : D5Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class D5ShotsFrDarkLargeFont : D5Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class D5ShotsArLight : D5Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class D5ShotsArDark : D5Shots("ar_dark", true)
