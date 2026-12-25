package com.jarves.mh.ui.engines

import com.jarves.mh.R
import com.jarves.mh.ui.*

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.runtime.AgyKeyMode
import com.jarves.mh.ui.design.AdaptiveActionRow
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * FL6: "Autre méthode : clé API Gemini" — a collapsed row under the Google sign-in (Google stays the
 * main path). Open: the key field (password-style), "Obtenir une clé" (AI Studio in the browser),
 * "Vérifier" (one real agy turn, 30 s), and the result. In key mode: what agy runs on, and the way back.
 */
@Composable
internal fun GeminiKeySection(
    ui: AgyKeyUi,
    actions: AgyKeyActions,
    modifier: Modifier = Modifier,
    /** In a dialog the row is already open and has no chevron. */
    alwaysOpen: Boolean = false,
    /**
     * 0.4.1 (critic 5 minor 3): the typed key, hoisted when the screen pins its own "Vérifier la clé"
     * (onboarding). The form then shows no second Vérifier, only "Obtenir une clé".
     */
    pinnedDraft: androidx.compose.runtime.MutableState<String>? = null,
) {
    val c = OutlawTheme.colors
    if (ui.active) {
        AgyKeyActiveRow(ui, actions, modifier)
        return
    }
    val open = alwaysOpen || ui.expanded || ui.verify != AgyKeyVerify.IDLE
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s3)) {
        if (!alwaysOpen) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = Space.touchTarget)
                    .clickable(role = Role.Button) { actions.onExpand(!open) }
                    .padding(vertical = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.Key, null, Modifier.size(20.dp), tint = c.textSecondary)
                Spacer(Modifier.width(Space.s3))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.fl6_key_row_title), style = MaterialTheme.typography.labelLarge, color = c.textPrimary)
                }
                Icon(
                    if (open) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown,
                    contentDescription = null,
                    tint = c.textSecondary,
                )
            }
        }
        if (open) AgyKeyForm(ui, actions, pinnedDraft)
    }
}

@Composable
private fun AgyKeyForm(ui: AgyKeyUi, actions: AgyKeyActions, pinnedDraft: androidx.compose.runtime.MutableState<String>? = null) {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    val localDraft = rememberSaveable { mutableStateOf("") }
    var key by (pinnedDraft ?: localDraft)
    val verifying = ui.verify == AgyKeyVerify.VERIFYING
    // A4 (2.1): FLAG_SECURE while this key field is on screen (ref-counted; screenshots and Recents never keep it).
    com.jarves.mh.ui.approval.SecureWindow()
    OutlinedTextField(
        value = key,
        onValueChange = { key = it },
        label = { Text(stringResource(R.string.fl6_key_field_label)) },
        placeholder = { Text(stringResource(R.string.fl6_key_field_placeholder)) },
        supportingText = when {
            key.isNotBlank() && !AgyKeyMode.looksLikeGeminiKey(key) -> {
                { Text(stringResource(R.string.fl6_key_hint_shape)) }
            }
            ui.savedHint != null -> {
                { Text(stringResource(R.string.fl6_key_saved, ui.savedHint)) }
            }
            else -> null
        },
        singleLine = true,
        enabled = !verifying,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        textStyle = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr),
        shape = Radius.shapeS,
        modifier = Modifier.fillMaxWidth(),
    )
    AdaptiveActionRow(spacing = Space.s2) {
        if (pinnedDraft == null) PrimaryButton(
            stringResource(R.string.fl6_key_verify),
            // Always tappable (an empty field says "Colle d'abord ta clé"): a disabled button is unreadable.
            onClick = { actions.onVerify(key) },
            enabled = !verifying,
        )
        SecondaryButton(
            stringResource(R.string.fl6_key_get),
            onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(AgyKeyMode.GET_KEY_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            },
            icon = Icons.AutoMirrored.Outlined.OpenInNew,
        )
    }
    when (ui.verify) {
        AgyKeyVerify.VERIFYING -> Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.accent)
            Spacer(Modifier.width(Space.s2))
            Text(stringResource(R.string.fl6_key_verifying), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
        AgyKeyVerify.OK -> Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp), tint = c.success)
            Spacer(Modifier.width(Space.s2))
            Text(stringResource(R.string.fl6_key_ok), style = MaterialTheme.typography.bodyMedium, color = c.textPrimary)
        }
        AgyKeyVerify.ERROR -> Column(verticalArrangement = Arrangement.spacedBy(Space.s2)) {
            Text(ui.error.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = c.danger)
            ui.errorRaw?.let { AgyErrorText(it, collapsedLines = 3) }
        }
        AgyKeyVerify.IDLE -> Unit
    }
}

/** Key mode on: "Clé API Gemini" where the Google email would be, and the way back to Google. */
@Composable
private fun AgyKeyActiveRow(ui: AgyKeyUi, actions: AgyKeyActions, modifier: Modifier) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Space.s2)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Key, null, Modifier.size(24.dp), tint = c.success)
            Spacer(Modifier.width(Space.s3))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.fl6_key_active_title) + (ui.savedHint?.let { " ····$it" } ?: ""),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = c.textPrimary,
                )
                Text(stringResource(R.string.fl6_key_active_sub), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
            }
        }
        if (ui.verify == AgyKeyVerify.OK) {
            Text(stringResource(R.string.fl6_key_ok), style = MaterialTheme.typography.bodySmall, color = c.success)
        }
        // Critic 5 m5: the safe way back leads; "Effacer la clé" is quiet (grey) and asks first, red only in the confirm.
        var confirmForget by rememberSaveable { mutableStateOf(false) }
        AdaptiveActionRow(spacing = 0.dp, stretchStacked = false) {
            TextButton(onClick = actions.onUseGoogle, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                Text(stringResource(R.string.fl6_key_use_google), color = c.textPrimary)
            }
            TextButton(onClick = { confirmForget = true }, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                Text(stringResource(R.string.fl6_key_forget), color = c.textSecondary)
            }
        }
        if (confirmForget) {
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { confirmForget = false },
                containerColor = c.surfaceRaised,
                title = { Text(stringResource(R.string.fl8_key_forget_title), color = c.textPrimary) },
                text = { Text(stringResource(R.string.fl8_key_forget_body), color = c.textSecondary) },
                confirmButton = {
                    TextButton(onClick = { confirmForget = false; actions.onForget() }, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                        Text(stringResource(R.string.fl6_key_forget), color = c.danger)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { confirmForget = false }, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                        Text(stringResource(R.string.action_cancel), color = c.textPrimary)
                    }
                },
            )
        }
    }
}

/** FL6: the eligibility card's "Utiliser une clé API Gemini à la place" from the chat opens this. */
@Composable
internal fun GeminiKeyDialog(ui: AgyKeyUi, actions: AgyKeyActions, onDismiss: () -> Unit) {
    androidx.compose.ui.window.Dialog(onDismissRequest = onDismiss) { GeminiKeyPanel(ui, actions, onDismiss) }
}

/** The dialog's content (also rendered on its own in the screenshot tests). */
@Composable
internal fun GeminiKeyPanel(ui: AgyKeyUi, actions: AgyKeyActions, onDismiss: () -> Unit) {
    val c = OutlawTheme.colors
    androidx.compose.material3.Surface(shape = Radius.shapeM, color = c.surface, contentColor = c.textPrimary) {
        Column(
            Modifier.padding(Space.s5).verticalScroll(androidx.compose.foundation.rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.s3),
        ) {
            Text(
                stringResource(R.string.fl6_key_field_label),
                style = MaterialTheme.typography.titleMedium,
                color = c.textPrimary,
                modifier = Modifier.semantics { heading() },
            )
            GeminiKeySection(ui, actions, alwaysOpen = true)
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).heightIn(min = Space.touchTarget)) {
                Text(stringResource(R.string.action_close), color = c.textPrimary)
            }
        }
    }
}
