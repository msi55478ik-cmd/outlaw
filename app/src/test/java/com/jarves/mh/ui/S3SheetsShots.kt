package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.model.WorkspaceEntry
import com.jarves.mh.tools.GitCommit
import com.jarves.mh.tools.GitFileChange
import com.jarves.mh.tools.GitFileStatus
import com.jarves.mh.tools.GitPanelState
import com.jarves.mh.tools.GitStatus
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.ui.sheets.OutlawSheetKind
import com.jarves.mh.ui.sheets.OutlawToolSheetSurface
import com.jarves.mh.ui.sheets.OutlawToolSheet
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.tools.GitPanelScreen
import com.jarves.mh.ui.tools.McpServersScreen
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane S3 « Feuilles » goldens: each project tool as the Outlaw sheet it opens in over the Fil (the scrim stands in
 * for the dimmed Fil): Fichiers, Terminal, Revue (git), Aperçu, Build Android, Serveurs MCP du projet
 * (dark/light × font 1.0/1.5 + AR/RTL).
 */
abstract class S3SheetsShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    // CHAIN127: fixtures sit a part-day before the wall clock; pin day groups/labels to midday (see MiddayTimeZone).
    @get:org.junit.Rule val middayClock = MiddayTimeZone()
    private val now = System.currentTimeMillis()

    private fun golden(name: String, checkContrast: Boolean = true, content: @Composable () -> Unit) {
        val n = "${prefix}_s3_sheet_$name"
        shot(n, dark, checkContrast = checkContrast) {
            Box(Modifier.fillMaxSize().background(OutlawTheme.colors.background).background(Color.Black.copy(alpha = 0.42f))) {
                OutlawToolSheetSurface(Modifier.align(Alignment.BottomCenter)) { content() }
            }
        }
        compose.onRoot().captureRoboImage("src/test/screenshots/$n.png")
    }

    private val entries get() = listOf(
        WorkspaceEntry("app", "app", isDirectory = true, depth = 0, childCount = 6),
        WorkspaceEntry("components", "components", isDirectory = true, depth = 0, childCount = 12),
        WorkspaceEntry("lib", "lib", isDirectory = true, depth = 0, childCount = 3),
        WorkspaceEntry("AGENTS.md", "AGENTS.md", isDirectory = false, depth = 0, sizeBytes = 1_840, modifiedMillis = now - 2 * 3_600_000),
        WorkspaceEntry("package.json", "package.json", isDirectory = false, depth = 0, sizeBytes = 912, modifiedMillis = now - 26 * 3_600_000),
    )

    @Test fun files() = golden("files") {
        OutlawToolSheet(OutlawSheetKind.FILES, onClose = {}, subtitle = "boutique-abidjan") {
            FilesTab(
                files = entries, loading = false, suggestedProjectRoot = null, onRefresh = {}, onLoadDirectory = {}, onOpenFile = {},
                onUseSuggestedProjectRoot = {}, selectionMode = false, exportSelection = ExportSelection(), exportRunning = false,
                exportEnabled = true, onEnterSelection = {}, onCancelSelection = {}, onToggleSelection = {}, onSelectAll = {},
                onDownloadSelection = {}, fileOpsEnabled = true,
            )
        }
    }

    @Test fun terminal() = golden("terminal") {
        TerminalScreen(
            lines = listOf(
                TerminalOutputLine(id = "1", command = "node --version", output = "v24.19.0"),
                TerminalOutputLine(id = "2", command = "npm test", output = " ✓ lib/format.test.ts (3 tests) 12ms\n\n Tests  3 passed (3)"),
            ),
            isRunning = false, onRun = {}, onClear = {}, onToggleTheme = {},
            themeMode = if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT,
            title = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.workspace_project_terminal),
            subtitle = "/workspace/boutique-abidjan · Ubuntu PRoot",
            promptPath = "/workspace/boutique-abidjan",
            showThemeAction = false, showQuickCommands = false, compactHeader = true, onClose = {},
        )
    }

    @Test fun review() = golden("review") {
        GitPanelScreen(
            GitPanelState(
                status = GitStatus(
                    "paiement-wave", "origin/paiement-wave", ahead = 2,
                    files = listOf(
                        GitFileChange("app/panier/page.tsx", GitFileStatus.MODIFIED, staged = true, additions = 3, deletions = 1),
                        GitFileChange("lib/wave.ts", GitFileStatus.ADDED, staged = true, additions = 48, deletions = 0),
                        GitFileChange("README.md", GitFileStatus.MODIFIED, staged = false, additions = 2, deletions = 1),
                    ),
                ),
                history = listOf(GitCommit("a1b2c3d4e5f6", tr("Ajoute le paiement Wave au panier", "Add Wave payment to the cart", "إضافة الدفع عبر Wave إلى السلة"), "Awa Koné", now - 2 * 3_600_000)),
            ),
            onBack = {}, onRefresh = {}, onToggleStaged = {}, onStageAll = {}, onUnstageAll = {}, onOpenDiff = {}, onCommit = {},
            onPull = {}, onPush = {}, onDismissError = {}, projectName = "boutique-abidjan", now = now,
        )
    }

    @Test fun preview() = golden("preview") {
        OutlawToolSheet(OutlawSheetKind.PREVIEW, onClose = {}, subtitle = "boutique-abidjan") { PreviewTab(false, null) }
    }

    @Test fun android() = golden("android") {
        AndroidDashboardScreen(
            state = workspaceState(), onClose = {}, onAction = {}, onCancelBuild = {}, onRefresh = {}, onInstallTools = {}, onShareApk = {},
            onSaveApk = {}, onOpenAppDetails = {}, onUninstallApp = {}, onOpenIssue = {}, onHealthFix = {}, onRefreshHealth = {},
            onStartLogcat = {}, onStopLogcat = {}, onToggleLogcatPause = {}, onClearLogcat = {}, onLogcatQuery = {}, onLogcatLevel = {},
            onOpenLogLine = {},
        )
    }

    /** B-M1 (v21-rob): a failed build — the summary row is two lines with an ellipsis, the whole reason in its own card. */
    @Test fun androidFailed() = golden("android_failed") {
        AndroidDashboardScreen(
            state = workspaceState().copy(
                installedDevStacks = setOf(com.jarves.mh.model.DevStack.ANDROID),
                androidBuildStage = com.jarves.mh.runtime.AndroidBuildStage.FAILED,
                androidBuildMessage = tr(
                    "Échec de la compilation : app/src/main/java/com/boutique/ui/PanierScreen.kt:142 Unresolved reference: totalAvecLivraison",
                    "Build failed: app/src/main/java/com/boutique/ui/CartScreen.kt:142 Unresolved reference: totalWithDelivery",
                    "فشل البناء: app/src/main/java/com/boutique/ui/CartScreen.kt:142 Unresolved reference: totalWithDelivery",
                ),
            ),
            onClose = {}, onAction = {}, onCancelBuild = {}, onRefresh = {}, onInstallTools = {}, onShareApk = {},
            onSaveApk = {}, onOpenAppDetails = {}, onUninstallApp = {}, onOpenIssue = {}, onHealthFix = {}, onRefreshHealth = {},
            onStartLogcat = {}, onStopLogcat = {}, onToggleLogcatPause = {}, onClearLogcat = {}, onLogcatQuery = {}, onLogcatLevel = {},
            onOpenLogLine = {},
        )
    }

    @Test fun mcpProject() = golden("mcp_project") {
        McpServersScreen(
            state = McpListState(
                servers = listOf(
                    McpServer("docs-boutique", "docs-boutique", McpTransport.STDIO, command = "node", args = listOf("tools/docs-mcp.js"), scope = McpScope.PROJECT, status = McpStatus.CONNECTED, toolCount = 3),
                    McpServer("notes", "notes", McpTransport.STDIO, command = "npx", args = listOf("-y", "@outlaw/notes-mcp"), scope = McpScope.PROJECT, status = McpStatus.UNKNOWN),
                ),
            ),
            onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, projectName = "boutique-abidjan",
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class S3SheetsShotsFrLight : S3SheetsShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class S3SheetsShotsFrDark : S3SheetsShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class S3SheetsShotsFrLightLargeFont : S3SheetsShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class S3SheetsShotsFrDarkLargeFont : S3SheetsShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class S3SheetsShotsArLight : S3SheetsShots("ar_light", false)
