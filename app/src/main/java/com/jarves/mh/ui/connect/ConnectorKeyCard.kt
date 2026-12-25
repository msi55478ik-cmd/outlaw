package com.jarves.mh.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType

/**
 * OUTLAW 0.2.0 « carte sécurisée / connecteur + coffre » (Guest's own Muse dark captures muse-17/18/19): when an agent
 * needs a key it never asks for it in the chat. It says one sentence (« Ce que tu saisis va directement au coffre, je ne
 * le vois jamais. ») and puts a CONNECTOR CARD in the thread — the service's tile, its name, « Connecteur », a full-width
 * tonal « Associer ». « Associer » opens the « Stockage sécurisé » sheet ([ConnectorKeySheet]): the host, the masked
 * « Clé API », one line about where it goes, « Annuler » and the emerald « Ajouter ». The value goes from that field to
 * the vault through the existing card save ([com.jarves.mh.ui.approval.VaultCardActions], the one secret path); the run
 * only ever gets the vault handle. Once stored the card reads « ✓ Associé ».
 */
const val CONNECTOR_KEY_CARD_TAG = "v020-connector-key-card"
const val CONNECTOR_KEY_ASSOCIATE_TAG = "v020-connector-key-associate"
const val CONNECTOR_KEY_DONE_TAG = "v020-connector-key-done"
const val CONNECTOR_KEY_SHEET_TAG = "v020-connector-key-sheet"
const val CONNECTOR_KEY_FIELD_TAG = "v020-connector-key-field"
const val CONNECTOR_KEY_ADD_TAG = "v020-connector-key-add"
const val CONNECTOR_KEY_CANCEL_TAG = "v020-connector-key-cancel"
const val CONNECTOR_KEY_ERROR_TAG = "v020-connector-key-error"

/** The card's flat colours (Muse dark: #1C1C1E card, #2C2C2E button; light: white card with a hairline, #F2F2F7 button). */
internal object ConnectorKeyColors {
    val CARD_DARK = Color(0xFF1C1C1E)
    val BUTTON_DARK = Color(0xFF2C2C2E)
    val CARD_LIGHT = Color.White
    val BUTTON_LIGHT = Color(0xFFF2F2F7)
}

/** The connector a request names, when the app knows it (its brand tile); else the initial tile. */
internal fun connectorOf(r: SecretRequest): ConnectorId? =
    ConnectorId.entries.firstOrNull { it.brand.equals(r.service.trim(), ignoreCase = true) || it.slot == r.slot }

/** « Nvidia » from « NVIDIA » or « nvidia »: the service as a name, first letter up (a brand the app knows keeps its own). */
internal fun serviceName(r: SecretRequest): String =
    connectorOf(r)?.brand ?: r.service.trim().lowercase().replaceFirstChar { it.titlecase() }

@Composable
fun ConnectorKeyCard(
    request: SecretRequest,
    associated: Boolean,
    onAssociate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The agent's one sentence, in its soft bubble (the same as its answers in an agent's chat).
        Box(
            Modifier
                .clip(RoundedCornerShape(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentChatBubbleRadius))
                .background(com.jarves.mh.ui.obsidian.ObsidianFinesse.agentBubbleFill())
                .padding(horizontal = com.jarves.mh.ui.design.ChatDensity.agentBubblePadH, vertical = com.jarves.mh.ui.design.ChatDensity.agentBubblePadV),
        ) { Text(stringResource(R.string.v020_key_bubble), style = com.jarves.mh.ui.design.chatBodyStyle(), color = c.textPrimary) }
        Column(
            Modifier
                .fillMaxWidth(0.84f)
                .clip(shape)
                .background(if (c.isDark) ConnectorKeyColors.CARD_DARK else ConnectorKeyColors.CARD_LIGHT)
                .then(if (c.isDark) Modifier else Modifier.border(0.5.dp, c.border, shape))
                .padding(14.dp)
                .testTag(CONNECTOR_KEY_CARD_TAG),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceTile(request, 40)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(serviceName(request), style = OutlawType.titleMedium.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    Text(stringResource(R.string.v020_key_connector), style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 1)
                }
            }
            if (associated) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(50)).background(if (c.isDark) ConnectorKeyColors.BUTTON_DARK else ConnectorKeyColors.BUTTON_LIGHT).testTag(CONNECTOR_KEY_DONE_TAG),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(OutlawIcons.Check, null, tint = c.success, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.v020_key_associated), style = OutlawType.labelLarge, color = c.textPrimary)
                }
            } else {
                FilledTonalButton(
                    onClick = onAssociate,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(CONNECTOR_KEY_ASSOCIATE_TAG),
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = if (c.isDark) ConnectorKeyColors.BUTTON_DARK else ConnectorKeyColors.BUTTON_LIGHT,
                        contentColor = c.textPrimary,
                    ),
                ) { Text(stringResource(R.string.v020_key_associate), style = OutlawType.labelLarge) }
            }
        }
    }
}

@Composable
private fun ServiceTile(request: SecretRequest, sizeDp: Int) {
    val c = OutlawTheme.colors
    val known = connectorOf(request)
    if (known != null) {
        ConnectorTile(known, sizeDp.dp)
    } else {
        Box(
            Modifier.size(sizeDp.dp).clip(RoundedCornerShape(10.dp)).background(if (c.isDark) Color(0xFF3A3A3C) else Color(0xFFE9E9EB)),
            contentAlignment = Alignment.Center,
        ) {
            Text(serviceName(request).take(1).uppercase(), style = OutlawType.titleMedium.copy(fontWeight = FontWeight.W600), color = c.textPrimary)
        }
    }
}

/**
 * The « Stockage sécurisé » sheet: FLAG_SECURE while open, the masked field, and [onAdd] with the typed characters — the
 * caller stores them (the vault card save) and answers whether they reached the vault; the field is wiped either way.
 */
@Composable
fun ConnectorKeySheet(
    request: SecretRequest,
    onAdd: (CharArray) -> Boolean,
    onCancel: () -> Unit,
    /** A swipe down only closes the sheet (the card stays); « Annuler » answers the agent that no key was given. */
    onDismiss: () -> Unit = onCancel,
) {
    com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = onDismiss, mediumDetent = false) {
        ConnectorKeySheetContent(request, onAdd, onCancel)
    }
}

@Composable
fun ConnectorKeySheetContent(request: SecretRequest, onAdd: (CharArray) -> Boolean, onCancel: () -> Unit) {
    val c = OutlawTheme.colors
    com.jarves.mh.ui.approval.SecureWindowPublic()
    var value by remember(request.id) { mutableStateOf("") }
    var failed by remember(request.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag(CONNECTOR_KEY_SHEET_TAG),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(52.dp).clip(CircleShape).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
                Icon(OutlawIcons.ShieldCheck, null, tint = c.success, modifier = Modifier.size(26.dp))
            }
            Text(stringResource(R.string.v020_key_sheet_title), style = OutlawType.titleMedium.copy(fontWeight = FontWeight.W600), color = c.textPrimary, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.v020_key_sheet_sub), style = OutlawType.bodySmall, color = c.textSecondary)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            ServiceTile(request, 32)
            Spacer(Modifier.width(10.dp))
            Text(serviceName(request), style = OutlawType.bodyLarge.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val fieldColors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = c.textPrimary, unfocusedTextColor = c.textPrimary,
            disabledTextColor = c.textPrimary, disabledLabelColor = c.textSecondary, disabledBorderColor = c.border,
            focusedLabelColor = c.textPrimary, unfocusedLabelColor = c.textSecondary,
            focusedBorderColor = c.textPrimary, unfocusedBorderColor = c.borderStrong,
            cursorColor = c.accent,
        )
        request.host?.let { host ->
            // The address is shown as it was asked for; it is not a setting here (no dead field).
            OutlinedTextField(
                value = host, onValueChange = {}, readOnly = true, enabled = false, singleLine = true,
                label = { Text(stringResource(R.string.v020_key_host)) },
                colors = fieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = { value = it; failed = false },
            label = { Text(request.label.ifBlank { stringResource(R.string.v020_key_field) }) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            colors = fieldColors,
            modifier = Modifier.fillMaxWidth().testTag(CONNECTOR_KEY_FIELD_TAG),
        )
        Text(stringResource(R.string.v020_key_warning), style = OutlawType.bodySmall, color = c.textSecondary)
        if (failed) {
            Text(
                stringResource(R.string.f5_vault_not_saved),
                style = OutlawType.bodySmall,
                color = c.danger,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(CONNECTOR_KEY_ERROR_TAG),
            )
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
                onClick = { value = ""; onCancel() },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(CONNECTOR_KEY_CANCEL_TAG),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = c.surfaceRaised, contentColor = c.textPrimary),
            ) { Text(stringResource(R.string.mcpx_vault_card_cancel), style = OutlawType.labelLarge) }
            Button(
                onClick = {
                    val chars = value.toCharArray()
                    value = ""
                    failed = !onAdd(chars)
                    java.util.Arrays.fill(chars, '\u0000')
                },
                enabled = value.isNotBlank(),
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(CONNECTOR_KEY_ADD_TAG),
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = c.success, contentColor = if (c.isDark) c.background else Color.White),
            ) { Text(stringResource(R.string.v020_key_add), style = OutlawType.labelLarge) }
        }
    }
}
