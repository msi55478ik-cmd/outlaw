package com.jarves.mh.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import java.util.Locale

const val DICTATION_OFFER_TAG = "v025-dict-offer"

/** The offer's body: the language's own name and the model's size (« … le modèle français (43 Mo) »). */
@Composable
internal fun dictationOfferBody(m: LocalDictation.Model): String =
    stringResource(R.string.v025_dict_offer_body, Locale.forLanguageTag(m.lang).getDisplayLanguage(Locale.getDefault()), m.megabytes)

/**
 * 0.2.5 item 10b (Omarchy: offline dictation) — the one-time offer, as a panel with the dialog's own words and buttons
 * (the composer shows it in its dialog; the sheet and the tests draw this panel).
 */
@Composable
fun DictationOfferPanel(m: LocalDictation.Model, onAnswer: (Boolean) -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).background(c.surfaceRaised, RoundedCornerShape(28.dp))
            .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 12.dp).testTag(DICTATION_OFFER_TAG),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.v025_dict_offer_title), style = IosType.title3, color = c.textPrimary)
        Text(dictationOfferBody(m), style = IosType.callout, color = c.textSecondary)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
            TextButton(onClick = { onAnswer(false) }) { Text(stringResource(R.string.v025_dict_offer_no)) }
            TextButton(onClick = { onAnswer(true) }) { Text(stringResource(R.string.v025_dict_offer_yes)) }
        }
    }
}
