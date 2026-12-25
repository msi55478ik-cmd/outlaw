package com.jarves.mh.ui.connect

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.outlaw.vault.KeyCardFlow
import com.jarves.mh.outlaw.vault.KeyCheck
import com.jarves.mh.outlaw.vault.SecretRequest
import com.jarves.mh.outlaw.vault.SecretRequestResult
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import kotlinx.coroutines.launch

const val KEY_CARD_TAG = "key_card"
const val KEY_CARD_FIELD_TAG = "key_card_field"
const val KEY_CARD_EYE_TAG = "key_card_eye"
const val KEY_CARD_PASTE_TAG = "key_card_paste"
const val KEY_CARD_CLOSE_TAG = "key_card_close"
const val KEY_CARD_SAVE_TAG = "key_card_save"
const val KEY_CARD_SAVE_ANYWAY_TAG = "key_card_save_anyway"
const val KEY_CARD_ERROR_TAG = "key_card_error"
const val KEY_CARD_SAVED_TAG = "key_card_saved"
const val KEY_CARD_REPLACE_TAG = "key_card_replace"

/**
 * What the key card does with the person's typing. [check] runs the cheap read call ([KeyCheck]); [store] hands the
 * characters to the vault and nothing else (the caller wipes them); [complete] answers the waiting run with a handle or
 * a status; [replace] asks the phone's lock and then a fresh key (never the old one); null hides « Remplacer ».
 */
class KeyCardActions(
    val check: suspend (SecretRequest, CharArray) -> KeyCheck.Verdict,
    val store: (SecretRequest, CharArray) -> Boolean,
    val cancel: (SecretRequest) -> Unit,
    val complete: (SecretRequest, SecretRequestResult) -> Unit = { _, _ -> },
    val replace: ((SecretRequest) -> Unit)? = null,
)

/**
 * 0.2.5 key card (Guest 6 nov. 14:46-15:06; inspi/CARTE_CLE_025.md « À copier »): Hark's one-step card — the service's
 * tile, « Clé API {Service} » and a round ✕, the agent's one sentence and the host, the masked pill field with « Coller »
 * and the eye (only while typing), « Enregistrer » in the NASA-blue accent, « Protégé par Outlaw · jamais montré à
 * l'agent » under it. Grok's states: checking, refused (the typing stays), unreachable (« Enregistrer quand même »),
 * vault failure, then one line « Clé X enregistrée ••••1a2b » with « Remplacer ». FLAG_SECURE while it is open.
 */
@Composable
fun ApiKeyCard(request: SecretRequest, actions: KeyCardActions, modifier: Modifier = Modifier, onSaved: (String?) -> Unit = {}) {
    val c = OutlawTheme.colors
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var value by remember(request.id) { mutableStateOf("") }
    var shown by remember(request.id) { mutableStateOf(false) }
    var state by remember(request.id) { mutableStateOf(KeyCardFlow.State.EMPTY) }
    var last4 by remember(request.id) { mutableStateOf<String?>(null) }
    when (state) {
        KeyCardFlow.State.SAVED -> {
            ApiKeySavedLine(request.service, last4, modifier, onReplace = actions.replace?.let { r -> { r(request) } })
            return
        }
        KeyCardFlow.State.DECLINED, KeyCardFlow.State.EXPIRED -> {
            ApiKeyQuietLine(
                if (state == KeyCardFlow.State.DECLINED) stringResource(R.string.v025_key_declined, request.service) else stringResource(R.string.v025_key_expired),
                modifier,
            )
            return
        }
        else -> Unit
    }
    com.jarves.mh.ui.approval.SecureWindowPublic()
    val checking = state == KeyCardFlow.State.CHECKING
    fun save(force: Boolean) {
        if (value.isBlank() || checking) return
        val chars = value.trim().toCharArray()
        state = KeyCardFlow.State.CHECKING
        scope.launch {
            val out = KeyCardFlow.submit(request, chars, force, check = { v -> actions.check(request, v) }, store = { v -> actions.store(request, v) })
            if (!out.keepInput) value = ""
            last4 = out.last4
            state = out.state
            if (out.result != null) {
                shown = false
                actions.complete(request, out.result)
                onSaved(out.last4)
            }
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(if (c.isDark) c.surfaceRaised else androidx.compose.ui.graphics.Color.White)
            .border(1.dp, c.border, RoundedCornerShape(20.dp))
            .testTag(KEY_CARD_TAG)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ServiceTile(request.service)
            Spacer(Modifier.width(12.dp))
            Text(
                stringResource(R.string.v025_key_title, request.service),
                style = OutlawType.titleSmall, fontWeight = FontWeight.SemiBold, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            val close = stringResource(R.string.v025_key_close)
            Box(
                Modifier.size(48.dp).clip(CircleShape)
                    .clickable(enabled = !checking, role = Role.Button) { value = ""; state = KeyCardFlow.State.DECLINED; actions.cancel(request) }
                    .semantics { contentDescription = close }
                    .testTag(KEY_CARD_CLOSE_TAG),
                contentAlignment = Alignment.Center,
            ) { Icon(OutlawIcons.Close, null, Modifier.size(20.dp), tint = c.textSecondary) }
        }
        // The agent's own words keep their own direction (a French sentence in an Arabic UI keeps its period at the end).
        if (request.purpose.isNotBlank()) Text(request.purpose, style = OutlawType.bodyMedium.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Content), color = c.textSecondary)
        request.host?.let { Text(it, style = OutlawType.bodySmall, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        // The pill field: masked, password keyboard, keys always left to right, « Coller » and the eye at its end.
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(c.surfaceOverlay)
                .border(1.dp, c.border, RoundedCornerShape(24.dp)).padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) Text(stringResource(R.string.v025_key_placeholder), style = OutlawType.bodyMedium, color = c.textTertiary, maxLines = 1)
                BasicTextField(
                    value = value,
                    onValueChange = { value = it; if (state != KeyCardFlow.State.CHECKING) state = if (it.isBlank()) KeyCardFlow.State.EMPTY else KeyCardFlow.State.TYPING },
                    enabled = !checking,
                    singleLine = true,
                    textStyle = TextStyle(color = c.textPrimary, fontSize = 15.sp, textDirection = TextDirection.Ltr),
                    cursorBrush = SolidColor(c.accent),
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().testTag(KEY_CARD_FIELD_TAG),
                )
            }
            val paste = stringResource(R.string.v025_key_paste)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(enabled = !checking, role = Role.Button) {
                    SecretClipboard.take(context)?.let { value = it; state = KeyCardFlow.State.TYPING }
                }.semantics { contentDescription = paste }.testTag(KEY_CARD_PASTE_TAG),
                contentAlignment = Alignment.Center,
            ) { Icon(OutlawIcons.ClipboardPaste, null, Modifier.size(20.dp), tint = c.textSecondary) }
            val eye = stringResource(if (shown) R.string.v025_key_hide else R.string.v025_key_show)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { shown = !shown }
                    .semantics { contentDescription = eye }.testTag(KEY_CARD_EYE_TAG),
                contentAlignment = Alignment.Center,
            ) { Icon(if (shown) OutlawIcons.EyeOff else OutlawIcons.Eye, null, Modifier.size(20.dp), tint = c.textSecondary) }
        }
        val error = when (state) {
            KeyCardFlow.State.REJECTED -> stringResource(R.string.v025_key_rejected, request.service)
            KeyCardFlow.State.UNREACHABLE -> stringResource(R.string.v025_key_unreachable)
            KeyCardFlow.State.VAULT_FAILED -> stringResource(R.string.v025_key_vault_failed)
            else -> null
        }
        if (error != null) {
            Text(
                error, style = OutlawType.bodySmall,
                color = if (state == KeyCardFlow.State.UNREACHABLE) c.textSecondary else c.danger,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag(KEY_CARD_ERROR_TAG),
            )
        }
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state == KeyCardFlow.State.UNREACHABLE) {
                AccentButton(stringResource(R.string.v025_key_retry), enabled = value.isNotBlank(), tag = KEY_CARD_SAVE_TAG) { save(force = false) }
                AccentButton(stringResource(R.string.v025_key_save_anyway), enabled = value.isNotBlank(), tag = KEY_CARD_SAVE_ANYWAY_TAG, tonal = true) { save(force = true) }
            } else {
                AccentButton(
                    stringResource(if (checking) R.string.v025_key_checking else R.string.v025_key_save),
                    enabled = value.isNotBlank() && !checking, tag = KEY_CARD_SAVE_TAG, busy = checking,
                ) { save(force = false) }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.ShieldCheck, null, Modifier.size(14.dp), tint = c.textTertiary)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.v025_key_footer), style = OutlawType.labelSmall, color = c.textTertiary, maxLines = 2)
        }
    }
}

/** « ✓ Clé Nvidia enregistrée ••••1a2b · Remplacer »: all that stays in the chat once a key is in the vault. */
@Composable
fun ApiKeySavedLine(service: String, last4: String?, modifier: Modifier = Modifier, onReplace: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(KEY_CARD_SAVED_TAG).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(OutlawIcons.Check, null, Modifier.size(18.dp), tint = c.success)
        Spacer(Modifier.width(8.dp))
        Text(
            stringResource(R.string.v025_key_saved, service, KeyCardFlow.mask(last4)),
            style = OutlawType.bodyMedium, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (onReplace != null) {
            Text(
                stringResource(R.string.v025_key_replace), style = OutlawType.labelLarge, color = c.accentText,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onReplace)
                    .heightIn(min = 48.dp).padding(horizontal = 8.dp).wrapContentHeight(Alignment.CenterVertically).testTag(KEY_CARD_REPLACE_TAG),
            )
        }
    }
}

@Composable
private fun ApiKeyQuietLine(text: String, modifier: Modifier) {
    val c = OutlawTheme.colors
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(OutlawIcons.Key, null, Modifier.size(16.dp), tint = c.textTertiary)
        Spacer(Modifier.width(8.dp))
        Text(text, style = OutlawType.bodySmall, color = c.textSecondary)
    }
}

@Composable
private fun ServiceTile(service: String) {
    val c = OutlawTheme.colors
    Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(c.surfaceOverlay), contentAlignment = Alignment.Center) {
        Text(service.trim().take(1).uppercase(), style = OutlawType.labelLarge, fontWeight = FontWeight.Bold, color = c.textPrimary)
    }
}

/** « Enregistrer »: a 48 dp pill in the action colour (NASA blue #0B3D91, #8BA6CA in dark); [tonal] is the quieter one beside it. */
@Composable
private fun AccentButton(text: String, enabled: Boolean, tag: String, busy: Boolean = false, tonal: Boolean = false, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
        shape = RoundedCornerShape(24.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (tonal) c.surfaceOverlay else c.primary,
            contentColor = if (tonal) c.textPrimary else c.onPrimary,
            disabledContainerColor = if (busy) c.primary else c.surfaceOverlay,
            disabledContentColor = if (busy) c.onPrimary else c.textTertiary,
        ),
        elevation = null,
    ) {
        if (busy) { CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = c.onPrimary); Spacer(Modifier.width(8.dp)) }
        Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** The app's key card actions: the read call off the main thread, the Keystore vault, the run answered with a handle only. */
@Composable
fun rememberAppKeyCardActions(onReplace: ((SecretRequest) -> Unit)? = null): KeyCardActions {
    val ctx = LocalContext.current.applicationContext
    return remember(ctx, onReplace) {
        KeyCardActions(
            check = { r, v ->
                try {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        kotlinx.coroutines.withTimeoutOrNull(10_000) { KeyCheck.check(KeyCheck.probeFor(r.service, r.host), v) } ?: KeyCheck.Verdict.UNREACHABLE
                    }
                } finally { v.fill('\u0000') }
            },
            store = { r, v ->
                runCatching {
                    val vault = com.jarves.mh.outlaw.vault.KeystoreSecretVault.forApp(ctx)
                    val h = vault.store(r.namespace, r.slot, r.label, v, r.service)
                    if (r.namespace == "mcp") com.jarves.mh.outlaw.vault.McpKeyOrigins.forget(vault, h)
                }.isSuccess
            },
            cancel = { r -> com.jarves.mh.outlaw.vault.VaultCardBus.complete(r.id, SecretRequestResult.Cancelled) },
            complete = { r, result -> com.jarves.mh.outlaw.vault.VaultCardBus.complete(r.id, result) },
            replace = onReplace,
        )
    }
}
