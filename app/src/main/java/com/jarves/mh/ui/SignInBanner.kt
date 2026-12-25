package com.jarves.mh.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Shown above the composer when Antigravity cannot take a request because the Google account is
 * not signed in. It runs the whole sign-in inline (browser opens, paste code), so sending never
 * fails silently.
 */
@Composable
internal fun AntigravitySignInBanner(
    auth: AntigravityAuthState,
    checking: Boolean,
    onStart: () -> Unit,
    onSubmitCode: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var logOpen by rememberSaveable { mutableStateOf(false) }
    val colors = OutlawTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Radius.shapeM,
        color = colors.surface,
        border = BorderStroke(1.dp, colors.border),
    ) {
        Column(Modifier.padding(Space.s4), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
            val busy = checking || auth.status == AntigravityAuthStatus.STARTING || auth.status == AntigravityAuthStatus.COMPLETING
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("", Modifier.padding(start = Space.s2))
                }
                Text(
                    when {
                        checking -> stringResource(R.string.hci_composer_signin_checking)
                        else -> stringResource(R.string.hci_composer_signin_needed)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f),
                )
            }
            auth.message?.takeIf { it.isNotBlank() && !checking && auth.status != AntigravityAuthStatus.SIGNED_OUT }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (auth.status == AntigravityAuthStatus.ERROR) colors.danger else colors.textSecondary,
                )
            }
            when (auth.status) {
                AntigravityAuthStatus.AWAITING_CODE -> {
                    OutlinedTextField(
                        value = code,
                        onValueChange = { code = it },
                        label = { Text(stringResource(R.string.st_one_time_auth_code)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = Radius.shapeS,
                    )
                    Button(
                        onClick = { onSubmitCode(code); code = "" },
                        enabled = code.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                        shape = Radius.shapeS,
                    ) { Text(stringResource(R.string.st_complete_signin)) }
                }
                AntigravityAuthStatus.STARTING, AntigravityAuthStatus.COMPLETING -> LinearProgressIndicator(Modifier.fillMaxWidth())
                AntigravityAuthStatus.SIGNED_OUT, AntigravityAuthStatus.ERROR -> if (!checking) {
                    Button(onClick = onStart, modifier = Modifier.fillMaxWidth(), shape = Radius.shapeS) {
                        Text(stringResource(R.string.agent_google_signin))
                    }
                }
                AntigravityAuthStatus.SIGNED_IN -> Unit
            }
            if (auth.status == AntigravityAuthStatus.ERROR) {
                TextButton(onClick = { logOpen = true }, modifier = Modifier.align(Alignment.Start)) {
                    Text(stringResource(R.string.hci_diag_open))
                }
            }
        }
    }
    if (logOpen) AgentDiagnosticsDialog(onDismiss = { logOpen = false })
}
