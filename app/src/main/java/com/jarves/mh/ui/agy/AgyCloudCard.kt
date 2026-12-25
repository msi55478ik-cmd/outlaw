package com.jarves.mh.ui.agy

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarves.mh.R
import com.jarves.mh.cloud.AgyCloudClient
import com.jarves.mh.cloud.CloudError
import com.jarves.mh.cloud.CloudVmState
import com.jarves.mh.ui.design.BadgeTone
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawBadge
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawCard
import com.jarves.mh.ui.design.OutlawChip
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

const val AC_CARD_TAG = "ac_card"
const val AC_ADD_KEY_TAG = "ac_add_key"
const val AC_RUN_TAG = "ac_run"
const val AC_SEND_TAG = "ac_send"
const val AC_FETCH_TAG = "ac_fetch"
const val AC_APK_TAG = "ac_apk"
const val AC_DELETE_TAG = "ac_delete"
const val AC_BUDGET_TAG = "ac_budget_"
const val AC_SUMMARY_TAG = "ac_summary"
const val AC_SUMMARY_SEND_TAG = "ac_summary_send"

val LocalAgyCloud = staticCompositionLocalOf<AgyCloudController?> { null }

/** The person-facing actions of the card (a controller in the app, no-ops in goldens). */
data class AgyCloudActions(
    val refresh: () -> Unit = {},
    val run: (String) -> Unit = {},
    val send: () -> Unit = {},
    val list: () -> Unit = {},
    val fetch: (String) -> Unit = {},
    val closeFiles: () -> Unit = {},
    val buildApk: () -> Unit = {},
    val delete: () -> Unit = {},
    val cancel: () -> Unit = {},
    val budget: (Long) -> Unit = {},
    val confirmUpload: () -> Unit = {},
    val dismissUpload: () -> Unit = {},
)

@StringRes
internal fun cloudErrorText(e: CloudError): Int = when (e) {
    CloudError.NO_KEY -> R.string.ac_err_no_key
    CloudError.BAD_KEY -> R.string.ac_err_bad_key
    CloudError.NO_ACCESS -> R.string.ac_err_access
    CloudError.QUOTA -> R.string.ac_err_quota
    CloudError.EXPIRED -> R.string.ac_err_expired
    CloudError.NOT_FOUND -> R.string.ac_err_not_found
    CloudError.DISK -> R.string.ac_err_disk
    CloudError.API_CHANGED -> R.string.ac_err_api
    CloudError.NETWORK -> R.string.ac_err_network
    CloudError.SERVER -> R.string.ac_err_server
    CloudError.TOO_BIG -> R.string.ac_err_too_big
    CloudError.TIMEOUT -> R.string.ac_err_timeout
    CloudError.FAILED -> R.string.ac_err_failed
}

@StringRes
internal fun cloudStateText(s: CloudVmState): Int = when (s) {
    CloudVmState.NONE -> R.string.ac_state_none
    CloudVmState.ACTIVE -> R.string.ac_state_active
    CloudVmState.SLEEPING -> R.string.ac_state_sleeping
    CloudVmState.EXPIRED -> R.string.ac_state_expired
}

@StringRes
internal fun cloudBusyText(step: String): Int = when (step) {
    "start" -> R.string.ac_busy_start
    "upload" -> R.string.ac_busy_upload
    "download" -> R.string.ac_busy_download
    "files" -> R.string.ac_busy_files
    "status" -> R.string.ac_busy_status
    "cancel" -> R.string.ac_busy_cancel
    "plan" -> R.string.ac_busy_plan
    else -> R.string.ac_busy_run
}

/** « 300 k » / « 1 M », with each locale's own thousand / million word. */
@Composable
internal fun cloudBudgetLabel(tokens: Long): String =
    if (tokens >= 1_000_000L) stringResource(R.string.ac_budget_m, (tokens / 1_000_000L).toInt())
    else stringResource(R.string.ac_budget_k, (tokens / 1_000L).toInt())

/** Bytes as « 12,4 Mo » in the person's locale (Android's own formatter). */
@Composable
private fun cloudSize(bytes: Long): String = android.text.format.Formatter.formatShortFileSize(LocalContext.current, bytes)

/** The app's card: reads [LocalAgyCloud]; nothing when there is no controller. Drop-in for the « Ordinateur » page at merge. */
@Composable
fun AgyCloudSection(modifier: Modifier = Modifier, keyState: Any? = null, projectKey: String? = null, onAddKey: (() -> Unit)? = null) {
    val controller = LocalAgyCloud.current ?: return
    val ui by controller.ui.collectAsStateWithLifecycle()
    // [keyState] is the Gemini key section's state, [projectKey] the open project: either changing re-reads the card.
    LaunchedEffect(controller, keyState, projectKey) { controller.refresh() }
    AgyCloudCard(
        ui,
        AgyCloudActions(
            refresh = controller::refresh, run = controller::runTask, send = controller::sendProject, list = controller::listFiles,
            fetch = controller::fetch, closeFiles = controller::closeFiles, buildApk = controller::buildApk, delete = controller::deleteVm,
            cancel = controller::cancel, budget = controller::setBudget,
            confirmUpload = controller::confirmUpload, dismissUpload = controller::dismissUpload,
        ),
        modifier,
        onAddKey = onAddKey,
    )
}

/**
 * v22-ag « Ordinateur cloud »: Google's Antigravity agent in a Linux VM Google hosts (Gemini API, preview). Honest by
 * design: it says it is Google's, that it is a preview, that tokens are billed on the person's key, what state the VM is
 * in and what went wrong. Not verified on a phone.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgyCloudCard(ui: AgyCloudUi, actions: AgyCloudActions, modifier: Modifier = Modifier, onAddKey: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    var task by rememberSaveable { mutableStateOf("") }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    OutlawCard(modifier.fillMaxWidth().testTag(AC_CARD_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.Server, null, Modifier.size(OutlawSizes.iconSmall + 4.dp), tint = c.textPrimary)
            Spacer(Modifier.width(OutlawSpacing.x2))
            Text(stringResource(R.string.ac_title), style = OutlawType.titleSmall, color = c.textPrimary, modifier = Modifier.weight(1f))
            OutlawBadge(stringResource(R.string.ac_preview), tone = BadgeTone.Neutral)
        }
        Spacer(Modifier.padding(top = OutlawSpacing.x1))
        // What is happening now (busy, error, last file) sits above the controls: seen without scrolling. The agent's answer follows them.
        ui.busy?.let { step ->
            Row(Modifier.fillMaxWidth().padding(top = OutlawSpacing.x2), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(cloudBusyText(step)), style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
                if (step != "cancel") {
                    TextButton(onClick = actions.cancel, modifier = Modifier.heightIn(min = OutlawSizes.touchMin)) { Text(stringResource(R.string.ac_cancel)) }
                }
            }
        }
        ui.error?.let { Text(stringResource(cloudErrorText(it)), style = OutlawType.bodySmall, color = c.danger, modifier = Modifier.padding(top = OutlawSpacing.x2)) }
        ui.lastFile?.let { Text(stringResource(R.string.ac_saved, it), style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.padding(top = OutlawSpacing.x2)) }
        Spacer(Modifier.padding(top = OutlawSpacing.x2))
        when {
            // 0.2.2 n°3 (Guest's screenshot): no instructions about the Coffre — one « Ajouter ma clé » that opens the secure key card.
            !ui.hasKey -> if (onAddKey != null) {
                OutlawButton(stringResource(R.string.v022d_add_my_key), onAddKey, Modifier.testTag(AC_ADD_KEY_TAG), ButtonKind.Secondary, OutlawIcons.Key)
            }
            !ui.hasProject -> Text(stringResource(R.string.ac_no_project), style = OutlawType.bodySmall, color = c.textPrimary)
            else -> {
                val state = stringResource(cloudStateText(ui.vm))
                Text(
                    if (ui.envShort != null) stringResource(R.string.ac_state_line, state, ui.envShort) else state,
                    style = OutlawType.bodySmall, color = c.textPrimary,
                )
                Spacer(Modifier.padding(top = OutlawSpacing.x2))
                Text(stringResource(R.string.ac_budget), style = OutlawType.bodySmall, color = c.textSecondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
                    AgyCloudClient.BUDGETS.forEach { b ->
                        OutlawChip(
                            cloudBudgetLabel(b),
                            Modifier.testTag(AC_BUDGET_TAG + b),
                            onClick = { actions.budget(b) },
                            selected = ui.budget == b,
                            enabled = ui.busy == null,
                        )
                    }
                }
                OutlawTextField(
                    task, { task = it },
                    Modifier.fillMaxWidth(),
                    label = stringResource(R.string.ac_task_label),
                    placeholder = stringResource(R.string.ac_task_hint),
                    singleLine = false,
                    enabled = ui.busy == null,
                )
                Spacer(Modifier.padding(top = OutlawSpacing.x2))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2), verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2)) {
                    OutlawButton(stringResource(R.string.ac_run), { actions.run(task) }, Modifier.testTag(AC_RUN_TAG), icon = OutlawIcons.Play, enabled = ui.busy == null && task.isNotBlank())
                    OutlawButton(stringResource(R.string.ac_send), actions.send, Modifier.testTag(AC_SEND_TAG), ButtonKind.Secondary, OutlawIcons.Upload, enabled = ui.busy == null)
                    OutlawButton(stringResource(R.string.ac_fetch), actions.list, Modifier.testTag(AC_FETCH_TAG), ButtonKind.Secondary, OutlawIcons.Download, enabled = ui.busy == null && ui.vm != CloudVmState.NONE)
                    OutlawButton(stringResource(R.string.ac_apk), actions.buildApk, Modifier.testTag(AC_APK_TAG), ButtonKind.Secondary, OutlawIcons.Server, enabled = ui.busy == null)
                    if (ui.vm != CloudVmState.NONE && ui.vm != CloudVmState.EXPIRED) {
                        OutlawButton(stringResource(R.string.ac_delete), { confirmDelete = true }, Modifier.testTag(AC_DELETE_TAG), ButtonKind.Quiet, OutlawIcons.Trash, enabled = ui.busy == null)
                    }
                }
            }
        }
        ui.result?.let { Text(it.take(1_500), style = OutlawType.bodySmall, color = c.textSecondary, modifier = Modifier.padding(top = OutlawSpacing.x2)) }
    }
    ui.files?.let { files ->
        AlertDialog(
            onDismissRequest = actions.closeFiles,
            icon = { Icon(OutlawIcons.Download, null, tint = OutlawTheme.colors.textPrimary) },
            title = { Text(stringResource(R.string.ac_fetch)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (files.isEmpty()) Text(stringResource(R.string.ac_files_empty), style = OutlawType.bodySmall)
                    files.forEach { f ->
                        Text(
                            ltr(f.path.removePrefix("workspace/")),
                            style = OutlawType.bodySmall,
                            modifier = Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin).clickable(role = Role.Button) { actions.fetch(f.path) }.padding(vertical = OutlawSpacing.x2),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = actions.closeFiles) { Text(stringResource(R.string.ag_close)) } },
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.ac_delete)) },
            text = { Text(stringResource(R.string.ac_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; actions.delete() }) { Text(stringResource(R.string.ac_delete)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.ac_cancel)) } },
        )
    }
    ui.pending?.let { pending -> AgyUploadSummary(pending, actions, firstVm = ui.vm == CloudVmState.NONE || ui.vm == CloudVmState.EXPIRED) }
}

/** A file path inside RTL text: isolated left-to-right, so « .env » never reads « env. » in Arabic. */
internal fun ltr(path: String): String = "\u2066$path\u2069"

/** What is about to leave the phone, before it does: count, size, the secrets kept back. Nothing is sent without « Envoyer ». */
@Composable
internal fun AgyUploadSummary(pending: PendingUpload, actions: AgyCloudActions, firstVm: Boolean = false) {
    val plan = pending.plan
    AlertDialog(
        onDismissRequest = actions.dismissUpload,
        modifier = Modifier.testTag(AC_SUMMARY_TAG),
        icon = { Icon(OutlawIcons.Upload, null, tint = OutlawTheme.colors.textPrimary) },
        title = { Text(stringResource(if (pending.apk) R.string.ac_apk else R.string.ac_send)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (pending.changed) {
                    Text(stringResource(R.string.ac_sum_changed), style = OutlawType.bodySmall, color = OutlawTheme.colors.textPrimary)
                    Spacer(Modifier.padding(top = OutlawSpacing.x2))
                }
                Text(stringResource(R.string.ac_sum_files, plan.files, cloudSize(plan.bytes)), style = OutlawType.bodySmall)
                Spacer(Modifier.padding(top = OutlawSpacing.x2))
                if (plan.tooBig) {
                    Text(stringResource(R.string.ac_err_too_big), style = OutlawType.bodySmall, color = OutlawTheme.colors.danger)
                } else if (plan.excluded.isEmpty()) {
                    Text(stringResource(R.string.ac_sum_none), style = OutlawType.bodySmall)
                } else {
                    Text(stringResource(R.string.ac_sum_kept), style = OutlawType.bodySmall)
                    plan.excluded.forEach { Text("\u2022 " + ltr(it), style = OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary) }
                    if (plan.moreExcluded > 0) Text(stringResource(R.string.ac_sum_more, plan.moreExcluded), style = OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary)
                }
                if (plan.unscanned > 0) {
                    Spacer(Modifier.padding(top = OutlawSpacing.x2))
                    Text(stringResource(R.string.ac_sum_unscanned, plan.unscanned), style = OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary)
                }
                if (firstVm) {
                    Spacer(Modifier.padding(top = OutlawSpacing.x2))
                    Text(stringResource(R.string.ac_sum_first), style = OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary)
                }
                Spacer(Modifier.padding(top = OutlawSpacing.x2))
                Text(stringResource(R.string.ac_sum_where), style = OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary)
            }
        },
        confirmButton = {
            TextButton(onClick = actions.confirmUpload, enabled = !plan.tooBig, modifier = Modifier.heightIn(min = OutlawSizes.touchMin).testTag(AC_SUMMARY_SEND_TAG)) {
                Text(stringResource(R.string.ac_sum_send))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.dismissUpload, modifier = Modifier.heightIn(min = OutlawSizes.touchMin)) { Text(stringResource(R.string.ac_cancel)) }
        },
    )
}
