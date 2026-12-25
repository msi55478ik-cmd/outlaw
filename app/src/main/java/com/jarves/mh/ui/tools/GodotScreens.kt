package com.jarves.mh.ui.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.engine.LocalEngineInstall as GdInstall
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 2.2 « Godot dans Outlaw »: the install card in Réglages › Outils (size, free space, progress, cancel, error +
 * « Réessayer », installed version, « Arrêter Godot »). Same shape as the Blender engine card (lane v22-bl).
 */
@Composable
internal fun GodotEngineCard(
    state: GdInstall,
    onInstall: () -> Unit,
    onCancel: () -> Unit,
    onStop: () -> Unit,
) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s3), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Text(stringResource(R.string.godot_title), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary)
        val (line, danger) = when (state) {
            GdInstall.NoLinux -> stringResource(R.string.godot_no_linux) to false
            GdInstall.Checking -> stringResource(R.string.godot_checking) to false
            is GdInstall.NotInstalled -> stringResource(R.string.godot_size, state.downloadMb.toInt(), state.installedMb.toInt()) +
                (if (state.freeMb >= 0) com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.godot_free, godotMb(state.freeMb)) else "") to false
            is GdInstall.NoSpace -> stringResource(R.string.godot_no_space, godotMb(state.needMb), godotMb(state.freeMb)) to true
            is GdInstall.Installing -> when (state.step) {
                GdInstall.Installing.Step.PREPARE -> stringResource(R.string.godot_preparing)
                GdInstall.Installing.Step.DOWNLOAD -> stringResource(R.string.godot_downloading, ((state.progress ?: 0f) * 100).toInt())
                GdInstall.Installing.Step.INSTALL -> stringResource(R.string.godot_installing, ((state.progress ?: 0f) * 100).toInt())
            } to false
            is GdInstall.Installed -> stringResource(R.string.installed) to false
            is GdInstall.Failed -> stringResource(R.string.godot_failed, stringResource(godotReason(state.detail))) to true
        }
        Text(
            line, style = MaterialTheme.typography.bodySmall, color = if (danger) c.danger else c.textSecondary,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (state is GdInstall.Installing) {
            val p = state.progress
            if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.textTertiary.copy(alpha = 0.25f))
            // beta-3 merge (UxAOneProgressBarTest): the app's one determinate bar.
            else com.jarves.mh.ui.design.OutlawProgressBar(p, fill = c.accent, modifier = Modifier.fillMaxWidth())
        }
        val action: Pair<Int, () -> Unit>? = when (state) {
            is GdInstall.NotInstalled -> R.string.godot_install to onInstall
            is GdInstall.NoSpace, is GdInstall.Failed -> R.string.godot_retry to onInstall
            is GdInstall.Installing -> R.string.godot_cancel to onCancel
            is GdInstall.Installed -> R.string.godot_stop to onStop
            else -> null
        }
        if (action != null) {
            val label = stringResource(action.first)
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(Radius.m))
                    .clickableRow { action.second() }.semantics { role = Role.Button },
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    label, style = MaterialTheme.typography.bodyLarge,
                    color = if (state is GdInstall.Installing || state is GdInstall.Installed) c.textSecondary else c.accent,
                )
            }
        }
    }
}

/** The engine's short reason code, in plain words in the phone's language (critic r1 SHOULD-8). */
internal fun godotReason(code: String): Int = when (code) {
    "checksum" -> R.string.godot_err_checksum
    "network" -> R.string.godot_err_network
    "timeout" -> R.string.godot_err_timeout
    "no_space" -> R.string.godot_err_no_space
    "io" -> R.string.godot_err_io
    "archive" -> R.string.godot_err_archive
    "unsafe_path" -> R.string.godot_err_unsafe
    else -> R.string.godot_err_other
}

/** « 850 Mo » / « 1,2 Go » in the phone's locale. */
@Composable
private fun godotMb(mb: Long): String = if (mb >= 1_000) stringResource(R.string.godot_gb, String.format(java.util.Locale.getDefault(), "%.1f", mb / 1000.0))
else stringResource(R.string.godot_mb, mb.toInt())
