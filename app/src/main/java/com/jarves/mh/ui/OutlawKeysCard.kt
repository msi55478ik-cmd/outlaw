package com.jarves.mh.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.layout.width
import com.jarves.mh.ui.engines.BrandTile
import com.jarves.mh.ui.engines.logo

/** What the « Clés » card of the Outlaw engine shows and does (state from the H2 key store; no secret ever in it). */
data class OutlawKeyActions(
    val keys: List<ProviderKey> = emptyList(),
    /** Antigravity's key-mode Gemini key exists (it serves the native engine too). */
    val sharedGemini: Boolean = false,
    val error: String? = null,
    val onAdd: (ProviderId, String) -> Unit = { _, _ -> },
    val onRemove: (String) -> Unit = {},
    /** « Revérifier »: one fresh models-list check of a key that is not OK, its status updated (RV-H1b2 MUST 1c). */
    val onRecheck: (String) -> Unit = {},
    /** Keys being checked again right now (« Revérifier » progress; RV-H1b3 SHOULD 3). */
    val checking: Set<String> = emptySet(),
)

/** The vendor's own name (brands, not translated). */
internal fun ProviderId.brand(): String = when (this) {
    ProviderId.GEMINI -> "Gemini"
    ProviderId.DEEPSEEK -> "DeepSeek"
    ProviderId.OPENAI_COMPATIBLE -> "OpenAI-compatible"
    ProviderId.ANTHROPIC -> "Anthropic"
    ProviderId.OPENAI -> "OpenAI"
    ProviderId.OPENROUTER -> "OpenRouter"
    ProviderId.META -> "Meta (Muse)"
}

/**
 * Lane H1b: the « Outlaw » engine's key card in Settings → Coding agent — its saved keys (vendor, label, last 4, check
 * status), paste a new one (stored encrypted, then checked with one models-list call), check a non-OK one again
 * (« Revérifier ») or remove one. Gemini first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OutlawKeysCard(actions: OutlawKeyActions) {
    val c = OutlawTheme.colors
    var provider by rememberSaveable { mutableStateOf(ProviderId.GEMINI) }
    var secret by rememberSaveable { mutableStateOf("") }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.outlaw_keys_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Spacer(Modifier.height(12.dp))
            if (actions.keys.isEmpty() && !actions.sharedGemini) {
                Text(stringResource(R.string.outlaw_keys_none), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
            actions.keys.forEach { key ->
                // LOGOS2-a: the logo tile + label keep the full width; the actions sit on their own end-aligned line, so
                // the label never wraps character by character at font150 (DR-LOGOS MUST).
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        BrandTile(key.provider.logo(), 26.dp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("${key.provider.brand()}${com.jarves.mh.ui.design.joinSeparator()}${key.label}${com.jarves.mh.ui.design.joinSeparator()}…${key.hint}", style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
                            Text(
                                if (key.alias in actions.checking) stringResource(R.string.outlaw_keys_checking) else stringResource(OutlawEngineWiring.statusRes(key.status)),
                                style = MaterialTheme.typography.bodySmall,
                                color = when (key.status) {
                                    KeyStatus.OK -> c.success
                                    KeyStatus.UNCHECKED -> c.textSecondary
                                    else -> c.danger
                                },
                            )
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(start = 36.dp), horizontalArrangement = Arrangement.End) {
                        if (key.status != KeyStatus.OK) {
                            TextButton(onClick = { actions.onRecheck(key.alias) }, enabled = key.alias !in actions.checking) { Text(stringResource(R.string.outlaw_keys_recheck)) }
                        }
                        TextButton(onClick = { actions.onRemove(key.alias) }) { Text(stringResource(R.string.outlaw_keys_remove)) }
                    }
                }
            }
            if (actions.sharedGemini) {
                Text(stringResource(R.string.outlaw_keys_shared_gemini), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlawEngineWiring.CARD_PROVIDERS.forEach { p ->
                    FilterChip(selected = provider == p, onClick = { provider = p }, label = { Text(p.brand()) }, leadingIcon = { BrandTile(p.logo(), 18.dp) })
                }
            }
            Spacer(Modifier.height(8.dp))
            // A4 (2.1): FLAG_SECURE while this key field is on screen (ref-counted; screenshots and Recents never keep it).
            com.jarves.mh.ui.approval.SecureWindow()
            OutlinedTextField(
                value = secret,
                onValueChange = { secret = it.trim() },
                label = { Text(stringResource(R.string.outlaw_keys_paste)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = { actions.onAdd(provider, secret); secret = "" },
                enabled = secret.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.outlaw_keys_save)) }
            actions.error?.let {
                Spacer(Modifier.height(6.dp))
                Text(it, style = MaterialTheme.typography.bodySmall, color = c.danger)
            }
            Spacer(Modifier.height(12.dp))
            Text(stringResource(signinModeNoteRes(AgentKind.OUTLAW)), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        }
    }
}
