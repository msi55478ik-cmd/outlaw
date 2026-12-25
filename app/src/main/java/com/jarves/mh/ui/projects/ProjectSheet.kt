package com.jarves.mh.ui.projects

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.*
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.firstrun.ChoiceRow
import com.jarves.mh.ui.firstrun.FirstRunFrame

internal fun sourceLabelRes(source: ProjectSource): Int = when (source) {
    ProjectSource.NEW -> R.string.projsheet_source_new
    ProjectSource.FOLDER -> R.string.projsheet_source_folder
    ProjectSource.GIT -> R.string.projsheet_source_git
    ProjectSource.ZIP -> R.string.projsheet_source_zip
}

internal fun modeLabelRes(mode: ProjectApprovalMode): Int = when (mode) {
    ProjectApprovalMode.DEMANDER -> R.string.projsheet_mode_demander
    ProjectApprovalMode.PLAN -> R.string.projsheet_mode_plan
    ProjectApprovalMode.AUTO -> R.string.projsheet_mode_auto
}

internal fun modeHintRes(mode: ProjectApprovalMode): Int = when (mode) {
    ProjectApprovalMode.DEMANDER -> R.string.projsheet_mode_demander_hint
    ProjectApprovalMode.PLAN -> R.string.projsheet_mode_plan_hint
    ProjectApprovalMode.AUTO -> R.string.projsheet_mode_auto_hint
}

internal fun templateLabelRes(template: AndroidTemplate?): Int = when (template) {
    null -> R.string.project_type_general
    AndroidTemplate.COMPOSE -> R.string.project_type_compose
    AndroidTemplate.XML -> R.string.project_type_xml
}


internal fun errorRes(error: ProjectDraftError): Int = when (error) {
    ProjectDraftError.NAME -> R.string.projsheet_error_name
    ProjectDraftError.URL -> R.string.projsheet_error_url
    ProjectDraftError.PICK -> R.string.projsheet_error_pick
}

/** Test tag of the sheet's single engine row (2.2 fix 4). */
const val PROJECT_ENGINE_ROW_TAG = "project_engine_row"

/** « Demander » first: the safe default stays the first choice. */
internal val SHEET_MODES = listOf(ProjectApprovalMode.DEMANDER, ProjectApprovalMode.PLAN, ProjectApprovalMode.AUTO)

/**
 * S2: the project sheet — name, where it comes from (new / folder / git clone / zip), its folder, its engine and its
 * approval mode (« Demander » by default). Every edit goes to [onChange], which the host saves at once.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProjectSheet(
    draft: ProjectDraft,
    usedSlugs: Set<String>,
    busy: Boolean,
    message: String?,
    onChange: (ProjectDraft) -> Unit,
    onPickFolder: () -> Unit,
    onPickZip: () -> Unit,
    onCreate: (ProjectDraft) -> Unit,
    onLater: () -> Unit,
    inFirstRun: Boolean = true,
    /** F4 (audit C #35): the engines installed now (null = all, previews and tests). */
    installedAgents: Set<com.jarves.mh.model.AgentKind>? = null,
) {
    val c = OutlawTheme.colors
    var showErrors by remember { mutableStateOf(false) }
    val error = ProjectDrafts.validate(draft)
    // S2b: the same sheet from the Projets screen — no step chrome, « Annuler » instead of « Plus tard ».
    FirstRunFrame(
        stepNumber = if (inFirstRun) com.jarves.mh.ui.firstrun.LEGACY_STEP_COUNT else null,
        title = stringResource(if (inFirstRun) R.string.firstrun_project_title else R.string.projects_new_project),
        body = null,
        bottom = {
            OutlawButtonPair(
                primary = ButtonSpec(stringResource(R.string.projsheet_create), { if (error == null) onCreate(draft) else showErrors = true }, enabled = !busy),
                secondary = ButtonSpec(stringResource(if (inFirstRun) R.string.firstrun_later else R.string.action_cancel), onLater, kind = ButtonKind.Secondary, enabled = !busy),
            )
        },
    ) {
        SectionLabel(stringResource(R.string.projsheet_source), flat = true)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s2), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
            ProjectSource.entries.forEach { source ->
                OutlawChip(
                    label = stringResource(sourceLabelRes(source)),
                    selected = draft.source == source,
                    onClick = { onChange(draft.copy(source = source)) },
                    enabled = !busy,
                )
            }
        }
        OutlawTextField(
            value = draft.name,
            onValueChange = { onChange(draft.copy(name = it)) },
            label = stringResource(R.string.projsheet_name),
            isError = showErrors && error == ProjectDraftError.NAME,
            supportingText = if (showErrors && error == ProjectDraftError.NAME) stringResource(R.string.projsheet_error_name) else null,
            enabled = !busy,
        )
        when (draft.source) {
            ProjectSource.GIT -> OutlawTextField(
                value = draft.gitUrl,
                onValueChange = { onChange(draft.copy(gitUrl = it)) },
                label = stringResource(R.string.projsheet_git_url),
                placeholder = "https://",
                mono = true,
                isError = showErrors && error == ProjectDraftError.URL,
                supportingText = if (showErrors && error == ProjectDraftError.URL) stringResource(R.string.projsheet_error_url) else null,
                enabled = !busy,
            )
            ProjectSource.FOLDER, ProjectSource.ZIP -> {
                val pickLabel = stringResource(if (draft.source == ProjectSource.FOLDER) R.string.projsheet_pick_folder else R.string.projsheet_pick_zip)
                OutlawRow(
                    title = draft.pickedLabel ?: pickLabel,
                    value = if (draft.pickedLabel != null) pickLabel else null,
                    trailing = RowTrailing.Chevron,
                    onClick = if (busy) null else (if (draft.source == ProjectSource.FOLDER) onPickFolder else onPickZip),
                )
                if (showErrors && error == ProjectDraftError.PICK) {
                    Text(stringResource(R.string.projsheet_error_pick), style = OutlawType.bodySmall, color = c.danger)
                }
            }
            ProjectSource.NEW -> if (!inFirstRun) {
                // S2b: the Android templates of the old « Nouveau projet » dialog live on as a choice of the sheet.
                SectionLabel(stringResource(R.string.project_type), flat = true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s2), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
                    listOf<AndroidTemplate?>(null, AndroidTemplate.COMPOSE, AndroidTemplate.XML).forEach { template ->
                        OutlawChip(
                            label = stringResource(templateLabelRes(template)),
                            selected = draft.androidTemplate == template,
                            onClick = { onChange(draft.copy(androidTemplate = template)) },
                            enabled = !busy,
                        )
                    }
                }
            }
        }
        ProjectDrafts.folderName(draft, usedSlugs)?.let { folder ->
            OutlawRow(title = stringResource(R.string.projsheet_path), trailing = RowTrailing.Value(folder))
        }
        // 2.2 fix 4 (ChatGPT/Material « exposed dropdown »): one « Moteur  Outlaw › » row opens the engine list, instead of
        // nine chips over three lines.
        var enginesOpen by remember { mutableStateOf(false) }
        androidx.compose.foundation.layout.Box {
            OutlawRow(
                title = stringResource(R.string.projsheet_engine),
                trailing = RowTrailing.Value(draft.engine.brand),
                onClick = if (busy) null else ({ enginesOpen = true }),
                modifier = Modifier.testTag(PROJECT_ENGINE_ROW_TAG),
            )
            androidx.compose.material3.DropdownMenu(expanded = enginesOpen, onDismissRequest = { enginesOpen = false }) {
                // F4 (audit C #35): an engine that is not installed is shown as such and cannot be picked.
                val choices = installedAgents?.let { ProjectEngines.choices(it) } ?: EngineId.entries.filter { it.agent != null }.map { it to true }
                choices.forEach { (engine, usable) ->
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(if (usable) engine.brand else stringResource(R.string.f4_proj_engine_to_install, engine.brand)) },
                        trailingIcon = if (usable && draft.engine == engine) ({ androidx.compose.material3.Icon(com.jarves.mh.ui.design.OutlawIcons.Check, null) }) else null,
                        onClick = { enginesOpen = false; onChange(draft.copy(engine = engine)) },
                        enabled = usable,
                    )
                }
            }
        }
        SectionLabel(stringResource(R.string.projsheet_mode), flat = true)
        SHEET_MODES.forEach { mode ->
            ChoiceRow(
                title = stringResource(modeLabelRes(mode)),
                subtitle = stringResource(modeHintRes(mode)),
                selected = draft.mode == mode,
                onClick = { if (!busy) onChange(draft.copy(mode = mode)) },
            )
        }
        message?.let { Text(it, style = OutlawType.bodySmall, color = c.textSecondary) }
    }
}
