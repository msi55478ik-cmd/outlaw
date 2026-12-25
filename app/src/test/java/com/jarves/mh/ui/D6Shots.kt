package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.ApprovalRequest
import com.jarves.mh.tools.FakeHooksRepository
import com.jarves.mh.tools.FakeMcpRepository
import com.jarves.mh.tools.GitCommit
import com.jarves.mh.tools.GitFileChange
import com.jarves.mh.tools.GitFileStatus
import com.jarves.mh.tools.GitPanelState
import com.jarves.mh.tools.GitStatus
import com.jarves.mh.tools.GitSyncEvent
import com.jarves.mh.tools.GitSyncOp
import com.jarves.mh.tools.HookEvent
import com.jarves.mh.tools.HookRule
import com.jarves.mh.tools.HooksState
import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.tools.ApprovalCard
import com.jarves.mh.ui.tools.GitDiffScreen
import com.jarves.mh.ui.tools.GitPanelScreen
import com.jarves.mh.ui.tools.HookRuleForm
import com.jarves.mh.ui.tools.HooksScreen
import com.jarves.mh.ui.tools.LocalToolsBackends
import com.jarves.mh.ui.tools.McpServerForm
import com.jarves.mh.ui.tools.McpServersScreen
import com.jarves.mh.ui.tools.ToolsBackends
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane D 0.4 chunk D6: MCP servers, hooks & approvals (incl. the inline approval card), the Git panel
 * and the regrouped Settings, rendered from fixtures (the backends are lane L's; the UI only sees the
 * com.jarves.mh.tools contracts).
 */
abstract class D6Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    // CHAIN127: fixtures sit a part-day before the wall clock; pin day groups/labels to midday (see MiddayTimeZone).
    @get:org.junit.Rule val middayClock = MiddayTimeZone()
    // DRFIX6: the fixed fixture day at MIDDAY local time. A fixed 08:53 UTC instant under MiddayTimeZone (offset
    // 12 − UTC hour) sat at 00:53–01:53 local between 19:00 and 21:00 UTC, so the « now − 26 h » commit flipped from
    // « Hier » to « Avant-hier » (d6_git_push_error) depending on when the suite ran. Read inside each test (after the rule).
    private val now: Long get() = java.time.Instant.ofEpochMilli(1_760_000_000_000L).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        .atTime(12, 0).atZone(java.util.TimeZone.getDefault().toZoneId()).toInstant().toEpochMilli()
    private fun n(name: String) = "${prefix}_d6_$name"
    /** FD4 minor 12: fixture prose in the shot's own language (Latin code stays as is). */
    private fun tr(fr: String, en: String, ar: String) = when {
        prefix.startsWith("ar") -> ar
        prefix.startsWith("en") -> en
        else -> fr
    }

    // ---- MCP ----
    private val servers = listOf(
        McpServer("github", "github", McpTransport.HTTP, url = "https://api.githubcopilot.com/mcp/", headers = mapOf("Authorization" to "Bearer ghp_…"), status = McpStatus.CONNECTED, toolCount = 12),
        McpServer("fichiers", "fichiers", McpTransport.STDIO, command = "npx", args = listOf("-y", "@modelcontextprotocol/server-filesystem", "/root/projets"), status = McpStatus.UNKNOWN),
        McpServer("supabase", "supabase", McpTransport.STDIO, command = "npx", args = listOf("-y", "@supabase/mcp-server"), env = mapOf("SUPABASE_TOKEN" to "sbp_…"), status = McpStatus.ERROR, lastError = "Error: SUPABASE_TOKEN is invalid (401)"),
        McpServer("navigateur", "navigateur", McpTransport.STDIO, command = "npx", args = listOf("@playwright/mcp"), enabled = false),
        McpServer("docs-boutique", "docs-boutique", McpTransport.STDIO, command = "node", args = listOf("tools/docs-mcp.js"), scope = McpScope.PROJECT, status = McpStatus.CONNECTED, toolCount = 3),
    )

    @Composable private fun Mcp(state: McpListState, tests: Map<String, McpTestResult> = emptyMap()) =
        McpServersScreen(state, onBack = {}, onAdd = {}, onOpen = {}, onToggle = { _, _ -> }, onTest = {}, onRetry = {}, lastTests = tests)

    @Test fun mcpList() = shot(n("mcp_list"), dark) { Mcp(McpListState(servers = servers)) }
    @Test fun mcpEmpty() = shot(n("mcp_empty"), dark) { Mcp(McpListState()) }
    /** DSP-C2 §7: the server page (connection, state with the full last error, Tester / Modifier, Supprimer). */
    @Test fun mcpServerPage() = shot(n("mcp_server_page"), dark) {
        com.jarves.mh.ui.tools.McpServerPage(servers.firstOrNull { it.status == com.jarves.mh.tools.McpStatus.ERROR } ?: servers.first(), testing = false, lastTest = null, onBack = {}, onTest = {}, onEdit = {}, onDelete = {})
    }
    @Test fun mcpLoadError() = shot(n("mcp_error"), dark) {
        Mcp(McpListState(error = ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE, detail = "proot: /data/user/0/com.jarves.mh/files/rootfs: No such file or directory")))
    }
    @Test fun mcpTests() = shot(n("mcp_tested"), dark) {
        Mcp(
            McpListState(servers = servers.take(3), testing = setOf("fichiers")),
            mapOf(
                "github" to McpTestResult.Ok(listOf("create_issue", "list_pull_requests", "get_file_contents", "search_code", "create_branch"), 840),
                "supabase" to McpTestResult.Failed(ToolError(ToolErrorKind.AUTH_REQUIRED, detail = "Error: SUPABASE_TOKEN is invalid (401)")),
            ),
        )
    }

    @Composable private fun Sheet(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.surfaceRaised).padding(top = 16.dp)) { content() }
    }

    @Test fun mcpAdd() = shot(n("mcp_add"), dark) { Sheet { McpServerForm(initial = null, takenNames = setOf("github"), onSave = {}, onCancel = {}) } }
    @Test fun mcpAddErrors() = shot(n("mcp_add_errors"), dark) {
        Sheet { McpServerForm(initial = McpServer("", "mon serveur", McpTransport.HTTP, url = "exemple.com/mcp"), takenNames = setOf("github"), onSave = {}, onCancel = {}, initialShowErrors = true) }
    }
    @Test fun mcpEdit() = shot(n("mcp_edit"), dark) { Sheet { McpServerForm(initial = servers[2], takenNames = setOf("github", "fichiers", "supabase"), onSave = {}, onCancel = {}, onDelete = {}) } }

    // ---- Hooks & approvals ----
    private val rules = listOf(
        HookRule("managed", HookEvent.PRE_TOOL_USE, "*", "outlaw-approve --socket \$OUTLAW_SOCK", timeoutSeconds = 600, managed = true),
        HookRule("lint", HookEvent.POST_TOOL_USE, "write_file|edit_file", "npm run lint --silent"),
        HookRule("tests", HookEvent.STOP, command = "npm test -- --run", timeoutSeconds = 120),
        HookRule("notif", HookEvent.SESSION_START, command = "./scripts/annonce.sh", enabled = false),
    )

    @Test fun hooksList() = shot(n("hooks_list"), dark) {
        HooksScreen(
            HooksState(rules = rules, approvalMode = true, alwaysAllowed = listOf("npm test", "git status")),
            onBack = {}, onAddRule = {}, onOpenRule = {}, onToggleRule = { _, _ -> }, onForget = {}, onRetry = {},
            projectName = "boutique-abidjan",
        )
    }
    @Test fun hooksEmpty() = shot(n("hooks_empty"), dark) {
        HooksScreen(HooksState(), onBack = {}, onAddRule = {}, onOpenRule = {}, onToggleRule = { _, _ -> }, onForget = {}, onRetry = {}, projectName = "boutique-abidjan")
    }
    @Test fun hookForm() = shot(n("hook_form"), dark) { Sheet { HookRuleForm(initial = rules[1], onSave = {}, onCancel = {}, onDelete = {}) } }

    private val diffPreview = """
        --- a/app/panier/page.tsx
        +++ b/app/panier/page.tsx
        @@ -12,7 +12,9 @@ export default function Panier({ items }: Props) {
           const total = items.reduce((s, i) => s + i.prix * i.qte, 0);
        -  return <p>Total : {total}</p>;
        +  return (
        +    <p>Total : {fcfa(total)}</p>
        +  );
         }
    """.trimIndent()

    @Composable private fun Cards(content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) { content() }
    }

    @Test fun approvalCommand() = shot(n("approval_command"), dark) {
        Cards {
            ApprovalCard(ApprovalRequest("a1", "run_command", ApprovalKind.COMMAND, "", "npm install @wave/checkout-sdk --save", createdAt = now - 20_000), onDecision = {}, now = now)
            ApprovalCard(ApprovalRequest("a2", "run_command", ApprovalKind.FILE_DELETE, tr("Nettoyage avant la compilation", "Clean-up before the build", "تنظيف قبل البناء"), "rm -rf .next node_modules/.cache", createdAt = now - 185_000), onDecision = {}, now = now, busy = true)
        }
    }
    @Test fun approvalEdit() = shot(n("approval_edit"), dark) {
        Cards {
            ApprovalCard(ApprovalRequest("a3", "edit_file", ApprovalKind.FILE_EDIT, "", "app/panier/page.tsx", diffPreview = diffPreview, createdAt = now - 5_000), onDecision = {}, now = now)
            ApprovalCard(ApprovalRequest("a4", "read_url", ApprovalKind.NETWORK, "", "https://docs.wave.com/business/checkout", createdAt = now - 70_000), onDecision = {}, now = now)
        }
    }

    // ---- Git ----
    private val history get() = listOf(
        GitCommit("a1b2c3d4e5f6", tr("Ajoute le paiement Wave au panier", "Add Wave payment to the cart", "إضافة الدفع عبر Wave إلى السلة"), "Awa Koné", now - 2 * 3_600_000),
        GitCommit("9f8e7d6c5b4a", tr("Corrige le total en FCFA", "Fix the total in FCFA", "تصحيح المجموع بالفرنك FCFA"), "Outlaw", now - 26 * 3_600_000),
        GitCommit("1234567abcde", tr("Page panier", "Cart page", "صفحة السلة"), "Awa Koné", now - 3 * 86_400_000L),
    )
    private val dirty = GitStatus(
        branch = "paiement-wave", upstream = "origin/paiement-wave", ahead = 2, behind = 1,
        files = listOf(
            GitFileChange("app/panier/page.tsx", GitFileStatus.MODIFIED, staged = true, additions = 3, deletions = 1), // = diffPreview
            GitFileChange("lib/wave.ts", GitFileStatus.ADDED, staged = true, additions = 48, deletions = 0),
            GitFileChange("README.md", GitFileStatus.MODIFIED, staged = false, additions = 2, deletions = 1),
            GitFileChange("public/logo-ancien.svg", GitFileStatus.DELETED, staged = false, additions = 0, deletions = 31),
            GitFileChange("tests/wave.test.ts", GitFileStatus.UNTRACKED, staged = false),
        ),
    )

    @Composable private fun Git(state: GitPanelState, message: String = "") = GitPanelScreen(
        state, onBack = {}, onRefresh = {}, onToggleStaged = {}, onStageAll = {}, onUnstageAll = {}, onOpenDiff = {}, onCommit = {},
        onPull = {}, onPush = {}, onDismissError = {}, projectName = "boutique-abidjan", now = now, initialMessage = message,
    )

    @Test fun gitClean() = shot(n("git_clean"), dark) { Git(GitPanelState(status = GitStatus("main", "origin/main"), history = history)) }
    @Test fun gitDirty() = shot(n("git_dirty"), dark) { Git(GitPanelState(status = dirty, history = history), message = tr("Ajoute le paiement Wave", "Add Wave payment", "إضافة الدفع عبر Wave")) }
    @Test fun gitConflict() = shot(n("git_conflict"), dark) {
        Git(
            GitPanelState(
                status = GitStatus(
                    "main", "origin/main", behind = 3, conflicted = true,
                    files = listOf(
                        GitFileChange("app/panier/page.tsx", GitFileStatus.CONFLICTED, staged = false),
                        GitFileChange("lib/format.ts", GitFileStatus.MODIFIED, staged = true, additions = 4, deletions = 4),
                    ),
                ),
                error = ToolError(ToolErrorKind.GIT_CONFLICT, detail = "CONFLICT (content): Merge conflict in app/panier/page.tsx\nAutomatic merge failed; fix conflicts and then commit the result."),
                history = history,
            ),
        )
    }
    @Test fun gitPushAuth() = shot(n("git_push_error"), dark) {
        Git(GitPanelState(status = dirty.copy(files = emptyList()), history = history, error = ToolError(ToolErrorKind.AUTH_REQUIRED, detail = "fatal: could not read Username for 'https://github.com': terminal prompts disabled")))
    }
    @Test fun gitNoRemote() = shot(n("git_no_remote"), dark) {
        Git(GitPanelState(status = GitStatus("main", upstream = null, hasRemote = false), history = history.take(1), error = ToolError(ToolErrorKind.GIT_NO_REMOTE)))
    }
    @Test fun gitPushing() = shot(n("git_pushing"), dark) {
        Git(GitPanelState(status = dirty.copy(files = emptyList()), history = history, sync = GitSyncEvent.Progress(GitSyncOp.PUSH, "Writing objects", 45)))
    }
    @Test fun gitDiff() = shot(n("git_diff"), dark) {
        GitDiffScreen(GitFileChange("app/panier/page.tsx", GitFileStatus.MODIFIED, staged = true, additions = 3, deletions = 1), diffPreview, onClose = {})
    }

    // ---- Settings ----
    private val backends = ToolsBackends(
        mcp = FakeMcpRepository(servers),
        hooks = { FakeHooksRepository(rules, approvalMode = true) },
        git = { null },
    )

    @Composable private fun Settings(first: Int, page: String? = null) = CompositionLocalProvider(LocalToolsBackends provides backends) {
        SettingsScreen(
            state = readyState(dark),
            initialPage = page,
            onSaveProvider = { _, _ -> },
            onDiscoverModels = { _, _ -> error("unused") },
            onValidateProvider = { _, _, _ -> error("unused") },
            onSetThemeMode = {},
            onPing = {},
            onClearTerminal = {},
            getSavedApiKey = { "" },
            getSavedApiKeys = { emptyList() },
            onAddApiKey = { _, _, _ -> emptyList() },
            onActivateApiKey = { _, _ -> emptyList() },
            onRemoveApiKey = { _, _ -> emptyList() },
            linuxSizeBytes = 1_288_490_188L,
            initialFirstItem = first,
        )
    }

    @Test fun settingsTop() = shot(n("settings_top"), dark) { Settings(0) }
    @Test fun settingsTools() = shot(n("settings_tools"), dark) { Settings(0, page = "DEVTOOLS") }
    @Test fun settingsLanguage() = shot(n("settings_language"), dark) { Settings(0, page = "LANGUAGE") }
    @Test fun settingsAbout() = shot(n("settings_about"), dark) { Settings(0, page = "ABOUT") }
    @Test fun settingsStorage() = shot(n("settings_storage"), dark) { Settings(0, page = "STORAGE") }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class D6ShotsFrLight : D6Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class D6ShotsFrDark : D6Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class D6ShotsEnLight : D6Shots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class D6ShotsEnDark : D6Shots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class D6ShotsFrLightLargeFont : D6Shots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class D6ShotsFrDarkLargeFont : D6Shots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class D6ShotsArLight : D6Shots("ar_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class D6ShotsArDark : D6Shots("ar_dark", true)
