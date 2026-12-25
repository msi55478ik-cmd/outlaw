package com.jarves.mh.ui.engines

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.runtime.acp.AcpEngineGemini
import com.jarves.mh.ui.theme.OutlawTheme

internal const val GEMINI_MODEL_PICKER_TAG = "gemini_model_picker"

/**
 * v22-gem: Gemini CLI's model, from the ids the CLI itself lists in ACP session/new (AcpEngineGemini.MODELS, 0.65.0),
 * shown as they are (model ids are not translated; they stay left-to-right in Arabic). The pick goes on the next launch
 * line as `-m <id>`; « auto » adds no flag.
 */
@Composable
internal fun GeminiModelPicker(selected: String, onSelect: (String) -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().testTag(GEMINI_MODEL_PICKER_TAG)) {
        Text(stringResource(R.string.engine_gemini_model_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        Column(
            Modifier.fillMaxWidth().padding(top = 6.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AcpEngineGemini.MODELS.forEach { id ->
                val isSelected = id == selected
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (isSelected) c.surfaceRaised else Color.Transparent,
                    border = BorderStroke(1.dp, if (isSelected) c.textTertiary else c.border),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(id) },
                ) {
                    Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                        Text(
                            // Critic R1 N4: « auto » is the CLI's own routing, shown as a word; real ids stay as they are.
                            if (id == AcpEngineGemini.AUTO_MODEL) stringResource(R.string.engine_gemini_model_auto) else id,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Ltr),
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) c.textPrimary else c.textSecondary,
                        )
                    }
                }
            }
        }
    }
}
