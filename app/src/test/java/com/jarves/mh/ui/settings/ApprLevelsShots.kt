package com.jarves.mh.ui.settings

import com.jarves.mh.hooks.ActionKind
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.approval.AgentIdentity
import com.jarves.mh.ui.approval.TeDemandeCard
import com.jarves.mh.ui.approval.TeDemandeUiState
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Approvals rework (Guest 2026-10-26 10:18Z) goldens: Réglages › Approbations with levels (default, per project, all
 * « Toujours » rules with revoke), a project's level picker, and the « L’agent veut … » card. fr light/dark, Arabic RTL.
 */
abstract class ApprLevelsShots(private val prefix: String, private val variant: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "${prefix}_appr_$variant$name"

    private val levels = ApprovalLevelsUi(
        global = ApprovalLevel.AUTO,
        choices = mapOf("p1" to ApprovalChoice.AUTO, "p2" to ApprovalChoice.LIBRE, "p3" to ApprovalChoice.PRUDENT),
        followsDefault = setOf("p1"),
        always = listOf(
            // Design critic B1 R2 M3: a rule that covers its family reads « npm (projet) ».
            AlwaysRuleRow("boutique-abidjan", "boutique-abidjan", "npm test", family = "npm"),
            // Outlaw 0.1.1 final (promise B): a push, an install from the internet or a copy to another machine is never
            // remembered, so the list only ever shows in-project commands.
            AlwaysRuleRow("boutique-abidjan", "boutique-abidjan", "./gradlew testDebugUnitTest"),
            AlwaysRuleRow("notes", "notes", "npm run build"),
        ),
    )

    @Test fun page() = shot(n("page"), dark) { ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals.take(3), levels = levels), onBack = {}) }
    @Test fun picker() = shot(n("picker"), dark) {
        ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals.take(3), levels = levels), onBack = {}, initialPicker = sampleApprovals.first().projectId)
    }
    @Test fun card() = shot(n("card"), dark) {
        TeDemandeCard(
            TeDemandeUiState.AskShell(
                requestId = "boutique-abidjan__1",
                agent = AgentIdentity("Build", "Claude Code", "", ""),
                scope = "boutique-abidjan",
                createdAt = 0L,
                command = "git push origin main",
                alwaysScope = "git push origin main",
                wants = ActionKind.GIT_PUSH,
            ),
            com.jarves.mh.ui.approval.FakeApprovalPort(),
            reduceMotion = true,
        )
    }
    /** Design critic B1 R2 M3: in Prudent, « Toujours » names the family it covers (« Toujours : npm (projet) »). */
    @Test fun cardFamily() = shot(n("card_family"), dark) {
        TeDemandeCard(
            TeDemandeUiState.AskShell(
                requestId = "boutique-abidjan__2",
                agent = AgentIdentity("Build", "Claude Code", "", ""),
                scope = "boutique-abidjan",
                createdAt = 0L,
                command = "npm test",
                alwaysScope = "npm test",
                family = "npm",
            ),
            com.jarves.mh.ui.approval.FakeApprovalPort(),
            reduceMotion = true,
        )
    }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ApprLevelsShotsFrLight : ApprLevelsShots("fr_light", "", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ApprLevelsShotsFrDark : ApprLevelsShots("fr_dark", "", true)

@Config(sdk = [33], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ApprLevelsShotsArDark : ApprLevelsShots("fr_dark", "ar_", true)

@Config(sdk = [33], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class ApprLevelsShotsArLight : ApprLevelsShots("fr_light", "ar_", false)
