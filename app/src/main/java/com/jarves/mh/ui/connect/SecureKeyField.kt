package com.jarves.mh.ui.connect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.TextButton
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * The one way a secret is typed in Outlaw (Coffre sheet, connector pages): always masked (no « show » toggle — a stored
 * key is never displayed again in full), no autocorrect/suggestions (password keyboard), and a « Coller » button that
 * reads the clipboard once and clears it. The caller hands the value to the vault and clears its state.
 */
@Composable
fun SecureKeyField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, tag: String = "secure_key_field") {
    val c = OutlawTheme.colors
    val context = androidx.compose.ui.platform.LocalContext.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        // A4 (2.1): FLAG_SECURE while this key field is on screen (ref-counted; screenshots and Recents never keep it).
        com.jarves.mh.ui.approval.SecureWindow()
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text(label) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done, autoCorrectEnabled = false),
            colors = fieldColors(),
            modifier = Modifier.weight(1f).testTag(tag),
        )
        TextButton(onClick = { SecretClipboard.take(context)?.let(onValueChange) }, modifier = Modifier.testTag(tag + "_paste")) {
            Text(stringResource(R.string.cb2_paste), color = c.accentText)
        }
    }
}

/**
 * beta2 gauntlet (code S11): « Coller » in a key field reads the clipboard ONCE and then clears it, so the key does not
 * stay in the clipboard for the next paste or the next app that reads it. (A keyboard history that captured it at copy
 * time keeps its own copy: clearing cannot reach that.)
 */
object SecretClipboard {
    fun take(context: android.content.Context): String? {
        val cm = context.getSystemService(android.content.ClipboardManager::class.java) ?: return null
        val text = runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull()
            ?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        runCatching { cm.clearPrimaryClip() }
        return text
    }
}

/** A plain (non-secret) field in the same style: host, address, chat id, URL of an MCP server. */
@Composable
fun PlainField(value: String, onValueChange: (String) -> Unit, label: String, modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text, tag: String? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next, autoCorrectEnabled = false),
        colors = fieldColors(),
        modifier = modifier.fillMaxWidth().let { if (tag != null) it.testTag(tag) else it },
    )
}

@Composable
internal fun fieldColors() = OutlawTheme.colors.let { c ->
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = c.textPrimary,
        unfocusedTextColor = c.textPrimary,
        focusedLabelColor = c.textPrimary,
        unfocusedLabelColor = c.textSecondary,
        focusedBorderColor = c.textPrimary,
        unfocusedBorderColor = c.borderStrong,
        cursorColor = c.accent,
    )
}
