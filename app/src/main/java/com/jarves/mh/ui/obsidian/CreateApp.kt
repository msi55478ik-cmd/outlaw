package com.jarves.mh.ui.obsidian

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.OutlawTextField
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Outlaw 0.2 item 3 (« Lovable dans ta poche », Guest 2026-10-31): one « Créer une appli » entry on the home. It opens one
 * field, « Décris ton appli »; « Créer » makes the app from the offline web starter and starts the agent on it (the
 * Aperçu opens by itself when its server runs).
 */
@Composable
fun CreateAppEntry(onClick: () -> Unit, modifier: Modifier = Modifier) {
    OutlawButton(
        text = stringResource(R.string.app_create_entry),
        onClick = onClick,
        modifier = modifier,
        kind = ButtonKind.Secondary,
        icon = OutlawIcons.Wand,
    )
}

/** The sheet's content (its own composable so it can be tested without the sheet). */
@Composable
fun ColumnScope.CreateAppContent(onCreate: (String) -> Unit) {
    val c = OutlawTheme.colors
    var text by rememberSaveable { mutableStateOf("") }
    Text(
        stringResource(R.string.app_create_entry),
        style = IosType.headline,
        color = c.textPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp).semantics { heading() },
    )
    OutlawTextField(
        value = text,
        onValueChange = { text = it },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        placeholder = stringResource(R.string.app_create_field),
        singleLine = false,
    )
    Spacer(Modifier.height(12.dp))
    OutlawButton(
        text = stringResource(R.string.app_create_go),
        onClick = { text.trim().takeIf { it.isNotEmpty() }?.let(onCreate) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        enabled = text.isNotBlank(),
    )
    Spacer(Modifier.height(16.dp))
}

@Composable
fun CreateAppSheet(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = onDismiss, mediumDetent = false) {
        CreateAppContent(onCreate = { onCreate(it); onDismiss() })
    }
}
