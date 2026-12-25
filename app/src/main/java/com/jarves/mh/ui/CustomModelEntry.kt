package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme

/** FL5: a model id typed by hand is used as is with `--model` (an id `agy models` does not list yet). */
internal fun customModelIdOrNull(raw: String): String? =
    raw.trim().takeIf { it.length in 2..120 && CUSTOM_MODEL_ID.matches(it) }

private val CUSTOM_MODEL_ID = Regex("^[A-Za-z0-9][A-Za-z0-9._:/@-]*$")

/**
 * FL5 "Modèle personnalisé…": the last row of the model list. Shows the hand-typed id in use when
 * the selected model is not in agy's list; tapping opens a field, "Utiliser" selects the id.
 */
@Composable
internal fun CustomModelEntry(selected: String, models: List<String>, onUse: (String) -> Unit) {
    val colors = OutlawTheme.colors
    val inUse = selected.isNotBlank() && models.isNotEmpty() && selected !in models
    var open by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf(if (inUse) selected else "") }
    val valid = customModelIdOrNull(text)
    Column(Modifier.fillMaxWidth()) {
        // v2i: the same action row as « Actualiser la liste » under it (16 dp edge, 20 dp icon, 12 dp gap, accent);
        // in use, the check and the typed id say which model runs.
        SheetActionRow(
            icon = if (inUse) OutlawIcons.Check else OutlawIcons.Pencil,
            label = stringResource(R.string.fl5_custom_model),
            tag = "fl5_custom_model",
            subtitle = if (inUse) selected else null,
        ) { open = !open }
        if (open) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.s4, vertical = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.s2),
            ) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(stringResource(R.string.fl5_custom_model_hint)) },
                    singleLine = true,
                    isError = text.isNotBlank() && valid == null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { valid?.let { onUse(it); open = false } }),
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = { valid?.let { onUse(it); open = false } },
                    enabled = valid != null,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.fl5_custom_model_use)) }
            }
        }
    }
}
