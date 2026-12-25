package com.jarves.mh.ui.engines

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.AcpAuthActions
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.titleRes

/** v2e: the two engines Guest asked for, shipped « expérimental » (AcpEnginesB2 says why). */
internal val B2_EXPERIMENTAL: Set<EngineId> = setOf(EngineId.HERMES, EngineId.OPENCLAW, EngineId.GEMINI_CLI)

internal const val B2_KEY_CARD_TAG = "engine_b2_key_card"

/** F2: the key card’s line when OpenRouter refused the key or did not answer. */
internal const val B2_KEY_ERROR_TAG = "engine_b2_key_error"

/** v22-gem: the key the card asks for — a Gemini API key for Gemini CLI, an OpenRouter key for Hermes / OpenClaw. */
internal fun b2KeyTitleRes(agent: AgentKind): Int =
    if (agent == AgentKind.GEMINI_CLI) R.string.engine_gemini_key_title else R.string.engine_b2_key_title

/**
 * v2e: Hermes Agent / OpenClaw sign-in. Only a provider key (OpenRouter): no account login exists for them in ACP mode.
 * The key goes to the same vault entry the Cursor / Copilot token uses (AcpAuthController, « ACP_<ENGINE> »), and is given
 * to the agent as OPENROUTER_API_KEY when it starts — never written into the guest.
 */
@Composable
internal fun AcpKeyCard(agent: AgentKind, actions: AcpAuthActions) {
    val c = OutlawTheme.colors
    val hasKey = actions.hasToken(agent) || (actions.state.agent == agent && actions.state.signedIn)
    // F2: plain remember: a key never goes into the saved-instance Bundle.
    var key by androidx.compose.runtime.remember(agent) { mutableStateOf("") }
    val name = stringResource(agent.titleRes())
    val check = actions.state.takeIf { it.agent == agent }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth().testTag(B2_KEY_CARD_TAG),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(b2KeyTitleRes(agent)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Spacer(Modifier.height(12.dp))
            if (hasKey) {
                Text(stringResource(R.string.engine_b2_key_saved), style = MaterialTheme.typography.bodyMedium, color = c.success)
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { actions.onForgetToken(agent) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.acp_auth_forget_token))
                }
            } else {
                // A4 (2.1): FLAG_SECURE while this key field is on screen (ref-counted; screenshots and Recents never keep it).
                com.jarves.mh.ui.approval.SecureWindow()
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim() },
                    label = { Text(stringResource(b2KeyTitleRes(agent))) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                // F2 (audit C #42): the key is checked with OpenRouter before it is saved; a refusal or no answer says so.
                when {
                    check?.running == true -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(bottom = 8.dp), color = c.accent, trackColor = c.border)
                    check?.keyCheck == com.jarves.mh.ui.OpenRouterKeyCheck.Result.REFUSED ->
                        Text(stringResource(R.string.engine_state_key_refused), style = MaterialTheme.typography.bodySmall, color = c.danger, modifier = Modifier.padding(bottom = 8.dp).testTag(B2_KEY_ERROR_TAG))
                    check?.keyCheck == com.jarves.mh.ui.OpenRouterKeyCheck.Result.UNREACHABLE ->
                        Text(stringResource(R.string.d6_err_network), style = MaterialTheme.typography.bodySmall, color = c.danger, modifier = Modifier.padding(bottom = 8.dp).testTag(B2_KEY_ERROR_TAG))
                    // r5: accepted, but the phone could not store it (Keystore failure): never a silent nothing.
                    check?.failed == true ->
                        Text(stringResource(R.string.f2_key_not_saved), style = MaterialTheme.typography.bodySmall, color = c.danger, modifier = Modifier.padding(bottom = 8.dp).testTag(B2_KEY_ERROR_TAG))
                }
                // beta-4 F3 (r2 GeminiEngineShots): the app's one secondary button — its disabled label (textTertiary on
                // surfaceRaised) stays legible; Material's OutlinedButton at 38 % measured 1.7:1 on this card.
                com.jarves.mh.ui.design.SecondaryButton(
                    text = stringResource(R.string.acp_auth_save_token),
                    onClick = { actions.onSaveToken(agent, key); key = "" },
                    enabled = key.isNotBlank() && check?.running != true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (agent == AgentKind.GEMINI_CLI) {
                Spacer(Modifier.height(16.dp))
                var model by rememberSaveable { mutableStateOf(actions.geminiModel) }
                GeminiModelPicker(model, onSelect = { model = it; actions.onGeminiModel(it) })
            }
            // beta-4 F3 (AUDIT C #43): no « Pourquoi c'est expérimental » block nor « Pas encore testé sur un téléphone » —
            // the row's « expérimental » badge says it; only a known download size stays (a value, not a sentence).
            if (agent == AgentKind.GEMINI_CLI) {
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.engine_gemini_size), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
    }
}
