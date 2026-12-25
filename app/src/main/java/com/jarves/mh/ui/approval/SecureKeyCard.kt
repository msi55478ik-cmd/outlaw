package com.jarves.mh.ui.approval

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.2 (Guest 3 Nov 1:24–1:27 PM « Revoit les cartes sécuriser copie Meta Muse », « prend exemple sur muse et hark »):
 * the ONE look of every card that takes a secret — the vault card of `request_secret`, an agent's form that asks for a
 * key, a connector key. Hark's calm rounded vault card (soft surface, no outline, a lock badge) with Muse's density:
 * the service and one line of why, one masked field with « Coller », a small lock line, « Annuler » and one emerald
 * « Enregistrer ». Once saved it folds to one line (« Clé NVIDIA enregistrée · ••••a1b2 »).
 */
object SecureKeyCardStyle {
    val radius = 20.dp
    val tile = 40.dp
    val field = 52.dp
    /** The masked end of a stored key: never more than its last four characters. */
    fun masked(last4: String?): String = "\u2022\u2022\u2022\u2022" + (last4?.takeLast(4).orEmpty())
}

const val SECURE_KEY_CARD_TAG = "v022-secure-key-card"
const val SECURE_KEY_SAVED_TAG = "v022-secure-key-saved"
const val SECURE_KEY_LOCK_TAG = "v022-secure-key-lock"

/** The card's frame: lock badge on the service tile, the service's name, one line of why (and the host, small). */
@Composable
fun SecureKeyShell(
    service: String,
    why: String?,
    modifier: Modifier = Modifier,
    host: String? = null,
    from: String? = null,
    tag: String = SECURE_KEY_CARD_TAG,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(SecureKeyCardStyle.radius)
    Column(
        modifier.fillMaxWidth().clip(shape).background(c.surface, shape).padding(16.dp).testTag(tag),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServiceTile(service)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    service, style = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold), color = c.textPrimary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
                )
                val sub = listOfNotNull(why?.trim()?.takeIf { it.isNotEmpty() }, from?.takeIf { it.isNotBlank() }?.let { stringResource(R.string.v022_key_from, it) })
                    .joinToString(com.jarves.mh.ui.design.joinSeparator())
                if (sub.isNotEmpty()) Text(sub, style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!host.isNullOrBlank()) Text(host, style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        content()
    }
}

/** The service's letter on a neutral tile, a small lock badge at its corner (the Hark vault badge). */
@Composable
private fun ServiceTile(service: String) {
    val c = OutlawTheme.colors
    Box(Modifier.size(SecureKeyCardStyle.tile)) {
        Box(Modifier.size(SecureKeyCardStyle.tile).clip(RoundedCornerShape(12.dp)).background(c.surfaceRaised), contentAlignment = Alignment.Center) {
            Text(service.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase().orEmpty().ifEmpty { "?" }, style = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.SemiBold), color = c.textPrimary)
        }
        Box(
            Modifier.align(Alignment.BottomEnd).padding().size(18.dp).clip(CircleShape).background(c.background).padding(2.dp).clip(CircleShape).background(c.accent),
            contentAlignment = Alignment.Center,
        ) { Icon(OutlawIcons.Lock, null, tint = c.onAccent, modifier = Modifier.size(9.dp)) }
    }
}

/**
 * The one masked field: a soft filled pill (no outline), password keyboard, never shown in clear, and « Coller » that
 * reads the clipboard once and clears it (the same [com.jarves.mh.ui.connect.SecretClipboard] as the Coffre).
 */
@Composable
fun SecureKeyInput(value: String, onValueChange: (String) -> Unit, placeholder: String, tag: String, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val context = LocalContext.current
    SecureWindow()
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier.fillMaxWidth().heightIn(min = SecureKeyCardStyle.field).clip(shape).background(c.surfaceRaised, shape).padding(start = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) Text(placeholder, style = TextStyle(fontSize = 15.sp), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = TextStyle(fontSize = 15.sp, color = c.textPrimary),
                cursorBrush = SolidColor(c.accent),
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = placeholder }.testTag(tag),
            )
        }
        val paste = stringResource(R.string.cb2_paste)
        Box(
            Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = paste) {
                com.jarves.mh.ui.connect.SecretClipboard.take(context)?.let(onValueChange)
            }.padding(horizontal = 14.dp).testTag(tag + "_paste"),
            contentAlignment = Alignment.Center,
        ) { Text(paste, style = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium), color = c.accentText) }
    }
}

/** « Chiffrée sur ton téléphone · jamais affichée dans le fil », small, with its lock. */
@Composable
fun SecureLockLine(modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Row(modifier.testTag(SECURE_KEY_LOCK_TAG), verticalAlignment = Alignment.CenterVertically) {
        Icon(OutlawIcons.Lock, null, tint = c.textSecondary, modifier = Modifier.size(13.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.v022_key_lock), style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp), color = c.textSecondary)
    }
}

/** « Annuler » (quiet) then one emerald « Enregistrer », at the end. */
@Composable
fun SecureKeyActions(onCancel: (() -> Unit)?, onSave: (() -> Unit)?, saveEnabled: Boolean, cancelTag: String, saveTag: String, saveLabel: String? = null) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
        if (onCancel != null) TextButton(onClick = onCancel, modifier = Modifier.testTag(cancelTag)) {
            Text(stringResource(R.string.v022_key_cancel), color = c.textPrimary)
        }
        if (onSave != null) OutlawButton(saveLabel ?: stringResource(R.string.v022_key_save), onClick = onSave, kind = com.jarves.mh.ui.design.ButtonKind.Accent, enabled = saveEnabled, modifier = Modifier.testTag(saveTag))
    }
}

/** The folded card once the key is in the vault: « Clé NVIDIA enregistrée · ••••a1b2 », « Modifier » when it can. */
@Composable
fun SecureKeySavedLine(service: String, last4: String?, modifier: Modifier = Modifier, onEdit: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    val shape = RoundedCornerShape(SecureKeyCardStyle.radius)
    Row(
        modifier.fillMaxWidth().clip(shape).background(c.surface, shape).heightIn(min = 56.dp).padding(start = 14.dp, end = 4.dp).testTag(SECURE_KEY_SAVED_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(c.accentContainer), contentAlignment = Alignment.Center) {
            Icon(OutlawIcons.Check, null, tint = c.accentText, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(10.dp))
        val line = stringResource(R.string.v022_key_saved, service)
        val tail = last4?.takeIf { it.isNotEmpty() }?.let { "\u2066" + SecureKeyCardStyle.masked(it) + "\u2069" }
        Column(Modifier.weight(1f)) {
            Text(line, style = TextStyle(fontSize = 14.sp, lineHeight = 19.sp, fontWeight = FontWeight.Medium), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (tail != null) Text(tail, style = TextStyle(fontSize = 12.sp, lineHeight = 16.sp), color = c.textSecondary, maxLines = 1)
        }
        if (onEdit != null) TextButton(onClick = onEdit, modifier = Modifier.testTag(SECURE_KEY_SAVED_TAG + "_edit")) {
            Text(stringResource(R.string.v022_key_edit), color = c.accentText)
        }
    }
}

/**
 * 0.2.2 (root decision): under a saved key, the engine that reads it from its environment — « Utilisée par Antigravity »
 * — with « Retirer » (the engine stops receiving it at its next launch; the key stays in the Coffre).
 */
@Composable
fun SecureKeyUsedByLine(engine: String, modifier: Modifier = Modifier, tag: String = SECURE_KEY_SAVED_TAG + "_used", onRemove: () -> Unit) {
    val c = OutlawTheme.colors
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 52.dp, end = 4.dp).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.v022_key_used_by, engine), style = TextStyle(fontSize = 13.sp, lineHeight = 18.sp), color = c.textSecondary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRemove, modifier = Modifier.heightIn(min = 48.dp).testTag(tag + "_remove")) {
            Text(stringResource(R.string.v022_key_remove), color = c.accentText)
        }
    }
}
