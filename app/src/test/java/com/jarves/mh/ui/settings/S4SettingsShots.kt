package com.jarves.mh.ui.settings

import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.readyState
import org.junit.Test
import org.robolectric.annotation.Config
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

/** S4 Réglages goldens: home, updates, per-project approvals; fr light/dark, font 1.5, Arabic RTL. */
abstract class S4SettingsShots(private val prefix: String, private val variant: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "${prefix}_s4_$variant$name"

    @Test fun home() = shot(n("home"), dark) { S4Settings(readyState(dark)) }
    @Test fun updates() = shot(n("updates"), dark) {
        S4Settings(readyState(dark), updates = UpdatesUi(versionName = "1.0.0", availableVersion = "1.0.1"), page = "ABOUT")
    }
    /** Design critic B1 R2 M2: the page the app really shows (levels, one « Toujours pour ce projet » list, no footers). */
    private val levels = ApprovalLevelsUi(
        choices = mapOf("p1" to com.jarves.mh.hooks.ApprovalChoice.AUTO),
        always = listOf(AlwaysRuleRow("boutique-abidjan", "Boutique", "npm test", family = "npm"), AlwaysRuleRow("boutique-abidjan", "Boutique", "npm run build")),
    )
    // beta-4 F1: the fr approvals shot duplicated ApprLevelsShots' _appr_page (both draw the levels page), so it went;
    // the font150 and ar variants stay — no other golden draws the levels page at 150 % or in Arabic with these rows.
    @Test fun approvalsFont150OrAr() = if (variant.isEmpty()) Unit else shot(n("approvals"), dark) { ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals, levels = levels), onBack = {}) }
    /** DSP-C §6: the per-project mode picker (three modes described once, checkmark on the current one). */
    /** DSP-C2 §6: Approbations with the active project's hooks merged in (« Toujours autorisé », « Règles »). */
    @Test fun approvalsHooks() = shot(n("approvals_hooks"), dark) {
        ProjectsApprovalsScreen(
            ProjectsApprovalsUi(sampleApprovals.take(2), levels = levels),
            onBack = {},
            hooks = ApprovalsHooks(HooksState(rules = dspcRules, approvalMode = true, alwaysAllowed = listOf("npm test", "git status")), "boutique-abidjan"),
        )
    }
    @Test fun approvalsPicker() = shot(n("approvals_picker"), dark) { ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals, levels = levels), onBack = {}, initialPicker = "p3") }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class S4SettingsShotsFrLight : S4SettingsShots("fr_light", "", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class S4SettingsShotsFrDark : S4SettingsShots("fr_dark", "", true)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class S4SettingsShotsFrDarkLargeFont : S4SettingsShots("fr_dark", "font150_", true)

@Config(sdk = [33], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class S4SettingsShotsArDark : S4SettingsShots("fr_dark", "ar_", true)

private val dspcRules = listOf(
        HookRule("managed", HookEvent.PRE_TOOL_USE, "*", "outlaw-approve --socket \$OUTLAW_SOCK", timeoutSeconds = 600, managed = true),
        HookRule("lint", HookEvent.POST_TOOL_USE, "write_file|edit_file", "npm run lint --silent"),
        HookRule("tests", HookEvent.STOP, command = "npm test -- --run", timeoutSeconds = 120),
        HookRule("notif", HookEvent.SESSION_START, command = "./scripts/annonce.sh", enabled = false),
    )
