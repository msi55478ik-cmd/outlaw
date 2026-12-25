package com.jarves.mh.ui.settings

import androidx.compose.foundation.layout.requiredSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.tools.HookRule
import com.jarves.mh.tools.HooksState
import com.jarves.mh.ui.tools.HooksForgetDialog
import com.jarves.mh.ui.tools.hooksSections

/**
 * Réglages › Approbations: the levels page (approvals rework, Guest 2026-10-26 10:18Z) — the default level, each
 * project's level, the « Toujours » rules — and the active project's hooks on the same page.
 */
@Composable
internal fun ProjectsApprovalsScreen(
    ui: ProjectsApprovalsUi,
    onBack: () -> Unit,
    initialPicker: String? = null,
    /** DSP-C2 §6: the active project's hooks on the same page (« Toujours autorisé », « Règles »); null = none. */
    hooks: ApprovalsHooks? = null,
) {
    // beta-4 F1 (critic S-D2, carried since R2): the A2 page (« Demander / Plan / Auto » per project) is gone; every
    // caller lands on the levels page (Prudent / Auto / Libre). ApprovalsLegacyGoneTest pins it.
    ApprovalLevelsScreen(ui, ui.levels, onBack, initialPicker, hooks)
}

@Composable
private fun PageBack(label: String, onBack: () -> Unit) {
    // 48 dp touch target inside the 44 dp nav bar (overflows the bar evenly; A11yAudit minimum).
    // DRFIX8 (DR-DRFIX6 M2): the one back link, naming the parent. DRFIX10 (RV-DRFIX8 SHOULD 3): the parent is passed in —
    // Réglages for the Approvals page, the Approvals list for one project's mode picker.
    com.jarves.mh.ui.engines.IosBackLink(label, onBack = onBack)
}

/** DSP-C2 §6 (« Hooks et approbations » merged into Approbations): the active project's hooks and their actions. */
internal class ApprovalsHooks(
    val state: HooksState,
    val projectName: String?,
    val onAddRule: () -> Unit = {},
    val onOpenRule: (HookRule) -> Unit = {},
    val onToggleRule: (HookRule, Boolean) -> Unit = { _, _ -> },
    val onForget: (String) -> Unit = {},
    val onRetry: () -> Unit = {},
)

// --- Approvals rework (Guest 2026-10-26 10:18Z: « Les autorisations des agents n'ont aucun sens… ») ----------------------

/** Picker target: one project, or the global default. */
private const val GLOBAL_PICKER = "__global__"

@Composable
internal fun com.jarves.mh.hooks.ApprovalChoice.choiceLabel(): String = when (this) {
    com.jarves.mh.hooks.ApprovalChoice.PRUDENT -> stringResource(R.string.appr_level_prudent)
    com.jarves.mh.hooks.ApprovalChoice.AUTO -> stringResource(R.string.appr_level_auto)
    com.jarves.mh.hooks.ApprovalChoice.LIBRE -> stringResource(R.string.appr_level_libre)
    com.jarves.mh.hooks.ApprovalChoice.PLAN -> ProjectApprovalMode.PLAN.label()
}

@Composable
internal fun com.jarves.mh.hooks.ApprovalLevel.levelLabel(): String = com.jarves.mh.hooks.ApprovalChoice.of(engineMode, this).choiceLabel()

/**
 * The Approbations page with levels: « Par défaut » (global level), one row per project (its choice), the all-projects
 * « Toujours pour ce projet » list with a revoke per rule (the family it covers), then the active project's hook rules.
 * Choosing Libre shows a one-time warning. Phone behaviour: non vérifié sur téléphone.
 */
@Composable
private fun ApprovalLevelsScreen(ui: ProjectsApprovalsUi, lv: ApprovalLevelsUi, onBack: () -> Unit, initialPicker: String?, hooks: ApprovalsHooks?) {
    var forget by remember { mutableStateOf<String?>(null) }
    forget?.let { entry -> HooksForgetDialog(entry, onConfirm = { forget = null; hooks?.onForget?.invoke(entry) }, onDismiss = { forget = null }) }
    var pickerFor by rememberSaveable { mutableStateOf(initialPicker) }
    /** A pending Libre pick waiting for the one-time warning: (projectId or GLOBAL_PICKER). */
    // F5 (AUDIT A #55): the one-time Libre warning stays up across a rotation.
    var warnFor by rememberSaveable { mutableStateOf<String?>(null) }
    fun applyChoice(target: String, choice: com.jarves.mh.hooks.ApprovalChoice, followDefault: Boolean) {
        if (target == GLOBAL_PICKER) choice.level?.let(lv.onSetGlobal) else lv.onSetChoice(target, choice, followDefault)
    }
    warnFor?.let { target ->
        SettingsGlassDialog(
            title = stringResource(R.string.appr_libre_warn_title),
            body = stringResource(R.string.appr_libre_warn_body),
            confirm = stringResource(R.string.appr_libre_warn_ok),
            destructive = true,
            onConfirm = {
                warnFor = null
                lv.onLibreWarned()
                applyChoice(target, com.jarves.mh.hooks.ApprovalChoice.LIBRE, false)
            },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { warnFor = null },
        )
    }
    val target = pickerFor
    if (target != null && (target == GLOBAL_PICKER || ui.rows.any { it.projectId == target })) {
        BackHandler { pickerFor = null }
        val isGlobal = target == GLOBAL_PICKER
        val row = ui.rows.firstOrNull { it.projectId == target }
        ApprovalChoicePicker(
            title = if (isGlobal) stringResource(R.string.appr_default_row) else row!!.name,
            current = if (isGlobal) com.jarves.mh.hooks.ApprovalChoice.of(ProjectApprovalMode.DEMANDER, lv.global) else lv.choices[target],
            options = if (isGlobal) com.jarves.mh.hooks.ApprovalChoice.entries.filter { it.level != null } else com.jarves.mh.hooks.ApprovalChoice.entries,
            followDefault = if (isGlobal) null else (target in lv.followsDefault),
            globalLabel = lv.global.levelLabel(),
            onBack = { pickerFor = null },
            onFollowDefault = { lv.onSetChoice(target, com.jarves.mh.hooks.ApprovalChoice.of(ProjectApprovalMode.DEMANDER, lv.global), true) },
            onPick = { choice ->
                if (choice == com.jarves.mh.hooks.ApprovalChoice.LIBRE && !lv.libreWarned) warnFor = target
                else applyChoice(target, choice, false)
            },
        )
        return
    }
    val c = OutlawTheme.colors
    LargeTitleScaffold(
        title = stringResource(R.string.s4_approvals_page_title),
        navigation = { PageBack(stringResource(R.string.settings_title), onBack) },
        grouped = true,
    ) {
        item(key = "default") {
            InsetGroupedSection(header = stringResource(R.string.appr_default_section)) {
                InsetGroupedRow(
                    title = stringResource(R.string.appr_default_row),
                    modifier = Modifier.testTag("approval-global"),
                    trailing = { Text(lv.global.levelLabel(), style = IosType.body, color = c.textSecondary) },
                    chevron = true,
                    divider = false,
                    onClick = { pickerFor = GLOBAL_PICKER },
                )
            }
        }
        // 0.2.0 AA1/AA3: the person's « Règles » (ask / refuse, never allow) and the mode per computer.
        if (com.jarves.mh.outlaw.tool.HumanRules.installed) item(key = "rules") {
            val rules by com.jarves.mh.outlaw.tool.HumanRules.state.collectAsState()
            HumanRulesSections(
                rules,
                onSet = { a, d -> com.jarves.mh.outlaw.tool.HumanRules.set(a, d) },
                onRemove = { com.jarves.mh.outlaw.tool.HumanRules.remove(it) },
                onComputer = { k, m -> com.jarves.mh.outlaw.tool.HumanRules.setComputer(k, m) },
            )
        }
        item(key = "modes") {
            InsetGroupedSection(header = stringResource(R.string.s4_approvals_section_modes)) {
                if (ui.rows.isEmpty()) InsetGroupedRow(title = stringResource(R.string.s4_approvals_none), divider = false)
                ui.rows.forEachIndexed { i, row ->
                    val choice = lv.choices[row.projectId]
                    InsetGroupedRow(
                        title = row.name,
                        modifier = Modifier.semantics { heading() }.testTag("approval-row-${row.projectId}"),
                        trailing = { Text(choice?.choiceLabel() ?: lv.global.levelLabel(), style = IosType.body, color = c.textSecondary) }, // no A2 word (critic F1 N-R2-1)
                        chevron = true,
                        divider = i < ui.rows.lastIndex,
                        onClick = { pickerFor = row.projectId },
                    )
                }
            }
        }
        item(key = "always") {
            // Design critic B1 R2 M2/M3: ONE « Toujours pour ce projet » list (the hooks page's « Toujours autorisé » showed
            // the same rules again), no footer; a rule that covers its command's family reads « npm (projet) ».
            InsetGroupedSection(header = stringResource(R.string.appr_always_section)) {
                if (lv.always.isEmpty()) InsetGroupedRow(title = stringResource(R.string.appr_always_none), divider = false)
                lv.always.forEachIndexed { i, rule ->
                    val label = rule.family?.let { stringResource(R.string.appr_family_project, "\u2066$it\u2069") } ?: "\u2066${rule.display}\u2069"
                    val cd = stringResource(R.string.appr_revoke_cd, label)
                    InsetGroupedRow(
                        // A command reads left to right, also in Arabic (LRI … PDI isolates it from the RTL line).
                        title = label,
                        // beta-4 F3: the list holds every project's rules, so the row names its project — a live value
                        // (the merge 52422581 had dropped it with the subtitles). Beside the « × » it goes under the title.
                        value = "\u2066${rule.projectName}\u2069",
                        modifier = Modifier.testTag("approval-always-${rule.slug}-$i"),
                        trailing = {
                            // 48 dp target, Lucide X (no emoji).
                            IconButton(onClick = { lv.onRevoke(rule) }, modifier = Modifier.requiredSize(48.dp).testTag("approval-revoke-${rule.slug}-$i")) {
                                Icon(com.jarves.mh.ui.design.OutlawIcons.Close, contentDescription = cd, tint = c.textSecondary, modifier = Modifier.size(20.dp))
                            }
                        },
                        divider = i < lv.always.lastIndex,
                    )
                }
            }
        }
        hooks?.let { hk -> hooksSections(hk.state, hk.projectName, hk.onAddRule, hk.onOpenRule, hk.onToggleRule, { forget = it }, hk.onRetry, showAllowed = false) }
    }
}

/** One picker: the levels (and Plan for a project), each described once; for a project, « Suivre le réglage par défaut » first. */
@Composable
private fun ApprovalChoicePicker(
    title: String,
    current: com.jarves.mh.hooks.ApprovalChoice?,
    options: List<com.jarves.mh.hooks.ApprovalChoice>,
    followDefault: Boolean?,
    globalLabel: String,
    onBack: () -> Unit,
    onFollowDefault: () -> Unit,
    onPick: (com.jarves.mh.hooks.ApprovalChoice) -> Unit,
) {
    val c = OutlawTheme.colors
    val check: @Composable () -> Unit = { Icon(com.jarves.mh.ui.design.OutlawIcons.Check, contentDescription = null, tint = c.textPrimary, modifier = Modifier.size(20.dp)) }
    LargeTitleScaffold(title = title, navigation = { PageBack(stringResource(R.string.s4_approvals_page_title), onBack) }, grouped = true) {
        if (followDefault != null) {
            item(key = "follow") {
                InsetGroupedSection {
                    InsetGroupedRow(
                        title = stringResource(R.string.appr_follow_default, globalLabel),
                        modifier = Modifier.semantics { this.selected = followDefault }.testTag("approval-follow-default"),
                        trailing = if (followDefault) check else null,
                        divider = false,
                        onClick = onFollowDefault,
                    )
                }
            }
        }
        item(key = "picker") {
            InsetGroupedSection(header = stringResource(R.string.s4_approvals_section_modes)) {
                options.forEachIndexed { i, choice ->
                    val selected = followDefault != true && current == choice
                    InsetGroupedRow(
                        title = choice.choiceLabel(),
                        modifier = Modifier.semantics { this.selected = selected }.testTag("approval-choice-${choice.name}"),
                        trailing = if (selected) check else null,
                        divider = i < options.lastIndex,
                        onClick = { onPick(choice) },
                    )
                }
            }
        }
    }
}
