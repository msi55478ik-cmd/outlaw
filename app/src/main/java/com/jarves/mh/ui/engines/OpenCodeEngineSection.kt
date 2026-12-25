package com.jarves.mh.ui.engines

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.runtime.OpenCodeServerStatus
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/** S1: OpenCode Web's actions, wired to the RuntimeToolsController (install = install or update to the pinned build). */
data class OpenCodeEngineActions(
    val onInstall: () -> Unit = {},
    val onRemove: () -> Unit = {},
    val onCheckUpdate: () -> Unit = {},
)

/** OpenCode Web once installed: where it opens, whether it runs, and « Désinstaller » (install/update live in [EngineDetail]). */
@Composable
internal fun OpenCodeEngineSection(state: AppUiState, actions: OpenCodeEngineActions) {
    if (!state.openCodeInstalled || state.openCodeInstalling) return
    val c = OutlawTheme.colors
    Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        val running = state.openCodeServer.status == OpenCodeServerStatus.RUNNING
        Text(
            stringResource(if (running) R.string.engine_opencode_running else R.string.engine_opencode_where),
            style = MaterialTheme.typography.bodySmall,
            color = c.textSecondary,
        )
        SecondaryButton(
            text = stringResource(R.string.engine_action_remove),
            onClick = actions.onRemove,
            enabled = !running,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
