package com.jarves.mh.ui.engines

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.2 n°3 — the version row of an engine page (Guest's screenshot of Moteurs › Antigravity; the update row of
 * Hark / Settings › Général › Mise à jour). The SECOND agreed exception to « no version on screen » (see
 * NoVersionOnScreenGuardTest): an engine's own number, on its own page only, never Outlaw's.
 *
 *  - up to date after a recent check: « Version 1.4.12 » · « À jour »;
 *  - an update: « Version 1.4.12 », « 1.4.12 → 1.5.0 » under it and ONE emerald « Mettre à jour »;
 *  - no check for a day (or none since the app started): « Vérifier » instead of « À jour »;
 *  - « Revenir à la version précédente » lives under ⋯ in the top bar ([EngineMoreMenu]).
 * The update itself is the existing updater (it asks, verifies the download, and starts the new build before it replaces
 * the old one).
 */
internal const val ENGINE_VERSION_TAG = "engine_version"
internal const val ENGINE_UPDATE_TAG = "engine_update"
internal const val ENGINE_CHECK_TAG = "engine_check"
internal const val ENGINE_MORE_TAG = "engine_more"

/** An update check older than a day — or none since the app started — is stale: « Vérifier » shows. */
internal fun engineCheckIsStale(checkedAt: Long?, now: Long): Boolean = checkedAt == null || now - checkedAt > 86_400_000L

/** « 1.4.12 → 1.5.0 », both numbers isolated left-to-right (Arabic keeps the arrow's order); null without an update. */
internal fun engineUpdateLine(row: EngineRowState): String? {
    val from = engineInstalledVersion(row) ?: return null
    val to = row.updateTo?.let { Regex("""\d+(\.\d+)+""").find(it)?.value } ?: return null
    return com.jarves.mh.ui.design.ltrIsolate(from + " \u2192 " + to)
}

@Composable
internal fun EngineVersionSection(
    row: EngineRowState,
    checkedAt: Long?,
    checking: Boolean,
    onUpdate: (() -> Unit)?,
    onCheck: () -> Unit,
    now: Long = System.currentTimeMillis(),
) {
    if (row.builtIn || !row.installed || row.installing || row.updating) return
    val number = engineInstalledVersion(row)
    val update = engineUpdateLine(row)
    val stale = engineCheckIsStale(checkedAt, now)
    val versionWord = stringResource(R.string.v022d_version)
    com.jarves.mh.ui.design.ios.InsetGroupedSection {
        com.jarves.mh.ui.design.ios.InsetGroupedRow(
            title = if (number != null) "$versionWord $number" else versionWord,
            value = if (update == null && !stale && !checking) stringResource(R.string.v022d_up_to_date) else null,
            below = update?.let { line ->
                { Text(line, style = MaterialTheme.typography.bodySmall, color = OutlawTheme.colors.textSecondary) }
            },
            trailing = when {
                checking -> ({
                    Box(Modifier.requiredSize(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = OutlawTheme.colors.accent)
                    }
                })
                update != null -> ({
                    OutlawButton(
                        stringResource(R.string.v022d_update),
                        onClick = { onUpdate?.invoke() },
                        modifier = Modifier.testTag(ENGINE_UPDATE_TAG),
                        kind = ButtonKind.Accent,
                        enabled = onUpdate != null,
                    )
                })
                stale -> ({
                    TextButton(onClick = onCheck, modifier = Modifier.heightIn(min = 48.dp).testTag(ENGINE_CHECK_TAG)) {
                        Text(stringResource(R.string.v022d_check), color = OutlawTheme.colors.accentText, style = MaterialTheme.typography.bodyLarge)
                    }
                })
                else -> null
            },
            divider = false,
            modifier = Modifier.testTag(ENGINE_VERSION_TAG),
        )
    }
}

/** ⋯ of an engine page: « Revenir à la version précédente » (only when a previous build is kept). */
@Composable
internal fun EngineMoreMenu(onRollback: (() -> Unit)?) {
    if (onRollback == null) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.requiredSize(48.dp).testTag(ENGINE_MORE_TAG)) {
            Icon(Icons.Outlined.MoreHoriz, contentDescription = stringResource(R.string.dspb_more), tint = MaterialTheme.colorScheme.onSurface)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.v021_rollback)) },
                onClick = { open = false; onRollback() },
                modifier = Modifier.testTag(ENGINE_ROLLBACK_TAG),
            )
        }
    }
}
