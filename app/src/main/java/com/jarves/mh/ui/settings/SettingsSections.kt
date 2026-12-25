package com.jarves.mh.ui.settings

import com.jarves.mh.ui.design.OutlawIcons
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.outlaw.run.Autonomy
import com.jarves.mh.outlaw.run.NetQuality
import com.jarves.mh.ui.AppUpdateStatus
import com.jarves.mh.ui.design.ListRow
import com.jarves.mh.ui.design.RowDivider
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.theme.OutlawTheme
import java.text.DateFormat
import java.util.Date
import com.jarves.mh.ui.design.ios.OutlawSwitch

@Composable
internal fun SettingsChevron() {
    Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, contentDescription = null, tint = OutlawTheme.colors.textTertiary, modifier = Modifier.size(20.dp))
}

@Composable
internal fun ProjectApprovalMode.label(): String = stringResource(
    when (this) {
        ProjectApprovalMode.DEMANDER -> R.string.s4_mode_demander
        ProjectApprovalMode.PLAN -> R.string.s4_mode_plan
        ProjectApprovalMode.AUTO -> R.string.s4_mode_auto
    },
)

/** Réglages › « Projets et approbations › » (A2: the one store, read per project). */
@Composable
internal fun ProjectsApprovalsRow(ui: ProjectsApprovalsUi, onOpen: () -> Unit) {
    SettingsGlassGroup {
        ListRow(
            title = stringResource(R.string.s4_approvals_row),
            icon = Icons.Outlined.VerifiedUser,
            onClick = onOpen,
            trailing = { SettingsChevron() },
        )
    }
}

/** DS-E #23: the explanation under an inset-grouped card (iOS section footer): Footnote 13, textTertiary, 16 dp in from the card edge, 6 dp above. */
@Composable
internal fun SettingsGlassFooter(text: String, modifier: Modifier = Modifier) {
    val inset = com.jarves.mh.ui.design.ios.IosMetrics.layoutMargin + 16.dp
    Text(
        text,
        style = com.jarves.mh.ui.design.ios.IosType.footnote,
        color = OutlawTheme.colors.textTertiary,
        modifier = modifier.fillMaxWidth().padding(start = inset, end = inset, top = 6.dp),
    )
}

/** Réglages › Mises à jour: the app's own channel — check, then download (sha256-verified) and install. */
@Composable
internal fun UpdatesGroup(ui: UpdatesUi, extra: (@Composable () -> Unit)? = null) {
    val context = LocalContext.current
    SettingsGlassGroup {
        val available = ui.availableVersion
        // DUPLICATES #15: the version lives in « À propos »; this row says « Recherche… » or « À jour », and an
        // available update is named once, by the « Installer la version x » row below.
        val subtitle = when {
            ui.checking -> stringResource(R.string.s4_update_checking)
            available != null || ui.checkFailed -> null
            ui.lastCheckedAt > 0L -> stringResource(R.string.s4_update_uptodate)
            else -> null
        }
        ListRow(
            title = stringResource(R.string.s4_update_check),
            value = subtitle,
            icon = Icons.Outlined.SystemUpdate,
            onClick = if (ui.checking) null else ui.onCheck,
        )
        // 2.2 copy cut: an error is the one sentence a row may carry, under it (never as its value).
        if (ui.checkFailed && !ui.checking) UpdateError(stringResource(R.string.s4_update_check_failed))
        if (available != null) {
            RowDivider()
            val busy = ui.status == AppUpdateStatus.DOWNLOADING || ui.status == AppUpdateStatus.INSTALLING
            ListRow(
                title = stringResource(R.string.s4_update_install),
                value = when (ui.status) {
                    AppUpdateStatus.DOWNLOADING -> if (ui.totalBytes > 0) {
                        stringResource(
                            R.string.s4_update_downloading,
                            Formatter.formatShortFileSize(context, ui.downloadedBytes),
                            Formatter.formatShortFileSize(context, ui.totalBytes),
                        )
                    } else stringResource(R.string.s4_update_downloading_unknown)
                    AppUpdateStatus.INSTALLING -> stringResource(R.string.s4_update_installing)
                    else -> null
                },
                danger = ui.status == AppUpdateStatus.ERROR,
                icon = Icons.Outlined.CloudDownload,
                onClick = when {
                    busy -> null
                    ui.status == AppUpdateStatus.ERROR -> { { ui.onDismissError(); ui.onInstall() } }
                    else -> ui.onInstall
                },
            )
            when (ui.status) {
                AppUpdateStatus.PERMISSION_REQUIRED -> UpdateError(stringResource(R.string.s4_update_permission))
                AppUpdateStatus.ERROR -> UpdateError(ui.error ?: stringResource(R.string.s4_update_check_failed))
                else -> Unit
            }
            if (ui.status == AppUpdateStatus.DOWNLOADING && ui.totalBytes > 0) {
                com.jarves.mh.ui.design.OutlawProgressBar(
                    ui.downloadedBytes.toFloat() / ui.totalBytes,
                    fill = com.jarves.mh.ui.theme.OutlawTheme.colors.accent,
                    modifier = Modifier.padding(horizontal = Space.s4, vertical = Space.s2),
                ) // DRFIX6 N2: the app's one bar, no stop dot
            }
        }
        if (extra != null) {
            RowDivider()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.Top) { extra() }
        }
    }
}

/** An update error under its row (2.2 copy cut: errors are the sentences that stay; they never sit in a row's value). */
@Composable
private fun UpdateError(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = com.jarves.mh.ui.theme.OutlawTheme.colors.danger,
        modifier = Modifier.padding(start = Space.s4 + 20.dp + Space.s4, end = Space.s4, bottom = Space.s3),
    )
}
