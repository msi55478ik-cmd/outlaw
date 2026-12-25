package com.jarves.mh.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SystemUpdateAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.AdaptiveActionRow
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/** Whether the Linux upgrade card has anything to show (an offer, a running upgrade, or a result to read). */
fun LinuxUpgradeState.cardVisible(): Boolean = upgradeAvailable || phase != LinuxUpgradePhase.Idle

/**
 * 0.4 D8: the opt-in Ubuntu 24.04 move (L6's [LinuxUpgradeState]) on the Outlaw kit, for Settings > Stockage and
 * the Agent screen. Offer (what changes, size, Wi-Fi) → confirm (keeps projects + Google login) → progress →
 * done / rolled back (nothing lost, Copier le journal) / failed (Réessayer). "Plus tard" hides the offer for this
 * screen visit; a result is cleared with OK ([onDismissResult]).
 */
@Composable
fun LinuxUpgradeCard(
    state: LinuxUpgradeState,
    onUpgrade: () -> Unit,
    onDismissResult: () -> Unit,
    modifier: Modifier = Modifier,
    /** Test hook: open with the confirm dialog showing. */
    initialConfirm: Boolean = false,
) {
    var later by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(initialConfirm) }
    val phase = state.phase
    if (phase == LinuxUpgradePhase.Idle && (!state.upgradeAvailable || later)) return

    if (confirm) {
        val c = OutlawTheme.colors
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.d8_lx_confirm_title)) },
            text = { Text(stringResource(R.string.d8_lx_confirm_body, state.downloadLabel)) },
            confirmButton = {
                TextButton(onClick = { confirm = false; onUpgrade() }) {
                    Text(stringResource(R.string.l04_linux_upgrade_action), color = c.textPrimary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    val context = LocalContext.current
    @Suppress("DEPRECATION") // B0: LocalClipboard (suspend) migration is lane T/M work, not a mechanical bump
    val clipboard = LocalClipboardManager.current
    val copyLog: (String) -> Unit = { detail ->
        clipboard.setText(AnnotatedString(listOfNotNull(state.baseLabel.ifBlank { null }, detail).joinToString("\n")))
        Toast.makeText(context, context.getString(R.string.d8_lx_log_copied), Toast.LENGTH_SHORT).show()
    }

    when (phase) {
        LinuxUpgradePhase.Idle -> UpgradeShell(
            modifier = modifier,
            icon = Icons.Outlined.SystemUpdateAlt,
            tone = Tone.Accent,
            title = stringResource(R.string.l04_linux_upgrade_title),
            kicker = null,
        ) {
            // 2.2 (Guest 11:28): the download size only; the base's name lives in « À propos ».
            Body(state.downloadLabel)
            AdaptiveActionRow(spacing = Space.s2) {
                PrimaryButton(stringResource(R.string.l04_linux_upgrade_action), onClick = { confirm = true })
                SecondaryButton(stringResource(R.string.l04_linux_upgrade_later), onClick = { later = true })
            }
        }
        is LinuxUpgradePhase.Running -> UpgradeShell(
            modifier = modifier,
            icon = Icons.Outlined.SystemUpdateAlt,
            tone = Tone.Accent,
            title = stringResource(R.string.l04_linux_upgrade_switching),
            kicker = null,
        ) {
            val c = OutlawTheme.colors
            Text(
                phase.message,
                style = MaterialTheme.typography.bodyMedium,
                color = c.textPrimary,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            if (phase.indeterminate) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.surfaceRaised)
            } else {
                com.jarves.mh.ui.design.OutlawProgressBar(phase.progress, fill = c.accent) // DRFIX6 N2: no stop dot
            }
            val done = phase.downloadedBytes
            val total = phase.totalBytes
            if (done != null && total != null && total > 0) {
                Text(
                    stringResource(
                        R.string.d8_lx_progress_bytes,
                        android.text.format.Formatter.formatShortFileSize(context, done),
                        android.text.format.Formatter.formatShortFileSize(context, total),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.textSecondary,
                )
            }
            Body(stringResource(R.string.d8_lx_running_note))
        }
        is LinuxUpgradePhase.Done -> UpgradeShell(
            modifier = modifier,
            icon = Icons.Outlined.CheckCircle,
            tone = Tone.Success,
            title = phase.message,
            kicker = null,
            announce = true,
        ) {
            AdaptiveActionRow(spacing = Space.s2) {
                PrimaryButton(stringResource(R.string.d8_lx_ok), onClick = onDismissResult)
            }
        }
        is LinuxUpgradePhase.RolledBack -> UpgradeShell(
            modifier = modifier,
            icon = Icons.Outlined.History,
            tone = Tone.Warning,
            title = stringResource(R.string.d8_lx_rolled_back_title),
            kicker = null,
            announce = true,
        ) {
            Body(phase.message, maxLines = 4)
            AdaptiveActionRow(spacing = Space.s2) {
                SecondaryButton(stringResource(R.string.d04_copy_log), onClick = { copyLog(phase.message) }, icon = com.jarves.mh.ui.design.OutlawIcons.Copy)
                PrimaryButton(stringResource(R.string.d8_lx_ok), onClick = onDismissResult)
            }
        }
        is LinuxUpgradePhase.Failed -> UpgradeShell(
            modifier = modifier,
            icon = Icons.Outlined.ErrorOutline,
            tone = Tone.Danger,
            title = stringResource(R.string.d8_lx_failed_title),
            kicker = null,
            announce = true,
        ) {
            Body(phase.message, maxLines = 4)
            AdaptiveActionRow(spacing = Space.s2) {
                if (state.upgradeAvailable) PrimaryButton(stringResource(R.string.d8_lx_retry), onClick = { confirm = true })
                SecondaryButton(stringResource(R.string.d04_copy_log), onClick = { copyLog(phase.message) }, icon = com.jarves.mh.ui.design.OutlawIcons.Copy)
                SecondaryButton(stringResource(R.string.d8_lx_ok), onClick = onDismissResult)
            }
        }
    }
}

private enum class Tone { Accent, Success, Warning, Danger }

@Composable
private fun UpgradeShell(
    modifier: Modifier,
    icon: ImageVector,
    tone: Tone,
    title: String,
    kicker: String?,
    announce: Boolean = false,
    content: @Composable () -> Unit,
) {
    val c = OutlawTheme.colors
    val tint = when (tone) {
        Tone.Accent -> c.accentText
        Tone.Success -> c.success
        Tone.Warning -> c.warning
        Tone.Danger -> c.danger
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Radius.shapeM,
        color = c.surface,
        contentColor = c.textPrimary,
        border = BorderStroke(1.dp, c.border),
    ) {
        Column(Modifier.padding(Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            Row(verticalAlignment = Alignment.Top) {
                Icon(icon, null, Modifier.padding(top = 2.dp).size(22.dp), tint = tint)
                Spacer(Modifier.width(Space.s3))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = c.textPrimary,
                        modifier = Modifier.semantics {
                            heading()
                            if (announce) liveRegion = LiveRegionMode.Polite
                        },
                    )
                    if (kicker != null) {
                        Text(kicker, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = tint)
                    }
                }
            }
            content()
        }
    }
}

@Composable
private fun Body(text: String, maxLines: Int = Int.MAX_VALUE) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = OutlawTheme.colors.textSecondary,
        maxLines = maxLines,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}
