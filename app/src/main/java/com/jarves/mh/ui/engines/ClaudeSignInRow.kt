package com.jarves.mh.ui.engines

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.runtime.ClaudeSignIn
import com.jarves.mh.runtime.ClaudeSignInState

/** F8: the row's live value for a sign-in state; null = nothing to show (not started). */
internal fun claudeSignInValueRes(state: ClaudeSignInState): Int? = when (state) {
    ClaudeSignInState.Idle -> null
    ClaudeSignInState.Starting -> R.string.f8_claude_signin_opening
    is ClaudeSignInState.Waiting -> R.string.f8_claude_signin_waiting
    ClaudeSignInState.Checking -> R.string.f8_claude_signin_checking
    ClaudeSignInState.Done -> R.string.f8_claude_signin_done
    is ClaudeSignInState.Failed -> when (state.reason) {
        ClaudeSignIn.Reason.NO_CLAUDE -> R.string.f8_claude_signin_no_claude
        ClaudeSignIn.Reason.CODE_REFUSED -> R.string.f8_claude_signin_refused
        ClaudeSignIn.Reason.TIMEOUT -> R.string.f8_claude_signin_timeout
        ClaudeSignIn.Reason.NOT_SAVED -> R.string.f8_claude_signin_not_saved
        ClaudeSignIn.Reason.FAILED -> R.string.f8_claude_signin_failed
    }
}

/** 0.2.2 A3-9: the plain sentence under a failed sign-in — what happened and what to do, never the tool's own words. */
internal fun claudeSignInWhyRes(reason: ClaudeSignIn.Reason): Int = when (reason) {
    ClaudeSignIn.Reason.NO_CLAUDE -> R.string.v022e_signin_why_no_claude
    ClaudeSignIn.Reason.CODE_REFUSED -> R.string.v022e_signin_why_refused
    ClaudeSignIn.Reason.TIMEOUT -> R.string.v022e_signin_why_timeout
    ClaudeSignIn.Reason.NOT_SAVED -> R.string.v022e_signin_why_not_saved
    ClaudeSignIn.Reason.FAILED -> R.string.v022e_signin_why_failed
}

const val CLAUDE_SIGNIN_RETRY_TAG = "claude_signin_retry"
const val CLAUDE_SIGNIN_BACK_TAG = "claude_signin_back"

/**
 * F8 (beta 4): « Se connecter » for Claude on the phone — a title and the live value; while the browser is open, a
 * « Code » field for the code Claude shows when it cannot come back by itself. The pasted-token form stays below.
 */
@Composable
internal fun ClaudeSignInRows(state: ClaudeSignInState, onStart: () -> Unit, onCode: (String) -> Unit, onDismiss: () -> Unit = {}) {
    val busy = state == ClaudeSignInState.Starting || state == ClaudeSignInState.Checking
    val failed = state is ClaudeSignInState.Failed
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clickable(enabled = !busy, role = Role.Button, onClick = onStart)
                .padding(vertical = 8.dp)
                .testTag("claude_signin"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.f8_claude_signin), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
            claudeSignInValueRes(state)?.let { res ->
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(res),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("claude_signin_value"),
                )
            }
        }
        // 0.2.2 A3-9 (Guest's audit: « Code refusé » in red and nothing else — no reason, no way on, no way back): a
        // failed sign-in says why in one plain sentence, with « Réessayer » (emerald) and « Retour » (back to the row).
        if (state is ClaudeSignInState.Failed) {
            Text(
                stringResource(claudeSignInWhyRes(state.reason)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("claude_signin_why"),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onStart, modifier = Modifier.heightIn(min = 48.dp).testTag(CLAUDE_SIGNIN_RETRY_TAG)) {
                    Text(stringResource(R.string.v022e_signin_retry))
                }
                androidx.compose.material3.TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp).testTag(CLAUDE_SIGNIN_BACK_TAG)) {
                    Text(stringResource(R.string.v022e_signin_back))
                }
            }
        }
        if (state is ClaudeSignInState.Waiting) {
            // Critic NIT-3: the pasted code stays out of saved instance state.
            var code by remember { mutableStateOf("") }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it },
                    label = { Text(stringResource(R.string.f8_claude_signin_code)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.weight(1f).testTag("claude_signin_code"),
                )
                // F8: « Valider » appears once the field holds a code (never a greyed button to decode).
                if (ClaudeSignIn.cleanCode(code) != null) {
                    Button(
                        onClick = { onCode(code); code = "" },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("claude_signin_send"),
                    ) { Text(stringResource(R.string.f8_claude_signin_send)) }
                }
            }
        }
    }
}
