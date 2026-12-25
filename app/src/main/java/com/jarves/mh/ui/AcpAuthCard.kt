package com.jarves.mh.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.6 sign-in card of an ACP engine (Cursor, Copilot) in Settings → Coding agent: the CLI's own login (its URL and,
 * for Copilot, the device code), or a saved token. Ends with the engine's mode note (« Demander »).
 */
@Composable
internal fun AcpAuthCard(agent: AgentKind, actions: AcpAuthActions) {
    val c = OutlawTheme.colors
    val uri = LocalUriHandler.current
    val ui = actions.state.takeIf { it.agent == agent } ?: AcpAuthUiState(agent = agent)
    val hasToken = actions.hasToken(agent)
    // F2: plain remember: a key never goes into the saved-instance Bundle (audit B #29).
    var token by androidx.compose.runtime.remember(agent) { mutableStateOf("") }
    val isCursor = agent == AgentKind.CURSOR
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.acp_auth_title, stringResource(agent.titleRes())), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(12.dp))
            when {
                // F2 (audit B #11-12, #29): « Connecté » only after the CLI's own sign-in really completed; a pasted token
                // nothing has tried yet reads « Clé enregistrée ».
                ui.signedIn -> Text(stringResource(R.string.acp_auth_signed_in), style = MaterialTheme.typography.bodyMedium, color = c.success)
                hasToken -> Text(stringResource(R.string.mcp1_key_set), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.testTag(ACP_TOKEN_SAVED_TAG))
                ui.running -> {
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = c.accent, trackColor = c.border)
                    ui.code?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(stringResource(R.string.acp_auth_code, it), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    ui.url?.let { url ->
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { runCatching { uri.openUri(url) } }, modifier = Modifier.fillMaxWidth()) {
                            Text(stringResource(R.string.acp_auth_open_link))
                        }
                    }
                }
                else -> {
                    if (ui.failed) {
                        Text(stringResource(R.string.acp_auth_failed), style = MaterialTheme.typography.bodySmall, color = c.danger)
                        Spacer(Modifier.height(8.dp))
                    }
                    Button(onClick = { actions.onStartLogin(agent) }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.acp_auth_start_login))
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            if (hasToken) {
                OutlinedButton(onClick = { actions.onForgetToken(agent) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.acp_auth_forget_token))
                }
            } else {
                // A4 (2.1): FLAG_SECURE while this key field is on screen (ref-counted; screenshots and Recents never keep it).
                com.jarves.mh.ui.approval.SecureWindow()
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it.trim() },
                    label = { Text(stringResource(if (isCursor) R.string.acp_auth_token_cursor else R.string.acp_auth_token_copilot)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { actions.onSaveToken(agent, token); token = "" },
                    enabled = token.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(stringResource(R.string.acp_auth_save_token)) }
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(signinModeNoteRes(agent)), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            Spacer(Modifier.height(4.dp))
            Text(stringResource(R.string.acp_auth_preview_note), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
}

/** F2: the card's line for a pasted token not tried yet (« Clé enregistrée »). */
internal const val ACP_TOKEN_SAVED_TAG = "acp_token_saved"
